package com.tailcat.vpn.ui.screens.share

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailcat.vpn.core.exitnode.ExitNodeStats
import com.tailcat.vpn.core.exitnode.GuestDevice
import com.tailcat.vpn.core.exitnode.PendingDevice
import com.tailcat.vpn.core.exitnode.deviceShortId
import com.tailcat.vpn.core.metrics.TrafficFormat
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.service.ExitNodeAdmission
import com.tailcat.vpn.service.ExitNodeRelay
import com.tailcat.vpn.service.ExitNodeUiState
import com.tailcat.vpn.ui.SecureWindowWhile
import com.tailcat.vpn.ui.screens.home.QrMatrixCanvas
import com.tailcat.vpn.ui.screens.home.encodeTokenQr
import com.tailcat.vpn.ui.theme.AccentFill
import com.tailcat.vpn.ui.theme.AccentMint
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.ErrorBorder
import com.tailcat.vpn.ui.theme.ErrorSurface
import com.tailcat.vpn.ui.theme.MintBorder
import com.tailcat.vpn.ui.theme.MintSurface
import com.tailcat.vpn.ui.theme.RedDegraded
import com.tailcat.vpn.ui.theme.SurfaceDark
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TailcatButtons
import com.tailcat.vpn.ui.theme.TailcatShapes
import com.tailcat.vpn.ui.theme.TailcatText
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.WarningBorder
import com.tailcat.vpn.ui.theme.WarningSurface
import com.tailcat.vpn.ui.theme.YellowWarning
import com.tailcat.vpn.ui.theme.panel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Share this phone's connection as an exit gateway.
 *
 * Uses flat hairline-divided sections and single-row segmented controls so the
 * setup view fits on a single S24 (19.5:9) or 16:9 screen without scrolling.
 */
@Composable
fun ShareScreen(
    viewModel: ShareViewModel = viewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val duration by viewModel.duration.collectAsStateWithLifecycle()
    val admission by viewModel.admission.collectAsStateWithLifecycle()
    val relay by viewModel.relay.collectAsStateWithLifecycle()
    val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.start()
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { snackbar.showSnackbar(it) }
    }
    // The invite code on screen is a credential: block screenshots and recents previews.
    SecureWindowWhile(state is ExitNodeUiState.Sharing)

    val now by rememberNowSec()
    val activeStats = (state as? ExitNodeUiState.Sharing)?.stats

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = "Share this phone",
                        style = MaterialTheme.typography.headlineLarge,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (activeStats != null) {
                        Spacer(Modifier.width(8.dp))
                        val expires = activeStats.expiresUnixSec
                        val remaining = if (expires == null) {
                            "No limit"
                        } else {
                            "${formatRemaining((expires - now).coerceAtLeast(0))} left"
                        }
                        Text(
                            text = remaining,
                            style = TailcatText.MonoSmall.copy(
                                color = AccentMint,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .panel(TailcatShapes.Chip, fill = MintSurface, border = MintBorder)
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
                HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
            }
        }
    ) { innerPadding ->
        when (val s = state) {
            ExitNodeUiState.Idle -> {
                val blockedReason = when {
                    !viewModel.availability.isAvailable -> viewModel.availability.message
                    tunnelState != TunnelState.DISCONNECTED ->
                        "Disconnect the VPN first. Sharing and the client VPN cannot run simultaneously."
                    else -> null
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .imePadding()
                ) {
                    val useFlexFooter = !relay.enabled && blockedReason == null && maxHeight >= 460.dp
                    val colModifier = if (useFlexFooter) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    }
                    Column(modifier = colModifier) {
                        SetupContent(
                            duration = duration,
                            admission = admission,
                            relay = relay,
                            blockedReason = blockedReason,
                            pinFooter = useFlexFooter,
                            onDuration = viewModel::selectDuration,
                            onAdmission = viewModel::selectAdmission,
                            onRelayEnabled = viewModel::selectRelayEnabled,
                            onRelayHostname = viewModel::setRelayHostname,
                            onRelayDerpPort = viewModel::setRelayDerpPort,
                            onRelayStunPort = viewModel::setRelayStunPort,
                            onStart = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    viewModel.start()
                                }
                            }
                        )
                    }
                }
            }

            else -> Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                when (s) {
                    ExitNodeUiState.Starting -> StartingContent()
                    is ExitNodeUiState.Sharing -> SharingContent(
                        token = s.token,
                        stats = s.stats,
                        onApprove = viewModel::approve,
                        onDeny = viewModel::deny,
                        onRevoke = viewModel::revoke,
                        onStop = viewModel::stop,
                        onCopied = { scope.launch { snackbar.showSnackbar("Invite code copied to clipboard") } }
                    )
                    is ExitNodeUiState.Ended -> EndedContent(s.message, viewModel::acknowledgeEnded)
                    ExitNodeUiState.Idle -> Unit
                }
            }
        }
    }
}

