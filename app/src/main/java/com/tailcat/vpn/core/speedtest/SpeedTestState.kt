package com.tailcat.vpn.core.speedtest

import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.UiText
import java.util.Locale

/**
 * A measured rate as shown on screen and in the report. A slow link keeps its
 * digits instead of rounding to nothing or being raised to a floor.
 */
fun formatSpeedMbps(mbps: Double): String = when {
    mbps > 0.0 && mbps < 0.01 -> "<0.01"
    mbps > 0.0 && mbps < 1.0 -> String.format(Locale.US, "%.2f", mbps)
    else -> String.format(Locale.US, "%.1f", mbps)
}

enum class SpeedTestStage {
    IDLE,
    MEASURING_PING,
    TESTING_DOWNLOAD,
    TESTING_UPLOAD,
    COMPLETED,
    FAILED
}

data class SpeedTestResult(
    val stage: SpeedTestStage = SpeedTestStage.IDLE,
    val pingMs: Long = 0,
    val jitterMs: Long = 0,
    val downloadMbps: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val progress: Float = 0f, // 0.0 to 1.0
    val currentSpeedGauge: Double = 0.0,
    /** Sanitized failure text (engine messages stay raw inside it). */
    val errorMessage: UiText? = null,
    val viaGateway: Boolean = false,
    val failedStage: SpeedTestStage? = null,
    /** Which measurement was running, for findings and the report. */
    val stageDetail: UiText? = null,
    val findings: List<TroubleshootFinding> = emptyList(),
    val metricsSnapshot: NetworkMetrics? = null,
    val tunnelState: TunnelState = TunnelState.DISCONNECTED
)
