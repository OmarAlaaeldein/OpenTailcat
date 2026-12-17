package com.tailcat.vpn.ui

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.EgressInfo
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.screens.home.components.TelemetryDisplay
import com.tailcat.vpn.ui.screens.home.components.TelemetryDisplay.HopState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TelemetryDisplayTest {

    private fun live(
        transport: TransportType = TransportType.DERP_RELAY,
        discoStale: Boolean = false,
        lastDiscoOk: Long = 0L,
        rtt: Long = 23L,
        jitter: Long? = 2L,
        regionId: Int? = 1,
        exitIp: String? = null,
        auditError: String? = null
    ) = NetworkMetrics(
        state = "RUNNING",
        healthUnixSec = 1_000L,
        transportType = transport,
        discoStale = discoStale,
        lastDiscoOkUnixSec = lastDiscoOk,
        rttLatencyMs = rtt,
        jitterMs = jitter,
        derpRegionId = regionId,
        tunnelEgressIp = exitIp,
        egressAuditError = auditError
    )

    @Test
    fun theDeviceIpIsNeverShownWhileATunnelIsStartingOrReconnecting() {
        for (state in TunnelState.entries) {
            val shown = TelemetryDisplay.egress(NetworkMetrics(), "198.51.100.7", 1_000L, state)
            if (state == TunnelState.DISCONNECTED) {
                assertEquals(
                    TelemetryDisplay.Egress(uiText(R.string.home_device_ip), UiText.Raw("198.51.100.7")),
                    shown
                )
                assertEquals(true, TelemetryDisplay.canShowDeviceIp(state))
            } else {
                assertEquals(
                    state.name,
                    TelemetryDisplay.Egress(uiText(R.string.home_exit_ip), UiText.Raw("—")),
                    shown
                )
                assertEquals(false, TelemetryDisplay.canShowDeviceIp(state))
            }
        }
    }

    @Test
    fun degradedIsNotDescribedAsRelaying() {
        val label = TelemetryDisplay.statusLabel(TunnelState.DEGRADED, deviceOffline = false, engineAvailable = true)
        val subtitle = TelemetryDisplay.statusSubtitle(
            TunnelState.DEGRADED,
            live(discoStale = true),
            deviceOffline = false,
            engineAvailable = true
        )
        assertEquals(uiText(R.string.home_status_degraded), label)
        assertEquals(uiText(R.string.home_gateway_not_responding), subtitle)
        // Neither line may describe the stale session as relayed over DERP.
        val relayIds = setOf(
            R.string.home_transport_derp_relay,
            R.string.home_transport_derp_region,
            R.string.home_subtitle_wireguard_via
        )
        assertFalse((label as UiText.Res).id in relayIds)
        assertFalse((subtitle as UiText.Res).id in relayIds)
    }

    @Test
    fun reconnectingIsNotCalledRoaming() {
        assertEquals(
            uiText(R.string.home_status_reconnecting),
            TelemetryDisplay.statusLabel(TunnelState.RECONNECTING, deviceOffline = false, engineAvailable = true)
        )
    }

    @Test
    fun staleDiscoHidesLastTransportAndRtt() {
        val m = live(transport = TransportType.DIRECT_P2P, discoStale = true, lastDiscoOk = 955L)
        assertEquals(TelemetryDisplay.Path.NOT_RESPONDING, TelemetryDisplay.transport(m).path)
        // Seconds are passed preformatted so they stay in Latin digits in every locale.
        assertEquals(uiText(R.string.home_rtt_no_reply_for, "45"), TelemetryDisplay.rtt(m, 1_000L))
        assertEquals(uiText(R.string.home_rtt_silent_for, "45"), TelemetryDisplay.rttBadge(m, 1_000L))
        assertEquals(uiText(R.string.home_rtt_no_reply), TelemetryDisplay.rtt(live(discoStale = true), 1_000L))
    }

    @Test
    fun freshSessionShowsTransportAndRtt() {
        assertEquals(
            TelemetryDisplay.Transport(
                TelemetryDisplay.Path.RELAY,
                uiText(R.string.home_transport_derp_region, uiText(R.string.home_region_id, "1"))
            ),
            TelemetryDisplay.transport(live())
        )
        assertEquals(
            uiText(R.string.home_transport_derp_relay),
            TelemetryDisplay.transport(live(regionId = null)).text
        )
        assertEquals(
            uiText(R.string.home_transport_direct_p2p),
            TelemetryDisplay.transport(live(transport = TransportType.DIRECT_P2P)).text
        )
        assertEquals(UiText.Raw("23 ms (±2)"), TelemetryDisplay.rtt(live(), 1_000L))
        assertEquals(UiText.Raw("23 ms"), TelemetryDisplay.rttBadge(live(), 1_000L))
        assertEquals(UiText.Raw("23 ms"), TelemetryDisplay.rtt(live(jitter = null), 1_000L))
        assertEquals(UiText.Raw("—"), TelemetryDisplay.rtt(live(transport = TransportType.UNKNOWN), 1_000L))
        assertNull(TelemetryDisplay.rttBadge(live(transport = TransportType.UNKNOWN), 1_000L))
    }

    @Test
    fun routeHopsLightUpOnlyWhenProvenByEngine() {
        val disconnected = TelemetryDisplay.routeHops(TunnelState.DISCONNECTED, NetworkMetrics(), 1_000L)
        assertEquals(TelemetryDisplay.RouteHops(HopState.INACTIVE, HopState.INACTIVE, HopState.INACTIVE), disconnected)

        val liveNoExit = TelemetryDisplay.routeHops(TunnelState.CONNECTED, live(), 1_000L)
        assertEquals(TelemetryDisplay.RouteHops(HopState.CONFIRMED, HopState.CONFIRMED, HopState.INACTIVE), liveNoExit)

        val liveWithExit = TelemetryDisplay.routeHops(TunnelState.CONNECTED, live(exitIp = "203.0.113.42"), 1_000L)
        assertEquals(TelemetryDisplay.RouteHops(HopState.CONFIRMED, HopState.CONFIRMED, HopState.CONFIRMED), liveWithExit)

        val degraded = TelemetryDisplay.routeHops(TunnelState.DEGRADED, live(discoStale = true, auditError = "timeout"), 1_000L)
        assertEquals(TelemetryDisplay.RouteHops(HopState.CONFIRMED, HopState.WARNING, HopState.WARNING), degraded)
    }

    @Test
    fun connectedSubtitleNamesTheTransport() {
        assertEquals(
            uiText(R.string.home_subtitle_wireguard_via, uiText(R.string.home_transport_direct_p2p)),
            TelemetryDisplay.statusSubtitle(
                TunnelState.CONNECTED,
                live(transport = TransportType.DIRECT_P2P),
                deviceOffline = false,
                engineAvailable = true
            )
        )
        assertEquals(
            uiText(R.string.home_subtitle_tunnel_active),
            TelemetryDisplay.statusSubtitle(
                TunnelState.CONNECTED,
                live(transport = TransportType.UNKNOWN),
                deviceOffline = false,
                engineAvailable = true
            )
        )
    }

    @Test
    fun deviceIpPlaceholdersAreTranslatedButAddressesAreNot() {
        assertEquals(uiText(R.string.home_ip_not_checked), TelemetryDisplay.deviceIpText(EgressInfo().ip))
        assertEquals(uiText(R.string.home_ip_unavailable), TelemetryDisplay.deviceIpText(EgressInfo.UNAVAILABLE))
        assertEquals(UiText.Raw("2001:db8::1"), TelemetryDisplay.deviceIpText("2001:db8::1"))
        assertEquals(
            TelemetryDisplay.Egress(uiText(R.string.home_device_ip), uiText(R.string.home_ip_not_checked)),
            TelemetryDisplay.egress(NetworkMetrics(), EgressInfo.NOT_CHECKED, 1_000L, TunnelState.DISCONNECTED)
        )
    }

    @Test
    fun failedAuditKeepsTheEngineCauseRaw() {
        val shown = TelemetryDisplay.egress(live(auditError = "timeout\nmore"), "x", 1_000L, TunnelState.CONNECTED)
        assertEquals(uiText(R.string.home_egress_unavailable_cause, "timeout"), shown.value)
        assertNotEquals(uiText(R.string.home_checking), shown.value)
    }

    @Test
    fun shortKeyDistinguishesIdenticalProfileNames() {
        assertEquals("4a8f", TelemetryDisplay.shortKey("nodekey:4a8f9912bc"))
        assertEquals("9c01", TelemetryDisplay.shortKey("9c01deadbeef"))
        assertEquals("", TelemetryDisplay.shortKey(""))
    }
}
