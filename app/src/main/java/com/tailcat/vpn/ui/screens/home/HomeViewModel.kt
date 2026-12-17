package com.tailcat.vpn.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tailcat.vpn.R
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.NetworkType
import com.tailcat.vpn.core.model.DnsPolicy
import com.tailcat.vpn.core.model.GatewayProfile
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.service.ExitNodeUiState
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel : ViewModel() {

    private val app = TailcatApplication.instance
    private val tunnelController = app.tunnelController
    private val profileRepository = app.profileRepository
    private val networkMonitor = app.networkMonitor

    val tunnelState: StateFlow<TunnelState> = tunnelController.tunnelState
    val networkMetrics: StateFlow<NetworkMetrics> = tunnelController.networkMetrics
    val egressInfo = tunnelController.egressInfo
    val activeProfile: StateFlow<GatewayProfile?> = profileRepository.activeProfile
    val profiles: StateFlow<List<GatewayProfile>> = profileRepository.profiles
    val activeNetworkType: StateFlow<NetworkType> = networkMonitor.activeNetworkType
    val lastError = tunnelController.lastError
    val engineAvailability = tunnelController.engineAvailability
    val alwaysOnStatus = tunnelController.alwaysOnStatus
    val appliedExclusions = tunnelController.appliedExclusions
    val appliedBlockedCountries = tunnelController.appliedBlockedCountries

    private val _configuredExcludedAppsCount = MutableStateFlow(app.preferencesStore.splitTunnelExcludedApps.size)
    val configuredExcludedAppsCount: StateFlow<Int> = _configuredExcludedAppsCount.asStateFlow()

    private val _configuredBlockedCountriesCount = MutableStateFlow(app.preferencesStore.blockedCountries.size)
    val configuredBlockedCountriesCount: StateFlow<Int> = _configuredBlockedCountriesCount.asStateFlow()

    /** True while this phone is serving as an exit gateway (the opposite role). */
    val isSharing: StateFlow<Boolean> = app.exitNodeController.state
        .map { it is ExitNodeUiState.Starting || it is ExitNodeUiState.Sharing }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), app.exitNodeController.isActive)

    /** Snackbar messages, resolved against the current locale when shown. */
    private val _uiEvent = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val uiEvent: SharedFlow<UiText> = _uiEvent.asSharedFlow()

    init {
        viewModelScope.launch {
            tunnelController.tunnelEvents.collect { message ->
                _uiEvent.emit(message)
            }
        }
    }

    /** Refreshes policy counts after returning from Settings sub-screens. */
    fun refreshPolicySummary() {
        _configuredExcludedAppsCount.value = app.preferencesStore.splitTunnelExcludedApps.size
        _configuredBlockedCountriesCount.value = app.preferencesStore.blockedCountries.size
    }

    fun refreshIp() {
        if (tunnelState.value != TunnelState.DISCONNECTED) return
        if (!networkMonitor.isOnline) {
            viewModelScope.launch {
                _uiEvent.emit(uiText(R.string.home_refresh_ip_offline))
            }
            return
        }
        tunnelController.refreshPublicIp()
    }

    fun canStartTunnel(): Boolean {
        val error = tunnelController.validateStartRequest()
        if (error != null) {
            viewModelScope.launch { _uiEvent.emit(error) }
            return false
        }
        return true
    }

    fun showMessage(message: UiText) {
        viewModelScope.launch { _uiEvent.emit(message) }
    }

    fun toggleVpn(): Boolean {
        when (tunnelState.value) {
            TunnelState.DISCONNECTED -> {
                return tunnelController.startTunnel()
            }
            TunnelState.CONNECTED,
            TunnelState.CONNECTING,
            TunnelState.RECONNECTING,
            TunnelState.DEGRADED -> {
                tunnelController.stopTunnel()
            }
        }
        return true
    }

    /**
     * Starts the VPN only when it is off. Permission callbacks land after the
     * Activity resumes, when a restore may already have started it; a toggle
     * would stop that start.
     */
    fun connect(): Boolean =
        if (tunnelState.value == TunnelState.DISCONNECTED) tunnelController.startTunnel() else true

    fun selectProfile(profile: GatewayProfile) {
        val changed = profile.id != activeProfile.value?.id
        if (!profileRepository.setActiveProfile(profile)) {
            showMessage(uiText(R.string.home_profile_select_failed))
            return
        }
        if (changed) {
            tunnelController.clearLastError()
            stopSessionForProfileChange()
        }
    }

    /**
     * A running session keeps using the gateway it started with; stop it so
     * the screen never names one gateway while traffic goes to another.
     */
    private fun stopSessionForProfileChange() {
        if (tunnelState.value == TunnelState.DISCONNECTED) return
        tunnelController.stopTunnel()
        viewModelScope.launch {
            _uiEvent.emit(uiText(R.string.home_gateway_changed))
        }
    }

    fun addProfileFromToken(
        name: String,
        token: String,
        customDns: String = app.preferencesStore.defaultDns,
        dnsPolicy: DnsPolicy = DnsPolicy.PROFILE_RESOLVER
    ): Result<GatewayProfile> {
        val previous = activeProfile.value?.id
        return profileRepository.addOrUpdateFromToken(name, token, customDns, dnsPolicy).onSuccess { saved ->
            if (saved.id != previous) {
                stopSessionForProfileChange()
            } else if (tunnelState.value != TunnelState.DISCONNECTED) {
                showMessage(uiText(R.string.home_gateway_updated))
            }
        }
    }

    fun deleteProfile(id: String) {
        if (activeProfile.value?.id == id) {
            if (tunnelState.value != TunnelState.DISCONNECTED) {
                tunnelController.stopTunnel()
            }
            tunnelController.clearLastError()
        }
        profileRepository.deleteProfile(id)
        showMessage(uiText(R.string.home_profile_deleted))
    }
}
