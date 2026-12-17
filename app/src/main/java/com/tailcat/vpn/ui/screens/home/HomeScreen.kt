package com.tailcat.vpn.ui.screens.home

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailcat.vpn.R
import com.tailcat.vpn.core.NetworkType
import com.tailcat.vpn.core.model.GatewayProfile
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.SecureWindowWhile
import com.tailcat.vpn.ui.screens.home.components.ConnectionOverview
import com.tailcat.vpn.ui.screens.home.components.powerRingSize
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.text.resolve
import com.tailcat.vpn.ui.text.toUiText
import com.tailcat.vpn.ui.text.uiText
import com.tailcat.vpn.ui.theme.TextPrimary
import kotlinx.coroutines.flow.collectLatest

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = viewModel(),
    onNavigateToSettings: () -> Unit = {},
    onNavigateToApps: () -> Unit = {},
    onNavigateToCountries: () -> Unit = {},
    onNavigateToSpeedTest: () -> Unit = {},
    onNavigateToShare: () -> Unit = {}
) {
    val context = LocalContext.current
    val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
    val metrics by viewModel.networkMetrics.collectAsStateWithLifecycle()
    val egressInfo by viewModel.egressInfo.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val networkType by viewModel.activeNetworkType.collectAsStateWithLifecycle()
    val lastError by viewModel.lastError.collectAsStateWithLifecycle()
    val isSharing by viewModel.isSharing.collectAsStateWithLifecycle()
    val alwaysOnStatus by viewModel.alwaysOnStatus.collectAsStateWithLifecycle()
    val appliedExclusions by viewModel.appliedExclusions.collectAsStateWithLifecycle()
    val appliedBlockedCountries by viewModel.appliedBlockedCountries.collectAsStateWithLifecycle()
    val configuredExcludedCount by viewModel.configuredExcludedAppsCount.collectAsStateWithLifecycle()
    val configuredBlockedCount by viewModel.configuredBlockedCountriesCount.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refreshPolicySummary()
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.uiEvent.collectLatest { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<GatewayProfile?>(null) }

    SecureWindowWhile(showAddDialog)

    val isDeviceOffline = networkType == NetworkType.NONE

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.connect()
        } else {
            viewModel.showMessage(uiText(R.string.home_vpn_permission_denied))
        }
    }

    val requestVpnConsent: () -> Unit = {
        try {
            val vpnIntent = VpnService.prepare(context)
            if (vpnIntent != null) {
                vpnPermissionLauncher.launch(vpnIntent)
            } else {
                viewModel.connect()
            }
        } catch (e: Exception) {
            viewModel.showMessage(e.toUiText(R.string.home_vpn_permission_request_failed))
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        requestVpnConsent()
    }

    val onToggleClicked: () -> Unit = {
        if (tunnelState != TunnelState.DISCONNECTED) {
            viewModel.toggleVpn()
        } else if (activeProfile == null && profiles.isEmpty()) {
            showAddDialog = true
        } else if (viewModel.canStartTunnel()) {
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                requestVpnConsent()
            }
        }
    }

    val effectiveExcludedCount = if (tunnelState != TunnelState.DISCONNECTED && appliedExclusions != null) {
        appliedExclusions!!.size
    } else {
        configuredExcludedCount
    }
    val effectiveBlockedCount = if (tunnelState != TunnelState.DISCONNECTED && appliedBlockedCountries != null) {
        appliedBlockedCountries!!.size
    } else {
        configuredBlockedCount
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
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
            HomeTopBar(
                activeProfile = activeProfile,
                profiles = profiles,
                isDeviceOffline = isDeviceOffline,
                isSharing = isSharing,
                engineAvailability = viewModel.engineAvailability,
                lastError = lastError,
                onSelectProfile = viewModel::selectProfile,
                onDeleteProfile = { pendingDelete = it },
                onAddProfile = { showAddDialog = true },
                onNavigateToSpeedTest = onNavigateToSpeedTest,
                onNavigateToShare = onNavigateToShare
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val ringSize = powerRingSize(
                availableHeight = maxHeight,
                availableWidth = (maxWidth - 32.dp).coerceAtLeast(0.dp)
            )
            val compactScroll = maxHeight < 430.dp
            val containerModifier = if (compactScroll) {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            }
            Column(modifier = containerModifier) {
                ConnectionOverview(
                    tunnelState = tunnelState,
                    metrics = metrics,
                    egressInfo = egressInfo,
                    activeProfile = activeProfile,
                    hasProfiles = profiles.isNotEmpty(),
                    isDeviceOffline = isDeviceOffline,
                    engineAvailable = viewModel.engineAvailability.isAvailable,
                    alwaysOnStatus = alwaysOnStatus,
                    excludedAppsCount = effectiveExcludedCount,
                    blockedCountriesCount = effectiveBlockedCount,
                    ringSize = ringSize,
                    fillViewport = !compactScroll,
                    onToggleVpn = onToggleClicked,
                    onRefreshIp = viewModel::refreshIp,
                    onOpenDnsSettings = onNavigateToSettings,
                    onOpenApps = onNavigateToApps,
                    onOpenCountries = onNavigateToCountries,
                    modifier = if (!compactScroll) Modifier.fillMaxSize() else Modifier
                )
            }
        }
    }

    pendingDelete?.let { profile ->
        DeleteProfileDialog(
            profile = profile,
            onConfirm = {
                viewModel.deleteProfile(profile.id)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }

    if (showAddDialog) {
        AddProfileDialog(
            isDeviceOffline = isDeviceOffline,
            onSave = viewModel::addProfileFromToken,
            onDismiss = { showAddDialog = false }
        )
    }
}
