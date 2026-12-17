package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.core.exitnode.ExitNodeStats
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitNodeControllerTest {

    private class FakeExitNode(
        override var availability: EngineAvailability = EngineAvailability(true, UiText.Raw("ok"))
    ) : NativeExitNode {
        var state = "RUNNING"
        /** 0 is how the engine reports a session with no time limit. */
        var expires = NOW + 3600
        var startError: String? = null
        var statsError = false
        var starts = 0
        var stops = 0
        val approved = mutableListOf<String>()
        val denied = mutableListOf<String>()
        val revoked = mutableListOf<String>()
        var token = "tcFAKE"

        override fun start(config: ExitNodeConfig): String {
            starts++
            startError?.let { throw IllegalStateException(it) }
            return token
        }

        override fun statsJson(): String {
            if (statsError) throw IllegalStateException("engine gone")
            return JSONObject()
                .put("schema", 1).put("state", state).put("admission", "approval")
                .put("startedUnixSec", NOW).put("expiresUnixSec", expires)
                .put("activeTcp", 0).put("activeUdp", 0).put("totalTcp", 0).put("totalUdp", 0)
                .put("bytesFromGuests", 0).put("bytesToGuests", 0)
                .put("policyRejections", 0).put("capRejections", 0).put("dialFailures", 0)
                .put("pending", JSONArray()).put("guests", JSONArray())
                .toString()
        }

        override fun approve(deviceKey: String) { approved += deviceKey }
        override fun deny(deviceKey: String) { denied += deviceKey }
        override fun revoke(deviceKey: String): Boolean { revoked += deviceKey; return true }
        override fun stop() { stops++ }
    }

    private var tunnel = TunnelState.DISCONNECTED
    private var now = NOW
    private var mono = 0L
    private val engine = FakeExitNode()
    private val controller = ExitNodeController(engine, { tunnel }, { now }, { mono })
    private val config = ExitNodeConfig(ttlSeconds = 3600)

    private fun sharing() = controller.state.value as ExitNodeUiState.Sharing

    // ---- the interlock ----

    @Test
    fun refusesToStartWhileTheVpnIsUp() {
        for (state in TunnelState.entries.filter { it != TunnelState.DISCONNECTED }) {
            tunnel = state
            val refusal = controller.start(config)
            assertEquals("started while VPN was $state", uiText(R.string.share_error_disconnect_vpn_first), refusal)
            assertEquals(ExitNodeUiState.Idle, controller.state.value)
        }
        assertEquals("the engine must not be touched on a refusal", 0, engine.starts)
    }

    @Test
    fun theVpnIsBlockedWhileSharing() {
        assertNull("nothing shared yet", controller.startBlockReason())
        assertNull(controller.start(config))
        assertEquals(uiText(R.string.share_error_stop_sharing_first), controller.startBlockReason())
        controller.stop()
        assertNull("a stopped session releases the VPN", controller.startBlockReason())
    }

    @Test
    fun aRaceThatLetsBothRunEndsSharing() {
        assertNull(controller.start(config))
        tunnel = TunnelState.CONNECTING // the VPN got in anyway
        controller.refresh()

        val ended = controller.state.value as ExitNodeUiState.Ended
        assertEquals(ExitNodeEnd.STOPPED, ended.reason)
        assertEquals(uiText(R.string.share_ended_vpn_connected), ended.message)
        assertEquals("the native session must be torn down", 1, engine.stops)
    }

    // ---- start ----

    @Test
    fun startPublishesTheTokenAndStats() {
        assertNull(controller.start(config))
        assertEquals("tcFAKE", sharing().token)
        assertTrue(sharing().stats.isRunning)
        assertTrue(controller.isActive)
    }

    @Test
    fun aSecondStartIsRefused() {
        assertNull(controller.start(config))
        assertEquals(uiText(R.string.share_error_already_active), controller.start(config))
        assertEquals(1, engine.starts)
    }

    @Test
    fun anUnavailableEngineIsReportedNotAttempted() {
        val unavailable = ExitNodeController(UnavailableExitNode, { tunnel })
        val refusal = unavailable.start(config)
        assertEquals(UnavailableExitNode.availability.message, refusal)
        assertEquals(uiText(R.string.share_engine_not_included_sentence), refusal)
        assertEquals(ExitNodeUiState.Idle, unavailable.state.value)
    }

    @Test
    fun aFailedStartEndsFailedAndCleansUp() {
        engine.startError = "no relay reachable"
        // Engine errors are shown as the engine wrote them.
        assertEquals(UiText.Raw("no relay reachable"), controller.start(config))
        val ended = controller.state.value as ExitNodeUiState.Ended
        assertEquals(ExitNodeEnd.FAILED, ended.reason)
        assertEquals(UiText.Raw("no relay reachable"), ended.message)
        assertFalse(controller.isActive)
        assertTrue("a half-started engine must be stopped", engine.stops >= 1)
        // And it is startable again after acknowledging.
        controller.acknowledgeEnded()
        engine.startError = null
        assertNull(controller.start(config))
    }

    @Test
    fun aStartFailureWithoutAMessageFallsBackToOurOwn() {
        engine.startError = " "
        assertEquals(uiText(R.string.share_error_start_failed), controller.start(config))
        assertEquals(
            uiText(R.string.share_error_start_failed),
            (controller.state.value as ExitNodeUiState.Ended).message
        )
    }

    // ---- polling ----

    @Test
    fun expiryEndsSharingEvenIfTheEngineHasNotSaidSo() {
        assertNull(controller.start(config))
        // Forward wall-clock jump must not falsely expire a live session.
        now = engine.expires + 100
        controller.refresh()
        assertTrue(controller.isActive)
        // Advancing monotonic uptime past TTL ends sharing.
        mono = config.ttlSeconds!!
        controller.refresh()
        val ended = controller.state.value as ExitNodeUiState.Ended
        assertEquals(ExitNodeEnd.EXPIRED, ended.reason)
        assertEquals(uiText(R.string.share_ended_expired), ended.message)
        assertEquals(1, engine.stops)
    }

    @Test
    fun aShareWithoutATimeLimitIsNeverExpiredByTheClock() {
        engine.expires = 0
        assertNull(controller.start(ExitNodeConfig(null)))
        assertNull(sharing().stats.expiresUnixSec)
        now += 365L * 24 * 3600
        mono += 365L * 24 * 3600
        controller.refresh()
        assertTrue("a year later it is still sharing", controller.isActive)
        assertEquals(0, engine.stops)
        // The engine can still end it, and Stop still does.
        controller.stop()
        val ended = controller.state.value as ExitNodeUiState.Ended
        assertEquals(ExitNodeEnd.STOPPED, ended.reason)
        assertEquals(uiText(R.string.share_ended_stopped), ended.message)
    }

    @Test
    fun anEngineThatStoppedItselfEndsSharing() {
        assertNull(controller.start(config))
        engine.state = ExitNodeStats.STATE_EXPIRED
        controller.refresh()
        assertEquals(ExitNodeEnd.EXPIRED, (controller.state.value as ExitNodeUiState.Ended).reason)
    }

    @Test
    fun statsFailuresAreToleratedThenEndSharing() {
        assertNull(controller.start(config))
        val before = sharing().stats
        engine.statsError = true

        controller.refresh()
        controller.refresh()
        assertEquals("two misses keep the last known good view", before, sharing().stats)

        controller.refresh()
        val ended = controller.state.value as ExitNodeUiState.Ended
        assertEquals(ExitNodeEnd.FAILED, ended.reason)
        assertEquals(uiText(R.string.share_ended_lost_contact), ended.message)
        assertEquals(1, engine.stops)
    }

    @Test
    fun aSuccessfulPollResetsTheFailureCount() {
        assertNull(controller.start(config))
        engine.statsError = true
        controller.refresh(); controller.refresh()
        engine.statsError = false
        controller.refresh()
        engine.statsError = true
        controller.refresh(); controller.refresh()
        assertTrue("two more misses after a success must not end the session", controller.isActive)
    }

    @Test
    fun refreshWhenIdleDoesNothing() {
        controller.refresh()
        assertEquals(ExitNodeUiState.Idle, controller.state.value)
        assertEquals(0, engine.stops)
    }

    // ---- stop and device actions ----

    @Test
    fun stopIsIdempotentAndAlwaysReachesTheEngine() {
        assertNull(controller.start(config))
        controller.stop()
        controller.stop()
        assertEquals(ExitNodeEnd.STOPPED, (controller.state.value as ExitNodeUiState.Ended).reason)
        assertTrue(engine.stops >= 2)
    }

    @Test
    fun stopWhenIdleStillStopsTheEngine() {
        controller.stop()
        assertEquals(ExitNodeUiState.Idle, controller.state.value)
        assertEquals("a stuck native session must be stoppable from Idle", 1, engine.stops)
    }

    @Test
    fun deviceActionsReachTheEngineOnlyWhileSharing() {
        assertEquals(uiText(R.string.share_error_not_active), controller.approve("nodekey:aa"))
        assertTrue(engine.approved.isEmpty())

        assertNull(controller.start(config))
        assertNull(controller.approve("nodekey:aa"))
        assertNull(controller.deny("nodekey:bb"))
        assertNull(controller.revoke("nodekey:cc"))
        assertEquals(listOf("nodekey:aa"), engine.approved)
        assertEquals(listOf("nodekey:bb"), engine.denied)
        assertEquals(listOf("nodekey:cc"), engine.revoked)
    }

    @Test
    fun aDeviceActionFailureIsReportedNotThrown() {
        val failing = object : NativeExitNode by engine {
            override fun approve(deviceKey: String) = throw IllegalStateException("session is over")
        }
        val c = ExitNodeController(failing, { tunnel }, { now }, { mono })
        assertNull(c.start(config))
        assertEquals(UiText.Raw("session is over"), c.approve("nodekey:aa"))
    }

    @Test
    fun aDeviceActionFailureWithoutAMessageSaysTheRequestFailed() {
        val failing = object : NativeExitNode by engine {
            override fun deny(deviceKey: String) = throw IllegalStateException()
        }
        val c = ExitNodeController(failing, { tunnel }, { now }, { mono })
        assertNull(c.start(config))
        assertEquals(uiText(R.string.common_request_failed), c.deny("nodekey:aa"))
    }

    @Test
    fun sharingToStringRedactsToken() {
        assertNull(controller.start(config))
        val text = sharing().toString()
        assertFalse("Sharing.toString leaked the token: $text", text.contains("tcFAKE"))
        assertTrue(text.contains("<redacted>"))
    }

    @Test
    fun startBlockReasonStaysActiveUntilNativeStopReturns() {
        val stopEntered = CountDownLatch(1)
        val allowStopFinish = CountDownLatch(1)
        val blocking = object : NativeExitNode by engine {
            override fun stop() {
                stopEntered.countDown()
                allowStopFinish.await(5, TimeUnit.SECONDS)
                engine.stop()
            }
        }
        val c = ExitNodeController(blocking, { tunnel }, { now }, { mono })
        assertNull(c.start(config))
        assertNotNull(c.startBlockReason())

        val t = Thread { c.stop() }
        t.start()
        assertTrue(stopEntered.await(5, TimeUnit.SECONDS))
        assertTrue("UI already moved to Ended while native stop runs", c.state.value is ExitNodeUiState.Ended)
        assertEquals(
            "VPN start blocker must stay active until native stop returns",
            uiText(R.string.share_error_still_stopping),
            c.startBlockReason()
        )

        allowStopFinish.countDown()
        t.join(5_000)
        assertNull("VPN start blocker must lift once native stop returns", c.startBlockReason())
    }

    @Test
    fun wakeLockReleaseAllowsStopGenerationAndBlocksSupersededGeneration() {
        // start acquired at gen 1, stopSharing bumped startGeneration to 2 -> must release.
        assertTrue(ExitNodeService.shouldReleaseWakeLock(releaseGeneration = 2L, acquiredGeneration = 1L))
        // Normal expiry/failure finishes at gen 1 -> must release.
        assertTrue(ExitNodeService.shouldReleaseWakeLock(releaseGeneration = 1L, acquiredGeneration = 1L))
        // Unconditional release (onDestroy) -> must release.
        assertTrue(ExitNodeService.shouldReleaseWakeLock(releaseGeneration = null, acquiredGeneration = 5L))
        // A newer start acquired gen 3 while an old stop at gen 2 finishes -> must NOT release.
        assertFalse(ExitNodeService.shouldReleaseWakeLock(releaseGeneration = 2L, acquiredGeneration = 3L))
    }

    @Test
    fun aRefusalMadeBeforeStartIsShownAsAnEndedSession() {
        controller.fail(uiText(R.string.share_error_disconnect_vpn_first))
        val ended = controller.state.value as ExitNodeUiState.Ended
        assertEquals(ExitNodeEnd.FAILED, ended.reason)
        assertEquals(uiText(R.string.share_error_disconnect_vpn_first), ended.message)
        assertFalse("a refusal must not look like a live session", controller.isActive)
    }

    @Test
    fun failNeverOverwritesALiveSession() {
        assertNull(controller.start(config))
        controller.fail(UiText.Raw("late refusal"))
        assertTrue(controller.state.value is ExitNodeUiState.Sharing)
    }

    @Test
    fun configRejectsOutOfRangeDurations() {
        for (bad in listOf(0L, -1L, ExitNodeConfig.MAX_TTL_SECONDS + 1)) {
            val error = runCatching { ExitNodeConfig(bad) }.exceptionOrNull()
            assertTrue("ttl $bad accepted", error is IllegalArgumentException)
            assertEquals(
                uiText(R.string.share_config_error_ttl_range),
                (error as InvalidExitNodeConfigException).text
            )
        }
        ExitNodeConfig(ExitNodeConfig.MAX_TTL_SECONDS)
    }

    private companion object {
        const val NOW = 1_800_000_000L
    }
}
