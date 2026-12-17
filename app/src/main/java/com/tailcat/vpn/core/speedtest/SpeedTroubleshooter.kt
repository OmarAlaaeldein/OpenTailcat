package com.tailcat.vpn.core.speedtest

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText

enum class FindingSeverity { INFO, WARNING, ERROR }

/** [message] is resolved in the UI, and in English for the diagnostic report. */
data class TroubleshootFinding(
    val severity: FindingSeverity,
    val message: UiText
)

/**
 * Surfaces silent speed-test and tunnel failure causes as user-facing findings.
 *
 * Diagnostic text never includes public exit/Direct endpoints — those stay in
 * structured fields. Only private/loopback host hints may appear in free text.
 */
object SpeedTroubleshooter {

    private const val REDACTED = "[ip-redacted]"
    private const val TOKEN_REDACTED = "[token-redacted]"

    // Runs of characters an IP literal can contain; each run is validated as
    // a literal so a neighbouring word character cannot leave part of an
    // address behind (e.g. "x2001:db8::1", "ip_203.0.113.5").
    private val CANDIDATE = Regex("""[0-9A-Fa-f:.]+""")

    // IPv4 written with dashes inside hostnames (ec2-203-0-113-5.compute...).
    private val DASHED_IPV4 = Regex("""(?<![0-9])[0-9]{1,3}(?:-[0-9]{1,3}){3}(?![0-9])""")

    private val TOKEN_PATTERN = Regex("""\btc[A-Za-z0-9_-]{16,}\b""")

    private val PRIVATE_HINT = Regex(
        """(?:10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|127\.\d{1,3}\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})"""
    )

    private val IPV4_WITH_PORT = Regex("""(.+):([0-9]{1,5})""")

    fun sanitizeMessage(raw: String?): String {
        if (raw.isNullOrBlank()) return raw.orEmpty()
        val detokened = TOKEN_PATTERN.replace(raw, TOKEN_REDACTED)
        val undashed = DASHED_IPV4.replace(detokened) { m ->
            if (isIpv4(m.value.replace('-', '.'))) REDACTED else m.value
        }
        return CANDIDATE.replace(undashed) { m -> redactToken(m.value) }
    }

    private fun redactToken(token: String): String {
        if (isIpv6(token)) return REDACTED
        // Strip leading '.' or single ':' (preserving leading "::") and trailing '.' / ':'.
        var start = 0
        while (start < token.length) {
            val ch = token[start]
            if (ch == '.' || (ch == ':' && !(start + 1 < token.length && token[start + 1] == ':'))) {
                start++
            } else {
                break
            }
        }
        var end = token.length
        while (end > start && (token[end - 1] == '.' || token[end - 1] == ':')) {
            if (token[end - 1] == ':' && end - 2 >= start && token[end - 2] == ':') break
            end--
        }
        val prefix = token.substring(0, start)
        val trimmed = token.substring(start, end)
        val suffix = token.substring(end)
        if (isIpv6(trimmed)) return prefix + REDACTED + suffix
        if (isIpv4(trimmed)) return prefix + keepPrivate(trimmed) + suffix
        IPV4_WITH_PORT.matchEntire(trimmed)?.let { m ->
            if (isIpv4(m.groupValues[1])) return prefix + keepPrivate(m.groupValues[1]) + ":" + m.groupValues[2] + suffix
        }
        // Strip leading hex-word ':' prefix (e.g. "ab:203.0.113.5", "dead:2001:db8::1").
        val firstColon = trimmed.indexOf(':')
        if (firstColon in 1 until trimmed.length - 1 &&
            trimmed.substring(0, firstColon).all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
        ) {
            val hexPrefix = prefix + trimmed.substring(0, firstColon + 1)
            val rest = trimmed.substring(firstColon + 1)
            if (isIpv6(rest)) return hexPrefix + REDACTED + suffix
            if (isIpv4(rest)) return hexPrefix + keepPrivate(rest) + suffix
            IPV4_WITH_PORT.matchEntire(rest)?.let { m ->
                if (isIpv4(m.groupValues[1])) return hexPrefix + keepPrivate(m.groupValues[1]) + ":" + m.groupValues[2] + suffix
            }
        }
        return token
    }

    /**
     * [sanitizeMessage] applied to the free text inside [text]: a raw message,
     * and the text arguments of a resource (where engine and system messages
     * end up). Resource strings themselves hold no addresses or tokens.
     */
    fun sanitizeText(text: UiText): UiText = when (text) {
        is UiText.Raw -> UiText.Raw(sanitizeMessage(text.value))
        is UiText.Res -> text.copy(args = text.args.map(::sanitizeArg))
        is UiText.Plural -> text.copy(args = text.args.map(::sanitizeArg))
    }

    private fun sanitizeArg(arg: Any): Any = when (arg) {
        is String -> sanitizeMessage(arg)
        is UiText -> sanitizeText(arg)
        else -> arg
    }

    /** Sanitized [text], or null when it is missing or a blank raw message. */
    private fun sanitizedOrNull(text: UiText?): UiText? =
        text?.let(::sanitizeText)?.takeUnless { it is UiText.Raw && it.value.isBlank() }

    private fun keepPrivate(ipv4: String): String =
        if (PRIVATE_HINT.matches(ipv4)) ipv4 else REDACTED

