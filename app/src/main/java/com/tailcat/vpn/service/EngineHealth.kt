package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText

object EngineHealth {
    /**
     * Consecutive HealthStale poll observations required before teardown.
     * PumpFailed and GatewayLost still tear down on the first observation.
     * With a 1s metrics poll, three stale polls after the freshness window
     * already expired avoids single-sample flaps without hiding a dead engine.
     */
    const val STALE_TEARDOWN_POLLS: Int = 3

    /**
     * Seconds without any gateway reply (DiscoPing every ~5 s, 2 s timeout)
     * after which a running session counts as lost and is reconnected. A
     * healthy relayed session answers DiscoPing, so this needs about 12
     * consecutive failures.
     */
    const val GATEWAY_LOSS_SEC: Long = 60L

    /** Machine-readable reason a live tunnel must be torn down. */
    sealed interface TeardownReason {
        /** No teardown required. */
        data object Healthy : TeardownReason

        /** Native engine entered FAILED (a required packet pump exited). */
        data class PumpFailed(val detail: String?) : TeardownReason

        /** No fresh native health heartbeat within the live window. */
        data class HealthStale(val ageSec: Long, val state: String) : TeardownReason

        /** Pumps are alive but the gateway has not answered for [ageSec]. */
        data class GatewayLost(val ageSec: Long) : TeardownReason
    }

    fun shouldConnect(metrics: NetworkMetrics, nowUnixSec: Long): Boolean {
        if (metrics.transportType == TransportType.UNKNOWN) return false
        return metrics.isLiveRunning(nowUnixSec)
    }

    /**
     * Whether a HealthStale observation should tear down after
     * [consecutiveStalePolls] inclusive counts (1 = this poll).
     */
    fun stalePollsRequireTeardown(consecutiveStalePolls: Int): Boolean =
        consecutiveStalePolls >= STALE_TEARDOWN_POLLS

    /**
     * Next consecutive HealthStale counter given this poll's [reason].
     * Non-stale reasons reset the counter to 0 (caller still applies
     * immediate teardown for PumpFailed / GatewayLost).
     */
    fun nextStalePollCount(reason: TeardownReason, consecutiveStalePolls: Int): Int =
        if (reason is TeardownReason.HealthStale) consecutiveStalePolls + 1 else 0

    /**
     * When the device last regained a validated network, given this poll:
     * null while it has none.
     */
    fun nextOnlineSince(previous: Long?, online: Boolean, nowUnixSec: Long): Long? =
        if (online) previous ?: nowUnixSec else null

    /**
     * [onlineSinceUnixSec] is when the device last regained a validated
     * network, or null while it has none. Gateway silence is expected without
     * one, and tearing the session down would drop the TUN and leave apps on
     * the bare network when it returns, so the TUN stays up and blackholes.
     * Once the network is back, silence counts from that moment.
     */
    fun teardownReason(
        metrics: NetworkMetrics,
        nowUnixSec: Long,
        onlineSinceUnixSec: Long? = 0L
    ): TeardownReason {
        if (metrics.state == "FAILED") {
            return TeardownReason.PumpFailed(metrics.egressAuditError)
        }
        if (!metrics.isLiveRunning(nowUnixSec)) {
            val age = (nowUnixSec - metrics.healthUnixSec).coerceAtLeast(0L)
            return TeardownReason.HealthStale(ageSec = age, state = metrics.state.ifBlank { "?" })
        }
        if (onlineSinceUnixSec != null && metrics.discoStale && metrics.lastDiscoOkUnixSec > 0L) {
            val silentSec = nowUnixSec - maxOf(metrics.lastDiscoOkUnixSec, onlineSinceUnixSec)
            if (silentSec >= GATEWAY_LOSS_SEC) {
                return TeardownReason.GatewayLost(ageSec = silentSec)
            }
        }
        return TeardownReason.Healthy
    }

    /**
     * Short user-facing cause for a teardown reason (no raw telemetry). The
     * engine detail and state stay untranslated; ages keep Latin digits.
     */
    fun shortCause(reason: TeardownReason): UiText = when (reason) {
        TeardownReason.Healthy -> uiText(R.string.vpn_cause_healthy)
        is TeardownReason.PumpFailed ->
            if (reason.detail.isNullOrBlank()) uiText(R.string.vpn_cause_pump_failed)
            else uiText(R.string.vpn_cause_pump_failed_detail, reason.detail)
        is TeardownReason.HealthStale ->
            uiText(R.string.vpn_cause_health_stale, reason.ageSec.toString(), reason.state)
        is TeardownReason.GatewayLost -> uiText(R.string.vpn_cause_gateway_lost, reason.ageSec.toString())
    }
}
