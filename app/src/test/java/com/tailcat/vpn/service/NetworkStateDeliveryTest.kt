package com.tailcat.vpn.service

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkStateDeliveryTest {

    private val scope = CoroutineScope(SupervisorJob())

    @After
    fun stopConsumer() {
        scope.cancel()
    }

    @Test
    fun aDeliveryNeverCarriesOlderStateThanTheOneBefore() {
        val state = AtomicInteger(1)
        val delivered = Collections.synchronizedList(mutableListOf<Int>())
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val newestDelivered = CountDownLatch(1)
        val delivery = NetworkStateDelivery(
            snapshot = { state.get().toString() },
            deliver = {
                if (firstEntered.count > 0) {
                    firstEntered.countDown()
                    releaseFirst.await(5, TimeUnit.SECONDS)
                }
                delivered.add(it.toInt())
                if (it == "3") newestDelivered.countDown()
            },
            scope = scope
        )

        delivery.onChanged()
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS))
        // While state 1 is still inside the engine the network changes twice
        // and a starting session delivers on its own thread.
        state.set(2)
        val direct = thread { delivery.deliverNow() }
        state.set(3)
        delivery.onChanged()
        releaseFirst.countDown()
        direct.join(5_000)
        assertTrue(newestDelivered.await(5, TimeUnit.SECONDS))

        val order = synchronized(delivered) { delivered.toList() }
        assertEquals(order.sorted(), order)
        assertEquals(3, order.last())
    }

    @Test
    fun directDeliveryDecoratesTheCurrentSnapshot() {
        val delivered = mutableListOf<String>()
        var state = "old"
        val delivery = NetworkStateDelivery({ state }, { delivered.add(it) }, scope)

        state = "new"
        delivery.deliverNow { "$it+session" }

        assertEquals(listOf("new+session"), delivered)
    }
}