// ---- setup ------------------------------------------------------------------

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SetupContent(
    duration: ShareDuration,
    admission: ExitNodeAdmission,
    relay: ShareRelay,
    blockedReason: String?,
    pinFooter: Boolean,
    onDuration: (ShareDuration) -> Unit,
    onAdmission: (ExitNodeAdmission) -> Unit,
    onRelayEnabled: (Boolean) -> Unit,
    onRelayHostname: (String) -> Unit,
    onRelayDerpPort: (String) -> Unit,
    onRelayStunPort: (String) -> Unit,
    onStart: () -> Unit
) {
    Text(
        text = "Guests exit through this phone’s IP address and use your data plan and battery.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .background(SurfaceDark)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    )
    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

    if (blockedReason != null) {
        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Notice(blockedReason, YellowWarning, WarningSurface, WarningBorder)
        }
    }

    // 1. Duration — single-row segmented control (zero wrapping, zero wasted vertical space).
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Duration",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                text = if (duration.isTimed) "Auto-stops at expiry" else "Manual stop · approval required",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(10.dp))
        DurationSegmentedBar(duration = duration, onDuration = onDuration)
    }

    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))

    // 2. Device approval
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = "Device approval",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary
        )
        Spacer(Modifier.height(4.dp))
        AdmissionOption(
            selected = admission == ExitNodeAdmission.APPROVAL,
            title = "Approve each device",
            body = "New guests stay pending until you allow them.",
            onClick = { onAdmission(ExitNodeAdmission.APPROVAL) }
        )
        AdmissionOption(
            selected = admission == ExitNodeAdmission.OPEN,
            title = "No approval required",
            body = if (duration.isTimed) {
                "Anyone with the code can connect until it expires."
            } else {
                "Requires a time limit so a leaked code cannot run indefinitely."
            },
            enabled = duration.isTimed,
            onClick = { onAdmission(ExitNodeAdmission.OPEN) }
        )
    }

    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))

    // 3. Relay — compact 2-segment toggle; expands inputs only for self-hosted custom relay.
    RelaySection(
        relay = relay,
        onEnabled = onRelayEnabled,
        onHostname = onRelayHostname,
        onDerpPort = onRelayDerpPort,
        onStunPort = onRelayStunPort
    )

    if (pinFooter) {
        Spacer(Modifier.weight(1f))
    } else {
        Spacer(Modifier.height(12.dp))
    }

    // Bottom docked disclosure + primary action.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = "Keep the device charging or screen on while sharing. Disable Android’s “Block connections without VPN” while active.",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onStart,
            enabled = blockedReason == null && relay.problem == null,
            colors = TailcatButtons.filled(),
            shape = TailcatShapes.Control,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
        ) {
            Text(
                text = "Start sharing",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
        }
    }
}

