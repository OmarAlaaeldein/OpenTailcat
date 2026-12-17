package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelExitNodeTest {

    @Test
    fun configJsonMatchesTheNativeContract() {
        val approval = JSONObject(TunnelExitNode.configJson(ExitNodeConfig(3600, ExitNodeAdmission.APPROVAL)))
        assertEquals(3600L, approval.getLong("ttlSeconds"))
        assertEquals("approval", approval.getString("admission"))
        assertEquals("only the fields Go accepts", setOf("ttlSeconds", "admission"), approval.keys().asSequence().toSet())

        val open = JSONObject(TunnelExitNode.configJson(ExitNodeConfig(60, ExitNodeAdmission.OPEN)))
        assertEquals("open", open.getString("admission"))
    }

    @Test
    fun aShareWithoutATimeLimitSendsNoExpiryAndNoTtl() {        val json = JSONObject(TunnelExitNode.configJson(ExitNodeConfig(null, ExitNodeAdmission.APPROVAL)))
        assertTrue(json.getBoolean("noExpiry"))
        assertEquals("approval", json.getString("admission"))
        assertEquals(setOf("noExpiry", "admission"), json.keys().asSequence().toSet())
    }

    @Test
    fun aCustomRelayIsSentUnderRelay() {
        val relay = ExitNodeRelay("derp.example.com", derpPort = 8443, stunPort = 3479)
        val json = JSONObject(TunnelExitNode.configJson(ExitNodeConfig(60, relay = relay)))
        val wire = json.getJSONObject("relay")
        assertEquals("derp.example.com", wire.getString("hostname"))
        assertEquals(8443, wire.getInt("derpPort"))
        assertEquals(3479, wire.getInt("stunPort"))
        assertEquals(
            "only the fields Go accepts",
            setOf("ttlSeconds", "admission", "relay"),
            json.keys().asSequence().toSet()
        )

        val defaults = JSONObject(TunnelExitNode.configJson(ExitNodeConfig(60, relay = ExitNodeRelay("derp.example.com"))))
            .getJSONObject("relay")
        assertEquals(443, defaults.getInt("derpPort"))
        assertEquals(3478, defaults.getInt("stunPort"))
    }

    @Test
    fun relayHostsAreValidatedBeforeTheEngineSeesThem() {
        assertEquals(uiText(R.string.share_relay_error_empty), ExitNodeRelay.validateHostname("   "))
        assertEquals(uiText(R.string.share_relay_error_url), ExitNodeRelay.validateHostname("https://derp.example.com"))
        assertEquals(uiText(R.string.share_relay_error_url), ExitNodeRelay.validateHostname("derp.example.com:8443"))
        assertEquals(uiText(R.string.share_relay_error_ip), ExitNodeRelay.validateHostname("203.0.113.10"))
        assertEquals(uiText(R.string.share_relay_error_localhost), ExitNodeRelay.validateHostname("localhost"))
        assertEquals(
            uiText(R.string.share_relay_error_forbidden_host),
            ExitNodeRelay.validateHostname("metadata.google.internal")
        )
        assertEquals(null, ExitNodeRelay.validateHostname(" derp.example.com "))

        assertEquals(null, ExitNodeRelay.problem("derp.example.com", "443", "3478"))
        assertEquals(uiText(R.string.share_relay_error_derp_port), ExitNodeRelay.problem("derp.example.com", "0", "3478"))
        assertEquals(
            uiText(R.string.share_relay_error_stun_port),
            ExitNodeRelay.problem("derp.example.com", "443", "70000")
        )
        assertNotNull(ExitNodeRelay.validateHostname("localhost."))
        assertNotNull(ExitNodeRelay.validateHostname("foo..bar"))
        assertNotNull(ExitNodeRelay.validateHostname("derp.example%eth0"))
        assertNotNull(ExitNodeRelay.validateHostname("none"))
        assertEquals(
            uiText(R.string.share_relay_error_embedded_ip),
            ExitNodeRelay.validateHostname("127.0.0.1.nip.io")
        )
        val badPort = assertThrows(IllegalArgumentException::class.java) {
            ExitNodeRelay("derp.example.com", derpPort = 0)
        }
        assertEquals(
            uiText(R.string.share_config_error_relay_derp_port),
            (badPort as InvalidExitNodeConfigException).text
        )
        val badHost = assertThrows(InvalidExitNodeConfigException::class.java) { ExitNodeRelay("localhost") }
        assertEquals(uiText(R.string.share_relay_error_localhost), badHost.text)
    }

    @Test
    fun aShareWithoutATimeLimitMustUseApproval() {
        val error = assertThrows(IllegalArgumentException::class.java) { ExitNodeConfig(null, ExitNodeAdmission.OPEN) }
        assertEquals(
            uiText(R.string.share_config_error_no_limit_needs_approval),
            (error as InvalidExitNodeConfigException).text
        )
        assertFalse(ExitNodeConfig(null).hasTimeLimit)
        assertTrue(ExitNodeConfig(60).hasTimeLimit)
    }

    @Test
    fun theDefaultAdmissionIsApproval() {
        assertEquals(ExitNodeAdmission.APPROVAL, ExitNodeConfig(60).admission)
    }

    @Test
    fun onAHostJvmTheEngineIsReportedUnavailableNotCrashed() {
        // The Go library cannot load here; the facade must say so, not throw.
        val node = TunnelExitNode()
        assertFalse(node.availability.isAvailable)
        node.stop() // must be a no-op
        // A start says why with the user-facing availability message.
        val error = assertThrows(UiTextException::class.java) { node.start(ExitNodeConfig(60)) }
        assertEquals(node.availability.message, error.text)
    }
}
