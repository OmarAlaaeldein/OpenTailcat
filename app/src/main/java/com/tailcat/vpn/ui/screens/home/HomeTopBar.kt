package com.tailcat.vpn.ui.screens.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SignalWifiOff
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.GatewayProfile
import com.tailcat.vpn.service.EngineAvailability
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.asString
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.ErrorBorder
import com.tailcat.vpn.ui.theme.ErrorSurface
import com.tailcat.vpn.ui.theme.MintBorder
import com.tailcat.vpn.ui.theme.MintSurface
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.WarningBorder
import com.tailcat.vpn.ui.theme.WarningSurface
import com.tailcat.vpn.ui.theme.YellowWarning
import com.tailcat.vpn.ui.theme.panel

/** Minimal top header with brand title, gateway picker pill, and active alerts. */
@Composable
fun HomeTopBar(
    activeProfile: GatewayProfile?,
    profiles: List<GatewayProfile>,
    isDeviceOffline: Boolean,
    isSharing: Boolean,
    engineAvailability: EngineAvailability,
    lastError: UiText?,
    onSelectProfile: (GatewayProfile) -> Unit,
    onDeleteProfile: (GatewayProfile) -> Unit,
    onAddProfile: () -> Unit,
    onNavigateToSpeedTest: () -> Unit,
    onNavigateToShare: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
                color = TextPrimary,
                maxLines = 1,
                softWrap = false
            )
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier.weight(1f)
            ) {
                ProfileSelector(
                    activeProfile = activeProfile,
                    profiles = profiles,
                    onSelectProfile = onSelectProfile,
                    onDeleteProfile = onDeleteProfile,
                    onAddProfile = onAddProfile
                )
            }
            IconButton(
                onClick = onNavigateToSpeedTest,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = stringResource(R.string.home_network_benchmark),
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = isDeviceOffline,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            AlertTile(
                icon = Icons.Default.SignalWifiOff,
                message = stringResource(R.string.home_alert_offline),
                tint = RedDegraded,
                fill = ErrorSurface,
                border = ErrorBorder
            )
        }

        AnimatedVisibility(
            visible = !engineAvailability.isAvailable,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            AlertTile(
                icon = Icons.Default.WarningAmber,
                message = engineAvailability.message.asString(),
                tint = YellowWarning,
                fill = WarningSurface,
                border = WarningBorder
            )
        }

        AnimatedVisibility(
            visible = lastError != null && engineAvailability.isAvailable,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            AlertTile(
                icon = Icons.Default.WarningAmber,
                message = lastError?.asString().orEmpty(),
                tint = RedDegraded,
                fill = ErrorSurface,
                border = ErrorBorder
            )
        }

        AnimatedVisibility(
            visible = isSharing,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .panel(TailcatShapes.Tile, fill = MintSurface, border = MintBorder)
                    .clip(TailcatShapes.Tile)
                    .clickable(onClick = onNavigateToShare)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = null,
                    tint = AccentMint,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.home_alert_sharing),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.home_alert_sharing_manage),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = AccentMint,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun AlertTile(
    icon: ImageVector,
    message: String,
    tint: Color,
    fill: Color,
    border: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .panel(TailcatShapes.Tile, fill = fill, border = border)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = message,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall.copy(
                color = tint,
                fontWeight = FontWeight.Medium
            ),
            modifier = Modifier.weight(1f)
        )
    }
}
