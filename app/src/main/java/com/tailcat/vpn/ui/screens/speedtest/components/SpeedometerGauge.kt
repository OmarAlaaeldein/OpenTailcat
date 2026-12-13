package com.tailcat.vpn.ui.screens.speedtest.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.core.speedtest.SpeedTestStage
import com.tailcat.vpn.core.speedtest.formatSpeedMbps
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.TailcatText
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.rememberReducedMotion
import kotlin.math.cos
import kotlin.math.sin

private const val MAX_SPEED_MBPS = 150f
private const val START_ANGLE = 150f
private const val SWEEP_ANGLE = 240f
private const val TOTAL_TICKS = 12

@Composable
fun SpeedometerGauge(
    currentSpeedMbps: Double,
    stage: SpeedTestStage,
    modifier: Modifier = Modifier
) {
    val targetRatio = (currentSpeedMbps.toFloat() / MAX_SPEED_MBPS).coerceIn(0f, 1f)
    val animatedRatio = animateFloatAsState(
        targetValue = targetRatio,
        animationSpec = if (rememberReducedMotion()) tween(0) else tween(320, easing = FastOutSlowInEasing),
        label = "NeedleSpeed"
    )

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxWidth()
    ) {
        val gaugeSize = minOf(maxWidth - 48.dp, 200.dp).coerceAtLeast(150.dp)
        val arcDiameter = gaugeSize - 12.dp
        // The 240° arc (150°..390°) ends at center + radius * sin(30°) = 75% of the circle height,
        // so sizing the box to 80% eliminates dead space below the gauge on 16:9 phones.
        val containerHeight = gaugeSize * 0.80f

        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .width(gaugeSize)
                .height(containerHeight)
        ) {
            Spacer(
                modifier = Modifier
                    .width(gaugeSize)
                    .height(containerHeight)
                    .drawWithCache {
                        val strokeWidth = 9.dp.toPx()
                        val diameter = arcDiameter.toPx()
                        val arcInset = (size.width - diameter) / 2f
                        val topInset = 6.dp.toPx()
                        val arcSize = Size(diameter - strokeWidth, diameter - strokeWidth)
                        val topLeft = Offset(arcInset + strokeWidth / 2f, topInset + strokeWidth / 2f)
                        val track = Stroke(width = strokeWidth, cap = StrokeCap.Round)

                        val center = Offset(size.width / 2f, topInset + diameter / 2f)
                        val outer = (diameter / 2f) - strokeWidth - 8.dp.toPx()
                        val major = 8.dp.toPx()
                        val minor = 4.dp.toPx()
                        val tickStarts = Array(TOTAL_TICKS + 1) { Offset.Zero }
                        val tickEnds = Array(TOTAL_TICKS + 1) { Offset.Zero }
                        for (i in 0..TOTAL_TICKS) {
                            val angle = Math.toRadians((START_ANGLE + SWEEP_ANGLE * i / TOTAL_TICKS).toDouble())
                            val inner = if (i % 3 == 0) outer - major else outer - minor
                            tickStarts[i] = Offset(
                                (center.x + inner * cos(angle)).toFloat(),
                                (center.y + inner * sin(angle)).toFloat()
                            )
                            tickEnds[i] = Offset(
                                (center.x + outer * cos(angle)).toFloat(),
                                (center.y + outer * sin(angle)).toFloat()
                            )
                        }
                        val majorWidth = 2.5.dp.toPx()
                        val minorWidth = 1.25.dp.toPx()
                        val idleTick = TextMuted.copy(alpha = 0.45f)
                        val inactiveArc = BorderSubtle

                        onDrawBehind {
                            val ratio = animatedRatio.value
                            drawArc(
                                color = inactiveArc,
                                startAngle = START_ANGLE,
                                sweepAngle = SWEEP_ANGLE,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = track
                            )

                            val activeSweep = SWEEP_ANGLE * ratio
                            if (activeSweep > 0f) {
                                drawArc(
                                    color = AccentMint,
                                    startAngle = START_ANGLE,
                                    sweepAngle = activeSweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = track
                                )
                            }

                            for (i in 0..TOTAL_TICKS) {
                                drawLine(
                                    color = if (i / TOTAL_TICKS.toFloat() <= ratio && ratio > 0f) AccentMint else idleTick,
                                    start = tickStarts[i],
                                    end = tickEnds[i],
                                    strokeWidth = if (i % 3 == 0) majorWidth else minorWidth,
                                    cap = StrokeCap.Round
                                )
                            }
                        }
                    }
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = gaugeSize * 0.27f)
            ) {
                val stageLabel = when (stage) {
                    SpeedTestStage.IDLE -> "Ready"
                    SpeedTestStage.MEASURING_PING -> "Measuring latency"
                    SpeedTestStage.TESTING_DOWNLOAD -> "Download"
                    SpeedTestStage.TESTING_UPLOAD -> "Upload"
                    SpeedTestStage.COMPLETED -> "Complete"
                    SpeedTestStage.FAILED -> "Failed"
                }
                val stageColor = when (stage) {
                    SpeedTestStage.MEASURING_PING,
                    SpeedTestStage.TESTING_DOWNLOAD,
                    SpeedTestStage.TESTING_UPLOAD,
                    SpeedTestStage.COMPLETED -> AccentMint
                    SpeedTestStage.FAILED -> RedDegraded
                    SpeedTestStage.IDLE -> TextSecondary
                }

                Text(text = stageLabel, color = stageColor, style = TailcatText.Eyebrow)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = formatSpeedMbps(currentSpeedMbps),
                    color = TextPrimary,
                    style = TailcatText.Display
                )
                Text(text = "Mbps", color = TextMuted, style = TailcatText.Eyebrow)
            }
        }
    }
}
