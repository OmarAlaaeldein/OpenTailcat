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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceDark
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning
import com.tailcat.vpn.ui.theme.rememberReducedMotion

/**
 * Picks a bold circular connect-ring diameter that actually fills the hero
 * space across S24 (19.5:9), tall 20:9 phones, and compact 16:9 viewports
 * without crowding horizontal margins or throwing on narrow split panes.
 */
internal fun powerRingSize(availableHeight: Dp, availableWidth: Dp): Dp {
    val maxWidth = availableWidth.coerceAtLeast(0.dp)
    if (maxWidth == 0.dp) return 0.dp
    val preferred = (availableHeight.coerceAtLeast(0.dp) * 0.40f).coerceIn(180.dp, 280.dp)
    val widthCap = if (maxWidth >= 240.dp) maxWidth * 0.78f else maxWidth
    return minOf(preferred, widthCap)
}

/**
 * Precision circular connect / disconnect control.
 *
 * Flat matte charcoal disc with concentric hairline rings and no decorative
 * blur glow. Colors animate only on state transitions; the sweep arc runs only
 * while connecting/reconnecting in the draw phase so idle costs zero frames.
 *
 * Semantics (role, "Connect VPN" / "Disconnect VPN", stateDescription) are
 * relied on by TalkBack and emulator CI scripts; keep them intact. The CI
 * scripts run in English and match the English resource text.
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

    val ringColor by animateColorAsState(
        targetValue = when (state) {
            TunnelState.DISCONNECTED -> BorderSubtle
            TunnelState.CONNECTING, TunnelState.RECONNECTING -> YellowWarning
            TunnelState.CONNECTED -> AccentMint
            TunnelState.DEGRADED -> RedDegraded
        },
        animationSpec = tween(260),
        label = "ringColor"
    )
    val iconTint by animateColorAsState(
        targetValue = if (state == TunnelState.DISCONNECTED) TextSecondary else ringColor,
        animationSpec = tween(260),
        label = "iconTint"
    )

    val phase: State<Float> = if (isConnecting && !reducedMotion) {
        rememberInfiniteTransition(label = "connecting").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
            label = "phase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val actionDescription = stringResource(
        if (state != TunnelState.DISCONNECTED) R.string.home_power_disconnect else R.string.home_power_connect
    )
    val stateText = stringResource(
        when (state) {
            TunnelState.DISCONNECTED -> R.string.home_state_disconnected
            TunnelState.CONNECTING -> R.string.home_state_connecting
            TunnelState.CONNECTED -> R.string.home_state_connected
            TunnelState.RECONNECTING -> R.string.home_state_reconnecting
            TunnelState.DEGRADED -> R.string.home_state_degraded
        }
    )

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale = animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "pressScale"
    )
    val discFill by animateColorAsState(
        targetValue = if (pressed) SurfaceElevated else SurfaceDark,
        animationSpec = tween(120),
        label = "discFill"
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
                contentDescription = actionDescription
                stateDescription = stateText
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val radius = size.minDimension / 2f
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val unit = size.minDimension / 240.dp.toPx()
                    val activeStroke = Stroke(width = 3.5.dp.toPx() * unit, cap = StrokeCap.Round)
                    val trackStroke = Stroke(width = 2.dp.toPx() * unit)
                    val hairline = Stroke(width = 1.dp.toPx() * unit)
                    val ringRadius = radius * 0.90f
                    val discRadius = radius * 0.74f
                    val arcTopLeft = Offset(center.x - ringRadius, center.y - ringRadius)
                    val arcSize = Size(ringRadius * 2f, ringRadius * 2f)
                    val discBorder = if (isConnected) AccentMint.copy(alpha = 0.4f) else BorderSubtle

                    onDrawBehind {
                        drawCircle(color = BorderSubtle, radius = ringRadius, center = center, style = trackStroke)
                        when {
                            isConnecting && !reducedMotion ->
                                drawArc(
                                    color = ringColor,
                                    startAngle = phase.value * 360f - 90f,
                                    sweepAngle = 100f,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = activeStroke
                                )
                            isConnecting || isConnected || isDegraded ->
                                drawCircle(
                                    color = if (isConnecting) ringColor.copy(alpha = 0.65f) else ringColor,
                                    radius = ringRadius,
                                    center = center,
                                    style = activeStroke
                                )
                        }

                        drawCircle(color = discFill, radius = discRadius, center = center)
                        drawCircle(color = discBorder, radius = discRadius, center = center, style = hairline)
                    }
                }
        )

        Icon(
            imageVector = Icons.Default.PowerSettingsNew,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.fillMaxSize(64f / 240f)
        )
    }
}
