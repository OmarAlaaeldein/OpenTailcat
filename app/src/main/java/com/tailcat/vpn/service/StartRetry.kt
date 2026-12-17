package com.tailcat.vpn.service

import androidx.annotation.StringRes
import com.tailcat.vpn.core.NetworkType
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.toUiText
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
     * loader in [TunnelEngine]. Always pass the raw exception message (Go
     * text, or the English message of an [EngineException]), never text
     * that was translated for the user.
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

/**
 * A start failure caused by configuration or consent, not the network.
 * [message] is for logs and tests; [text] is what the user sees. The
 * single-argument form shows [message] as is.
 */
class PermanentStartFailure(
    message: String,
    val text: UiText = UiText.Raw(message)
) : IllegalStateException(message) {
    /** For failures that only have user text; [message] is then its debug form. */
    constructor(text: UiText) : this(text.toString(), text)
}

/**
 * The text to show for a failed start or engine call. Failures raised by this
 * app ([PermanentStartFailure], [EngineException], [com.tailcat.vpn.ui.text.UiTextException])
 * carry translated text; engine (Go) and platform errors are shown raw, and
 * [fallback] is used when there is no message at all.
 */
fun Throwable.userFacingText(@StringRes fallback: Int): UiText = when (this) {
    is PermanentStartFailure -> text
    is EngineException -> text
    else -> toUiText(fallback)
}
