package com.tailcat.vpn.service

import com.tailcat.vpn.core.NetworkType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Retry policy for VPN starts that were not requested from the UI
 * (Always-on, sticky restarts, and process-restart restores). Those starts
 * often run before the network is usable, so a failed handshake is retried
 * with backoff while the user still wants the VPN.
 */
object StartRetry {

    private const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    /** 2 s, 4 s, 8 s, 16 s, then 30 s for every later attempt. */
    fun delayMs(attempt: Int): Long {
        var delay = BASE_DELAY_MS
        repeat((attempt - 1).coerceAtLeast(0)) {
            if (delay >= MAX_DELAY_MS) return MAX_DELAY_MS
            delay *= 2
        }
        return delay.coerceAtMost(MAX_DELAY_MS)
    }

    /**
     * Waits [waitMs] before the next attempt, or less when a validated network
     * returns: there is no TUN between attempts, so apps use the bare network
     * until a retry connects. [onlineAtAttempt] is whether there was a network
     * when the failed attempt began.
     */
    suspend fun backoff(waitMs: Long, network: Flow<NetworkType>, onlineAtAttempt: Boolean) {
        var wasOffline = !onlineAtAttempt
        withTimeoutOrNull(waitMs) {
            network.first { type ->
                if (type == NetworkType.NONE) wasOffline = true
                wasOffline && type != NetworkType.NONE
            }
        }
    }

    /**
     * Engine errors that no retry can fix. Prefixes match the native
     * `Prepare` errors in core-engine/lifecycle.go and the Kotlin engine
     * loader in [TunnelEngine].
     */
    fun isPermanentEngineError(message: String?): Boolean {
        if (message == null) return false
        return PERMANENT_PREFIXES.any { message.startsWith(it) }
    }

    private val PERMANENT_PREFIXES = listOf(
        "token rejected",
        "token classification",
        "VPN engine is missing",
        "exit node is active"
    )
}

/** A start failure caused by configuration or consent, not the network. */
class PermanentStartFailure(message: String) : IllegalStateException(message)
