package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.DropCounters
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TransportType
import com.tailcat.vpn.ui.text.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineHealthTest {

    private fun metrics(
        state: String = "RUNNING",
        transport: TransportType = TransportType.DERP_RELAY,
        healthUnixSec: Long = 1_000L,
        egressErr: String? = null
    ) = NetworkMetrics(
        state = state,
        transportType = transport,
        healthUnixSec = healthUnixSec,
        egressAuditError = egressErr,
        dropCounters = DropCounters()
    )

    @Test
    fun healthyRunningIsNotTornDown() {
        val m = metrics(healthUnixSec = 1_000L)
        assertEquals(EngineHealth.TeardownReason.Healthy, EngineHealth.teardownReason(m, 1_002L))
        assertTrue(EngineHealth.shouldConnect(m, 1_002L))
    }

    @Test
    fun failedStateReportsPumpFailure() {
        val m = metrics(state = "FAILED", egressErr = "gVisor output pump exited")
        val reason = EngineHealth.teardownReason(m, 1_002L)
        assertTrue(reason is EngineHealth.TeardownReason.PumpFailed)
        assertEquals("gVisor output pump exited", (reason as EngineHealth.TeardownReason.PumpFailed).detail)
        // "engine packet pump failed: gVisor output pump exited"
        assertEquals(
            uiText(R.string.vpn_cause_pump_failed_detail, "gVisor output pump exited"),
            EngineHealth.shortCause(reason)
        )
    }

    @Test
    fun staleHealthReportsAgeAndState() {
        val m = metrics(healthUnixSec = 900L)
        val reason = EngineHealth.teardownReason(m, 1_000L)
        assertTrue(reason is EngineHealth.TeardownReason.HealthStale)
        val stale = reason as EngineHealth.TeardownReason.HealthStale
        assertEquals(100L, stale.ageSec)
        assertEquals("RUNNING", stale.state)
        // "no fresh engine health for 100s (state RUNNING)"
        assertEquals(uiText(R.string.vpn_cause_health_stale, "100", "RUNNING"), EngineHealth.shortCause(reason))
    }

    @Test
    fun shortCauseNeverBlank() {
        // Every reason names a cause; a pump failure without detail uses the bare sentence.
        val expected = mapOf(
            EngineHealth.TeardownReason.Healthy to uiText(R.string.vpn_cause_healthy),
            EngineHealth.TeardownReason.PumpFailed(null) to uiText(R.string.vpn_cause_pump_failed),
            EngineHealth.TeardownReason.PumpFailed(" ") to uiText(R.string.vpn_cause_pump_failed),
            EngineHealth.TeardownReason.PumpFailed("boom") to uiText(R.string.vpn_cause_pump_failed_detail, "boom"),
            EngineHealth.TeardownReason.HealthStale(7L, "PREPARED") to
                uiText(R.string.vpn_cause_health_stale, "7", "PREPARED")
        )
        for ((reason, text) in expected) {
            assertEquals(reason.toString(), text, EngineHealth.shortCause(reason))
        }
    }

    @Test
    fun sixSecondGapStillLiveUnderDefaultWindow() {
        // Regression: banner "no fresh engine health for 6s" used to tear down
        // because maxAgeSec was 5. Transport still live => must remain Healthy.
        val m = metrics(healthUnixSec = 1_000L)
        assertEquals(EngineHealth.TeardownReason.Healthy, EngineHealth.teardownReason(m, 1_006L))
        assertTrue(EngineHealth.shouldConnect(m, 1_006L))
    }

    @Test
    fun healthBeyondWindowIsStaleButNeedsConsecutivePolls() {
        val m = metrics(healthUnixSec = 1_000L)
        val now = 1_000L + NetworkMetrics.DEFAULT_HEALTH_MAX_AGE_SEC + 1L
        val reason = EngineHealth.teardownReason(m, now)
        assertTrue(reason is EngineHealth.TeardownReason.HealthStale)
        assertFalse(EngineHealth.stalePollsRequireTeardown(1))
        assertFalse(EngineHealth.stalePollsRequireTeardown(2))
        assertTrue(EngineHealth.stalePollsRequireTeardown(3))
        assertTrue(EngineHealth.stalePollsRequireTeardown(EngineHealth.STALE_TEARDOWN_POLLS))
    }

    @Test
    fun nextStalePollCountIncrementsOnlyForHealthStale() {
        assertEquals(1, EngineHealth.nextStalePollCount(EngineHealth.TeardownReason.HealthStale(6L, "RUNNING"), 0))
        assertEquals(3, EngineHealth.nextStalePollCount(EngineHealth.TeardownReason.HealthStale(6L, "RUNNING"), 2))
        assertEquals(0, EngineHealth.nextStalePollCount(EngineHealth.TeardownReason.Healthy, 2))
        assertEquals(0, EngineHealth.nextStalePollCount(EngineHealth.TeardownReason.PumpFailed("x"), 2))
    }

    @Test
    fun pumpFailureStillImmediateRegardlessOfStaleCounter() {
        val m = metrics(state = "FAILED", egressErr = "gVisor output pump exited")
        val reason = EngineHealth.teardownReason(m, 1_002L)
        assertTrue(reason is EngineHealth.TeardownReason.PumpFailed)
        // Immediate path: caller tears down without waiting for stale polls.
        assertEquals(0, EngineHealth.nextStalePollCount(reason, 2))
    }

    @Test
    fun silentGatewayIsLostAfterThreshold() {
        val base = metrics(healthUnixSec = 1_000L)
        val silent = base.copy(discoStale = true, lastDiscoOkUnixSec = 1_000L - EngineHealth.GATEWAY_LOSS_SEC)
        val reason = EngineHealth.teardownReason(silent, 1_000L)
        assertEquals(EngineHealth.TeardownReason.GatewayLost(EngineHealth.GATEWAY_LOSS_SEC), reason)
        // "gateway not responding for 60s"
        assertEquals(
            uiText(R.string.vpn_cause_gateway_lost, EngineHealth.GATEWAY_LOSS_SEC.toString()),
            EngineHealth.shortCause(reason)
        )
        assertEquals(0, EngineHealth.nextStalePollCount(reason, 2))
    }

    @Test
    fun silenceWithoutANetworkDoesNotTearTheTunnelDown() {
        val silent = metrics(healthUnixSec = 1_000L)
            .copy(discoStale = true, lastDiscoOkUnixSec = 1_000L - 10 * EngineHealth.GATEWAY_LOSS_SEC)
        assertEquals(
            EngineHealth.TeardownReason.Healthy,
            EngineHealth.teardownReason(silent, 1_000L, onlineSinceUnixSec = null)
        )
        // Being offline hides nothing about the engine itself.
        assertTrue(
            EngineHealth.teardownReason(metrics(state = "FAILED"), 1_000L, null)
                is EngineHealth.TeardownReason.PumpFailed
        )
        assertTrue(
            EngineHealth.teardownReason(metrics(healthUnixSec = 900L), 1_000L, null)
                is EngineHealth.TeardownReason.HealthStale
        )
    }

    @Test
    fun silenceCountsFromWhenTheNetworkReturned() {
        val silent = metrics(healthUnixSec = 1_000L)
            .copy(discoStale = true, lastDiscoOkUnixSec = 1_000L - 10 * EngineHealth.GATEWAY_LOSS_SEC)
        assertEquals(
            EngineHealth.TeardownReason.Healthy,
            EngineHealth.teardownReason(silent, 1_000L, onlineSinceUnixSec = 995L)
        )
        assertEquals(
            EngineHealth.TeardownReason.GatewayLost(EngineHealth.GATEWAY_LOSS_SEC),
            EngineHealth.teardownReason(silent, 1_000L, 1_000L - EngineHealth.GATEWAY_LOSS_SEC)
        )
    }

    @Test
    fun onlineSinceRestartsAfterEveryOutage() {
        assertEquals(null, EngineHealth.nextOnlineSince(null, online = false, nowUnixSec = 10L))
        assertEquals(20L, EngineHealth.nextOnlineSince(null, online = true, nowUnixSec = 20L))
        assertEquals(20L, EngineHealth.nextOnlineSince(20L, online = true, nowUnixSec = 30L))
        assertEquals(null, EngineHealth.nextOnlineSince(20L, online = false, nowUnixSec = 40L))
    }

    @Test
    fun briefDiscoGapStaysHealthy() {
        val m = metrics(healthUnixSec = 1_000L)
            .copy(discoStale = true, lastDiscoOkUnixSec = 1_000L - EngineHealth.GATEWAY_LOSS_SEC + 1)
        assertEquals(EngineHealth.TeardownReason.Healthy, EngineHealth.teardownReason(m, 1_000L))
    }

    @Test
    fun freshDiscoOrUnreportedTimeIsNeverGatewayLoss() {
        val fresh = metrics(healthUnixSec = 1_000L).copy(discoStale = false, lastDiscoOkUnixSec = 1L)
        assertEquals(EngineHealth.TeardownReason.Healthy, EngineHealth.teardownReason(fresh, 1_000L))
        // Engines before lastDiscoOkUnixSec report 0: keep the old DEGRADED behavior.
        val oldEngine = metrics(healthUnixSec = 1_000L).copy(discoStale = true, lastDiscoOkUnixSec = 0L)
        assertEquals(EngineHealth.TeardownReason.Healthy, EngineHealth.teardownReason(oldEngine, 1_000L))
    }
}
