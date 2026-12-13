package com.tailcat.vpn.ui.screens.home.components

import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.core.model.TunnelState

/**
 * Text and hop verification state shown on the Connect screen, kept free of
 * Compose so it can be unit tested. Nothing here may present a stale or missing
 * measurement as live (invariant 4).
 */
object TelemetryDisplay {

    fun statusLabel(state: TunnelState, deviceOffline: Boolean, engineAvailable: Boolean): String = when {
        deviceOffline && state == TunnelState.DISCONNECTED -> "Offline"
        !engineAvailable && state == TunnelState.DISCONNECTED -> "Engine unavailable"
        state == TunnelState.CONNECTED -> "Connected"
        state == TunnelState.CONNECTING -> "Connecting…"
        state == TunnelState.RECONNECTING -> "Reconnecting…"
        // discoStale means the gateway stopped answering, not that traffic is relayed.
        state == TunnelState.DEGRADED -> "Degraded"
        else -> "Not connected"
    }

    fun statusSubtitle(
        state: TunnelState,
        metrics: NetworkMetrics,
        deviceOffline: Boolean,
        engineAvailable: Boolean
    ): String = when {
        deviceOffline && state == TunnelState.DISCONNECTED -> "No internet connection"
        !engineAvailable && state == TunnelState.DISCONNECTED -> "VPN disabled"
        state == TunnelState.CONNECTED -> {
            val t = transport(metrics)
            if (t.path == Path.NONE) "WireGuard tunnel active" else "WireGuard · ${t.text}"
        }
        state == TunnelState.CONNECTING -> "Establishing tunnel"
        state == TunnelState.RECONNECTING -> "Restoring gateway session"
        state == TunnelState.DEGRADED -> "Gateway not responding"
        else -> "Ready to connect"
    }

    data class Egress(val label: String, val value: String)

    /**
     * The device address is looked up over the app's own routes, so it can be
     * shown or refreshed only while the tunnel is off. In any other state the
     * last answer is stale.
     */
    fun canShowDeviceIp(state: TunnelState): Boolean = state == TunnelState.DISCONNECTED

    /**
     * While the tunnel is live the exit address comes only from the engine's
     * audit through the tunnel. While it is starting or reconnecting there is
     * no address to show.
     */
    fun egress(metrics: NetworkMetrics, deviceIp: String, nowSec: Long, state: TunnelState): Egress {
        if (!metrics.isLiveRunning(nowSec)) {
            return if (canShowDeviceIp(state)) Egress("Device IP", deviceIp) else Egress("Exit IP", "—")
        }
        val exit = metrics.tunnelEgressIp
        val error = metrics.egressAuditError
        val value = when {
            exit != null -> exit
            !error.isNullOrBlank() -> "unavailable (${shorten(error)})"
            else -> "Checking…"
        }
        return Egress("Exit IP", value)
    }

    enum class Path { DIRECT, RELAY, NOT_RESPONDING, NONE }

    data class Transport(val path: Path, val text: String)

    fun transport(metrics: NetworkMetrics): Transport = when {
        metrics.transportType == TransportType.UNKNOWN -> Transport(Path.NONE, "Disconnected")
        // The engine keeps the last transport after DiscoPing fails; do not show it as current.
        metrics.discoStale -> Transport(Path.NOT_RESPONDING, "Gateway not responding")
        metrics.transportType == TransportType.DIRECT_P2P -> Transport(Path.DIRECT, "Direct P2P")
        else -> {
            val name = metrics.derpRegionName
                ?: metrics.derpRegionCode
                ?: metrics.derpRegionId?.let { "Region $it" }
            Transport(Path.RELAY, if (name != null) "DERP · $name" else "DERP relay")
        }
    }

    /** RTT text; a stale sample is replaced by how long the gateway has been silent. */
    fun rtt(metrics: NetworkMetrics, nowSec: Long): String = when {
        metrics.transportType == TransportType.UNKNOWN -> "—"
        metrics.discoStale -> {
            val silent = nowSec - metrics.lastDiscoOkUnixSec
            if (metrics.lastDiscoOkUnixSec > 0 && silent > 0) "no reply ${silent}s" else "no reply"
        }
        metrics.rttLatencyMs <= 0 && metrics.jitterMs == null -> "—"
        metrics.jitterMs != null -> "${metrics.rttLatencyMs} ms (±${metrics.jitterMs})"
        else -> "${metrics.rttLatencyMs} ms"
    }

    /** Compact RTT pill for the status header (no jitter clutter on narrow widths). */
    fun rttBadge(metrics: NetworkMetrics, nowSec: Long): String? = when {
        metrics.transportType == TransportType.UNKNOWN -> null
        metrics.discoStale -> {
            val silent = nowSec - metrics.lastDiscoOkUnixSec
            if (metrics.lastDiscoOkUnixSec > 0 && silent > 0) "silent ${silent}s" else "no reply"
        }
        metrics.rttLatencyMs > 0 -> "${metrics.rttLatencyMs} ms"
        else -> null
    }

    /** Hop confirmation state for the Connect route line: only confirmed hops light up. */
    enum class HopState { CONFIRMED, WARNING, INACTIVE }

    data class RouteHops(
        val device: HopState,
        val gateway: HopState,
        val exit: HopState
    )

    fun routeHops(state: TunnelState, metrics: NetworkMetrics, nowSec: Long): RouteHops {
        val live = metrics.isLiveRunning(nowSec)
        val device = if (live) HopState.CONFIRMED else HopState.INACTIVE
        val gateway = when {
            state == TunnelState.DEGRADED || (live && metrics.discoStale) -> HopState.WARNING
            live && metrics.transportType != TransportType.UNKNOWN -> HopState.CONFIRMED
            else -> HopState.INACTIVE
        }
        val exit = when {
            live && metrics.tunnelEgressIp != null -> HopState.CONFIRMED
            live && !metrics.egressAuditError.isNullOrBlank() -> HopState.WARNING
            else -> HopState.INACTIVE
        }
        return RouteHops(device = device, gateway = gateway, exit = exit)
    }

    /** Short public-key fingerprint used to tell profiles with the same name apart. */
    fun shortKey(serverPublicKey: String): String {
        val clean = serverPublicKey.removePrefix("nodekey:").trim()
        return if (clean.length >= 4) clean.take(4) else clean
    }

    private fun shorten(message: String): String {
        val oneLine = message.lineSequence().first().trim()
        return if (oneLine.length <= MAX_CAUSE) oneLine else oneLine.take(MAX_CAUSE - 1) + "…"
    }

    private const val MAX_CAUSE = 60
}
