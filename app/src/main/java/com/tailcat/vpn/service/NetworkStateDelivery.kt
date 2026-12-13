package com.tailcat.vpn.service

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * The one path for handing Android's network state to the engine. Every
 * delivery reads the current [snapshot] while holding the lock, so a delivery
 * never carries older state than the one before it, whichever thread runs it.
 */
class NetworkStateDelivery(
    private val snapshot: () -> String,
    private val deliver: (String) -> Unit,
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()

    // Conflated: the consumer reads the state itself, so one pending signal is enough.
    private val changes = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch(dispatcher) {
            for (change in changes) runCatching { deliverNow() }
        }
    }

    /** The network changed. Never blocks, so a NetworkCallback thread can call it. */
    fun onChanged() {
        changes.trySend(Unit)
    }

    /**
     * Delivers the current state before returning. [decorate] adds the
     * session's settings, which the engine keeps across later plain deliveries.
     */
    fun deliverNow(decorate: (String) -> String = { it }) {
        synchronized(lock) { deliver(decorate(snapshot())) }
    }
}
