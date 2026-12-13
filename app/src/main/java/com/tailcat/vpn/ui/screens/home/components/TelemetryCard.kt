package com.tailcat.vpn.ui.screens.home.components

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.tailcat.vpn.ui.theme.SurfaceElevated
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
 * Full-viewport Connect layout with zero scroll on standard phone aspect ratios
 * (19.5:9 S24, 20:9, 16:9): centered circular connect ring in the upper flex
 * canvas, and a single flat hairline-divided route, traffic, and policy console
 * docked cleanly above the bottom bar. Technical details open in a bottom sheet.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
    fillViewport: Boolean,
    onToggleVpn: () -> Unit,
    onRefreshIp: () -> Unit,
    onOpenDnsSettings: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenCountries: () -> Unit,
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

    var showDetailsSheet by rememberSaveable { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        // 1. Centered Connect ring + status occupying the upper canvas naturally.
        val heroModifier = if (fillViewport) {
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp)
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = heroModifier
        ) {
            PowerToggleRing(
                state = tunnelState,
                onClick = onToggleVpn,
                modifier = Modifier.size(ringSize)
            )
            Spacer(modifier = Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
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
                    StatusBadge(
                        text = rttBadge,
                        textColor = if (stale) YellowWarning else AccentMint,
                        fill = if (stale) WarningSurface else MintSurface,
                        border = if (stale) WarningBorder else MintBorder,
                        mono = true
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = statusSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 2. Docked flat console: verified route, live traffic, and active policies.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceDark)
        ) {
            HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

            // Proven route lines — compact single-row hops that light up only when verified.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                val deviceLocation = listOfNotNull(egressInfo.city, egressInfo.country).joinToString(", ")
                val deviceValue = when {
                    tunnelActive && metrics.ipv6Egress -> "TUN · IPv4 + IPv6"
                    tunnelActive -> "TUN · IPv4"
                    tunnelState == TunnelState.CONNECTING || tunnelState == TunnelState.RECONNECTING -> "Starting TUN"
                    deviceLocation.isNotBlank() -> "${egress.value} · $deviceLocation"
                    else -> egress.value
                }
                RouteHopLine(
                    label = "This device",
                    value = deviceValue,
                    state = hops.device,
                    showConnector = true,
                    monoValue = deviceLookup,
                    trailing = if (deviceLookup) {
                        {
                            if (egressInfo.isChecking) {
                                CircularProgressIndicator(
                                    strokeWidth = 1.75.dp,
                                    color = AccentMint,
                                    modifier = Modifier
                                        .padding(start = 6.dp)
                                        .size(14.dp)
                                )
                            } else {
                                IconButton(
                                    onClick = onRefreshIp,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Refresh IP",
                                        tint = TextMuted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    }
                )

                val gatewayLabel = activeProfile?.name ?: "No gateway"
                val gatewayValue = when {
                    activeProfile == null -> "Pair a tc… token"
                    tunnelState == TunnelState.DISCONNECTED -> {
                        val region = activeProfile.derpRegionId?.let { "Region $it" } ?: "Default"
                        val keyTag = TelemetryDisplay.shortKey(activeProfile.serverPublicKey)
                        if (keyTag.isNotEmpty()) "$region · $keyTag" else region
                    }
                    tunnelState == TunnelState.CONNECTING || tunnelState == TunnelState.RECONNECTING -> "Handshaking…"
                    else -> TelemetryDisplay.transport(metrics).text
                }
                val showExitHop = tunnelState != TunnelState.DISCONNECTED
                RouteHopLine(
                    label = gatewayLabel,
                    value = gatewayValue,
                    state = hops.gateway,
                    showConnector = showExitHop,
                    monoValue = false
                )

                if (showExitHop) {
                    val exitValue = when {
                        tunnelActive && metrics.tunnelEgressIp != null -> metrics.tunnelEgressIp
                        tunnelActive && !metrics.egressAuditError.isNullOrBlank() -> "Audit failed"
                        tunnelActive -> "Checking…"
                        else -> "Pending"
                    }
                    RouteHopLine(
                        label = "Exit IP",
                        value = exitValue,
                        state = hops.exit,
                        showConnector = false,
                        monoValue = tunnelActive && metrics.tunnelEgressIp != null,
                        emphasizeValue = tunnelActive && metrics.tunnelEgressIp != null
                    )
                }
            }

            HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

            // Live traffic bar — taps open full engine telemetry sheet without scrolling Home.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { showDetailsSheet = true }
                    .padding(horizontal = 16.dp, vertical = 11.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    CompactTrafficPair(
                        prefix = "↓",
                        bytes = TrafficFormat.formatBytes(metrics.tunRxBytes),
                        rate = if (tunnelActive) TrafficFormat.formatRate(metrics.rxRateKbps) else null
                    )
                    CompactTrafficPair(
                        prefix = "↑",
                        bytes = TrafficFormat.formatBytes(metrics.tunTxBytes),
                        rate = if (tunnelActive) TrafficFormat.formatRate(metrics.txRateKbps) else null
                    )
                }
                Text(
                    text = "Details",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    maxLines = 1,
                    softWrap = false
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Show connection details",
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }

            // Active policy strip — transparent inline disclosures, tappable to adjust.
            val hasDisclosures = activeProfile != null ||
                excludedAppsCount > 0 ||
                blockedCountriesCount > 0 ||
                (tunnelActive && metrics.tcpOnly) ||
                (tunnelActive && !metrics.ipv6Egress) ||
                LockdownProbe.isProtected(alwaysOnStatus)

            if (hasDisclosures) {
                HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    if (activeProfile != null) {
                        val policyTag = if (activeProfile.dnsPolicy == DnsPolicy.FORCED_RESOLVER) "Forced" else "Profile"
                        InlinePolicyTag(
                            text = "DNS ${activeProfile.customDns} · $policyTag",
                            color = TextSecondary,
                            fill = SurfaceElevated,
                            onClick = onOpenDnsSettings
                        )
                    }
                    if (excludedAppsCount > 0) {
                        val noun = if (excludedAppsCount == 1) "app bypasses" else "apps bypass"
                        InlinePolicyTag(
                            text = "$excludedAppsCount $noun VPN",
                            color = YellowWarning,
                            fill = WarningSurface,
                            onClick = onOpenApps
                        )
                    }
                    if (blockedCountriesCount > 0) {
                        val noun = if (blockedCountriesCount == 1) "country" else "countries"
                        InlinePolicyTag(
                            text = "$blockedCountriesCount $noun blocked",
                            color = TextSecondary,
                            fill = SurfaceElevated,
                            onClick = onOpenCountries
                        )
                    }
                    if (tunnelActive && metrics.tcpOnly) {
                        InlinePolicyTag(
                            text = "TCP-only",
                            color = YellowWarning,
                            fill = WarningSurface
                        )
                    }
                    if (tunnelActive && !metrics.ipv6Egress) {
                        InlinePolicyTag(
                            text = "IPv4 only",
                            color = TextSecondary,
                            fill = SurfaceElevated
                        )
                    }
                    if (LockdownProbe.isProtected(alwaysOnStatus)) {
                        InlinePolicyTag(
                            text = "Always-on",
                            color = AccentMint,
                            fill = MintSurface,
                            onClick = onOpenDnsSettings
                        )
                    }
                }
            }
        }
    }

    if (showDetailsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showDetailsSheet = false },
            sheetState = sheetState,
            containerColor = SurfaceElevated,
            contentColor = TextPrimary
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = "Connection details",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
                DetailRow("Status", statusText)
                DetailRow("Transport", TelemetryDisplay.transport(metrics).text)
                DetailRow("Latency (Disco)", TelemetryDisplay.rtt(metrics, nowSec), mono = true)
                DetailRow("Downloaded", "${TrafficFormat.formatBytes(metrics.tunRxBytes)} (${TrafficFormat.formatRate(metrics.rxRateKbps)})", mono = true)
                DetailRow("Uploaded", "${TrafficFormat.formatBytes(metrics.tunTxBytes)} (${TrafficFormat.formatRate(metrics.txRateKbps)})", mono = true)
                DetailRow("MTU", "$mtu bytes", mono = true)
                if (tunnelActive) {
                    DetailRow("Tunnel IPv4", VpnInterfaceSpec.IPV4_ADDRESS, mono = true)
                    DetailRow("Tunnel IPv6", VpnInterfaceSpec.IPV6_ADDRESS, mono = true)
                    if (metrics.tunnelEgressIp != null) {
                        DetailRow("Confirmed exit IP", metrics.tunnelEgressIp, mono = true)
                    }
                }
                DetailRow("Unencrypted DNS queries", metrics.dnsQueries.toString(), mono = true)
                DetailRow("Policy rejections", metrics.dropCounters.policyRejections.toString(), mono = true)
            }
        }
    }
}

