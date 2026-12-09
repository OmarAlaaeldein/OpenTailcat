package com.tailcat.vpn.ui.screens.speedtest

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailcat.vpn.BuildConfig
import com.tailcat.vpn.core.speedtest.FindingSeverity
import com.tailcat.vpn.core.speedtest.SpeedTestReport
import com.tailcat.vpn.core.speedtest.SpeedTestStage
import com.tailcat.vpn.core.speedtest.formatSpeedMbps
import com.tailcat.vpn.ui.screens.speedtest.components.SpeedometerGauge
import kotlinx.coroutines.launch
import com.tailcat.vpn.ui.theme.panel
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.AccentCyan
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.EmeraldConnected
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceDark
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.VioletDerp
import com.tailcat.vpn.ui.theme.YellowWarning

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedTestScreen(
    viewModel: SpeedTestViewModel = viewModel(),
    onNavigateBack: () -> Unit = {}
) {
    val testState by viewModel.testState.collectAsStateWithLifecycle()
    val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
    val isTesting = testState.stage in listOf(
        SpeedTestStage.MEASURING_PING,
        SpeedTestStage.TESTING_DOWNLOAD,
        SpeedTestStage.TESTING_UPLOAD
    )
    val canCopyReport = testState.stage in listOf(SpeedTestStage.COMPLETED, SpeedTestStage.FAILED)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    DisposableEffect(viewModel) {
        onDispose {
            // A rotation disposes this too, but the user has not left.
            if ((context as? Activity)?.isChangingConfigurations != true) viewModel.onScreenLeft()
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Network benchmark", color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                },
                actions = {
                    if (canCopyReport) {
                        IconButton(
                            onClick = {
                                val report = SpeedTestReport.build(
                                    result = testState,
                                    nowUnixSec = System.currentTimeMillis() / 1000L,
                                    appVersion = BuildConfig.VERSION_NAME
                                )
                                clipboard.setText(AnnotatedString(report))
                                scope.launch {
                                    snackbarHostState.showSnackbar("Report copied to clipboard")
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy diagnostic report",
                                tint = AccentCyan
                            )
                        }
                    }
                    if (testState.stage == SpeedTestStage.COMPLETED) {
                        IconButton(onClick = { viewModel.reset() }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reset",
                                tint = AccentCyan
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        }
    ) { innerPadding ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // Direct Network Benchmark Disclaimer Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .panel(TailcatShapes.Tile, fill = SurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                val displayedTunnelState =
                    if (testState.stage == SpeedTestStage.IDLE) tunnelState else testState.tunnelState
                Text(
                    text = SpeedTestBanner.text(testState.stage, testState.viaGateway, displayedTunnelState),
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Speedometer Arc Dial
            SpeedometerGauge(
                currentSpeedMbps = testState.currentSpeedGauge,
                stage = testState.stage
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Progress Bar
            if (isTesting) {
                LinearProgressIndicator(
                    progress = { testState.progress },
                    color = AccentCyan,
                    trackColor = SurfaceElevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
            }

            Spacer(modifier = Modifier.height(24.dp))

            // 4-Card Telemetry Grid (latency, jitter, download, upload)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MetricTile(
                        title = "HTTPS LATENCY",
                        value = if (testState.pingMs > 0) "${testState.pingMs} ms" else "--",
                        icon = Icons.Default.Timer,
                        tint = AccentCyan,
                        isActive = testState.stage == SpeedTestStage.MEASURING_PING,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "HTTPS JITTER",
                        value = if (testState.jitterMs > 0) "±${testState.jitterMs} ms" else "--",
                        icon = Icons.Default.Waves,
                        tint = AccentCyan,
                        isActive = testState.stage == SpeedTestStage.MEASURING_PING,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MetricTile(
                        title = "DOWNLOAD",
                        value = if (testState.downloadMbps > 0) "${formatSpeedMbps(testState.downloadMbps)} Mbps" else "--",
                        icon = Icons.Default.ArrowDownward,
                        tint = EmeraldConnected,
                        isActive = testState.stage == SpeedTestStage.TESTING_DOWNLOAD,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "UPLOAD",
                        value = if (testState.uploadMbps > 0) "${formatSpeedMbps(testState.uploadMbps)} Mbps" else "--",
                        icon = Icons.Default.ArrowUpward,
                        tint = VioletDerp,
                        isActive = testState.stage == SpeedTestStage.TESTING_UPLOAD,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Latency and jitter time a complete HTTPS request, not a network round trip.",
                style = MaterialTheme.typography.bodySmall.copy(color = TextMuted, fontSize = 11.sp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (testState.stage == SpeedTestStage.FAILED) {
                val headline = testState.errorMessage ?: "The benchmark could not complete"
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.bodyMedium.copy(color = RedDegraded),
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    testState.findings
                        .filterNot { it.severity == FindingSeverity.ERROR && it.message == headline }
                        .forEach { finding ->
                            Text(
                                text = "• ${finding.message}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = when (finding.severity) {
                                        FindingSeverity.ERROR -> RedDegraded
                                        FindingSeverity.WARNING -> YellowWarning
                                        FindingSeverity.INFO -> TextSecondary
                                    },
                                    fontSize = 11.sp
                                ),
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                }
            } else if (testState.stage == SpeedTestStage.COMPLETED && testState.findings.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    testState.findings.forEach { finding ->
                        Text(
                            text = "• ${finding.message}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = when (finding.severity) {
                                    FindingSeverity.ERROR -> RedDegraded
                                    FindingSeverity.WARNING -> YellowWarning
                                    FindingSeverity.INFO -> TextSecondary
                                },
                                fontSize = 11.sp
                            ),
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                }
            }

            // Start / Retest Action Button
            Button(
                onClick = { viewModel.startSpeedTest() },
                enabled = !isTesting,
                colors = TailcatButtons.filled(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Icon(
                    imageVector = if (testState.stage == SpeedTestStage.COMPLETED) Icons.Default.Refresh else Icons.Default.PlayArrow,
                    contentDescription = null
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when (testState.stage) {
                        SpeedTestStage.IDLE -> "Start speed test"
                        SpeedTestStage.COMPLETED -> "Test again"
                        SpeedTestStage.FAILED -> "Retry test"
                        else -> "Running benchmark…"
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val borderColor = if (isActive) tint else BorderSubtle

    Box(
        modifier = modifier
            .panel(TailcatShapes.Tile, border = borderColor)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(
                    color = TextPrimary,
                    fontSize = 18.sp
                )
            )
        }
    }
}
