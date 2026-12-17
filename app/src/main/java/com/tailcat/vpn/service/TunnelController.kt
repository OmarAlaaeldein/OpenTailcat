package com.tailcat.vpn.service

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log
import androidx.core.content.ContextCompat
import com.tailcat.vpn.R
import com.tailcat.vpn.core.NetworkMonitor
import com.tailcat.vpn.core.NetworkType
import com.tailcat.vpn.core.ip.IpAuditor
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.core.token.TokenParser
import com.tailcat.vpn.core.token.TokenValidationState
import com.tailcat.vpn.data.PreferencesStorage
import com.tailcat.vpn.data.ProfileRepository
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.pluralText
import com.tailcat.vpn.ui.text.resolve
import com.tailcat.vpn.ui.text.uiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class TunnelController(
    private val context: Context,
    private val profileRepository: ProfileRepository,
    private val networkMonitor: NetworkMonitor,
    private val tunnelEngine: NativeEngine,
    private val preferences: PreferencesStorage,
    private val interlockLock: Any = Any()
) {

    internal val roleInterlock: Any get() = interlockLock

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** All network-state updates go through here, in order. */
    val networkState = NetworkStateDelivery(
        snapshot = { networkMonitor.getNetworkStateJSON() },
        deliver = { tunnelEngine.updateNetworkState(it) },
        scope = scope
    )

    val ipAuditor = IpAuditor()
    val egressInfo = ipAuditor.egressInfo
    private var ipAuditJob: Job? = null

    private val _tunnelState = MutableStateFlow(TunnelState.DISCONNECTED)
    val tunnelState: StateFlow<TunnelState> = _tunnelState.asStateFlow()

    /** Errors to show once (snackbar); resolved against the locale when shown. */
    private val _tunnelEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 1)
    val tunnelEvents: SharedFlow<UiText> = _tunnelEvents.asSharedFlow()

    private val _networkMetrics = MutableStateFlow(NetworkMetrics())
    val networkMetrics: StateFlow<NetworkMetrics> = _networkMetrics.asStateFlow()

    private val _lastError = MutableStateFlow<UiText?>(null)
    val lastError: StateFlow<UiText?> = _lastError.asStateFlow()

    // Reported by the running VPN service; null while it is not running.
    private val _alwaysOnStatus = MutableStateFlow<AlwaysOnStatus?>(null)
    val alwaysOnStatus: StateFlow<AlwaysOnStatus?> = _alwaysOnStatus.asStateFlow()

    fun setAlwaysOnStatus(status: AlwaysOnStatus?) {
        _alwaysOnStatus.value = status
    }

    // Split-tunnel exclusions the running session applied; null while stopped.
    private val _appliedExclusions = MutableStateFlow<Set<String>?>(null)
    val appliedExclusions: StateFlow<Set<String>?> = _appliedExclusions.asStateFlow()

    fun setAppliedExclusions(packages: Set<String>?) {
        _appliedExclusions.value = packages
    }

    // Countries the running session blocks; null while stopped.
    private val _appliedBlockedCountries = MutableStateFlow<Set<String>?>(null)
    val appliedBlockedCountries: StateFlow<Set<String>?> = _appliedBlockedCountries.asStateFlow()

    fun setAppliedBlockedCountries(countries: Set<String>?) {
        _appliedBlockedCountries.value = countries
    }

    val engineAvailability: EngineAvailability
        get() = tunnelEngine.availability

    private var pollingJob: Job? = null

    /**
     * Set by the VPN service while it owns a session. The poll loop hands an
     * engine-initiated failure to it, so the service reconnects with backoff
     * instead of tearing the VPN down for good.
     */
    @Volatile
    var sessionFailureHandler: ((UiText) -> Unit)? = null

    /** True from [onEngineConnected] until that session ends or fails. */
    @Volatile
    private var sessionLive = false

    /**
     * Serializes session-state transitions. The poll loop and the network
     * listener read engine stats outside it and publish only if the session
     * they observed is still live, so a poll that was already running when
     * the session stopped cannot write CONNECTED or stale telemetry back
     * (TLA+ model, F6). Cancelling a coroutine does not interrupt it.
     */
    private val stateLock = Any()

    /** Session counter; bumped whenever a session starts or ends. */
    private var sessionGeneration = 0L

    private inline fun ifSessionCurrent(generation: Long, block: () -> Unit) {
        synchronized(stateLock) {
            if (sessionLive && sessionGeneration == generation) block()
        }
    }

    private fun endSession(state: TunnelState) {
        synchronized(stateLock) {
            sessionLive = false
            sessionGeneration++
            pollingJob?.cancel()
            _tunnelState.value = state
            _networkMetrics.value = NetworkMetrics()
        }
    }

    init {
        refreshPublicIp()

        networkMonitor.setOnNetworkStateChangedListener { networkType, _ ->
            // Never invoke JNI/Go on the NetworkCallback thread synchronously.
            networkState.onChanged()
            when {
                networkType == NetworkType.NONE -> {
                    // Match the atomic transition in the lifecycle model. A
                    // separate read/write can restore RECONNECTING after stop.
                    _tunnelState.compareAndSet(TunnelState.CONNECTED, TunnelState.RECONNECTING)
                    _tunnelState.compareAndSet(TunnelState.DEGRADED, TunnelState.RECONNECTING)
                }
                // Only a live session may return to CONNECTED; RECONNECTING also
                // covers a service restart that has not finished its routed TUN.
                networkType != NetworkType.NONE && _tunnelState.value == TunnelState.RECONNECTING &&
                    sessionLive -> {
                    val generation = synchronized(stateLock) { sessionGeneration }
                    scope.launch(Dispatchers.IO) {
                        runCatching { tunnelEngine.getStats() }
                            .onSuccess { metrics ->
                                ifSessionCurrent(generation) {
                                    if (!networkMonitor.isOnline) return@ifSessionCurrent
                                    _networkMetrics.value = metrics
                                    if (_tunnelState.value == TunnelState.RECONNECTING &&
                                        EngineHealth.shouldConnect(metrics, unixNow())
                                    ) {
                                        _tunnelState.value = TunnelState.CONNECTED
                                    }
                                }
                            }
                    }
                }
            }
        }
    }

    fun refreshPublicIp() {
        if (_tunnelState.value != TunnelState.DISCONNECTED) return
        ipAuditJob?.cancel()
        ipAuditJob = scope.launch {
            if (_tunnelState.value == TunnelState.DISCONNECTED) {
                ipAuditor.fetchCurrentEgress()
            }
        }
    }

    fun clearLastError() {
        _lastError.value = null
    }

    fun setTunnelState(state: TunnelState) {
        if (state != TunnelState.DISCONNECTED) {
            ipAuditJob?.cancel()
        }
        _tunnelState.value = state
    }

    /**
     * Returns why a start cannot proceed, or null. [requireOnline] is for
     * explicit Connect taps; service starts (Always-on at boot, captive
     * portals, restores) must not need a validated network, because the
     * service retries the handshake until the network is usable.
     */
    /**
     * Set by the exit-node controller: returns why the VPN must not start
     * (the phone is sharing), or null. It sits in [validateStartRequest], which
     * every start path runs, including the service's Always-on start.
     */
    @Volatile
    var startBlocker: (() -> UiText?)? = null

    fun validateStartRequest(requireOnline: Boolean = true): UiText? {
        startBlocker?.invoke()?.let { return it }
        if (!profileRepository.reloadIfUnreadable()) return ProfileRepository.UNREADABLE_TEXT
        val profile = profileRepository.activeProfile.value
            ?: return uiText(R.string.vpn_start_no_token)
        if (requireOnline && !networkMonitor.isOnline) {
            return uiText(R.string.vpn_start_offline)
        }

        return when (val validation = TokenParser.validate(profile.token)) {
            is TokenValidationState.Valid -> {
                if (tunnelEngine.availability.isAvailable) null else tunnelEngine.availability.message
            }
            is TokenValidationState.Expired -> uiText(R.string.vpn_start_token_expired)
            is TokenValidationState.LegacyReissueRequired -> uiText(R.string.vpn_start_token_legacy)
            is TokenValidationState.Invalid -> validation.reason
            TokenValidationState.Empty -> uiText(R.string.vpn_start_token_empty)
        }
    }

    /**
     * Called when the UI starts or resumes. Only the VPN service promotes a
     * session to CONNECTED: promoting from engine stats here once declared
     * CONNECTED during the host-routes-only startup phase. This only restores
     * a VPN the user still wants but that is not running.
     */
    fun onUiResumed() {
        if (_tunnelState.value != TunnelState.DISCONNECTED) return
        scope.launch { restoreIfWanted() }
    }

    fun restoreIfWanted(): Boolean {
        if (!VpnRestore.shouldRestore(
                vpnWanted = preferences.vpnWanted,
                state = _tunnelState.value,
                validationError = validateStartRequest(requireOnline = false)
            )
        ) {
            return false
        }
        return startTunnel(userInitiated = false)
    }

    /**
     * [userInitiated] starts come from the Connect button: they need a
     * validated network and report a failed handshake instead of retrying.
     */
    fun startTunnel(userInitiated: Boolean = true): Boolean {
        synchronized(interlockLock) {
            val error = validateStartRequest(requireOnline = userInitiated)
            if (error != null) {
                reportError(error)
                return false
            }

            return runCatching {
                // Automatic restoration has no Activity to obtain consent. Do not
                // enqueue a foreground-service start until Android has granted it.
                if (VpnService.prepare(context) != null) {
                    throw UiTextException(TailcatVpnService.VPN_PERMISSION_REQUIRED)
                }
                ipAuditJob?.cancel()
                preferences.vpnWanted = true
                _lastError.value = null
                _tunnelState.value = TunnelState.CONNECTING
                val intent = Intent(context, TailcatVpnService::class.java).apply {
                    action = TailcatVpnService.ACTION_START_VPN
                    putExtra(TailcatVpnService.EXTRA_USER_INITIATED, userInitiated)
                }
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrElse {
                onVpnStartFailed(it.userFacingText(R.string.vpn_android_start_failed))
                false
            }
        }
    }

    fun stopPolling() {
        pollingJob?.cancel()
    }

    fun stopTunnel() {
        preferences.vpnWanted = false
        _lastError.value = null
        stopPolling()
        val intent = Intent(context, TailcatVpnService::class.java).apply {
            action = TailcatVpnService.ACTION_STOP_VPN
        }
        runCatching { context.startService(intent) }
            .onFailure { onVpnStartFailed(it.userFacingText(R.string.vpn_android_stop_failed)) }
    }

    fun onEngineConnected(initialMetrics: NetworkMetrics) {
        val now = unixNow()
        if (!EngineHealth.shouldConnect(initialMetrics, now)) {
            throw EngineException("The VPN engine is not running.", uiText(R.string.vpn_engine_not_running))
        }
        _lastError.value = null
        val generation = synchronized(stateLock) {
            sessionGeneration++
            _networkMetrics.value = initialMetrics
            _tunnelState.value = TunnelState.CONNECTED
            sessionLive = true
            pollingJob?.cancel()
            sessionGeneration
        }

        val job = scope.launch {
            var consecutiveFailures = 0
            var consecutiveStaleHealth = 0
            var onlineSince: Long? = if (networkMonitor.isOnline) 0L else null
            while (isActive && _tunnelState.value != TunnelState.DISCONNECTED) {
                runCatching { tunnelEngine.getStats() }
                    .onSuccess { metrics ->
                        consecutiveFailures = 0
                        var current = false
                        ifSessionCurrent(generation) {
                            current = true
                            _networkMetrics.value = metrics
                        }
                        if (!current) return@launch
                        val polledAt = unixNow()
                        onlineSince = EngineHealth.nextOnlineSince(onlineSince, networkMonitor.isOnline, polledAt)
                        val reason = EngineHealth.teardownReason(metrics, polledAt, onlineSince)
                        consecutiveStaleHealth = EngineHealth.nextStalePollCount(
                            reason,
                            consecutiveStaleHealth
                        )
                        val tearDown = when (reason) {
                            EngineHealth.TeardownReason.Healthy -> false
                            is EngineHealth.TeardownReason.HealthStale ->
                                EngineHealth.stalePollsRequireTeardown(consecutiveStaleHealth)
                            else -> true // PumpFailed / GatewayLost: fail closed immediately
                        }
                        if (tearDown) {
                            // Keep background failures diagnosable without
                            // exposing tokens, gateway addresses or raw stats.
                            val diagnostic = when (reason) {
                                EngineHealth.TeardownReason.Healthy -> "HEALTHY"
                                is EngineHealth.TeardownReason.PumpFailed -> "PUMP_FAILED"
                                is EngineHealth.TeardownReason.HealthStale -> "HEALTH_STALE age=${reason.ageSec}s"
                                is EngineHealth.TeardownReason.GatewayLost -> "GATEWAY_LOST age=${reason.ageSec}s"
                            }
                            onSessionFailed(generation, dataPlaneFailureMessage(reason, metrics), diagnostic)
                            return@launch
                        }
                        if (reason == EngineHealth.TeardownReason.Healthy) {
                            // Pumps live but live DiscoPing is stale: degraded, still usable.
                            ifSessionCurrent(generation) {
                                if (_tunnelState.value != TunnelState.RECONNECTING || networkMonitor.isOnline) {
                                    _tunnelState.value = if (metrics.discoStale) {
                                        TunnelState.DEGRADED
                                    } else {
                                        TunnelState.CONNECTED
                                    }
                                }
                            }
                        }
                    }
                    .onFailure {
                        consecutiveFailures++
                        if (consecutiveFailures >= MAX_TELEMETRY_FAILURES) {
                            onSessionFailed(
                                generation,
                                if (preferences.debugMode) {
                                    pluralText(
                                        R.plurals.vpn_lost_engine_debug,
                                        consecutiveFailures,
                                        consecutiveFailures,
                                        it.userFacingText(R.string.vpn_no_detail)
                                    )
                                } else {
                                    uiText(R.string.vpn_lost_engine)
                                },
                                "STATS_UNAVAILABLE"
                            )
                            return@launch
                        }
                    }
                delay(METRICS_POLL_INTERVAL_MS)
            }
        }
        synchronized(stateLock) {
            if (sessionGeneration == generation) pollingJob = job else job.cancel()
        }
    }

    /**
     * An engine-initiated failure ended the live session. While the user
     * still wants the VPN and the service owns the session, the service
     * reconnects with backoff (the notification stays up and names the
     * cause); otherwise the VPN stops as before.
     */
    private fun onSessionFailed(generation: Long, cause: UiText, diagnostic: String) {
        val handler = synchronized(stateLock) {
            // A stop or a newer session already superseded this one.
            if (!sessionLive || sessionGeneration != generation) return
            val handler = sessionFailureHandler
            endSession(
                if (handler != null && preferences.vpnWanted) TunnelState.RECONNECTING
                else _tunnelState.value
            )
            handler
        }
        Log.w("TailcatVpn", "Tunnel health failure: $diagnostic")
        reportError(cause)
        if (handler != null && preferences.vpnWanted) {
            handler(cause)
        } else {
            stopTunnel()
        }
    }

    fun onVpnStopped() {
        endSession(TunnelState.DISCONNECTED)
        refreshPublicIp()
    }

    /**
     * A non-UI start failed and the service will retry in [retryInMs]. The
     * user still wants the VPN, so vpnWanted stays set; the error is shown
     * without a new event per attempt.
     */
    fun onStartRetrying(message: UiText, retryInMs: Long) {
        endSession(TunnelState.RECONNECTING)
        // The cause loses its final full stop so the retry sentence can follow
        // it; that needs the resolved text. It is resolved again on the next
        // attempt (at most 30 s later), so a locale change catches up then.
        val cause = message.resolve(context).trimEnd(*SENTENCE_ENDINGS)
        _lastError.value = uiText(R.string.vpn_start_retrying, cause, (retryInMs / 1000).toInt())
    }

    /**
     * [serviceStopping]: the service calls shutdown() right after this, and its
     * onVpnStopped sets DISCONNECTED. Until then the state stays as it is, so
     * the UI does not offer Connect while that shutdown is still running; a
     * Connect accepted then would be cancelled by it (TLA+ finding N1).
     */
    fun onVpnStartFailed(message: UiText, serviceStopping: Boolean = false) {
        // Resume/process recreation must not retry a start Android has rejected.
        // A new explicit Connect request sets this again after UI consent.
        preferences.vpnWanted = false
        endSession(if (serviceStopping) _tunnelState.value else TunnelState.DISCONNECTED)
        refreshPublicIp()
        reportError(message)
    }

    private fun reportError(message: UiText) {
        _lastError.value = message
        _tunnelEvents.tryEmit(message)
    }

    /**
     * User-facing data-plane failure: always names the cause; with debug mode
     * on, appends a raw telemetry snapshot so failures are diagnosable from
     * the banner alone. Debug output never changes routing or lockdown. The
     * snapshot is technical and stays in English.
     */
    private fun dataPlaneFailureMessage(
        reason: EngineHealth.TeardownReason,
        metrics: NetworkMetrics
    ): UiText {
        val cause = EngineHealth.shortCause(reason)
        if (!preferences.debugMode) return uiText(R.string.vpn_data_plane_failed, cause)
        val drops = metrics.dropCounters
        val healthAge = (unixNow() - metrics.healthUnixSec).coerceAtLeast(0L)
        val snapshot = "[debug state=${metrics.state}" +
            " transport=${metrics.transportType} tcpOnly=${metrics.tcpOnly} ipv6Egress=${metrics.ipv6Egress}" +
            " healthAge=${healthAge}s rtt=${metrics.rttLatencyMs}ms" +
            " dns=${metrics.dnsQueries} tcp=${metrics.tcpPackets} udp=${metrics.udpPackets}" +
            " drops=${drops.malformedIp}/${drops.mtuExceeded}/${drops.queueExhaustion}/${drops.policyRejections}" +
            "/${drops.linkQueueDrops}/${drops.udpBufferDrops}" +
            " egressErr=${metrics.egressAuditError ?: "-"}]"
        return uiText(R.string.vpn_data_plane_failed_debug, cause, snapshot)
    }

    companion object {
        private const val METRICS_POLL_INTERVAL_MS = 1_000L
        // One failed JNI stats read is not a dead engine; three in a row is.
        private const val MAX_TELEMETRY_FAILURES = 3

        fun unixNow(): Long = System.currentTimeMillis() / 1000L

        /**
         * Full stops trimmed from a failure before "Retrying in …": Latin,
         * CJK, Urdu and Devanagari sentence endings.
         */
        private val SENTENCE_ENDINGS = charArrayOf('.', '。', '۔', '।')
    }
}
