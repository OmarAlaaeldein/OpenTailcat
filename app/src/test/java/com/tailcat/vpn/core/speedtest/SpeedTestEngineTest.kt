package com.tailcat.vpn.core.speedtest

import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestEngineTest {

    /** The first download blocks in "native code" until [release] is called. */
    private class BlockingBackend : SpeedTestBackend {
        val inDownload = CountDownLatch(1)
        private val gate = CountDownLatch(1)
        val downloads = AtomicInteger()
        val uploads = AtomicInteger()

        fun release() = gate.countDown()

        override fun tunnelState() = TunnelState.CONNECTED
        override fun tunnelStats(): NetworkMetrics? = null
        override fun gatewayPingMs() = 20L
        override fun gatewayDownloadMbps(onProgress: (Double, Float) -> Unit): Double {
            val call = downloads.incrementAndGet()
            if (call == 1) {
                inDownload.countDown()
                check(gate.await(10, TimeUnit.SECONDS))
                onProgress(999.0, 0.5f) // late progress from the old run
            }
            return call * 10.0
        }
        override fun gatewayUploadMbps(onProgress: (Double, Float) -> Unit): Double {
            uploads.incrementAndGet()
            return 5.0
        }
        override fun devicePingMs() = 30L
        override suspend fun deviceDownloadMbps(onProgress: (Double, Float) -> Unit) = 0.004
        override suspend fun deviceUploadMbps(onProgress: (Double, Float) -> Unit) = 0.04
    }

    @Test
    fun aCancelledAndResetRunPublishesNothingAndStopsThere() = runBlocking {
        val backend = BlockingBackend()
        val engine = SpeedTestEngine(backend)
        val job = launch(Dispatchers.Default) { engine.runSpeedTest(viaGateway = true) }
        assertTrue(backend.inDownload.await(10, TimeUnit.SECONDS))

        job.cancel()
        engine.reset()
        backend.release()
        job.join()

        assertEquals(SpeedTestResult(), engine.testState.value)
        assertEquals("no further stage runs", 0, backend.uploads.get())
    }

    @Test
    fun aReplacedRunCannotOverwriteTheNewerOne() = runBlocking {
        val backend = BlockingBackend()
        val engine = SpeedTestEngine(backend)
        // Deliberately not cancelled: the run id alone must hold.
        val old = launch(Dispatchers.Default) { engine.runSpeedTest(viaGateway = true) }
        assertTrue(backend.inDownload.await(10, TimeUnit.SECONDS))
        val seen = mutableListOf<Double>()
        val collector = launch(Dispatchers.Unconfined) {
            engine.testState.collect { seen += it.downloadMbps }
        }
        val newer = launch(Dispatchers.Default) { engine.runSpeedTest(viaGateway = true) }
        while (engine.testState.value.downloadMbps != 0.0 ||
            engine.testState.value.stage != SpeedTestStage.MEASURING_PING
        ) {
            Thread.sleep(5)
        }
        backend.release()
        old.join()
        newer.join()
        collector.cancel()

        assertEquals(SpeedTestStage.COMPLETED, engine.testState.value.stage)
        assertEquals(20.0, engine.testState.value.downloadMbps, 0.0)
        assertTrue("stale progress was published: $seen", 999.0 !in seen && 10.0 !in seen)
    }

    @Test
    fun slowResultsAreReportedAsMeasured() = runBlocking {
        val engine = SpeedTestEngine(BlockingBackend())
        engine.runSpeedTest(viaGateway = false)

        assertEquals(0.004, engine.testState.value.downloadMbps, 0.0)
        assertEquals(0.04, engine.testState.value.uploadMbps, 0.0)
    }

    @Test
    fun theMeasuredRateHasNoFloor() {
        // 100 bytes in five seconds is 0.00016 Mbps, not 0.1.
        assertEquals(0.00016, SpeedTestEngine.measuredMbps(100, 5_000), 1e-12)
        assertEquals("<0.01", formatSpeedMbps(SpeedTestEngine.measuredMbps(100, 5_000)))
        assertEquals("0.05", formatSpeedMbps(0.05))
        assertEquals("0.0", formatSpeedMbps(0.0))
        assertEquals("123.4", formatSpeedMbps(123.44))
    }

    /** Connected tunnel whose gateway download does what [download] says. */
    private class FailingDownloadBackend(private val download: () -> Double) : SpeedTestBackend {
        override fun tunnelState() = TunnelState.CONNECTED
        override fun tunnelStats(): NetworkMetrics? = null
        override fun gatewayPingMs() = 20L
        override fun gatewayDownloadMbps(onProgress: (Double, Float) -> Unit): Double = download()
        override fun gatewayUploadMbps(onProgress: (Double, Float) -> Unit) = 5.0
        override fun devicePingMs() = 30L
        override suspend fun deviceDownloadMbps(onProgress: (Double, Float) -> Unit) = 1.0
        override suspend fun deviceUploadMbps(onProgress: (Double, Float) -> Unit) = 1.0
    }

    @Test
    fun anEngineFailureIsShownRawButSanitized() = runBlocking {
        val engine = SpeedTestEngine(
            FailingDownloadBackend { throw IllegalStateException("dial 203.0.113.9 failed") }
        )
        engine.runSpeedTest(viaGateway = true)
        val state = engine.testState.value

        assertEquals(SpeedTestStage.FAILED, state.stage)
        assertEquals(SpeedTestStage.TESTING_DOWNLOAD, state.failedStage)
        assertEquals(UiText.Raw("dial [ip-redacted] failed"), state.errorMessage)
        assertEquals(uiText(R.string.speed_detail_gateway_download), state.stageDetail)
        // The headline finding equals the error, so the screen can skip it.
        assertEquals(
            TroubleshootFinding(FindingSeverity.ERROR, UiText.Raw("dial [ip-redacted] failed")),
            state.findings.first()
        )
    }

    @Test
    fun appFailuresUseTheirOwnTextOrTheFallback() = runBlocking {
        val empty = SpeedTestEngine(FailingDownloadBackend { 0.0 })
        empty.runSpeedTest(viaGateway = true)
        assertEquals(uiText(R.string.speed_download_no_data), empty.testState.value.errorMessage)

        val silent = SpeedTestEngine(FailingDownloadBackend { throw IllegalStateException() })
        silent.runSpeedTest(viaGateway = true)
        assertEquals(uiText(R.string.speed_tunnel_download_failed), silent.testState.value.errorMessage)
    }
}
