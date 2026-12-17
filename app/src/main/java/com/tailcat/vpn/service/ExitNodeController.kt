package com.tailcat.vpn.service

import android.os.SystemClock
import com.tailcat.vpn.R
import com.tailcat.vpn.core.exitnode.ExitNodeStats
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.toUiText
import com.tailcat.vpn.ui.text.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ExitNodeEnd { STOPPED, EXPIRED, FAILED }

sealed interface ExitNodeUiState {
    /** Nothing shared. */
    data object Idle : ExitNodeUiState

    data object Starting : ExitNodeUiState

    /** [token] is a credential held in memory only; it is never persisted or logged. */
    data class Sharing(val token: String, val stats: ExitNodeStats) : ExitNodeUiState {
        override fun toString(): String = "Sharing(token=<redacted>, stats=$stats)"
    }

    /**
     * [message] is user-facing: one of this controller's resources, or the
     * native engine's raw error text.
     */
    data class Ended(val reason: ExitNodeEnd, val message: UiText) : ExitNodeUiState
}

/**
 * Lifecycle and policy for sharing this phone as an exit gateway.
 *
 * It owns nothing of the client tunnel. The only coupling is the interlock:
 * the two roles never run together, because with the client tunnel up the
 * node's own outbound dials would be captured by the VPN and loop back into
 * the phone. The interlock is a refusal on both sides ([start] here,
 * [startBlockReason] consulted by TunnelController), and [refresh] ends a
 * session if a race ever lets both run.
 *
 * Methods block on the native engine and must run off the main thread, except
 * [state] reads. There is no coroutine in here on purpose: callers drive
 * [refresh] on their own schedule, which also makes this testable directly.
 */