@Composable
private fun RouteHopLine(
    label: String,
    value: String,
    state: TelemetryDisplay.HopState,
    showConnector: Boolean,
    monoValue: Boolean = false,
    emphasizeValue: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val dotColor = when (state) {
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
                .width(12.dp)
                .padding(top = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(
                        color = if (state == TelemetryDisplay.HopState.INACTIVE) Color.Transparent else dotColor,
                        shape = CircleShape
                    )
                    .border(width = 1.5.dp, color = dotColor, shape = CircleShape)
            )
            if (showConnector) {
                Box(
                    modifier = Modifier
                        .padding(top = 3.dp, bottom = 3.dp)
                        .width(1.dp)
                        .height(14.dp)
                        .background(lineColor)
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (showConnector) 5.dp else 0.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = TextSecondary,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 10.dp)
            )
            Text(
                text = value,
                style = if (monoValue) {
                    TailcatText.MonoSmall.copy(
                        color = if (emphasizeValue) TextPrimary else TextPrimary
                    )
                } else {
                    MaterialTheme.typography.bodySmall.copy(
                        color = TextPrimary,
                        fontWeight = if (emphasizeValue) FontWeight.Medium else FontWeight.Normal
                    )
                },
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (trailing != null) {
                trailing()
            }
        }
    }
}

@Composable
private fun CompactTrafficPair(
    prefix: String,
    bytes: String,
    rate: String?
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "$prefix $bytes",
            style = TailcatText.Mono.copy(color = TextPrimary, fontWeight = FontWeight.Medium),
            maxLines = 1,
            softWrap = false
        )
        if (rate != null) {
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = rate,
                style = TailcatText.MonoSmall.copy(color = TextMuted),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun InlinePolicyTag(
    text: String,
    color: Color,
    fill: Color,
    onClick: (() -> Unit)? = null
) {
    val base = Modifier
        .clip(TailcatShapes.Tile)
        .background(fill)
    val interactive = if (onClick != null) base.clickable(role = Role.Button, onClick = onClick) else base
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(color = color),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
        modifier = interactive.padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun StatusBadge(
    text: String,
    textColor: Color,
    fill: Color,
    border: Color,
    mono: Boolean
) {
    Text(
        text = text,
        style = if (mono) {
            TailcatText.MonoSmall.copy(color = textColor, fontWeight = FontWeight.Medium)
        } else {
            MaterialTheme.typography.labelMedium.copy(color = textColor)
        },
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .panel(TailcatShapes.Chip, fill = fill, border = border)
            .padding(horizontal = 9.dp, vertical = 3.dp)
    )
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