    private fun isIpv4(s: String): Boolean {
        val parts = s.split('.')
        return parts.size == 4 && parts.all { p ->
            p.length in 1..3 && p.all(Char::isDigit) && p.toInt() <= 255
        }
    }

    private fun isHextet(s: String): Boolean =
        s.length in 1..4 && s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }

    /** Literal IPv6 check (no resolver involved): hextets, one "::", optional IPv4 tail. */
    private fun isIpv6(s: String): Boolean {
        if (s.count { it == ':' } < 2) return false
        var body = s
        var tailGroups = 0
        val lastColon = body.lastIndexOf(':')
        val tail = body.substring(lastColon + 1)
        if (tail.contains('.')) {
            if (!isIpv4(tail)) return false
            body = body.substring(0, lastColon)
            tailGroups = 2
            if (body.endsWith(':')) body += ":" // "::1.2.3.4" keeps its "::"
        }
        val first = body.indexOf("::")
        if (first != body.lastIndexOf("::")) return false
        if (first < 0) {
            val groups = body.split(':')
            return groups.size + tailGroups == 8 && groups.all(::isHextet)
        }
        val left = body.substring(0, first).let { if (it.isEmpty()) emptyList() else it.split(':') }
        val right = body.substring(first + 2).let { if (it.isEmpty()) emptyList() else it.split(':') }
        return (left + right).all(::isHextet) && left.size + right.size + tailGroups <= 7
    }

    fun diagnose(
        tunnelState: TunnelState,
        metrics: NetworkMetrics?,
        stage: SpeedTestStage,
        errorMessage: UiText?,
        viaGateway: Boolean,
        nowUnixSec: Long,
        stageDetail: UiText? = null
    ): List<TroubleshootFinding> {
        val findings = mutableListOf<TroubleshootFinding>()
        val msg = sanitizedOrNull(errorMessage)
        val detail = sanitizedOrNull(stageDetail)

        if (stage == SpeedTestStage.FAILED) {
            findings += TroubleshootFinding(
                FindingSeverity.ERROR,
                msg ?: uiText(R.string.speed_benchmark_incomplete)
            )
            if (detail != null) {
                findings += TroubleshootFinding(FindingSeverity.INFO, detail)
            }
        }

        if (viaGateway) {
            when {
                metrics == null -> findings += TroubleshootFinding(
                    FindingSeverity.WARNING,
                    uiText(R.string.speed_finding_no_telemetry)
                )
                // The state is a technical engine token, not translated.
                !metrics.isLiveRunning(nowUnixSec) -> findings += TroubleshootFinding(
                    FindingSeverity.ERROR,
                    uiText(R.string.speed_finding_health_not_live, metrics.state.ifBlank { "unknown" })
                )
                else -> {
                    if (metrics.discoStale) {
                        findings += TroubleshootFinding(
                            FindingSeverity.WARNING,
                            uiText(R.string.speed_finding_disco_stale)
                        )
                    }
                    when (metrics.transportType) {
                        TransportType.DERP_RELAY -> findings += TroubleshootFinding(
                            FindingSeverity.WARNING,
                            uiText(
                                R.string.speed_finding_derp,
                                (metrics.derpRegionCode ?: metrics.derpRegionId ?: "?").toString()
                            )
                        )
                        TransportType.UNKNOWN -> findings += TroubleshootFinding(
                            FindingSeverity.WARNING,
                            uiText(R.string.speed_finding_transport_unknown)
                        )
                        TransportType.DIRECT_P2P -> Unit
                    }
                    if (metrics.tcpOnly) {
                        findings += TroubleshootFinding(
                            FindingSeverity.WARNING,
                            uiText(R.string.speed_finding_tcp_only)
                        )
                    }
                    if (metrics.rttLatencyMs > 0 && metrics.rttLatencyMs >= 250) {
                        findings += TroubleshootFinding(
                            FindingSeverity.WARNING,
                            uiText(R.string.speed_finding_high_rtt, metrics.rttLatencyMs.toString())
                        )
                    }
                    val drops = metrics.dropCounters
                    if (drops.total > 0) {
                        findings += TroubleshootFinding(
                            FindingSeverity.WARNING,
                            uiText(
                                R.string.speed_finding_drops,
                                drops.malformedIp.toString(),
                                drops.mtuExceeded.toString(),
                                drops.queueExhaustion.toString(),
                                drops.policyRejections.toString(),
                                drops.linkQueueDrops.toString(),
                                drops.udpBufferDrops.toString()
                            )
                        )
                    }
                    if (metrics.egressAuditError != null) {
                        findings += TroubleshootFinding(
                            FindingSeverity.WARNING,
                            uiText(R.string.speed_finding_exit_audit_failed, sanitizeMessage(metrics.egressAuditError))
                        )
                    }
                    if (!metrics.ipv6Egress && stage == SpeedTestStage.FAILED) {
                        findings += TroubleshootFinding(
                            FindingSeverity.INFO,
                            uiText(R.string.speed_finding_ipv6_off)
                        )
                    }
                }
            }
        } else if (tunnelState != TunnelState.DISCONNECTED) {
            findings += TroubleshootFinding(
                FindingSeverity.WARNING,
                uiText(R.string.speed_finding_not_connected)
            )
        }

        if (stage == SpeedTestStage.FAILED && viaGateway) {
            findings += TroubleshootFinding(
                FindingSeverity.INFO,
                uiText(R.string.speed_finding_retest)
            )
        }

        return findings
    }
}
