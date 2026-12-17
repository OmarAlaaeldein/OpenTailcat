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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import com.tailcat.vpn.R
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
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.asString
import com.tailcat.vpn.ui.text.ltr
import com.tailcat.vpn.ui.text.ltrContent
import com.tailcat.vpn.ui.text.resolve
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
        // Resolved when shown, so a message follows the current locale.
        viewModel.events.collect { snackbar.showSnackbar(it.resolve(context)) }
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
                        text = stringResource(R.string.share_title),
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
                            stringResource(R.string.share_no_limit)
                        } else {
                            stringResource(
                                R.string.share_time_left,
                                ltr(formatRemaining((expires - now).coerceAtLeast(0)))
                            )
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
                    !viewModel.availability.isAvailable -> viewModel.availability.message.asString()
                    tunnelState != TunnelState.DISCONNECTED ->
                        stringResource(R.string.share_blocked_vpn_connected)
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

            else -> {
                val copiedMessage = stringResource(R.string.share_code_copied)
                Column(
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
                            onCopied = { scope.launch { snackbar.showSnackbar(copiedMessage) } }
                        )
                        is ExitNodeUiState.Ended -> EndedContent(s.message, viewModel::acknowledgeEnded)
                        ExitNodeUiState.Idle -> Unit
                    }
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
        text = stringResource(R.string.share_setup_intro),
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
                text = stringResource(R.string.share_duration_title),
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                text = stringResource(
                    if (duration.isTimed) R.string.share_duration_hint_timed else R.string.share_duration_hint_no_limit
                ),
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
            text = stringResource(R.string.share_admission_title),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary
        )
        Spacer(Modifier.height(4.dp))
        AdmissionOption(
            selected = admission == ExitNodeAdmission.APPROVAL,
            title = stringResource(R.string.share_admission_approval_title),
            body = stringResource(R.string.share_admission_approval_body),
            onClick = { onAdmission(ExitNodeAdmission.APPROVAL) }
        )
        AdmissionOption(
            selected = admission == ExitNodeAdmission.OPEN,
            title = stringResource(R.string.share_admission_open_title),
            body = stringResource(
                if (duration.isTimed) R.string.share_admission_open_body else R.string.share_admission_open_needs_limit
            ),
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
            text = stringResource(R.string.share_setup_disclosure),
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
                text = stringResource(R.string.share_start_sharing),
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
            val label = stringResource(option.labelRes)
            // Compact symbols, the same in every language; the full label is
            // the accessibility name.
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
                        contentDescription = label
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
            text = stringResource(R.string.share_relay_title),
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
            listOf(
                false to stringResource(R.string.share_relay_automatic),
                true to stringResource(R.string.share_relay_custom)
            ).forEach { (isCustom, label) ->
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
                text = stringResource(R.string.share_relay_automatic_body),
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        } else {
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = relay.hostname,
                onValueChange = onHostname,
                label = { Text(stringResource(R.string.share_relay_hostname)) },
                placeholder = { Text("derp.example.com", style = LocalTextStyle.current.ltrContent()) },
                singleLine = true,
                textStyle = LocalTextStyle.current.ltrContent(),
                isError = hostProblem != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = relay.derpPort,
                    onValueChange = onDerpPort,
                    label = { FieldLabel(stringResource(R.string.share_relay_derp_port)) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.ltrContent(),
                    isError = !derpOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = relay.stunPort,
                    onValueChange = onStunPort,
                    label = { FieldLabel(stringResource(R.string.share_relay_stun_port)) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.ltrContent(),
                    isError = !stunOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = relay.problem?.asString() ?: stringResource(R.string.share_relay_custom_body),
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
            Text(stringResource(R.string.share_starting), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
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
            SectionLabel(stringResource(R.string.share_pending_title), color = YellowWarning)
            if (stats.suspiciousRequests) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.share_pending_suspicious),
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
        SectionLabel(stringResource(R.string.share_approved_title))
        if (activeGuests.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    if (stats.openAdmission) R.string.share_no_devices_connected else R.string.share_no_approved_devices
                ),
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
        Text(stringResource(R.string.share_stop_sharing), style = MaterialTheme.typography.titleMedium)
    }
    Text(
        text = stringResource(R.string.share_stop_note),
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
                text = stringResource(R.string.share_running),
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
                        stringResource(R.string.share_qr_too_large),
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
                    Text(stringResource(R.string.share_copy_code), maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (stats.openAdmission) {
            Notice(
                stringResource(R.string.share_open_access_warning),
                RedDegraded,
                ErrorSurface,
                ErrorBorder
            )
        } else {
            Text(
                text = stringResource(R.string.share_approval_note),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat(stringResource(R.string.share_stat_approved), approvedCount.toString(), Modifier.weight(1f))
            Stat(stringResource(R.string.share_stat_transferred), TrafficFormat.formatBytes(totalBytes), Modifier.weight(1f))
            Stat(stringResource(R.string.share_stat_open_flows), stats.activeFlows.toString(), Modifier.weight(1f))
        }
        if (stats.policyRejections > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = pluralStringResource(
                    R.plurals.share_blocked_attempts,
                    stats.policyRejections.toPluralCount(),
                    stats.policyRejections
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun PendingRow(device: PendingDevice, onApprove: (String) -> Unit, onDeny: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(deviceShortId(device.key), style = TailcatText.Mono.ltrContent(), color = TextPrimary)
        Text(stringResource(R.string.share_requesting_connection), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onDeny(device.key) },
                colors = TailcatButtons.outlined(),
                border = TailcatButtons.outlinedBorder(),
                shape = TailcatShapes.Control,
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                Text(stringResource(R.string.share_deny), maxLines = 1, softWrap = false)
            }
            Button(
                onClick = { onApprove(device.key) },
                colors = TailcatButtons.filled(),
                shape = TailcatShapes.Control,
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                Text(stringResource(R.string.share_approve), maxLines = 1, softWrap = false)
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
            Text(deviceShortId(device.key), style = TailcatText.Mono.ltrContent(), color = TextPrimary)
            val bytes = ltr(TrafficFormat.formatBytes(device.totalBytes))
            Text(
                text = when {
                    device.flows == 0L -> stringResource(R.string.share_guest_no_flows)
                    device.activeFlows > 0 -> pluralStringResource(
                        R.plurals.share_guest_open_flows,
                        device.activeFlows.toPluralCount(),
                        device.activeFlows
                    ) + " · " + bytes
                    else -> stringResource(R.string.share_guest_idle) + " · " + bytes
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        TextButton(onClick = { onRevoke(device.key) }) {
            Text(stringResource(R.string.share_remove), color = RedDegraded, fontWeight = FontWeight.Medium)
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
private fun EndedContent(message: UiText, onDone: () -> Unit) {
    Card {
        Text(message.asString(), style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.share_code_no_longer_valid),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
    }
    Button(
        onClick = onDone,
        colors = TailcatButtons.filled(),
        shape = TailcatShapes.Control,
        modifier = Modifier.fillMaxWidth().height(46.dp)
    ) { Text(stringResource(R.string.common_close)) }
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

/** A count for choosing a plural form; counts beyond Int range all take the "other" form anyway. */
private fun Long.toPluralCount(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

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
    val clip = ClipData.newPlainText(context.getString(R.string.share_clip_label), token)
    if (Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    clipboard.setPrimaryClip(clip)
}
