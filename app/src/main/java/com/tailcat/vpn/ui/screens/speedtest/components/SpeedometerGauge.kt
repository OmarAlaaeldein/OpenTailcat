package com.tailcat.vpn.ui.screens.speedtest.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.R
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
    gaugeSize: Dp,
    modifier: Modifier = Modifier
) {
    val targetRatio = (currentSpeedMbps.toFloat() / MAX_SPEED_MBPS).coerceIn(0f, 1f)
    val animatedRatio = animateFloatAsState(
        targetValue = targetRatio,
        animationSpec = if (rememberReducedMotion()) tween(0) else tween(320, easing = FastOutSlowInEasing),
        label = "NeedleSpeed"
    )

    // The 240° arc (150°..390°) shares the exact 0.90f outer ring radius of PowerToggleRing
    // and terminates at y = center + radius * sin(30°) (~74% of gaugeSize), so sizing the
    // container to 80% eliminates dead space below the gauge on shorter screens.
    val containerHeight = gaugeSize * 0.80f

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(gaugeSize)
            .height(containerHeight)
    ) {
        Spacer(
            modifier = Modifier
                .width(gaugeSize)
                .height(containerHeight)
                .drawWithCache {
                    val unit = size.width / 240.dp.toPx()
                    val strokeWidth = 8.dp.toPx() * unit
                    val radius = size.width / 2f
                    val center = Offset(radius, radius)
                    val ringRadius = radius * 0.90f
                    val arcSize = Size(ringRadius * 2f, ringRadius * 2f)
                    val topLeft = Offset(center.x - ringRadius, center.y - ringRadius)
                    val track = Stroke(width = strokeWidth, cap = StrokeCap.Round)

                    val outer = ringRadius - (strokeWidth / 2f) - 9.dp.toPx() * unit
                    val major = 8.dp.toPx() * unit
                    val minor = 4.dp.toPx() * unit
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
                    val majorWidth = 2.2.dp.toPx() * unit
                    val minorWidth = 1.2.dp.toPx() * unit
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
            modifier = Modifier.padding(top = gaugeSize * 0.16f)
        ) {
            val stageLabel = stringResource(
                when (stage) {
                    SpeedTestStage.IDLE -> R.string.speed_stage_ready
                    SpeedTestStage.MEASURING_PING -> R.string.speed_stage_latency
                    SpeedTestStage.TESTING_DOWNLOAD -> R.string.speed_stage_download
                    SpeedTestStage.TESTING_UPLOAD -> R.string.speed_stage_upload
                    SpeedTestStage.COMPLETED -> R.string.speed_stage_complete
                    SpeedTestStage.FAILED -> R.string.speed_stage_failed
                }
            )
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
            // Unit symbol, deliberately not localized.
            Text(text = "Mbps", color = TextMuted, style = TailcatText.Eyebrow)
        }
    }
}