@Composable
private fun DurationSegmentedBar(
    duration: ShareDuration,
    onDuration: (ShareDuration) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .panel(TailcatShapes.Control, fill = SurfaceDark)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        ShareDuration.entries.forEach { option ->
            val isSelected = option == duration
            val shortLabel = when (option) {
                ShareDuration.QUARTER_HOUR -> "15m"
                ShareDuration.HOUR -> "1h"
                ShareDuration.FOUR_HOURS -> "4h"
                ShareDuration.DAY -> "24h"
                ShareDuration.NO_LIMIT -> "∞"
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isSelected) AccentFill else Color.Transparent)
                    .semantics {
                        selected = isSelected
                        contentDescription = option.label
                    }
                    .clickable(role = Role.RadioButton) { onDuration(option) }
            ) {
                Text(
                    text = shortLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = if (isSelected) TextPrimary else TextSecondary,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun RelaySection(
    relay: ShareRelay,
    onEnabled: (Boolean) -> Unit,
    onHostname: (String) -> Unit,
    onDerpPort: (String) -> Unit,
    onStunPort: (String) -> Unit
) {
    val hostProblem = ExitNodeRelay.validateHostname(relay.hostname)
    val derpOk = relay.derpPort.toIntOrNull()?.let { it in 1..65535 } == true
    val stunOk = relay.stunPort.toIntOrNull()?.let { it in 1..65535 } == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Text(
            text = "Relay",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .panel(TailcatShapes.Control, fill = SurfaceDark)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            listOf(false to "Automatic", true to "Custom relay").forEach { (isCustom, label) ->
                val isSelected = relay.enabled == isCustom
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (isSelected) AccentFill else Color.Transparent)
                        .semantics { selected = isSelected }
                        .clickable(role = Role.RadioButton) { onEnabled(isCustom) }
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = if (isSelected) TextPrimary else TextSecondary,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (!relay.enabled) {
            Text(
                text = "Nearest public DERP relay by measured latency.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        } else {
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = relay.hostname,
                onValueChange = onHostname,
                label = { Text("Relay hostname") },
                placeholder = { Text("derp.example.com") },
                singleLine = true,
                isError = hostProblem != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = relay.derpPort,
                    onValueChange = onDerpPort,
                    label = { FieldLabel("DERP port") },
                    singleLine = true,
                    isError = !derpOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = relay.stunPort,
                    onValueChange = onStunPort,
                    label = { FieldLabel("STUN port") },
                    singleLine = true,
                    isError = !stunOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = relay.problem ?: "Self-hosted relay with valid TLS; embedded in the invite code.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = if (relay.problem != null) RedDegraded else TextMuted
                )
            )
        }
    }
}

@Composable
private fun AdmissionOption(
    selected: Boolean,
    title: String,
    body: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 6.dp)
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(
                selectedColor = AccentMint,
                unselectedColor = BorderSubtle,
                disabledSelectedColor = TextMuted,
                disabledUnselectedColor = BorderSubtle
            ),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = if (enabled) TextPrimary else TextMuted,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) TextSecondary else TextMuted
            )
        }
    }
}

@Composable
private fun StartingContent() {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(color = AccentMint, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(12.dp))
            Text("Starting exit node and connecting to relay…", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        }
    }
}

// ---- sharing ----------------------------------------------------------------

@Composable
private fun SharingContent(
    token: String,
    stats: ExitNodeStats,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onStop: () -> Unit,
    onCopied: () -> Unit
) {
    val activeGuests = stats.guests.filter { it.approved }

    CodeAndSummaryCard(
        token = token,
        stats = stats,
        approvedCount = activeGuests.size,
        onCopied = onCopied
    )

    if (stats.pending.isNotEmpty()) {
        Card(fill = WarningSurface, border = WarningBorder) {
            SectionLabel("Pending approval", color = YellowWarning)
            if (stats.suspiciousRequests) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "More than one device is requesting access. The code may have been shared — approve only devices you recognize.",
                    style = MaterialTheme.typography.bodySmall,
                    color = YellowWarning
                )
            }
            stats.pending.forEachIndexed { idx, device ->
                if (idx > 0) {
                    HorizontalDivider(color = WarningBorder, modifier = Modifier.padding(top = 10.dp))
                }
                PendingRow(device, onApprove, onDeny)
            }
        }
    }

    Card {
        SectionLabel("Approved devices")
        if (activeGuests.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (stats.openAdmission) {
                    "No devices connected yet."
                } else {
                    "No approved devices yet. New guests appear above for approval."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        activeGuests.forEachIndexed { idx, device ->
            if (idx > 0) {
                HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(top = 8.dp))
            }
            GuestRow(device, onRevoke)
        }
    }

    OutlinedButton(
        onClick = onStop,
        colors = TailcatButtons.dangerOutlined(),
        border = TailcatButtons.dangerBorder(),
        shape = TailcatShapes.Control,
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
    ) {
        Text("Stop sharing", style = MaterialTheme.typography.titleMedium)
    }
    Text(
        text = "Stopping discards the session keys immediately; this code cannot be reused.",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        modifier = Modifier.padding(horizontal = 2.dp)
    )
}

