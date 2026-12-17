package com.tailcat.vpn.core.speedtest

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.DropCounters
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestReportTest {

    /**
     * Stands in for the English resources the screen resolves against (JVM
     * tests have no resources). Unknown ids fail the test.
     */
    private val english: (UiText) -> String = { text -> resolveEnglish(text) }

    private fun resolveEnglish(text: UiText): String = when (text) {
        is UiText.Raw -> text.value
        is UiText.Res -> String.format(
            ENGLISH.getValue(text.id),
            *text.args.map { if (it is UiText) resolveEnglish(it) else it }.toTypedArray()
        )
        is UiText.Plural -> error("no plurals in the report")
    }

    private companion object {
        val ENGLISH = mapOf(
            R.string.speed_detail_gateway_download to "gateway download via Client.DialTCP",
            R.string.speed_finding_disco_stale to
                "The gateway did not answer recent discovery pings. The shown RTT and path are not current.",
            R.string.speed_download_failed to "Download test failed: %1\$s"
        )
    }

    private fun sampleMetrics(now: Long = 1_000L) = NetworkMetrics(
        state = "RUNNING",
        healthUnixSec = now,
        transportType = TransportType.DIRECT_P2P,
        tcpOnly = false,
        ipv6Egress = true,
        derpRegionCode = "nyc",
        rttLatencyMs = 42,
        discoStale = false,
        dropCounters = DropCounters(malformedIp = 1, mtuExceeded = 2),
        egressAuditError = null
    )

    @Test
    fun buildsReportWithoutPublicIpsOrTokens() {
        val result = SpeedTestResult(
            stage = SpeedTestStage.COMPLETED,
            pingMs = 40,
            jitterMs = 3,
            downloadMbps = 123.4,
            uploadMbps = 56.7,
            viaGateway = true,
            stageDetail = uiText(R.string.speed_detail_gateway_download),
            findings = listOf(
                TroubleshootFinding(FindingSeverity.WARNING, uiText(R.string.speed_finding_disco_stale))
            ),
            metricsSnapshot = sampleMetrics(),
            tunnelState = TunnelState.CONNECTED
        )
        val report = SpeedTestReport.build(result, nowUnixSec = 1_000L, appVersion = "1.3.7", text = english)

        assertTrue(report.contains("OpenTailcat diagnostic report"))
        assertTrue(report.contains("app=1.3.7"))
        assertTrue(report.contains("stage=COMPLETED"))
        assertTrue(report.contains("viaGateway=true"))
        assertTrue(report.contains("downloadMbps=123.4"))
        assertTrue(report.contains("transport=DIRECT_P2P"))
        assertTrue(report.contains("derp=nyc"))
        assertTrue(report.contains("drops: malformed=1 mtu=2"))
        assertTrue(report.contains("detail=gateway download via Client.DialTCP"))
        assertTrue(report.contains("[WARNING] The gateway did not answer recent discovery pings."))
        assertFalse(report.contains("tco2"))
    }

    @Test
    fun sanitizesErrorMessageInReport() {
        val result = SpeedTestResult(
            stage = SpeedTestStage.FAILED,
            errorMessage = UiText.Raw("dial 198.51.100.10 failed"),
            failedStage = SpeedTestStage.TESTING_DOWNLOAD,
            metricsSnapshot = null,
            tunnelState = TunnelState.DISCONNECTED
        )
        val report = SpeedTestReport.build(result, nowUnixSec = 2_000L, appVersion = "1.3.7", text = english)

        assertTrue(report.contains("error=dial [ip-redacted] failed"))
        assertTrue(report.contains("[ip-redacted]"))
        assertFalse(report.contains("198.51.100.10"))
        assertTrue(report.contains("failedStage=TESTING_DOWNLOAD"))
        assertTrue(report.contains("tunnel: unavailable"))
    }

    @Test
    fun includesEmptyFindingsPlaceholder() {
        val report = SpeedTestReport.build(
            result = SpeedTestResult(stage = SpeedTestStage.COMPLETED),
            nowUnixSec = 0L,
            appVersion = "0.0.1",
            text = english
        )
        assertTrue(report.contains("findings:"))
        assertTrue(report.contains("(none)"))
    }

    @Test
    fun resolvedTextIsSanitizedAfterResolution() {
        // The resolved sentence, with the engine message inside it, is what gets sanitized.
        val result = SpeedTestResult(
            stage = SpeedTestStage.FAILED,
            errorMessage = uiText(R.string.speed_download_failed, UiText.Raw("connect 203.0.113.9:443 refused")),
            findings = listOf(
                TroubleshootFinding(FindingSeverity.ERROR, UiText.Raw("tc0123456789abcdefghij leaked"))
            ),
            tunnelState = TunnelState.DISCONNECTED
        )
        val report = SpeedTestReport.build(result, nowUnixSec = 3_000L, appVersion = "1.3.7", text = english)

        assertTrue(report.contains("error=Download test failed: connect [ip-redacted]:443 refused"))
        assertFalse(report.contains("203.0.113.9"))
        assertTrue(report.contains("[ERROR] [token-redacted] leaked"))
        assertFalse(report.contains("tc0123456789abcdefghij"))
    }
}
