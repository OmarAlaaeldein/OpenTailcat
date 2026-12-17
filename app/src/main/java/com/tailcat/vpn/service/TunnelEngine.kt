package com.tailcat.vpn.service

import android.util.Log
import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText
import com.tailcat.golib.engine.Engine
import com.tailcat.golib.engine.SocketProtector
import com.tailcat.golib.engine.SpeedProgress
import org.json.JSONObject

/** [message] is shown to the user (Connect banner, Settings), resolved in the UI. */
data class EngineAvailability(
    val isAvailable: Boolean,
    val message: UiText,
    val testRouting: Boolean = false
)

/**
 * A failure raised on the Kotlin side of the engine boundary. [message] is
 * English and stable: logs and [StartRetry.isPermanentEngineError] match on
 * it. [text] is the same message for the user, translated when shown.
 * Errors produced by the Go engine are not wrapped in this type; they keep
 * their raw message and are shown as is.
 */
class EngineException(
    message: String,
    val text: UiText,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

data class EngineCapabilities(
    val apiVersion: Int,
    val dataPlane: Boolean,
    val wireGuard: Boolean,
    val magicsock: Boolean,
    val twoPhaseStart: Boolean,
    val ipv4: Boolean,
    val ipv6: Boolean,
    val tcp: Boolean,
    val udp: Boolean,
    val dns: Boolean,
    val liveStats: Boolean,
    val cancelSafeLifecycle: Boolean,
    /**
     * True while the native engine advertises a test-routing build rather than
     * an accepted release. Display-only; does not gate Connect.
     */
    val testRouting: Boolean = false
) {
    /**
     * Verifies dual-stack default-route capabilities. OpenTailcat installs
     * 0.0.0.0/0 and ::/0 after pumps, so requireIpv6 defaults to true.
     * Older API versions (< 2) or any false/missing required capability will fail closed.
     */
    fun satisfiesRouteRequirements(requireIpv6: Boolean = true): Boolean {
        if (apiVersion < REQUIRED_API_VERSION) return false
        if (!dataPlane || !wireGuard || !magicsock || !twoPhaseStart) return false
        if (!ipv4 || !tcp || !udp || !dns || !liveStats || !cancelSafeLifecycle) return false
        if (requireIpv6 && !ipv6) return false
        return true
    }

    companion object {
        const val REQUIRED_API_VERSION = 2

        private val KNOWN_FIELDS = setOf(
            "apiVersion",
            "dataPlane",
            "wireGuard",
            "magicsock",
            "twoPhaseStart",
            "ipv4",
            "ipv6",
            "tcp",
            "udp",
            "dns",
            "liveStats",
            "cancelSafeLifecycle",
            "testRouting"
        )

        fun fromJson(raw: String): EngineCapabilities {
            val json = JSONObject(raw)
            val unknown = json.keys().asSequence().filterNot { it in KNOWN_FIELDS }.sorted().toList()
            if (unknown.isNotEmpty()) {
                val fields = unknown.joinToString()
                throw EngineException(
                    "VPN engine advertised unknown capability fields: $fields",
                    uiText(R.string.vpn_engine_unknown_capabilities, fields)
                )
            }
            return EngineCapabilities(
                apiVersion = json.optInt("apiVersion", 0),
                dataPlane = json.optBoolean("dataPlane", false),
                wireGuard = json.optBoolean("wireGuard", false),
                magicsock = json.optBoolean("magicsock", false),
                twoPhaseStart = json.optBoolean("twoPhaseStart", false),
                ipv4 = json.optBoolean("ipv4", false),
                ipv6 = json.optBoolean("ipv6", false),
                tcp = json.optBoolean("tcp", false),
                udp = json.optBoolean("udp", false),
                dns = json.optBoolean("dns", false),
                liveStats = json.optBoolean("liveStats", false),
                cancelSafeLifecycle = json.optBoolean("cancelSafeLifecycle", false),
                testRouting = json.optBoolean("testRouting", false)
            )
        }
    }
}

/**
 * Fail-closed boundary around the Go Mobile AAR.
 *
 * A compatible engine must explicitly advertise a working data plane with complete
 * protocol capabilities (API v2). Bundling a scaffold, outdated AAR, or incomplete
 * engine can therefore never create a full-device route that nobody pumps.
 */
class TunnelEngine : NativeEngine {

    /** False when the Go library cannot be loaded (for example on a host JVM). */
    private val loaded: Boolean by lazy { runCatching { Engine.touch() }.isSuccess }

    /** The availability and its English reason, for exceptions and logs. */
    private class Inspection(val availability: EngineAvailability, val reason: String)

    private val inspection: Inspection by lazy { inspectAvailability() }

    override val availability: EngineAvailability
        get() = inspection.availability

    /** Fails closed with the availability message when the engine cannot be used. */
    private fun requireAvailable() {
        if (!inspection.availability.isAvailable) {
            throw EngineException(inspection.reason, inspection.availability.message)
        }
    }

    override fun prepare(token: String) {
        requireAvailable()
        require(token.isNotBlank()) { "Connection token is empty" }
        call("prepare") { Engine.prepare(token) }
    }

    override fun attachTun(tunFd: Int) {
        requireAvailable()
        require(tunFd >= 0) { "Invalid TUN file descriptor" }
        call("attachTun") { Engine.attachTun(tunFd.toLong()) }
    }

    override fun detachTun() {
        if (!loaded) return
        call("detachTun") { Engine.detachTun() }
    }

    override fun disarmPumps() {
        if (!loaded) return
        call("disarmPumps") { Engine.disarmPumps() }
    }

    override fun setSocketProtector(protect: ((Int) -> Boolean)?) {
        if (!loaded) return
        call("setSocketProtector") {
            val nativeProtector = protect?.let { fn ->
                SocketProtector { fd -> fn(fd.toInt()) }
            }
            Engine.setSocketProtector(nativeProtector)
        }
    }

    override fun setCountryBlocklist(prefixes: String, resolverIp: String) {
        // No silent fallback: with the engine unavailable the start fails anyway,
        // and a filter the user asked for must never be skipped.
        requireAvailable()
        call("setCountryBlocklist") { Engine.setCountryBlocklist(prefixes, resolverIp) }
    }

    override fun updateNetworkState(networkStateJson: String) {
        if (!loaded) return
        runCatching { call("updateNetworkState") { Engine.updateNetworkState(networkStateJson) } }
            .onFailure { error ->
                Log.w("TunnelEngine", "updateNetworkState failed (${error.javaClass.simpleName})")
            }
    }

    override fun stop() {
        if (!loaded) return
        call("stop") { Engine.stop() }
    }

    override fun getStats(): NetworkMetrics {
        requireAvailable()
        val raw = call("getStatsJSON") { Engine.getStatsJSON() }
            ?: throw EngineException(
                "Tunnel engine returned invalid telemetry",
                uiText(R.string.vpn_engine_invalid_telemetry)
            )
        return NetworkMetrics.fromJson(raw)
    }

    override fun measureTunnelPingMs(): Long {
        requireAvailable()
        return call("measureTunnelPingMS") { Engine.measureTunnelPingMS() }
    }

    override fun measureTunnelDownloadMbps(onProgress: (Double, Float) -> Unit): Double {
        requireAvailable()
        return call("measureTunnelDownloadMbps") { Engine.measureTunnelDownloadMbps(speedProgress(onProgress)) }
    }

    override fun measureTunnelUploadMbps(onProgress: (Double, Float) -> Unit): Double {
        requireAvailable()
        return call("measureTunnelUploadMbps") { Engine.measureTunnelUploadMbps(speedProgress(onProgress)) }
    }

    private fun speedProgress(onProgress: (Double, Float) -> Unit) =
        SpeedProgress { mbps, fraction -> onProgress(mbps, fraction.toFloat()) }

    private fun inspectAvailability(): Inspection {
        if (!loaded) {
            return Inspection(
                EngineAvailability(
                    isAvailable = false,
                    message = uiText(R.string.vpn_engine_not_installed)
                ),
                "VPN engine is not installed in this build"
            )
        }

        return runCatching {
            val raw = call("getCapabilitiesJSON") { Engine.getCapabilitiesJSON() }
                ?: throw EngineException(
                    "VPN engine returned invalid capabilities",
                    uiText(R.string.vpn_engine_invalid_capabilities)
                )
            val caps = EngineCapabilities.fromJson(raw)

            if (caps.apiVersion < EngineCapabilities.REQUIRED_API_VERSION) {
                val actual = caps.apiVersion.toString()
                val required = EngineCapabilities.REQUIRED_API_VERSION.toString()
                throw EngineException(
                    "VPN engine API version $actual is outdated (requires v$required); failing closed",
                    uiText(R.string.vpn_engine_outdated, actual, required)
                )
            }
            if (!caps.satisfiesRouteRequirements()) {
                val missing = mutableListOf<String>()
                if (!caps.dataPlane) missing.add("dataPlane")
                if (!caps.wireGuard) missing.add("wireGuard")
                if (!caps.magicsock) missing.add("magicsock")
                if (!caps.twoPhaseStart) missing.add("twoPhaseStart")
                if (!caps.ipv4) missing.add("ipv4")
                if (!caps.ipv6) missing.add("ipv6")
                if (!caps.tcp) missing.add("tcp")
                if (!caps.udp) missing.add("udp")
                if (!caps.dns) missing.add("dns")
                if (!caps.liveStats) missing.add("liveStats")
                if (!caps.cancelSafeLifecycle) missing.add("cancelSafeLifecycle")
                val names = missing.joinToString(", ")
                throw EngineException(
                    "VPN engine data plane is not production-ready (missing: $names)",
                    uiText(R.string.vpn_engine_not_ready, names)
                )
            }

            Inspection(
                EngineAvailability(true, uiText(R.string.vpn_engine_ready), testRouting = caps.testRouting),
                "VPN engine ready"
            )
        }.getOrElse {
            Inspection(
                EngineAvailability(false, it.userFacingText(R.string.vpn_engine_unavailable)),
                it.message ?: "VPN engine is unavailable"
            )
        }
    }

    /**
     * Go errors arrive as checked exceptions; callers expect
     * IllegalStateException with the Go message. A LinkageError means this
     * AAR lacks the method, which no retry can fix.
     */
    private inline fun <T> call(name: String, block: () -> T): T {
        return try {
            block()
        } catch (error: LinkageError) {
            throw EngineException("VPN engine is missing $name", uiText(R.string.vpn_engine_missing_call, name), error)
        } catch (error: Exception) {
            // A Go message stays raw (it is shown untranslated and matched by StartRetry).
            val message = error.message
                ?: throw EngineException(
                    "VPN engine operation failed",
                    uiText(R.string.vpn_engine_operation_failed),
                    error
                )
            throw IllegalStateException(message, error)
        }
    }
}
