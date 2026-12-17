package com.tailcat.vpn.core.speedtest

import com.tailcat.vpn.R
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.service.EngineException
import com.tailcat.vpn.service.userFacingText
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.tailcat.vpn.core.tls.PinnedHttps
import kotlin.math.abs

/** What a run measures with. Tests substitute it; the app uses [AppSpeedTestBackend]. */
interface SpeedTestBackend {
    fun tunnelState(): TunnelState
    fun tunnelStats(): NetworkMetrics?

    /** Gateway measurements. They block in native code and cannot be interrupted. */
    fun gatewayPingMs(): Long
    fun gatewayDownloadMbps(onProgress: (Double, Float) -> Unit): Double
    fun gatewayUploadMbps(onProgress: (Double, Float) -> Unit): Double

    /** Device-route measurements. [devicePingMs] returns -1 on failure. */
    fun devicePingMs(): Long
    suspend fun deviceDownloadMbps(onProgress: (Double, Float) -> Unit): Double
    suspend fun deviceUploadMbps(onProgress: (Double, Float) -> Unit): Double
}

/**
 * Runs one benchmark at a time. Every run has an id, and only the newest run
 * may publish: a run that was cancelled, reset or replaced can still be
 * blocked in a native measurement, and whatever it returns is dropped.
 */
class SpeedTestEngine(private val backend: SpeedTestBackend = AppSpeedTestBackend()) {

    private val _testState = MutableStateFlow(SpeedTestResult())
    val testState: StateFlow<SpeedTestResult> = _testState.asStateFlow()

    private val stateLock = Any()
    private var activeRun = 0L

    /** Held while measuring, so a superseded run's traffic does not skew the next one. */
    private val measuring = Mutex()

    private fun beginRun(initial: SpeedTestResult): Long = synchronized(stateLock) {
        _testState.value = initial
        ++activeRun
    }

    private fun publish(run: Long, change: (SpeedTestResult) -> SpeedTestResult) {
        synchronized(stateLock) {
            if (run == activeRun) _testState.value = change(_testState.value)
        }
    }

    fun reset() {
        synchronized(stateLock) {
            activeRun++
            _testState.value = SpeedTestResult()
        }
    }

    suspend fun runSpeedTest(viaGateway: Boolean = false) {
        val initialTunnel = backend.tunnelState()
        // Claimed before the first suspension, so ids follow the order of calls.
        val run = beginRun(
            SpeedTestResult(
                stage = SpeedTestStage.MEASURING_PING,
                progress = 0.05f,
                viaGateway = viaGateway,
                tunnelState = initialTunnel
            )
        )
        withContext(Dispatchers.IO) {
            measuring.withLock { measure(run, viaGateway, initialTunnel) }
        }
    }

