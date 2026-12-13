package com.tailcat.vpn.ui.screens.speedtest

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailcat.vpn.BuildConfig
import com.tailcat.vpn.core.speedtest.FindingSeverity
import com.tailcat.vpn.core.speedtest.SpeedTestReport
import com.tailcat.vpn.core.speedtest.SpeedTestStage
import com.tailcat.vpn.core.speedtest.formatSpeedMbps
import com.tailcat.vpn.ui.screens.speedtest.components.SpeedometerGauge
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceDark
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TailcatText
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning
import com.tailcat.vpn.ui.theme.panel
import kotlinx.coroutines.launch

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
    val context = LocalContext.current

    DisposableEffect(viewModel) {
        onDispose {
            if ((context as? Activity)?.isChangingConfigurations != true) viewModel.onScreenLeft()
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    containerColor = SurfaceElevated,
                    contentColor = TextPrimary,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(data.visuals.message, fontSize = 13.sp)
                }
            }
        },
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
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("OpenTailcat diagnostic report", report))
                                scope.launch {
                                    snackbarHostState.showSnackbar("Report copied to clipboard")
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy diagnostic report",
                                tint = AccentMint
                            )
                        }
                    }
                    if (testState.stage == SpeedTestStage.COMPLETED) {
                        IconButton(onClick = { viewModel.reset() }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reset",
                                tint = TextSecondary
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
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .panel(TailcatShapes.Tile, fill = SurfaceDark)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                val displayedTunnelState =
                    if (testState.stage == SpeedTestStage.IDLE) tunnelState else testState.tunnelState
                Text(
                    text = SpeedTestBanner.text(testState.stage, testState.viaGateway, displayedTunnelState),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            SpeedometerGauge(
                currentSpeedMbps = testState.currentSpeedGauge,
                stage = testState.stage
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (isTesting) {
                LinearProgressIndicator(
                    progress = { testState.progress },
                    color = AccentMint,
                    trackColor = SurfaceElevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MetricTile(
                        title = "HTTPS latency",
                        value = if (testState.pingMs > 0) "${testState.pingMs} ms" else "—",
                        icon = Icons.Default.Timer,
                        isActive = testState.stage == SpeedTestStage.MEASURING_PING,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "HTTPS jitter",
                        value = if (testState.jitterMs > 0) "±${testState.jitterMs} ms" else "—",
                        icon = Icons.Default.Waves,
                        isActive = testState.stage == SpeedTestStage.MEASURING_PING,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MetricTile(
                        title = "Download",
                        value = if (testState.downloadMbps > 0) "${formatSpeedMbps(testState.downloadMbps)} Mbps" else "—",
                        icon = Icons.Default.ArrowDownward,
                        isActive = testState.stage == SpeedTestStage.TESTING_DOWNLOAD,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        title = "Upload",
                        value = if (testState.uploadMbps > 0) "${formatSpeedMbps(testState.uploadMbps)} Mbps" else "—",
                        icon = Icons.Default.ArrowUpward,
                        isActive = testState.stage == SpeedTestStage.TESTING_UPLOAD,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Latency and jitter time a complete HTTPS request, not a network round trip.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (testState.stage == SpeedTestStage.FAILED) {
                val headline = testState.errorMessage ?: "The benchmark could not complete"
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.bodyMedium,
                        color = RedDegraded,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    testState.findings
                        .filterNot { it.severity == FindingSeverity.ERROR && it.message == headline }
                        .forEach { finding ->
                            FindingLine(finding.message, finding.severity)
                        }
                }
            } else if (testState.stage == SpeedTestStage.COMPLETED && testState.findings.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    testState.findings.forEach { finding ->
                        FindingLine(finding.message, finding.severity)
                    }
                }
            }

            Button(
                onClick = { viewModel.startSpeedTest() },
                enabled = !isTesting,
                colors = TailcatButtons.filled(),
                shape = TailcatShapes.Control,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = if (testState.stage == SpeedTestStage.COMPLETED) Icons.Default.Refresh else Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when (testState.stage) {
                        SpeedTestStage.IDLE -> "Start speed test"
                        SpeedTestStage.COMPLETED -> "Test again"
                        SpeedTestStage.FAILED -> "Retry test"
                        else -> "Running benchmark…"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun FindingLine(message: String, severity: FindingSeverity) {
    Text(
        text = "• $message",
        style = MaterialTheme.typography.bodySmall,
        color = when (severity) {
            FindingSeverity.ERROR -> RedDegraded
            FindingSeverity.WARNING -> YellowWarning
            FindingSeverity.INFO -> TextSecondary
        },
        modifier = Modifier.padding(bottom = 2.dp)
    )
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    icon: ImageVector,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val borderColor = if (isActive) AccentMint else BorderSubtle
    val iconTint = if (isActive) AccentMint else TextSecondary

    Box(
        modifier = modifier
            .panel(TailcatShapes.Tile, fill = SurfaceDark, border = borderColor)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = value,
                style = TailcatText.MetricLarge,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
        }
    }
}
