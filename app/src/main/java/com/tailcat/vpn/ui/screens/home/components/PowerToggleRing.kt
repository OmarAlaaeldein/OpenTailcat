package com.tailcat.vpn.ui.screens.home.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceDark
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning
import com.tailcat.vpn.ui.theme.rememberReducedMotion
import kotlin.math.abs

/**
 * Picks a balanced circular connect-ring diameter for both tall 20:9 phones
 * and compact 16:9 screens without throwing on ultra-narrow split panes.
 */
internal fun powerRingSize(availableHeight: Dp, availableWidth: Dp): Dp {
    val maxWidth = availableWidth.coerceAtLeast(0.dp)
    if (maxWidth == 0.dp) return 0.dp
    val preferred = (availableHeight.coerceAtLeast(0.dp) * 0.25f).coerceIn(144.dp, 188.dp)
    return minOf(preferred, maxWidth)
}

/**
 * Minimal circular connect / disconnect control in the dark-slate + mint palette.
 *
 * Drawn in a single draw pass. Colors animate only when the tunnel state changes;
 * the pulse and spinner exist only while connecting/reconnecting and are read in
 * the draw phase, so an idle ring does zero per-frame work.
 *
 * The semantics (role, "Connect VPN" / "Disconnect VPN", state description) are
 * relied on by TalkBack and the emulator CI scripts; keep them.
 */
@Composable
fun PowerToggleRing(
    state: TunnelState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isConnecting = state == TunnelState.CONNECTING || state == TunnelState.RECONNECTING
    val isConnected = state == TunnelState.CONNECTED
    val isDegraded = state == TunnelState.DEGRADED
    val reducedMotion = rememberReducedMotion()

    val activeColor by animateColorAsState(
        targetValue = when (state) {
            TunnelState.DISCONNECTED -> BorderSubtle
            TunnelState.CONNECTING, TunnelState.RECONNECTING -> YellowWarning
            TunnelState.CONNECTED -> AccentMint
            TunnelState.DEGRADED -> RedDegraded
        },
        animationSpec = tween(300),
        label = "activeColor"
    )
    val glowColor by animateColorAsState(
        targetValue = when (state) {
            TunnelState.DISCONNECTED -> Color.Transparent
            TunnelState.CONNECTING, TunnelState.RECONNECTING -> YellowWarning.copy(alpha = 0.22f)
            TunnelState.CONNECTED -> AccentMint.copy(alpha = 0.22f)
            TunnelState.DEGRADED -> RedDegraded.copy(alpha = 0.22f)
        },
        animationSpec = tween(300),
        label = "glowColor"
    )
    val iconTint by animateColorAsState(
        targetValue = if (state == TunnelState.DISCONNECTED) TextSecondary else activeColor,
        animationSpec = tween(300),
        label = "iconTint"
    )

    val phase: State<Float> = if (isConnecting && !reducedMotion) {
        rememberInfiniteTransition(label = "connecting").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
            label = "phase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale = animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pressScale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            }
            .clip(CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = if (state != TunnelState.DISCONNECTED) "Disconnect VPN" else "Connect VPN"
                stateDescription = state.name.lowercase().replace('_', ' ')
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val radius = size.minDimension / 2f
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val glow = Brush.radialGradient(
                        0.55f to glowColor,
                        1f to Color.Transparent,
                        center = center,
                        radius = radius
                    )
                    val disc = Brush.verticalGradient(
                        colors = listOf(SurfaceElevated, SurfaceDark),
                        startY = center.y - radius * 0.68f,
                        endY = center.y + radius * 0.68f
                    )
                    val unit = size.minDimension / 180.dp.toPx()
                    val ringStroke = Stroke(width = 3.dp.toPx() * unit, cap = StrokeCap.Round)
                    val trackStroke = Stroke(width = 2.dp.toPx() * unit)
                    val hairline = Stroke(width = 1.dp.toPx() * unit)
                    onDrawBehind {
                        val pulse = if (isConnecting && !reducedMotion) {
                            val t = phase.value
                            1f + 0.04f * (1f - abs(2f * t - 1f))
                        } else {
                            1f
                        }
                        if (glowColor.alpha > 0f) {
                            scale(pulse, pivot = center) {
                                drawCircle(brush = glow, radius = radius, center = center)
                            }
                        }

                        val ringRadius = radius * 0.84f
                        drawCircle(color = BorderSubtle, radius = ringRadius, center = center, style = trackStroke)
                        when {
                            isConnecting && !reducedMotion ->
                                drawArc(
                                    color = activeColor,
                                    startAngle = phase.value * 360f - 90f,
                                    sweepAngle = 110f,
                                    useCenter = false,
                                    topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                                    size = Size(ringRadius * 2f, ringRadius * 2f),
                                    style = ringStroke
                                )
                            isConnecting || isConnected || isDegraded ->
                                drawCircle(
                                    color = if (isConnecting) activeColor.copy(alpha = 0.65f) else activeColor,
                                    radius = ringRadius,
                                    center = center,
                                    style = ringStroke
                                )
                        }

                        val discRadius = radius * 0.68f
                        drawCircle(brush = disc, radius = discRadius, center = center)
                        drawCircle(
                            color = if (isConnected) AccentMint.copy(alpha = 0.35f) else BorderSubtle,
                            radius = discRadius,
                            center = center,
                            style = hairline
                        )
                    }
                }
        )

        Icon(
            imageVector = Icons.Default.PowerSettingsNew,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.fillMaxSize(48f / 180f)
        )
    }
}
