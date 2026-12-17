package com.tailcat.vpn.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailcat.vpn.BuildConfig
import com.tailcat.vpn.R
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.geo.CountryInfo
import com.tailcat.vpn.ui.text.ltr
import com.tailcat.vpn.ui.text.ltrContent
import com.tailcat.vpn.ui.text.resolve
import com.tailcat.vpn.ui.theme.BorderSubtle
import com.tailcat.vpn.ui.theme.SurfaceElevated
import com.tailcat.vpn.ui.theme.TailcatText
import com.tailcat.vpn.ui.theme.TextMuted
import com.tailcat.vpn.ui.theme.TextPrimary
import com.tailcat.vpn.ui.theme.TextSecondary
import com.tailcat.vpn.ui.theme.YellowWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SettingsSubScreen { APPS, COUNTRIES }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    activeSubScreen: SettingsSubScreen? = null,
    onSubScreenChange: (SettingsSubScreen?) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onNavigateToSpeedTest: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = remember { TailcatApplication.instance }
    val store = app.preferencesStore
    val engineAvailability = app.tunnelEngine.availability
    val updatesViewModel: SettingsViewModel? = if (BuildConfig.UPDATER_ENABLED) viewModel() else null
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    if (updatesViewModel != null) {
        LaunchedEffect(updatesViewModel) {
            updatesViewModel.uiEvent.collect { message ->
                val text = message.resolve(context)
                scope.launch { snackbarHostState.showSnackbar(text) }
            }
        }
    }

    var mtuText by rememberSaveable { mutableStateOf(store.defaultMtu.toString()) }
    var dnsText by rememberSaveable { mutableStateOf(store.defaultDns) }
    var excludedApps by remember { mutableStateOf(store.splitTunnelExcludedApps) }
    var appQuery by rememberSaveable { mutableStateOf("") }
    var debugMode by remember { mutableStateOf(store.debugMode) }
    var blockedCountries by remember { mutableStateOf(store.blockedCountries) }
    var countryQuery by rememberSaveable { mutableStateOf("") }

    var countryLoad by remember { mutableStateOf<Result<List<CountryInfo>>?>(null) }
    LaunchedEffect(activeSubScreen) {
        if (activeSubScreen == SettingsSubScreen.COUNTRIES && countryLoad == null) {
            countryLoad = withContext(Dispatchers.IO) { runCatching { app.countryRanges.countries() } }
        }
    }

    val installedApps by produceState<List<AppInfoItem>?>(initialValue = null, context, activeSubScreen) {
        if (activeSubScreen == SettingsSubScreen.APPS && value == null) {
            value = withContext(Dispatchers.IO) { loadInstalledApps(context) }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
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
            if (activeSubScreen != null) {
                TopAppBar(
                    title = {
                        Text(
                            text = when (activeSubScreen) {
                                SettingsSubScreen.APPS -> stringResource(R.string.settings_split_tunnel_title)
                                SettingsSubScreen.COUNTRIES -> stringResource(R.string.country_filter_title)
                            },
                            color = TextPrimary
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { onSubScreenChange(null) }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                stringResource(R.string.common_back),
                                tint = TextPrimary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            } else {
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
                            text = stringResource(R.string.settings_title),
                            style = MaterialTheme.typography.headlineLarge,
                            color = TextPrimary
                        )
                        Text(
                            text = ltr("v${BuildConfig.VERSION_NAME}"),
                            style = TailcatText.MonoSmall.ltrContent(),
                            color = TextMuted
                        )
                    }
                    HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
                }
            }
        }
    ) { innerPadding ->
        when (activeSubScreen) {
            SettingsSubScreen.APPS -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                AppExclusionsTab(
                    app = app,
                    installedApps = installedApps,
                    appQuery = appQuery,
                    onAppQueryChange = { appQuery = it },
                    excludedApps = excludedApps,
                    onExcludedAppsChange = { updated ->
                        excludedApps = updated
                        store.splitTunnelExcludedApps = updated
                    }
                )
            }

            SettingsSubScreen.COUNTRIES -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                CountryBlockTab(
                    app = app,
                    countries = countryLoad?.getOrNull(),
                    loadFailed = countryLoad?.isFailure == true,
                    query = countryQuery,
                    onQueryChange = { countryQuery = it },
                    blocked = blockedCountries,
                    onBlockedChange = { updated ->
                        blockedCountries = updated
                        store.blockedCountries = updated
                    }
                )
            }

            null -> BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
            ) {
                val useFlexFooter = maxHeight >= 590.dp
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    SettingsSectionLabel(stringResource(R.string.settings_section_network))
                    ActiveProfileDnsCard(app)
                    SettingsRowDivider()
                    ProfileDefaultsCard(
                        store = store,
                        mtuText = mtuText,
                        onMtuTextChange = { mtuText = it },
                        dnsText = dnsText,
                        onDnsTextChange = { dnsText = it }
                    )
                    SettingsRowDivider()
                    val excludedCount = excludedApps.size
                    SettingsNavRow(
                        title = stringResource(R.string.settings_split_tunnel_title),
                        subtitle = stringResource(R.string.settings_split_tunnel_subtitle),
                        value = pluralStringResource(R.plurals.settings_split_tunnel_count, excludedCount, excludedCount),
                        valueColor = if (excludedCount > 0) YellowWarning else TextSecondary,
                        onClick = { onSubScreenChange(SettingsSubScreen.APPS) }
                    )
                    SettingsRowDivider()
                    val blockedCount = blockedCountries.size
                    SettingsNavRow(
                        title = stringResource(R.string.country_filter_title),
                        subtitle = stringResource(R.string.country_filter_subtitle),
                        value = if (blockedCount > 0) {
                            pluralStringResource(R.plurals.country_blocked_count, blockedCount, blockedCount)
                        } else {
                            stringResource(R.string.common_off)
                        },
                        onClick = { onSubScreenChange(SettingsSubScreen.COUNTRIES) }
                    )
                    SettingsRowDivider()
                    AlwaysOnCard()

                    SettingsSectionLabel(stringResource(R.string.settings_section_diagnostics_app))
                    DiagnosticsCard(
                        debugMode = debugMode,
                        onDebugModeChange = { checked ->
                            debugMode = checked
                            store.debugMode = checked
                        }
                    )
                    SettingsRowDivider()
                    EngineStatusCard(engineAvailability)
                    if (BuildConfig.UPDATER_ENABLED && updatesViewModel != null) {
                        SettingsRowDivider()
                        SettingsUpdatesCard(viewModel = updatesViewModel)
                    }
                    SettingsRowDivider()
                    AboutCard()

                    if (useFlexFooter) {
                        Spacer(Modifier.weight(1f))
                    }
                    SettingsFooter()
                }
            }
        }
    }
}
