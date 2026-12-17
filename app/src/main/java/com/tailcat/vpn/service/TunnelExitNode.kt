package com.tailcat.vpn.service

import com.tailcat.golib.engine.Engine
import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import org.json.JSONObject

/**
 * gomobile implementation of [NativeExitNode]. Thin on purpose: it turns Go's
 * checked exceptions into IllegalStateException with the Go message (shown to
 * the user untranslated), its own failures into [UiTextException], and
 * nothing here logs the token or device keys.
 */
class TunnelExitNode : NativeExitNode {

    override val availability: EngineAvailability by lazy { inspectAvailability() }

    override fun start(config: ExitNodeConfig): String {
        if (!availability.isAvailable) throw UiTextException(availability.message)
        return call("startExitNode") { Engine.startExitNode(configJson(config)) }
            ?.takeIf { it.isNotBlank() }
            ?: throw UiTextException(uiText(R.string.share_error_no_code))
    }

    override fun statsJson(): String =
        call("exitNodeStatsJSON") { Engine.exitNodeStatsJSON() }
            ?: throw UiTextException(uiText(R.string.share_error_no_status))

    override fun approve(deviceKey: String) = call("exitNodeApprove") { Engine.exitNodeApprove(deviceKey) }

    override fun deny(deviceKey: String) = call("exitNodeDeny") { Engine.exitNodeDeny(deviceKey) }

    override fun revoke(deviceKey: String): Boolean = call("exitNodeRevoke") { Engine.exitNodeRevoke(deviceKey) }

    override fun stop() {
        if (!availability.isAvailable) return
        call("stopExitNode") { Engine.stopExitNode() }
    }

    private fun inspectAvailability(): EngineAvailability {
        if (runCatching { Engine.touch() }.isFailure) {
            return EngineAvailability(false, uiText(R.string.share_engine_not_installed))
        }
        // A side-effect-free probe: an AAR without the exports throws a
        // LinkageError; one that has them answers (here, with "never started").
        return try {
            Engine.exitNodeStatsJSON()
            EngineAvailability(true, uiText(R.string.share_engine_ready))
        } catch (_: LinkageError) {
            EngineAvailability(false, uiText(R.string.share_engine_not_included))
        } catch (_: Exception) {
            EngineAvailability(true, uiText(R.string.share_engine_ready))
        }
    }

    private inline fun <T> call(name: String, block: () -> T): T = try {
        block()
    } catch (error: LinkageError) {
        throw UiTextException(uiText(R.string.share_error_native_missing, name), error)
    } catch (error: Exception) {
        // The Go message is raw engine text; only a missing one gets ours.
        val message = error.message
        throw if (message != null) {
            IllegalStateException(message, error)
        } else {
            UiTextException(uiText(R.string.share_error_engine_failed), error)
        }
    }

    companion object {
        /** The JSON the native `startExitNode` expects; unknown fields are rejected there. */
        fun configJson(config: ExitNodeConfig): String = JSONObject()
            .apply {
                val ttl = config.ttlSeconds
                if (ttl == null) put("noExpiry", true) else put("ttlSeconds", ttl)
            }
            .put(
                "admission",
                when (config.admission) {
                    ExitNodeAdmission.APPROVAL -> "approval"
                    ExitNodeAdmission.OPEN -> "open"
                }
            )
            .apply {
                config.relay?.let { relay ->
                    put(
                        "relay",
                        JSONObject()
                            .put("hostname", relay.host)
                            .put("derpPort", relay.derpPort)
                            .put("stunPort", relay.stunPort)
                    )
                }
            }
            .toString()
    }
}
