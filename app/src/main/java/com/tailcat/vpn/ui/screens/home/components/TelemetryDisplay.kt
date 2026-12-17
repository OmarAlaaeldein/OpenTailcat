package com.tailcat.vpn.ui.screens.home.components

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.EgressInfo
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText

/**
 * Text and hop verification state shown on the Connect screen, kept free of
 * Compose so it can be unit tested. Nothing here may present a stale or missing
 * measurement as live (invariant 4).
 *
 * Text is returned as [UiText] and resolved by the UI. Measurements (IPs,
 * milliseconds, seconds, region IDs) are passed as preformatted strings so they
 * stay in Latin digits in every locale; [UiText.Raw] values are technical.
 */
object TelemetryDisplay {

    fun statusLabel(state: TunnelState, deviceOffline: Boolean, engineAvailable: Boolean): UiText = when {
        deviceOffline && state == TunnelState.DISCONNECTED -> uiText(R.string.home_status_offline)
        !engineAvailable && state == TunnelState.DISCONNECTED -> uiText(R.string.home_status_engine_unavailable)
        state == TunnelState.CONNECTED -> uiText(R.string.home_status_connected)
        state == TunnelState.CONNECTING -> uiText(R.string.home_status_connecting)
        state == TunnelState.RECONNECTING -> uiText(R.string.home_status_reconnecting)
        // discoStale means the gateway stopped answering, not that traffic is relayed.
        state == TunnelState.DEGRADED -> uiText(R.string.home_status_degraded)
        else -> uiText(R.string.home_status_not_connected)
    }

    fun statusSubtitle(
        state: TunnelState,
        metrics: NetworkMetrics,
        deviceOffline: Boolean,
        engineAvailable: Boolean
    ): UiText = when {
        deviceOffline && state == TunnelState.DISCONNECTED -> uiText(R.string.home_subtitle_no_internet)
        !engineAvailable && state == TunnelState.DISCONNECTED -> uiText(R.string.home_subtitle_vpn_disabled)
        state == TunnelState.CONNECTED -> {
            val t = transport(metrics)
            if (t.path == Path.NONE) {
                uiText(R.string.home_subtitle_tunnel_active)
            } else {
                uiText(R.string.home_subtitle_wireguard_via, t.text)
            }
        }
        state == TunnelState.CONNECTING -> uiText(R.string.home_subtitle_establishing)
        state == TunnelState.RECONNECTING -> uiText(R.string.home_subtitle_restoring)
        state == TunnelState.DEGRADED -> uiText(R.string.home_gateway_not_responding)
        else -> uiText(R.string.home_subtitle_ready)
    }

    /** A labelled address; [value] is [UiText.Raw] when it is an IP literal or placeholder dash. */
    data class Egress(val label: UiText, val value: UiText)

    /** The device IP from [EgressInfo.ip]: its placeholders become translated text. */
    fun deviceIpText(ip: String): UiText = when (ip) {
        EgressInfo.NOT_CHECKED -> uiText(R.string.home_ip_not_checked)
        EgressInfo.UNAVAILABLE -> uiText(R.string.home_ip_unavailable)
        else -> UiText.Raw(ip)
    }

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
            return if (canShowDeviceIp(state)) {
                Egress(uiText(R.string.home_device_ip), deviceIpText(deviceIp))
            } else {
                Egress(uiText(R.string.home_exit_ip), UiText.Raw(NO_VALUE))
            }
        }
        val exit = metrics.tunnelEgressIp
        val error = metrics.egressAuditError
        val value = when {
            exit != null -> UiText.Raw(exit)
            // The cause comes from the engine and stays in English.
            !error.isNullOrBlank() -> uiText(R.string.home_egress_unavailable_cause, shorten(error))
            else -> uiText(R.string.home_checking)
        }
        return Egress(uiText(R.string.home_exit_ip), value)
    }

    enum class Path { DIRECT, RELAY, NOT_RESPONDING, NONE }

    data class Transport(val path: Path, val text: UiText)

    fun transport(metrics: NetworkMetrics): Transport = when {
        metrics.transportType == TransportType.UNKNOWN ->
            Transport(Path.NONE, uiText(R.string.home_transport_disconnected))
        // The engine keeps the last transport after DiscoPing fails; do not show it as current.
        metrics.discoStale -> Transport(Path.NOT_RESPONDING, uiText(R.string.home_gateway_not_responding))
        metrics.transportType == TransportType.DIRECT_P2P ->
            Transport(Path.DIRECT, uiText(R.string.home_transport_direct_p2p))
        else -> {
            val name: Any? = metrics.derpRegionName
                ?: metrics.derpRegionCode
                ?: metrics.derpRegionId?.let { uiText(R.string.home_region_id, it.toString()) }
            Transport(
                Path.RELAY,
                if (name != null) {
                    uiText(R.string.home_transport_derp_region, name)
                } else {
                    uiText(R.string.home_transport_derp_relay)
                }
            )
        }
    }

    /** RTT text; a stale sample is replaced by how long the gateway has been silent. */
    fun rtt(metrics: NetworkMetrics, nowSec: Long): UiText = when {
        metrics.transportType == TransportType.UNKNOWN -> UiText.Raw(NO_VALUE)
        metrics.discoStale -> {
            val silent = nowSec - metrics.lastDiscoOkUnixSec
            if (metrics.lastDiscoOkUnixSec > 0 && silent > 0) {
                uiText(R.string.home_rtt_no_reply_for, silent.toString())
            } else {
                uiText(R.string.home_rtt_no_reply)
            }
        }
        metrics.rttLatencyMs <= 0 && metrics.jitterMs == null -> UiText.Raw(NO_VALUE)
        // Unit symbols and digits stay as they are in every locale.
        metrics.jitterMs != null -> UiText.Raw("${metrics.rttLatencyMs} ms (±${metrics.jitterMs})")
        else -> UiText.Raw("${metrics.rttLatencyMs} ms")
    }

    /** Compact RTT pill for the status header (no jitter clutter on narrow widths). */
    fun rttBadge(metrics: NetworkMetrics, nowSec: Long): UiText? = when {
        metrics.transportType == TransportType.UNKNOWN -> null
        metrics.discoStale -> {
            val silent = nowSec - metrics.lastDiscoOkUnixSec
            if (metrics.lastDiscoOkUnixSec > 0 && silent > 0) {
                uiText(R.string.home_rtt_silent_for, silent.toString())
            } else {
                uiText(R.string.home_rtt_no_reply)
            }
        }
        metrics.rttLatencyMs > 0 -> UiText.Raw("${metrics.rttLatencyMs} ms")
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

    /** Placeholder shown where there is no value; not translated. */
    private const val NO_VALUE = "—"
}
