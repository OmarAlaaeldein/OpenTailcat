package com.tailcat.vpn.service

import com.tailcat.vpn.core.exitnode.ExitNodeStats
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ExitNodeNotificationTextTest {

    private val now = 1_800_000_000L
    private val secretKey = "nodekey:" + "ab".repeat(32)

    private fun stats(
        pending: Int = 0,
        activeGuests: Int = 0,
        bytes: Long = 0,
        expiresIn: Long? = 3600
    ): ExitNodeStats {
        val guests = JSONArray()
        repeat(activeGuests) { i ->
            guests.put(
                JSONObject().put("key", "nodekey:" + "%064x".format(i)).put("approved", true)
                    .put("firstSeenUnixSec", now).put("lastActiveUnixSec", now)
                    .put("activeTcp", 1).put("activeUdp", 0).put("flows", 1)
                    .put("bytesFrom", 0).put("bytesTo", 0)
            )
        }
        val pend = JSONArray()
        repeat(pending) {
            pend.put(JSONObject().put("key", secretKey).put("firstSeenUnixSec", now).put("lastSeenUnixSec", now))
        }
        return ExitNodeStats.parse(
            JSONObject().put("schema", 1).put("state", "RUNNING").put("admission", "approval")
                .put("startedUnixSec", now).put("expiresUnixSec", expiresIn?.let { now + it } ?: 0L)
                .put("activeTcp", activeGuests).put("activeUdp", 0).put("totalTcp", 0).put("totalUdp", 0)
                .put("bytesFromGuests", bytes).put("bytesToGuests", 0)
                .put("policyRejections", 0).put("capRejections", 0).put("dialFailures", 0)
                .put("pending", pend).put("guests", guests).toString()
        )
    }

    @Test
    fun describesAnEmptyShare() {
        assertEquals("no devices · 0 B · 1 h 0 min left", ExitNodeNotificationText.sharingText(stats(), now))
    }

    @Test
    fun countsOnlyDevicesWithOpenFlows() {
        assertEquals("1 device · 1.5 kB · 59 min left",
            ExitNodeNotificationText.sharingText(stats(activeGuests = 1, bytes = 1500, expiresIn = 3599), now))
        assertEquals("3 devices · 0 B · 1 h 0 min left",
            ExitNodeNotificationText.sharingText(stats(activeGuests = 3), now))
    }

    @Test
    fun aWaitingRequestTakesPriorityOverTheDeviceCount() {
        val text = ExitNodeNotificationText.sharingText(stats(pending = 2, activeGuests = 1), now)
        assertEquals("2 waiting for approval · 0 B · 1 h 0 min left", text)
    }

    @Test
    fun nothingSecretReachesANotification() {
        val text = ExitNodeNotificationText.sharingText(stats(pending = 1), now)
        assertFalse(text.contains("nodekey"))
        assertFalse(text.contains("ab".repeat(8)))
        assertFalse(ExitNodeNotificationText.PENDING_TEXT.contains("nodekey"))
    }

    @Test
    fun aShareWithoutATimeLimitSaysSoInsteadOfACountdown() {
        assertEquals("1 device · 0 B · no time limit",
            ExitNodeNotificationText.sharingText(stats(activeGuests = 1, expiresIn = null), now))
    }

    @Test
    fun timeLeftNeverGoesNegative() {
        assertEquals("0 s", ExitNodeNotificationText.formatLeft(-30))
        assertEquals("45 s", ExitNodeNotificationText.formatLeft(45))
        assertEquals("2 min", ExitNodeNotificationText.formatLeft(120))
        assertEquals("1 h 1 min", ExitNodeNotificationText.formatLeft(3660))
    }

    @Test
    fun endedTitlesAreDistinct() {
        assertEquals(3, ExitNodeEnd.entries.map(ExitNodeNotificationText::endedTitle).toSet().size)
    }

    @Test
    fun endedTextMapsErrorsToSafeCategoriesWithoutLeakingRawText() {
        val rawErrors = listOf(
            "exitnode: start: lookup private-relay.internal.example: no such host",
            "relay hostname \"secret.example.com\" is not a usable DNS name",
            "dial tcp 203.0.113.55:443: i/o timeout",
            "Disconnect the VPN first.",
            "Lost contact with the sharing engine.",
            "unexpected failure with tcSECRETTOKEN12345 and $secretKey"
        )
        for (raw in rawErrors) {
            for (reason in ExitNodeEnd.entries) {
                val text = ExitNodeNotificationText.endedText(reason, raw)
                assertFalse("leaked relay hostname in $text", text.contains("private-relay"))
                assertFalse("leaked secret host in $text", text.contains("secret.example"))
                assertFalse("leaked IP in $text", text.contains("203.0.113.55"))
                assertFalse("leaked token in $text", text.contains("tcSECRETTOKEN"))
                assertFalse("leaked key in $text", text.contains("nodekey:"))
            }
        }
        assertEquals(
            "Could not reach a relay. Open OpenTailcat for details.",
            ExitNodeNotificationText.endedText(ExitNodeEnd.FAILED, "lookup private-relay.example: no such host")
        )
        assertEquals(
            "Disconnect the VPN before sharing.",
            ExitNodeNotificationText.endedText(ExitNodeEnd.FAILED, "Disconnect the VPN first.")
        )
    }

    @Test
    fun sharingTextIgnoresUnapprovedGuests() {
        val guests = JSONArray().put(
            JSONObject().put("key", secretKey).put("approved", false)
                .put("firstSeenUnixSec", now).put("lastActiveUnixSec", now)
                .put("activeTcp", 3).put("activeUdp", 1).put("flows", 4)
                .put("bytesFrom", 100).put("bytesTo", 200)
        )
        val unapproved = ExitNodeStats.parse(
            JSONObject().put("schema", 1).put("state", "RUNNING").put("admission", "approval")
                .put("startedUnixSec", now).put("expiresUnixSec", now + 3600)
                .put("activeTcp", 3).put("activeUdp", 1).put("totalTcp", 3).put("totalUdp", 1)
                .put("bytesFromGuests", 100).put("bytesToGuests", 200)
                .put("policyRejections", 0).put("capRejections", 0).put("dialFailures", 0)
                .put("pending", JSONArray()).put("guests", guests).toString()
        )
        assertEquals("no devices · 300 B · 1 h 0 min left", ExitNodeNotificationText.sharingText(unapproved, now))
    }
}
