package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText

enum class ExitNodeAdmission {
    /** Unknown devices wait for the host's approval. The safe default. */
    APPROVAL,

    /** Any holder of the code connects until it expires. Always time-limited. */
    OPEN
}

/**
 * A relay the host runs, instead of the nearest public one. The region is
 * embedded in the code this phone mints, so a guest needs no configuration of
 * its own: pairing is enough.
 *
 * A relay only ever sees WireGuard ciphertext, but a public relay still sees
 * the metadata (which keys talk, when, and how much), and "nearest" is picked
 * from the host's latency alone. Naming a private relay keeps that first-party
 * and lets the operator place it for the pair.
 *
 * [hostname] must be the DNS name the relay's TLS certificate covers. Ports
 * default to the standard DERP and STUN ones.
 */
data class ExitNodeRelay(
    val hostname: String,
    val derpPort: Int = DEFAULT_DERP_PORT,
    val stunPort: Int = DEFAULT_STUN_PORT
) {
    init {
        validateHostname(hostname)?.let { throw InvalidExitNodeConfigException(it) }
        if (derpPort !in 1..65535) {
            throw InvalidExitNodeConfigException(uiText(R.string.share_config_error_relay_derp_port))
        }
        if (stunPort !in 1..65535) {
            throw InvalidExitNodeConfigException(uiText(R.string.share_config_error_relay_stun_port))
        }
    }

    /** The host name without incidental whitespace from a text field. */
    val host: String get() = hostname.trim()

    companion object {
        const val DEFAULT_DERP_PORT = 443
        const val DEFAULT_STUN_PORT = 3478

        /**
         * A user-facing problem with [hostname], or null when it looks usable.
         * The native engine is still the authority; this only fails fast in the
         * UI. Kept in step with `exitNodeRelayJSON.region` in the Go bridge.
         */
        fun validateHostname(hostname: String): UiText? {
            val host = hostname.trim()
            if (host.isEmpty()) return uiText(R.string.share_relay_error_empty)
            if (host.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f || it in "/?#@:\\%" }) {
                return uiText(R.string.share_relay_error_url)
            }
            val lower = host.lowercase()
            if (lower == "none") {
                return uiText(R.string.share_relay_error_invalid)
            }
            val withoutTrailingDot = host.removeSuffix(".")
            if (withoutTrailingDot.isEmpty() || host.startsWith(".") || withoutTrailingDot.contains("..")) {
                return uiText(R.string.share_relay_error_invalid)
            }
            val normalized = withoutTrailingDot.lowercase()
            if (normalized == "localhost" || normalized.endsWith(".localhost") || normalized == "ip6-localhost") {
                return uiText(R.string.share_relay_error_localhost)
            }
            if (normalized == "metadata.google.internal" || normalized == "metadata.internal") {
                return uiText(R.string.share_relay_error_forbidden_host)
            }
            val labels = withoutTrailingDot.split('.')
            if (labels.size == 4 && labels.all(::isIpv4Label)) {
                return uiText(R.string.share_relay_error_ip)
            }
            if (labels.size >= 4) {
                for (i in 0..labels.size - 4) {
                    if (labels.subList(i, i + 4).all(::isIpv4Label)) {
                        return uiText(R.string.share_relay_error_embedded_ip)
                    }
                }
            }
            return null
        }

        private fun isIpv4Label(part: String): Boolean {
            if (part.isEmpty() || part.length > 3 || !part.all(Char::isDigit)) return false
            // Leading zeroes are not dotted-decimal, matching the token parser.
            if (part.length > 1 && part.startsWith("0")) return false
            return (part.toIntOrNull() ?: return false) in 0..255
        }

        /** Validates the three text fields the share screen edits. */
        fun problem(hostname: String, derpPort: String, stunPort: String): UiText? {
            validateHostname(hostname)?.let { return it }
            if (derpPort.toIntOrNull() !in 1..65535) return uiText(R.string.share_relay_error_derp_port)
            if (stunPort.toIntOrNull() !in 1..65535) return uiText(R.string.share_relay_error_stun_port)
            return null
        }
    }
}

/**
 * A relay or session setting that cannot be used. It stays an
 * [IllegalArgumentException] (as `require` threw before) and carries the
 * user-facing reason as [text]; its [message] is only a debugging aid.
 */
class InvalidExitNodeConfigException(val text: UiText) : IllegalArgumentException(text.toString())

/**
 * One sharing session. [ttlSeconds] null means no time limit: the session
 * lasts until the host stops it (or Android kills the app). That is allowed
 * only with [ExitNodeAdmission.APPROVAL], here and natively, so a leaked code
 * never grants standing access on its own.
 *
 * [relay] null uses the nearest public relay.
 */
data class ExitNodeConfig(
    val ttlSeconds: Long?,
    val admission: ExitNodeAdmission = ExitNodeAdmission.APPROVAL,
    val relay: ExitNodeRelay? = null
) {
    init {
        if (ttlSeconds == null) {
            if (admission != ExitNodeAdmission.APPROVAL) {
                throw InvalidExitNodeConfigException(uiText(R.string.share_config_error_no_limit_needs_approval))
            }
        } else if (ttlSeconds !in 1..MAX_TTL_SECONDS) {
            throw InvalidExitNodeConfigException(uiText(R.string.share_config_error_ttl_range))
        }
    }

    val hasTimeLimit: Boolean get() = ttlSeconds != null

    companion object {
        const val MAX_TTL_SECONDS = 24 * 60 * 60L
    }
}

/**
 * The host side of a Tailcat session: this phone as the exit gateway. It is
 * separate from [NativeEngine], the client tunnel, and shares none of its
 * state; see AGENTS.md for why the two never run together.
 *
 * Calls block and must not run on the main thread.
 */
interface NativeExitNode {
    val availability: EngineAvailability

    /** Starts a session with fresh keys and returns its `tc...` code. A credential: never log it. */
    fun start(config: ExitNodeConfig): String

    /** JSON in the schema [com.tailcat.vpn.core.exitnode.ExitNodeStats] parses. */
    fun statsJson(): String

    fun approve(deviceKey: String)
    fun deny(deviceKey: String)

    /** Withdraws a device's access and drops its connection. */
    fun revoke(deviceKey: String): Boolean

    /** Idempotent, bounded. Discarding the session's keys revokes every code it issued. */
    fun stop()
}

/**
 * Used by builds whose native engine has no exit-node exports. Reports why, so
 * the UI says so instead of offering a switch that does nothing.
 */
object UnavailableExitNode : NativeExitNode {
    override val availability = EngineAvailability(
        isAvailable = false,
        message = uiText(R.string.share_engine_not_included_sentence)
    )

    private fun unavailable(): Nothing = throw UiTextException(availability.message)

    override fun start(config: ExitNodeConfig): String = unavailable()
    override fun statsJson(): String = unavailable()
    override fun approve(deviceKey: String) = unavailable()
    override fun deny(deviceKey: String) = unavailable()
    override fun revoke(deviceKey: String): Boolean = unavailable()
    override fun stop() = Unit
}