    private suspend fun measure(run: Long, viaGateway: Boolean, initialTunnel: TunnelState) {
        var currentStage = SpeedTestStage.MEASURING_PING
        var stageDetail: UiText? = null
        try {
            // Stage 1: latency and jitter of a whole HTTPS request.
            val pingSamples = mutableListOf<Long>()
            var lastPingError: UiText? = null
            for (i in 1..5) {
                currentCoroutineContext().ensureActive()
                val ping = if (viaGateway) {
                    runCatching { backend.gatewayPingMs() }
                        .onFailure { lastPingError = it.userFacingText(R.string.speed_tunnel_latency_failed) }
                        .getOrDefault(-1L)
                } else {
                    backend.devicePingMs().also { if (it <= 0L && lastPingError == null) {
                        lastPingError = uiText(R.string.speed_latency_unreachable)
                    } }
                }
                currentCoroutineContext().ensureActive()
                if (ping > 0) {
                    pingSamples.add(ping)
                }
                publish(run) {
                    it.copy(
                        pingMs = if (pingSamples.isNotEmpty()) pingSamples.average().toLong() else 0L,
                        progress = 0.05f + (i * 0.03f)
                    )
                }
                delay(150)
            }

            if (pingSamples.isEmpty()) {
                throw UiTextException(lastPingError ?: uiText(R.string.speed_latency_no_response))
            }
            val finalPing = pingSamples.average().toLong()
            val jitter = if (pingSamples.size > 1) {
                val diffs = pingSamples.zipWithNext { a, b -> abs(a - b) }
                diffs.average().toLong()
            } else {
                0L
            }

            currentCoroutineContext().ensureActive()
            currentStage = SpeedTestStage.TESTING_DOWNLOAD
            stageDetail = uiText(
                if (viaGateway) R.string.speed_detail_gateway_download else R.string.speed_detail_device_download
            )
            publish(run) {
                it.copy(
                    stage = SpeedTestStage.TESTING_DOWNLOAD,
                    pingMs = finalPing,
                    jitterMs = jitter,
                    progress = 0.20f
                )
            }

            // The gateway and device-route tests report the running rate the
            // same way, so the gauge moves during either.
            val onDownload: (Double, Float) -> Unit = { currentMbps, stageProgress ->
                publish(run) {
                    it.copy(
                        downloadMbps = currentMbps,
                        currentSpeedGauge = currentMbps,
                        progress = 0.20f + (stageProgress * 0.40f)
                    )
                }
            }
            val downloadSpeed = if (viaGateway) {
                runCatching { backend.gatewayDownloadMbps(onDownload) }
                    .getOrElse { throw UiTextException(it.userFacingText(R.string.speed_tunnel_download_failed), it) }
                    .also { mbps ->
                        if (mbps <= 0.0) throw UiTextException(uiText(R.string.speed_download_no_data))
                    }
            } else backend.deviceDownloadMbps(onDownload)

            currentCoroutineContext().ensureActive()
            currentStage = SpeedTestStage.TESTING_UPLOAD
            stageDetail = uiText(
                if (viaGateway) R.string.speed_detail_gateway_upload else R.string.speed_detail_device_upload
            )
            publish(run) {
                it.copy(
                    stage = SpeedTestStage.TESTING_UPLOAD,
                    downloadMbps = downloadSpeed,
                    currentSpeedGauge = 0.0,
                    progress = 0.60f
                )
            }

            val onUpload: (Double, Float) -> Unit = { currentMbps, stageProgress ->
                publish(run) {
                    it.copy(
                        uploadMbps = currentMbps,
                        currentSpeedGauge = currentMbps,
                        progress = 0.60f + (stageProgress * 0.40f)
                    )
                }
            }
            val uploadSpeed = if (viaGateway) {
                runCatching { backend.gatewayUploadMbps(onUpload) }
                    .getOrElse { throw UiTextException(it.userFacingText(R.string.speed_tunnel_upload_failed), it) }
                    .also { mbps ->
                        if (mbps <= 0.0) throw UiTextException(uiText(R.string.speed_upload_no_data))
                    }
            } else backend.deviceUploadMbps(onUpload)

            // Stage 4: Completed
            currentCoroutineContext().ensureActive()
            val metrics = snapshotMetrics(viaGateway)
            val tunnel = reportedTunnelState(viaGateway, initialTunnel)
            val findings = SpeedTroubleshooter.diagnose(
                tunnelState = tunnel,
                metrics = metrics,
                stage = SpeedTestStage.COMPLETED,
                errorMessage = null,
                viaGateway = viaGateway,
                nowUnixSec = System.currentTimeMillis() / 1000L,
                stageDetail = stageDetail
            )
            publish(run) {
                it.copy(
                    stage = SpeedTestStage.COMPLETED,
                    downloadMbps = downloadSpeed,
                    uploadMbps = uploadSpeed,
                    currentSpeedGauge = downloadSpeed,
                    progress = 1.0f,
                    failedStage = null,
                    stageDetail = stageDetail,
                    findings = findings,
                    errorMessage = null,
                    metricsSnapshot = metrics,
                    tunnelState = tunnel
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (e: Exception) {
            // A cancelled measurement can surface as an ordinary I/O error.
            currentCoroutineContext().ensureActive()
            val failed = currentStage
            val metrics = snapshotMetrics(viaGateway)
            val tunnel = reportedTunnelState(viaGateway, initialTunnel)
            val failure = failureText(e)
            val findings = SpeedTroubleshooter.diagnose(
                tunnelState = tunnel,
                metrics = metrics,
                stage = SpeedTestStage.FAILED,
                errorMessage = failure,
                viaGateway = viaGateway,
                nowUnixSec = System.currentTimeMillis() / 1000L,
                stageDetail = stageDetail
            )
            publish(run) {
                it.copy(
                    stage = SpeedTestStage.FAILED,
                    errorMessage = failure?.let(SpeedTroubleshooter::sanitizeText)
                        ?.takeUnless { text -> text is UiText.Raw && text.value.isBlank() }
                        ?: uiText(R.string.speed_error_generic),
                    failedStage = failed,
                    stageDetail = stageDetail,
                    findings = findings,
                    metricsSnapshot = metrics,
                    tunnelState = tunnel
                )
            }
        }
    }

    /**
     * What a failed run says: this app's own text, or the raw engine or
     * system message; null when the error has no message at all.
     */
    private fun failureText(e: Throwable): UiText? = when {
        e is UiTextException || e is EngineException -> e.userFacingText(R.string.speed_error_generic)
        e.message.isNullOrBlank() -> null
        else -> UiText.Raw(e.message.orEmpty())
    }

    private fun reportedTunnelState(viaGateway: Boolean, initialTunnel: TunnelState): TunnelState =
        if (!viaGateway && initialTunnel == TunnelState.DISCONNECTED) {
            TunnelState.DISCONNECTED
        } else {
            backend.tunnelState()
        }

    private fun snapshotMetrics(viaGateway: Boolean): NetworkMetrics? {
        if (!viaGateway && backend.tunnelState() != TunnelState.CONNECTED) return null
        return backend.tunnelStats()
    }

    companion object {
        /** The measured rate in decimal Mbps, unrounded and with no floor. */
        internal fun measuredMbps(bytes: Long, elapsedMs: Long): Double =
            (bytes * 8.0) / ((elapsedMs.coerceAtLeast(1L) / 1000.0) * 1_000_000.0)
    }
}

/** The app's engine for gateway runs, pinned HTTPS over device routes otherwise. */
internal class AppSpeedTestBackend : SpeedTestBackend {

    override fun tunnelState(): TunnelState = runCatching {
        TailcatApplication.instance.tunnelController.tunnelState.value
    }.getOrDefault(TunnelState.DISCONNECTED)

    override fun tunnelStats(): NetworkMetrics? = runCatching {
        TailcatApplication.instance.tunnelEngine.getStats()
    }.getOrNull()

    override fun gatewayPingMs(): Long = TailcatApplication.instance.tunnelEngine.measureTunnelPingMs()

    override fun gatewayDownloadMbps(onProgress: (Double, Float) -> Unit): Double =
        TailcatApplication.instance.tunnelEngine.measureTunnelDownloadMbps(onProgress)

    override fun gatewayUploadMbps(onProgress: (Double, Float) -> Unit): Double =
        TailcatApplication.instance.tunnelEngine.measureTunnelUploadMbps(onProgress)

    override fun devicePingMs(): Long {
        return try {
            val startTime = System.nanoTime()
            val conn = PinnedHttps.open("https://1.1.1.1/cdn-cgi/trace").apply {
                connectTimeout = 2500
                readTimeout = 2500
                requestMethod = "GET"
                useCaches = false
            }
            try {
                check(conn.responseCode in 200..299) { "Latency endpoint returned HTTP ${conn.responseCode}" }
                conn.inputStream.use { stream ->
                    val buffer = ByteArray(1024)
                    while (stream.read(buffer) != -1) Unit
                }
                ((System.nanoTime() - startTime) / 1_000_000L).coerceAtLeast(1L)
            } finally {
                conn.disconnect()
            }
        } catch (error: Exception) {
            -1L
        }
    }

    override suspend fun deviceDownloadMbps(onProgress: (Double, Float) -> Unit): Double {
        val testDurationMs = 5000L
        var totalBytesRead = 0L
        var startTime = 0L

        val conn = PinnedHttps.open("https://speed.cloudflare.com/__down?bytes=25000000").apply {
            connectTimeout = 4000
            readTimeout = 4000
            requestMethod = "GET"
            useCaches = false
        }
        try {
            val buffer = ByteArray(32768)
            val code = conn.responseCode
            if (code !in 200..299) throw UiTextException(uiText(R.string.speed_download_http, code.toString()))
            conn.inputStream.use { stream ->
                startTime = System.currentTimeMillis()
                while (System.currentTimeMillis() - startTime < testDurationMs) {
                    currentCoroutineContext().ensureActive()
                    val bytes = stream.read(buffer)
                    if (bytes == -1) break
                    totalBytesRead += bytes

                    val elapsedMs = System.currentTimeMillis() - startTime
                    if (elapsedMs > 300) {
                        val stageProgress = (elapsedMs / testDurationMs.toFloat()).coerceIn(0f, 1f)
                        onProgress(SpeedTestEngine.measuredMbps(totalBytesRead, elapsedMs), stageProgress)
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (e: Exception) {
            throw UiTextException(
                uiText(R.string.speed_download_failed, e.userFacingText(R.string.speed_network_error)),
                e
            )
        } finally {
            conn.disconnect()
        }

        if (totalBytesRead <= 0L) throw UiTextException(uiText(R.string.speed_download_no_data))
        return SpeedTestEngine.measuredMbps(totalBytesRead, System.currentTimeMillis() - startTime)
    }

    override suspend fun deviceUploadMbps(onProgress: (Double, Float) -> Unit): Double {
        val testDurationMs = 4000L
        var totalBytesSent = 0L
        var startTime = 0L

        val conn = PinnedHttps.open("https://speed.cloudflare.com/__up").apply {
            connectTimeout = 4000
            readTimeout = 4000
            requestMethod = "POST"
            doOutput = true
            useCaches = false
            setChunkedStreamingMode(16384)
        }
        try {
            val buffer = ByteArray(16384)
            conn.outputStream.use { stream ->
                startTime = System.currentTimeMillis()
                while (System.currentTimeMillis() - startTime < testDurationMs) {
                    currentCoroutineContext().ensureActive()
                    stream.write(buffer)
                    totalBytesSent += buffer.size

                    val elapsedMs = System.currentTimeMillis() - startTime
                    if (elapsedMs > 300) {
                        val stageProgress = (elapsedMs / testDurationMs.toFloat()).coerceIn(0f, 1f)
                        onProgress(SpeedTestEngine.measuredMbps(totalBytesSent, elapsedMs), stageProgress)
                    }
                }
                stream.flush()
            }
            val code = conn.responseCode
            if (code !in 200..299) throw UiTextException(uiText(R.string.speed_upload_http, code.toString()))
            conn.inputStream?.use { /* drain/close */ }
        } catch (error: CancellationException) {
            throw error
        } catch (e: Exception) {
            throw UiTextException(
                uiText(R.string.speed_upload_failed, e.userFacingText(R.string.speed_network_error)),
                e
            )
        } finally {
            conn.disconnect()
        }

        if (totalBytesSent <= 0L) throw UiTextException(uiText(R.string.speed_upload_no_data))
        return SpeedTestEngine.measuredMbps(totalBytesSent, System.currentTimeMillis() - startTime)
    }
}