@Composable
private fun CodeAndSummaryCard(
    token: String,
    stats: ExitNodeStats,
    approvedCount: Int,
    onCopied: () -> Unit
) {
    val context = LocalContext.current
    val matrix = remember(token) { runCatching { encodeTokenQr(token) }.getOrNull() }
    val totalBytes = stats.bytesFromGuests + stats.bytesToGuests

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(AccentMint, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Exit node running",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
        }
        Spacer(Modifier.height(12.dp))

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val qrSize = minOf(maxWidth - 24.dp, 190.dp).coerceAtLeast(140.dp)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (matrix != null) {
                    QrMatrixCanvas(matrix, Modifier.size(qrSize))
                } else {
                    Text(
                        "The code is too large for a QR image. Use Copy invite code.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        copySensitive(context, token)
                        onCopied()
                    },
                    colors = TailcatButtons.filled(),
                    shape = TailcatShapes.Control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Copy invite code", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (stats.openAdmission) {
            Notice(
                "Open access: anyone with this code can use your connection until expiry.",
                RedDegraded,
                ErrorSurface,
                ErrorBorder
            )
        } else {
            Text(
                text = "Approval required · Screenshots are blocked while this code is visible.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("Approved", approvedCount.toString(), Modifier.weight(1f))
            Stat("Transferred", TrafficFormat.formatBytes(totalBytes), Modifier.weight(1f))
            Stat("Open flows", stats.activeFlows.toString(), Modifier.weight(1f))
        }
        if (stats.policyRejections > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${stats.policyRejections} blocked attempts to reach this phone or its local network.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun PendingRow(device: PendingDevice, onApprove: (String) -> Unit, onDeny: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(deviceShortId(device.key), style = TailcatText.Mono, color = TextPrimary)
        Text("Requesting connection", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onDeny(device.key) },
                colors = TailcatButtons.outlined(),
                border = TailcatButtons.outlinedBorder(),
                shape = TailcatShapes.Control,
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                Text("Deny", maxLines = 1, softWrap = false)
            }
            Button(
                onClick = { onApprove(device.key) },
                colors = TailcatButtons.filled(),
                shape = TailcatShapes.Control,
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                Text("Approve", maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun GuestRow(device: GuestDevice, onRevoke: (String) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(deviceShortId(device.key), style = TailcatText.Mono, color = TextPrimary)
            Text(
                text = when {
                    device.flows == 0L -> "Approved, no active flows"
                    device.activeFlows > 0 -> "${device.activeFlows} open · ${TrafficFormat.formatBytes(device.totalBytes)}"
                    else -> "Idle · ${TrafficFormat.formatBytes(device.totalBytes)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        TextButton(onClick = { onRevoke(device.key) }) {
            Text("Remove", color = RedDegraded, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = value,
            style = TailcatText.Mono.copy(fontWeight = FontWeight.SemiBold, color = TextPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EndedContent(message: String, onDone: () -> Unit) {
    Card {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            text = "This invite code is no longer valid.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
    }
    Button(
        onClick = onDone,
        colors = TailcatButtons.filled(),
        shape = TailcatShapes.Control,
        modifier = Modifier.fillMaxWidth().height(46.dp)
    ) { Text("Close") }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
}

@Composable
private fun Card(
    fill: Color = SurfaceDark,
    border: Color = BorderSubtle,
    content: @Composable () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .panel(TailcatShapes.Card, fill = fill, border = border)
            .padding(14.dp)
    ) { content() }
}

@Composable
private fun SectionLabel(text: String, color: Color = TextPrimary) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = color)
}

@Composable
private fun Notice(message: String, color: Color, fill: Color, border: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .panel(TailcatShapes.Tile, fill = fill, border = border)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/** A ticking wall clock in seconds so the countdown updates between engine polls. */
@Composable
private fun rememberNowSec(): State<Long> = produceState(System.currentTimeMillis() / 1000) {
    while (true) {
        value = System.currentTimeMillis() / 1000
        delay(1_000)
    }
}

internal fun formatRemaining(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

/** Copies the code and, on Android 13+, flags it sensitive in the clipboard preview. */
private fun copySensitive(context: Context, token: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("OpenTailcat sharing code", token)
    if (Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    clipboard.setPrimaryClip(clip)
}
