package com.tailcat.vpn.ui.screens.home.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tailcat.vpn.core.metrics.TrafficFormat
import com.tailcat.vpn.core.model.DnsPolicy
import com.tailcat.vpn.core.model.EgressInfo
import com.tailcat.vpn.core.model.GatewayProfile
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.service.AlwaysOnStatus
import com.tailcat.vpn.service.LockdownProbe
import com.tailcat.vpn.service.VpnInterfaceSpec
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.MintBorder
import com.tailcat.vpn.ui.theme.MintSurface
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceDark
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TailcatText
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.WarningBorder
import com.tailcat.vpn.ui.theme.WarningSurface
import com.tailcat.vpn.ui.theme.YellowWarning
import com.tailcat.vpn.ui.theme.panel

/**
 * Primary Connect surface: centered circular connect ring + status header,
 * proven 3-hop route card, active policy disclosure pills, compact live
 * traffic with expandable full telemetry, and diagnostics link.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConnectionOverview(
    tunnelState: TunnelState,
    metrics: NetworkMetrics,
    egressInfo: EgressInfo,
    activeProfile: GatewayProfile?,
    hasProfiles: Boolean,
    isDeviceOffline: Boolean,
    engineAvailable: Boolean,
    alwaysOnStatus: AlwaysOnStatus?,
    excludedAppsCount: Int,
    blockedCountriesCount: Int,
    ringSize: Dp,
    onToggleVpn: () -> Unit,
    onRefreshIp: () -> Unit,
    onOpenDnsSettings: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenCountries: () -> Unit,
    onOpenSpeedTest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val nowSec = System.currentTimeMillis() / 1000L
    val tunnelActive = metrics.isLiveRunning(nowSec)
    val egress = TelemetryDisplay.egress(metrics, egressInfo.ip, nowSec, tunnelState)
    val deviceLookup = !tunnelActive && TelemetryDisplay.canShowDeviceIp(tunnelState)
    val hops = TelemetryDisplay.routeHops(tunnelState, metrics, nowSec)
    val statusText = TelemetryDisplay.statusLabel(tunnelState, isDeviceOffline, engineAvailable)
    val statusSubtitle = if (tunnelState == TunnelState.DISCONNECTED && !hasProfiles && !isDeviceOffline && engineAvailable) {
        "Tap to pair a gateway"
    } else {
        TelemetryDisplay.statusSubtitle(tunnelState, metrics, isDeviceOffline, engineAvailable)
    }
    val rttBadge = if (tunnelState != TunnelState.DISCONNECTED) TelemetryDisplay.rttBadge(metrics, nowSec) else null
    val mtu = activeProfile?.mtu ?: 1280

    val statusDotColor = when {
        isDeviceOffline && tunnelState == TunnelState.DISCONNECTED -> RedDegraded
        !engineAvailable && tunnelState == TunnelState.DISCONNECTED -> YellowWarning
        tunnelState == TunnelState.CONNECTED -> AccentMint
        tunnelState == TunnelState.DEGRADED -> RedDegraded
        tunnelState == TunnelState.CONNECTING || tunnelState == TunnelState.RECONNECTING -> YellowWarning
        else -> TextMuted
    }

    var detailsExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        // 1. Centered circular Connect / Disconnect ring + status header
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 2.dp)
        ) {
            PowerToggleRing(
                state = tunnelState,
                onClick = onToggleVpn,
                modifier = Modifier.size(ringSize)
            )
            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .background(statusDotColor, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = statusText,
                        style = TailcatText.Status,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (rttBadge != null) {
                    val stale = metrics.discoStale
                    StatusPill(
                        text = rttBadge,
                        textColor = if (stale) YellowWarning else AccentMint,
                        fill = if (stale) WarningSurface else MintSurface,
                        border = if (stale) WarningBorder else MintBorder,
                        mono = true
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = statusSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 2. Proven route card: hops light up mint only once verified by the engine.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .panel(TailcatShapes.Card, fill = SurfaceDark)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            val deviceLocation = listOfNotNull(egressInfo.city, egressInfo.country).joinToString(", ")
            val deviceSubtitle = when {
                tunnelActive && metrics.ipv6Egress -> "TUN active · IPv4 + IPv6"
                tunnelActive -> "TUN active · IPv4 egress"
                tunnelState == TunnelState.CONNECTING || tunnelState == TunnelState.RECONNECTING -> "Establishing VPN interface"
                deviceLocation.isNotBlank() -> "${egress.label}: ${egress.value} · $deviceLocation"
                else -> "${egress.label}: ${egress.value}"
            }
            RouteHopRow(
                title = "This device",
                subtitle = deviceSubtitle,
                state = hops.device,
                showLine = true,
                monoSubtitle = deviceLookup,
                trailing = if (deviceLookup) {
                    {
                        if (egressInfo.isChecking) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = AccentMint,
                                modifier = Modifier
                                    .padding(end = 10.dp)
                                    .size(16.dp)
                            )
                        } else {
                            IconButton(
                                onClick = onRefreshIp,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Refresh IP",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                } else {
                    null
                }
            )

            val gatewayTitle = activeProfile?.name ?: "No gateway paired"
            val gatewaySubtitle = when {
                activeProfile == null -> "Pair a tc… token to connect"
                tunnelState == TunnelState.DISCONNECTED -> {
                    val region = activeProfile.derpRegionId?.let { "Region $it" } ?: "Default relay"
                    val keyTag = TelemetryDisplay.shortKey(activeProfile.serverPublicKey)
                    if (keyTag.isNotEmpty()) "$region · key $keyTag" else region
                }
                tunnelState == TunnelState.CONNECTING || tunnelState == TunnelState.RECONNECTING -> "Verifying WireGuard handshake"
                else -> TelemetryDisplay.transport(metrics).text
            }
            val showExitHop = tunnelState != TunnelState.DISCONNECTED
            RouteHopRow(
                title = gatewayTitle,
                subtitle = gatewaySubtitle,
                state = hops.gateway,
                showLine = showExitHop,
                monoSubtitle = false
            )

            if (showExitHop) {
                val exitTitle = if (tunnelActive && metrics.tunnelEgressIp != null) {
                    metrics.tunnelEgressIp
                } else {
                    "${egress.label}: ${egress.value}"
                }
                val exitSubtitle = when {
                    tunnelActive && metrics.tunnelEgressIp != null -> "Confirmed exit address"
                    tunnelActive && !metrics.egressAuditError.isNullOrBlank() -> "Exit audit failed"
                    tunnelActive -> "Verifying exit address"
                    else -> "Pending tunnel handshake"
                }
                RouteHopRow(
                    title = exitTitle,
                    subtitle = exitSubtitle,
                    state = hops.exit,
                    showLine = false,
                    monoTitle = tunnelActive && metrics.tunnelEgressIp != null
                )
            }
        }

        // 2. Active policy disclosures (always transparent, wraps gracefully on 320-360dp widths)
        val hasDisclosures = activeProfile != null ||
            excludedAppsCount > 0 ||
            blockedCountriesCount > 0 ||
            (tunnelActive && metrics.tcpOnly) ||
            (tunnelActive && !metrics.ipv6Egress) ||
            LockdownProbe.isProtected(alwaysOnStatus)

        if (hasDisclosures) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (activeProfile != null) {
                    val policyTag = if (activeProfile.dnsPolicy == DnsPolicy.FORCED_RESOLVER) "Forced" else "Profile"
                    StatusPill(
                        text = "DNS ${activeProfile.customDns} · $policyTag",
                        textColor = TextSecondary,
                        fill = SurfaceDark,
                        border = BorderSubtle,
                        mono = false,
                        onClick = onOpenDnsSettings
                    )
                }
                if (excludedAppsCount > 0) {
                    val noun = if (excludedAppsCount == 1) "app bypasses" else "apps bypass"
                    StatusPill(
                        text = "$excludedAppsCount $noun VPN",
                        textColor = YellowWarning,
                        fill = WarningSurface,
                        border = WarningBorder,
                        mono = false,
                        onClick = onOpenApps
                    )
                }
                if (blockedCountriesCount > 0) {
                    val noun = if (blockedCountriesCount == 1) "country" else "countries"
                    StatusPill(
                        text = "$blockedCountriesCount $noun blocked",
                        textColor = TextSecondary,
                        fill = SurfaceDark,
                        border = BorderSubtle,
                        mono = false,
                        onClick = onOpenCountries
                    )
                }
                if (tunnelActive && metrics.tcpOnly) {
                    StatusPill(
                        text = "TCP-only fallback",
                        textColor = YellowWarning,
                        fill = WarningSurface,
                        border = WarningBorder,
                        mono = false
                    )
                }
                if (tunnelActive && !metrics.ipv6Egress) {
                    StatusPill(
                        text = "IPv4 egress only",
                        textColor = TextSecondary,
                        fill = SurfaceDark,
                        border = BorderSubtle,
                        mono = false
                    )
                }
                if (LockdownProbe.isProtected(alwaysOnStatus)) {
                    StatusPill(
                        text = "Always-on active",
                        textColor = AccentMint,
                        fill = MintSurface,
                        border = MintBorder,
                        mono = false,
                        onClick = onOpenDnsSettings
                    )
                }
            }
        }

        // 3. Compact live traffic card with expandable full engine details
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .panel(TailcatShapes.Card, fill = SurfaceDark)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(TailcatShapes.Card)
                    .clickable(role = Role.Button) { detailsExpanded = !detailsExpanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Live traffic",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = TextSecondary,
                                fontWeight = FontWeight.Medium
                            )
                        )
                        Text(
                            text = "MTU $mtu",
                            style = TailcatText.MonoSmall.copy(color = TextMuted)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TrafficMetric(
                            prefix = "↓",
                            bytes = TrafficFormat.formatBytes(metrics.tunRxBytes),
                            rate = TrafficFormat.formatRate(metrics.rxRateKbps),
                            modifier = Modifier.weight(1f)
                        )
                        TrafficMetric(
                            prefix = "↑",
                            bytes = TrafficFormat.formatBytes(metrics.tunTxBytes),
                            rate = TrafficFormat.formatRate(metrics.txRateKbps),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Icon(
                    imageVector = if (detailsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (detailsExpanded) "Hide connection details" else "Show connection details",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(
                visible = detailsExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                ) {
                    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
                    Spacer(modifier = Modifier.height(2.dp))
                    DetailRow("Transport", TelemetryDisplay.transport(metrics).text)
                    DetailRow("Latency (Disco)", TelemetryDisplay.rtt(metrics, nowSec), mono = true)
                    DetailRow("MTU", "$mtu bytes", mono = true)
                    if (tunnelActive) {
                        DetailRow("Tunnel IPv4", VpnInterfaceSpec.IPV4_ADDRESS, mono = true)
                        DetailRow("Tunnel IPv6", VpnInterfaceSpec.IPV6_ADDRESS, mono = true)
                    }
                    DetailRow("Unencrypted DNS queries", metrics.dnsQueries.toString(), mono = true)
                    DetailRow("Policy rejections", metrics.dropCounters.policyRejections.toString(), mono = true)
                }
            }
        }

        // 4. Diagnostics & speed test row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .panel(TailcatShapes.Tile, fill = SurfaceDark)
                .clip(TailcatShapes.Tile)
                .clickable(role = Role.Button, onClick = onOpenSpeedTest)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Speed,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Diagnostics & speed test",
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun RouteHopRow(
    title: String,
    subtitle: String,
    state: TelemetryDisplay.HopState,
    showLine: Boolean,
    monoTitle: Boolean = false,
    monoSubtitle: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val nodeColor = when (state) {
        TelemetryDisplay.HopState.CONFIRMED -> AccentMint
        TelemetryDisplay.HopState.WARNING -> YellowWarning
        TelemetryDisplay.HopState.INACTIVE -> BorderSubtle
    }
    val lineColor = when (state) {
        TelemetryDisplay.HopState.CONFIRMED -> MintBorder
        TelemetryDisplay.HopState.WARNING -> WarningBorder
        TelemetryDisplay.HopState.INACTIVE -> BorderSubtle
    }

    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(14.dp)
                .padding(top = 5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        color = if (state == TelemetryDisplay.HopState.INACTIVE) Color.Transparent else nodeColor,
                        shape = CircleShape
                    )
                    .border(width = 1.5.dp, color = nodeColor, shape = CircleShape)
            )
            if (showLine) {
                Box(
                    modifier = Modifier
                        .padding(top = 3.dp, bottom = 3.dp)
                        .width(1.5.dp)
                        .height(24.dp)
                        .background(lineColor)
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (showLine) 8.dp else 0.dp)
        ) {
            Text(
                text = title,
                style = if (monoTitle) {
                    TailcatText.Mono.copy(color = TextPrimary)
                } else {
                    MaterialTheme.typography.bodyMedium.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium
                    )
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = if (monoSubtitle) {
                    TailcatText.MonoSmall.copy(color = TextSecondary)
                } else {
                    MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
private fun TrafficMetric(
    prefix: String,
    bytes: String,
    rate: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = "$prefix $bytes",
            style = TailcatText.Mono.copy(color = TextPrimary, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false
        )
        Text(
            text = rate,
            style = TailcatText.MonoSmall.copy(color = TextMuted),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String, mono: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = if (mono) {
                TailcatText.MonoSmall.copy(color = TextPrimary)
            } else {
                MaterialTheme.typography.bodySmall.copy(color = TextPrimary)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatusPill(
    text: String,
    textColor: Color,
    fill: Color,
    border: Color,
    mono: Boolean,
    onClick: (() -> Unit)? = null
) {
    val base = Modifier
        .panel(TailcatShapes.Chip, fill = fill, border = border)
        .clip(TailcatShapes.Chip)
    val interactive = if (onClick != null) base.clickable(role = Role.Button, onClick = onClick) else base
    Text(
        text = text,
        style = if (mono) {
            TailcatText.MonoSmall.copy(color = textColor, fontWeight = FontWeight.Medium)
        } else {
            MaterialTheme.typography.labelMedium.copy(color = textColor)
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
        modifier = interactive.padding(horizontal = 10.dp, vertical = 5.dp)
    )
}
