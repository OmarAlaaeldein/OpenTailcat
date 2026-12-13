package com.tailcat.vpn.service

import com.tailcat.vpn.core.NetworkType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartRetryTest {

    @Test
    fun backsOffToCap() {
        assertEquals(2_000L, StartRetry.delayMs(1))
        assertEquals(4_000L, StartRetry.delayMs(2))
        assertEquals(8_000L, StartRetry.delayMs(3))
        assertEquals(16_000L, StartRetry.delayMs(4))
        // Pin the cap itself: comparing against StartRetry.MAX_DELAY_MS would
        // stay green if a changed constant made retries hammer the engine.
        assertEquals(30_000L, StartRetry.delayMs(5))
        assertEquals(30_000L, StartRetry.delayMs(10_000))
        assertEquals(2_000L, StartRetry.delayMs(0))
    }

    @Test
    fun tokenAndEngineErrorsArePermanent() {
        assertTrue(StartRetry.isPermanentEngineError("token rejected: token has expired"))
        assertTrue(
            StartRetry.isPermanentEngineError(
                "token classification LEGACY cannot be used for connection: reissue"
            )
        )
        assertTrue(StartRetry.isPermanentEngineError("VPN engine is missing prepare"))
        assertTrue(StartRetry.isPermanentEngineError("exit node is active"))
    }

    @Test
    fun backoffEndsWhenANetworkReturns() = runBlocking {
        val network = MutableStateFlow(NetworkType.NONE)
        val wait = launch { StartRetry.backoff(60_000, network, onlineAtAttempt = false) }
        delay(50)
        assertTrue(wait.isActive)
        network.value = NetworkType.CELLULAR
        withTimeout(5_000) { wait.join() }
    }

    @Test
    fun backoffEndsWhenTheNetworkDropsAndReturnsDuringIt() = runBlocking {
        val network = MutableStateFlow(NetworkType.WIFI)
        val wait = launch { StartRetry.backoff(60_000, network, onlineAtAttempt = true) }
        delay(50)
        network.value = NetworkType.NONE
        delay(50)
        assertTrue(wait.isActive)
        network.value = NetworkType.WIFI
        withTimeout(5_000) { wait.join() }
    }

    @Test
    fun backoffEndsAtOnceWhenTheNetworkReturnedDuringTheAttempt() = runBlocking {
        withTimeout(5_000) {
            StartRetry.backoff(60_000, MutableStateFlow(NetworkType.WIFI), onlineAtAttempt = false)
        }
    }

    @Test
    fun aNetworkThatStayedUpDoesNotShortenTheBackoff() = runBlocking {
        val started = System.nanoTime()
        StartRetry.backoff(300, MutableStateFlow(NetworkType.WIFI), onlineAtAttempt = true)
        assertTrue((System.nanoTime() - started) / 1_000_000 >= 250)
    }

    @Test
    fun disconnectStillCancelsTheBackoff() = runBlocking {
        val wait = launch { StartRetry.backoff(60_000, MutableStateFlow(NetworkType.NONE), false) }
        delay(50)
        wait.cancel()
        withTimeout(5_000) { wait.join() }
        assertTrue(wait.isCancelled)
    }

    @Test
    fun networkErrorsAreRetried() {
        assertFalse(StartRetry.isPermanentEngineError(null))
        assertFalse(StartRetry.isPermanentEngineError("gateway handshake timed out"))
        assertFalse(StartRetry.isPermanentEngineError("VPN engine did not become live after attach"))
        assertFalse(StartRetry.isPermanentEngineError("dial tcp: network is unreachable"))
    }
}
