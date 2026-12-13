package com.tailcat.vpn.ui.screens.speedtest

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailcat.vpn.BuildConfig
import com.tailcat.vpn.core.speedtest.FindingSeverity
import com.tailcat.vpn.core.speedtest.SpeedTestReport
import com.tailcat.vpn.core.speedtest.SpeedTestStage
import com.tailcat.vpn.core.speedtest.formatSpeedMbps
import com.tailcat.vpn.ui.screens.home.components.powerRingSize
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
import kotlinx.coroutines.launch

/**
 * Matches [powerRingSize] on the Connect tab by compensating for the 42 dp
 * height difference between Home (52 dp header + 54.5 dp bottom bar) and
 * Network benchmark (64.5 dp TopAppBar, no bottom bar).
 */
internal fun speedTestGaugeSize(availableHeight: Dp, availableWidth: Dp): Dp =
    powerRingSize(
        availableHeight = (availableHeight - 42.dp).coerceAtLeast(0.dp),
        availableWidth = availableWidth
    )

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
    val hasFindings = (testState.stage == SpeedTestStage.FAILED) ||
        (testState.stage == SpeedTestStage.COMPLETED && testState.findings.isNotEmpty())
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
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(data.visuals.message, fontSize = 13.sp)
                }
            }
        },
        topBar = {
            Column {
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
                HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val gaugeSize = speedTestGaugeSize(
                availableHeight = maxHeight,
                availableWidth = (maxWidth - 32.dp).coerceAtLeast(0.dp)
            )
            val useFlexLayout = !hasFindings && maxHeight >= 480.dp
            val scrollModifier = if (useFlexLayout) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = scrollModifier
            ) {
                val displayedTunnelState =
                    if (testState.stage == SpeedTestStage.IDLE) tunnelState else testState.tunnelState
                Text(
                    text = SpeedTestBanner.text(testState.stage, testState.viaGateway, displayedTunnelState),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceDark)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
                HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

                val gaugeBoxModifier = if (useFlexLayout) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = gaugeBoxModifier
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SpeedometerGauge(
                            currentSpeedMbps = testState.currentSpeedGauge,
                            stage = testState.stage,
                            gaugeSize = gaugeSize
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        if (isTesting) {
                            LinearProgressIndicator(
                                progress = { testState.progress },
                                color = AccentMint,
                                trackColor = SurfaceElevated,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                            )
                        } else {
                            Spacer(modifier = Modifier.height(3.dp))
                        }
                    }
                }

                // Unified hairline 2x2 readout grid (no 4 floating boxes).
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceDark)
                ) {
                    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                    ) {
                        MetricCell(
                            title = "HTTPS latency",
                            value = if (testState.pingMs > 0) "${testState.pingMs} ms" else "—",
                            icon = Icons.Default.Timer,
                            isActive = testState.stage == SpeedTestStage.MEASURING_PING,
                            modifier = Modifier.weight(1f)
                        )
                        VerticalDivider(
                            color = BorderSubtle,
                            thickness = 0.5.dp,
                            modifier = Modifier.fillMaxHeight()
                        )
                        MetricCell(
                            title = "HTTPS jitter",
                            value = if (testState.jitterMs > 0) "±${testState.jitterMs} ms" else "—",
                            icon = Icons.Default.Waves,
                            isActive = testState.stage == SpeedTestStage.MEASURING_PING,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                    ) {
                        MetricCell(
                            title = "Download",
                            value = if (testState.downloadMbps > 0) "${formatSpeedMbps(testState.downloadMbps)} Mbps" else "—",
                            icon = Icons.Default.ArrowDownward,
                            isActive = testState.stage == SpeedTestStage.TESTING_DOWNLOAD,
                            modifier = Modifier.weight(1f)
                        )
                        VerticalDivider(
                            color = BorderSubtle,
                            thickness = 0.5.dp,
                            modifier = Modifier.fillMaxHeight()
                        )
                        MetricCell(
                            title = "Upload",
                            value = if (testState.uploadMbps > 0) "${formatSpeedMbps(testState.uploadMbps)} Mbps" else "—",
                            icon = Icons.Default.ArrowUpward,
                            isActive = testState.stage == SpeedTestStage.TESTING_UPLOAD,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "Latency and jitter time a complete HTTPS request, not a network round trip.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )

                    if (testState.stage == SpeedTestStage.FAILED) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val headline = testState.errorMessage ?: "The benchmark could not complete"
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
                    } else if (testState.stage == SpeedTestStage.COMPLETED && testState.findings.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        testState.findings.forEach { finding ->
                            FindingLine(finding.message, finding.severity)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { viewModel.startSpeedTest() },
                        enabled = !isTesting,
                        colors = TailcatButtons.filled(),
                        shape = TailcatShapes.Control,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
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
                }
            }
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
private fun MetricCell(
    title: String,
    value: String,
    icon: ImageVector,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val iconTint = if (isActive) AccentMint else TextMuted

    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = if (isActive) AccentMint else TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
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
