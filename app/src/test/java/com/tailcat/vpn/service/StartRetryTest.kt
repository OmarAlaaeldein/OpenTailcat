package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.core.NetworkType
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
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

    @Test
    fun appFailuresShowTheirOwnTextAndEngineErrorsStayRaw() {
        val dns = uiText(R.string.vpn_invalid_dns_resolver, UiText.Raw("bad"))
        assertEquals(
            dns,
            PermanentStartFailure("Invalid DNS resolver in the profile", dns)
                .userFacingText(R.string.vpn_engine_failed_to_start)
        )
        assertEquals(
            UiText.Raw("consent revoked"),
            PermanentStartFailure("consent revoked").userFacingText(R.string.vpn_engine_failed_to_start)
        )
        val missing = uiText(R.string.vpn_engine_missing_call, "prepare")
        assertEquals(
            missing,
            EngineException("VPN engine is missing prepare", missing).userFacingText(R.string.vpn_engine_failed_to_start)
        )
        val unreadable = uiText(R.string.vpn_country_filter_unreadable)
        assertEquals(unreadable, UiTextException(unreadable).userFacingText(R.string.vpn_engine_failed_to_start))
        // Go engine text is shown as is; no message at all falls back.
        assertEquals(
            UiText.Raw("gateway handshake timed out"),
            IllegalStateException("gateway handshake timed out").userFacingText(R.string.vpn_engine_failed_to_start)
        )
        assertEquals(
            uiText(R.string.vpn_engine_failed_to_start),
            IllegalStateException().userFacingText(R.string.vpn_engine_failed_to_start)
        )
    }

    @Test
    fun permanenceIsDecidedOnTheEnglishMessageNotTheUserText() {
        // EngineException keeps the English message the prefixes match.
        val missing = EngineException("VPN engine is missing prepare", uiText(R.string.vpn_engine_missing_call, "prepare"))
        assertTrue(StartRetry.isPermanentEngineError(missing.message))
    }
}
