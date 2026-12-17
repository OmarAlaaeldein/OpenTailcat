package com.tailcat.vpn.core.speedtest

import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.ui.text.UiText
import java.util.Locale

/**
 * Builds a plain-text troubleshooter report for clipboard export.
 *
 * The report is copied for the developer, so it stays in English: the caller
 * passes a [text] resolver backed by an English configuration, and the fixed
 * labels below are not localized.
 *
 * Never includes public exit/direct endpoints or tokens. Free-text fields are
 * passed through [SpeedTroubleshooter.sanitizeMessage] after they are resolved.
 */
object SpeedTestReport {

    fun build(
        result: SpeedTestResult,
        nowUnixSec: Long,
        appVersion: String,
        text: (UiText) -> String
    ): String {
        fun resolved(value: UiText): String = SpeedTroubleshooter.sanitizeMessage(text(value))
        val lines = mutableListOf<String>()
        lines += "OpenTailcat diagnostic report"
        lines += "app=$appVersion generated=$nowUnixSec"
        lines += "stage=${result.stage} failedStage=${result.failedStage ?: "-"} " +
            "viaGateway=${result.viaGateway} tunnelState=${result.tunnelState}"
        result.stageDetail?.let(::resolved)?.takeIf { it.isNotBlank() }?.let {
            lines += "detail=$it"
        }
        result.errorMessage?.let(::resolved)?.takeIf { it.isNotBlank() }?.let {
            lines += "error=$it"
        }
        // Latency and jitter time a whole HTTPS request, not a network round trip.
        lines += String.format(
            Locale.US,
            "result: httpsRequestMs=%d httpsRequestJitterMs=%d downloadMbps=%s uploadMbps=%s",
            result.pingMs,
            result.jitterMs,
            formatSpeedMbps(result.downloadMbps),
            formatSpeedMbps(result.uploadMbps)
        )
        lines += formatTunnel(result.metricsSnapshot, nowUnixSec)
        lines += "findings:"
        if (result.findings.isEmpty()) {
            lines += "(none)"
        } else {
            result.findings.forEach { finding ->
                lines += "[${finding.severity}] ${resolved(finding.message)}"
            }
        }
        return lines.joinToString("\n")
    }

    private fun formatTunnel(metrics: NetworkMetrics?, nowUnixSec: Long): String {
        if (metrics == null) return "tunnel: unavailable"
        val live = metrics.isLiveRunning(nowUnixSec)
        val healthAge = if (metrics.healthUnixSec > 0) nowUnixSec - metrics.healthUnixSec else -1L
        val drops = metrics.dropCounters
        val dropLine = String.format(
            Locale.US,
            "drops: malformed=%d mtu=%d queue=%d policy=%d link=%d udpbuf=%d",
            drops.malformedIp,
            drops.mtuExceeded,
            drops.queueExhaustion,
            drops.policyRejections,
            drops.linkQueueDrops,
            drops.udpBufferDrops
        )
        val egressErr = metrics.egressAuditError
            ?.let { SpeedTroubleshooter.sanitizeMessage(it) }
            ?.takeIf { it.isNotBlank() }
        return buildString {
            append("tunnel: state=")
            append(metrics.state.ifBlank { "unknown" })
            append(" live=")
            append(live)
            append(" transport=")
            append(metrics.transportType)
            append(" derp=")
            append(metrics.derpRegionCode ?: metrics.derpRegionId ?: "-")
            append(" tcpOnly=")
            append(metrics.tcpOnly)
            append(" ipv6Egress=")
            append(metrics.ipv6Egress)
            append(" discoStale=")
            append(metrics.discoStale)
            append(" rttMs=")
            append(metrics.rttLatencyMs)
            append(" healthAgeSec=")
            append(healthAge)
            if (egressErr != null) {
                append(" egressAuditErr=")
                append(egressErr)
            }
            append('\n')
            append(dropLine)
        }
    }
}
