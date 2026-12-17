package com.tailcat.vpn.core.speedtest

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.DropCounters
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTroubleshooterTest {

    private fun liveMetrics(
        discoStale: Boolean = false,
        transport: TransportType = TransportType.DIRECT_P2P,
        tcpOnly: Boolean = false,
        rttMs: Long = 40,
        drops: DropCounters = DropCounters(),
        egressAuditError: String? = null,
        ipv6Egress: Boolean = true,
        now: Long = 1_000L
    ) = NetworkMetrics(
        state = "RUNNING",
        healthUnixSec = now,
        transportType = transport,
        tcpOnly = tcpOnly,
        ipv6Egress = ipv6Egress,
        rttLatencyMs = rttMs,
        discoStale = discoStale,
        dropCounters = drops,
        egressAuditError = egressAuditError
    )

    @Test
    fun sanitizesPublicIpsButKeepsPrivateHints() {
        val raw = "dial 203.0.113.9 via 10.0.2.15 failed"
        val out = SpeedTroubleshooter.sanitizeMessage(raw)
        assertTrue(out.contains("[ip-redacted]"))
        assertTrue(out.contains("10.0.2.15"))
        assertFalse(out.contains("203.0.113.9"))
    }

    @Test
    fun failedStageReportsErrorAndDetail() {
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.CONNECTED,
            metrics = liveMetrics(),
            stage = SpeedTestStage.FAILED,
            errorMessage = UiText.Raw("Download test failed: timeout"),
            viaGateway = true,
            nowUnixSec = 1_000L,
            stageDetail = uiText(R.string.speed_detail_gateway_download)
        )
        assertTrue(findings.contains(
            TroubleshootFinding(FindingSeverity.ERROR, UiText.Raw("Download test failed: timeout"))
        ))
        assertTrue(findings.contains(
            TroubleshootFinding(FindingSeverity.INFO, uiText(R.string.speed_detail_gateway_download))
        ))
    }

    @Test
    fun failedStageWithoutMessageSaysTheBenchmarkCouldNotComplete() {
        for (error in listOf(null, UiText.Raw("  "))) {
            val findings = SpeedTroubleshooter.diagnose(
                tunnelState = TunnelState.DISCONNECTED,
                metrics = null,
                stage = SpeedTestStage.FAILED,
                errorMessage = error,
                viaGateway = false,
                nowUnixSec = 1_000L
            )
            assertEquals(
                listOf(TroubleshootFinding(FindingSeverity.ERROR, uiText(R.string.speed_benchmark_incomplete))),
                findings
            )
        }
    }

    @Test
    fun failureTextIsSanitizedInsideResourceArguments() {
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.DISCONNECTED,
            metrics = null,
            stage = SpeedTestStage.FAILED,
            errorMessage = uiText(
                R.string.speed_download_failed,
                UiText.Raw("connect to 203.0.113.9 via 10.0.2.15 failed")
            ),
            viaGateway = false,
            nowUnixSec = 1_000L
        )
        assertEquals(
            TroubleshootFinding(
                FindingSeverity.ERROR,
                uiText(R.string.speed_download_failed, UiText.Raw("connect to [ip-redacted] via 10.0.2.15 failed"))
            ),
            findings.first()
        )
    }

    @Test
    fun sanitizeTextRedactsRawTextAndStringArgumentsOnly() {
        assertEquals(
            UiText.Raw("dial [ip-redacted] failed"),
            SpeedTroubleshooter.sanitizeText(UiText.Raw("dial 198.51.100.7 failed"))
        )
        assertEquals(
            uiText(R.string.speed_download_http, "[ip-redacted]", 503),
            SpeedTroubleshooter.sanitizeText(uiText(R.string.speed_download_http, "198.51.100.7", 503))
        )
    }

    @Test
    fun deadHealthSurfacesErrorOnGatewayPath() {
        val metrics = NetworkMetrics(state = "FAILED", healthUnixSec = 1L)
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.CONNECTED,
            metrics = metrics,
            stage = SpeedTestStage.FAILED,
            errorMessage = UiText.Raw("Tunnel ping failed"),
            viaGateway = true,
            nowUnixSec = 1_000L
        )
        assertTrue(findings.contains(
            TroubleshootFinding(FindingSeverity.ERROR, uiText(R.string.speed_finding_health_not_live, "FAILED"))
        ))
    }

    @Test
    fun sanitizerRedactsWholeAddressesAndKeepsTimes() {
        val redacted = listOf(
            "203.0.113.5:443",
            "[2606:4700:4700::1111]:443",
            "::ffff:203.0.113.5",
            "2001:db8::",
            "2001:db8::/32",
            "x2001:db8::1",
            "ip_203.0.113.5",
            "ec2-203-0-113-5.compute.amazonaws.com",
            "fe80::1%wlan0",
            "2001:0db8:0000:0000:0000:ff00:0042:8329",
            "reached 198.51.100.7."
        )
        for (raw in redacted) {
            val out = SpeedTroubleshooter.sanitizeMessage(raw)
            assertTrue("$raw -> $out", out.contains("[ip-redacted]"))
            for (leak in listOf("203", "2001", "2606", "198.51", "fe80", "db8")) {
                assertFalse("$raw leaked $leak: $out", out.contains(leak))
            }
        }
        assertEquals("at 12:34:56 took 1.5 s", SpeedTroubleshooter.sanitizeMessage("at 12:34:56 took 1.5 s"))
        assertEquals("via 10.0.2.15:8080", SpeedTroubleshooter.sanitizeMessage("via 10.0.2.15:8080"))
    }

    @Test
    fun halfUpTunnelWarnsThatRunWasNotAGatewayMeasurement() {
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.RECONNECTING,
            metrics = null,
            stage = SpeedTestStage.COMPLETED,
            errorMessage = null,
            viaGateway = false,
            nowUnixSec = 1_000L
        )
        assertTrue(findings.any { it.message == uiText(R.string.speed_finding_not_connected) })
    }

    @Test
    fun linkQueueAndUdpBufferDropsAloneWarn() {
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.CONNECTED,
            metrics = liveMetrics(drops = DropCounters(linkQueueDrops = 7L, udpBufferDrops = 2L)),
            stage = SpeedTestStage.COMPLETED,
            errorMessage = null,
            viaGateway = true,
            nowUnixSec = 1_000L
        )
        // Arguments: malformed, mtu, queue, policy, link, udpbuf.
        assertTrue(findings.any {
            it.message == uiText(R.string.speed_finding_drops, "0", "0", "0", "0", "7", "2")
        })
    }

    @Test
    fun discoStaleDerpTcpOnlyAndDropsWarn() {
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.CONNECTED,
            metrics = liveMetrics(
                discoStale = true,
                transport = TransportType.DERP_RELAY,
                tcpOnly = true,
                rttMs = 300,
                drops = DropCounters(queueExhaustion = 3L, policyRejections = 1L),
                egressAuditError = "probe 198.51.100.7 refused"
            ),
            stage = SpeedTestStage.COMPLETED,
            errorMessage = null,
            viaGateway = true,
            nowUnixSec = 1_000L
        )
        val messages = findings.map { it.message }
        assertTrue(messages.contains(uiText(R.string.speed_finding_disco_stale)))
        assertTrue(messages.contains(uiText(R.string.speed_finding_derp, "?")))
        assertTrue(messages.contains(uiText(R.string.speed_finding_tcp_only)))
        assertTrue(messages.contains(uiText(R.string.speed_finding_high_rtt, "300")))
        assertTrue(messages.contains(uiText(R.string.speed_finding_drops, "0", "0", "3", "1", "0", "0")))
        // The exit-audit error keeps its words but not the public address.
        assertTrue(messages.contains(uiText(R.string.speed_finding_exit_audit_failed, "probe [ip-redacted] refused")))
        assertFalse(messages.any { it.toString().contains("198.51.100.7") })
    }

    @Test
    fun healthyDirectGatewayRunHasNoErrorFindings() {
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.CONNECTED,
            metrics = liveMetrics(),
            stage = SpeedTestStage.COMPLETED,
            errorMessage = null,
            viaGateway = true,
            nowUnixSec = 1_000L
        )
        assertTrue(findings.none { it.severity == FindingSeverity.ERROR })
    }

    @Test
    fun physicalPathWithoutTunnelDoesNotDemandMetrics() {
        val findings = SpeedTroubleshooter.diagnose(
            tunnelState = TunnelState.DISCONNECTED,
            metrics = null,
            stage = SpeedTestStage.COMPLETED,
            errorMessage = null,
            viaGateway = false,
            nowUnixSec = 1_000L
        )
        assertTrue(findings.isEmpty())
    }
}