class ExitNodeController(
    private val engine: NativeExitNode,
    private val tunnelState: () -> TunnelState,
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
    private val monoSec: () -> Long = { SystemClock.elapsedRealtime() / 1_000L },
    private val interlockLock: Any = Any()
) {
    private val lock = Any()
    private var generation = 0L
    private var statsFailures = 0
    private var activeTtlSeconds: Long? = null
    private var startedMonoSec: Long = 0L
    // Number of native engine.stop() calls currently in flight. Kept > 0 until
    // stop returns so startBlockReason() keeps blocking VPN starts while the
    // native exitNodeClaim is still held.
    private var nativeStopsInFlight = 0

    private val _state = MutableStateFlow<ExitNodeUiState>(ExitNodeUiState.Idle)
    val state: StateFlow<ExitNodeUiState> = _state.asStateFlow()

    val availability: EngineAvailability get() = engine.availability

    /** True from the moment a start is accepted until the session ends. */
    val isActive: Boolean
        get() = _state.value.let { it is ExitNodeUiState.Starting || it is ExitNodeUiState.Sharing }

    /** For the client side of the interlock: why the VPN must not start now, or null. */
    fun startBlockReason(): UiText? = synchronized(lock) {
        when {
            isActive -> uiText(R.string.share_error_stop_sharing_first)
            nativeStopsInFlight > 0 -> uiText(R.string.share_error_still_stopping)
            else -> null
        }
    }

    /**
     * Starts a session. Returns a user-facing refusal (a resource, or the
     * engine's raw error text), or null once sharing is live. The token is then in [state].
     */
    fun start(config: ExitNodeConfig): UiText? {
        val gen: Long
        synchronized(interlockLock) {
            synchronized(lock) {
                if (!engine.availability.isAvailable) return engine.availability.message
                if (isActive) return uiText(R.string.share_error_already_active)
                // Order matters: claiming the slot first means a VPN start that
                // checks startBlockReason() after this point is refused.
                if (tunnelState() != TunnelState.DISCONNECTED) {
                    return uiText(R.string.share_error_disconnect_vpn_first)
                }
                gen = ++generation
                statsFailures = 0
                activeTtlSeconds = config.ttlSeconds
                startedMonoSec = monoSec()
                _state.value = ExitNodeUiState.Starting
            }
        }

        val token: String
        val stats: ExitNodeStats
        try {
            token = engine.start(config)
            stats = ExitNodeStats.parse(engine.statsJson())
        } catch (e: Exception) {
            val message = e.toUiText(R.string.share_error_start_failed)
            val shouldStop = synchronized(lock) {
                if (generation == gen) {
                    _state.value = ExitNodeUiState.Ended(ExitNodeEnd.FAILED, message)
                    nativeStopsInFlight++
                    true
                } else {
                    false
                }
            }
            if (shouldStop) runTrackedNativeStop()
            return message
        }

        val cancelled = synchronized(lock) {
            if (generation != gen) {
                // Stopped while starting: discard the session we just built.
                nativeStopsInFlight++
                true
            } else {
                _state.value = ExitNodeUiState.Sharing(token, stats)
                false
            }
        }
        if (cancelled) {
            runTrackedNativeStop()
            return uiText(R.string.share_error_cancelled)
        }
        return null
    }

    /** Polls the engine once. Called about once a second while sharing. */
    fun refresh() {
        val current = _state.value as? ExitNodeUiState.Sharing ?: return
        val stats = try {
            ExitNodeStats.parse(engine.statsJson())
        } catch (_: Exception) {
            // Never show stale numbers as live: after a few misses, say so.
            val failures = synchronized(lock) { ++statsFailures }
            if (failures >= MAX_STATS_FAILURES) {
                end(current, ExitNodeEnd.FAILED, uiText(R.string.share_ended_lost_contact))
            }
            return
        }
        synchronized(lock) { statsFailures = 0 }

        val ttl = synchronized(lock) { activeTtlSeconds }
        val startMono = synchronized(lock) { startedMonoSec }
        when {
            tunnelState() != TunnelState.DISCONNECTED ->
                end(current, ExitNodeEnd.STOPPED, uiText(R.string.share_ended_vpn_connected))
            stats.isExpired || (ttl != null && monoSec() - startMono >= ttl) ->
                end(current, ExitNodeEnd.EXPIRED, uiText(R.string.share_ended_expired))
            !stats.isRunning ->
                end(current, ExitNodeEnd.STOPPED, uiText(R.string.share_ended_stopped))
            else -> synchronized(lock) {
                // Only publish for the session we polled.
                if (_state.value === current) _state.value = current.copy(stats = stats)
            }
        }
    }

    /** Ends the session and discards its keys. Safe to call in any state. */
    fun stop() {
        synchronized(lock) {
            val wasActive = isActive
            generation++
            nativeStopsInFlight++
            if (wasActive) {
                _state.value = ExitNodeUiState.Ended(ExitNodeEnd.STOPPED, uiText(R.string.share_ended_stopped))
            }
        }
        // Outside the lock: native Close is bounded but not instant, and a
        // concurrent start() must be able to observe the new generation.
        runTrackedNativeStop()
    }

    internal fun currentGeneration(): Long = synchronized(lock) { generation }

    /** Stops only if [expectedGen] is still the active session generation. */
    internal fun stopIfGeneration(expectedGen: Long) {
        synchronized(lock) {
            if (generation != expectedGen) return
            val wasActive = isActive
            generation++
            nativeStopsInFlight++
            if (wasActive) {
                _state.value = ExitNodeUiState.Ended(ExitNodeEnd.STOPPED, uiText(R.string.share_ended_stopped))
            }
        }
        runTrackedNativeStop()
    }

    /**
     * Records a start that was refused before it began (the service uses this
     * so the user sees why) as an ended session. Does nothing if a session is
     * already in progress.
     */
    fun fail(message: UiText) {
        synchronized(lock) {
            if (_state.value is ExitNodeUiState.Idle || _state.value is ExitNodeUiState.Ended) {
                _state.value = ExitNodeUiState.Ended(ExitNodeEnd.FAILED, message)
            }
        }
    }

    /** Leaves the Ended screen. */
    fun acknowledgeEnded() {
        synchronized(lock) {
            if (_state.value is ExitNodeUiState.Ended) _state.value = ExitNodeUiState.Idle
        }
    }

    fun approve(deviceKey: String): UiText? = deviceAction { engine.approve(deviceKey) }
    fun deny(deviceKey: String): UiText? = deviceAction { engine.deny(deviceKey) }
    fun revoke(deviceKey: String): UiText? = deviceAction { engine.revoke(deviceKey) }

    private inline fun deviceAction(block: () -> Unit): UiText? {
        if (_state.value !is ExitNodeUiState.Sharing) return uiText(R.string.share_error_not_active)
        return try {
            block()
            refresh() // show the change now rather than on the next tick
            null
        } catch (e: Exception) {
            e.toUiText(R.string.common_request_failed)
        }
    }

    private fun end(from: ExitNodeUiState.Sharing, reason: ExitNodeEnd, message: UiText) {
        val ended = synchronized(lock) {
            if (_state.value !== from) {
                false
            } else {
                generation++
                nativeStopsInFlight++
                _state.value = ExitNodeUiState.Ended(reason, message)
                true
            }
        }
        if (ended) runTrackedNativeStop()
    }

    private fun runTrackedNativeStop() {
        try {
            runCatching { engine.stop() }
        } finally {
            synchronized(lock) { nativeStopsInFlight-- }
        }
    }

    private companion object {
        const val MAX_STATS_FAILURES = 3
    }
}
