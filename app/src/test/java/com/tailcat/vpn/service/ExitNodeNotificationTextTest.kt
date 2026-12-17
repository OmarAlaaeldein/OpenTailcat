package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.core.exitnode.ExitNodeStats
import com.tailcat.vpn.service.ExitNodeNotificationText.FailureCategory
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.pluralText
import com.tailcat.vpn.ui.text.uiText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitNodeNotificationTextTest {

    private val now = 1_800_000_000L
    private val secretKey = "nodekey:" + "ab".repeat(32)

    // The texts are resources, so these tests compare the structure the
    // notification resolves: summary(who, bytes, left).
    private fun summary(who: UiText, bytes: String, left: UiText) =
        uiText(R.string.share_notif_summary, who, bytes, left)

    private fun leftHoursMinutes(h: Long, m: Long) =
        uiText(R.string.share_time_left, uiText(R.string.share_left_hours_minutes, h, m))

    private val noDevices = uiText(R.string.share_notif_no_devices)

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
        assertEquals(
            summary(noDevices, "0 B", leftHoursMinutes(1, 0)),
            ExitNodeNotificationText.sharingText(stats(), now)
        )
    }

    @Test
    fun countsOnlyDevicesWithOpenFlows() {
        assertEquals(
            summary(
                pluralText(R.plurals.common_devices, 1),
                "1.5 kB",
                uiText(R.string.share_time_left, uiText(R.string.share_left_minutes, 59L))
            ),
            ExitNodeNotificationText.sharingText(stats(activeGuests = 1, bytes = 1500, expiresIn = 3599), now)
        )
        assertEquals(
            summary(pluralText(R.plurals.common_devices, 3), "0 B", leftHoursMinutes(1, 0)),
            ExitNodeNotificationText.sharingText(stats(activeGuests = 3), now)
        )
    }

    @Test
    fun aWaitingRequestTakesPriorityOverTheDeviceCount() {
        val text = ExitNodeNotificationText.sharingText(stats(pending = 2, activeGuests = 1), now)
        assertEquals(summary(pluralText(R.plurals.share_notif_waiting, 2), "0 B", leftHoursMinutes(1, 0)), text)
    }

    @Test
    fun nothingSecretReachesANotification() {
        // toString() of a UiText shows every argument, nested ones included.
        val text = ExitNodeNotificationText.sharingText(stats(pending = 1), now).toString()
        assertFalse(text.contains("nodekey"))
        assertFalse(text.contains("ab".repeat(8)))
        assertEquals(uiText(R.string.share_notif_pending_text), ExitNodeNotificationText.PENDING_TEXT)
    }

    @Test
    fun aShareWithoutATimeLimitSaysSoInsteadOfACountdown() {
        assertEquals(
            summary(pluralText(R.plurals.common_devices, 1), "0 B", uiText(R.string.share_notif_no_time_limit)),
            ExitNodeNotificationText.sharingText(stats(activeGuests = 1, expiresIn = null), now)
        )
    }

    @Test
    fun timeLeftNeverGoesNegative() {
        assertEquals(uiText(R.string.share_left_seconds, 0L), ExitNodeNotificationText.formatLeft(-30))
        assertEquals(uiText(R.string.share_left_seconds, 45L), ExitNodeNotificationText.formatLeft(45))
        assertEquals(uiText(R.string.share_left_minutes, 2L), ExitNodeNotificationText.formatLeft(120))
        assertEquals(uiText(R.string.share_left_hours_minutes, 1L, 1L), ExitNodeNotificationText.formatLeft(3660))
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
                val result = ExitNodeNotificationText.endedText(reason, UiText.Raw(raw))
                assertTrue("ended text must be a fixed resource: $result", (result as UiText.Res).args.isEmpty())
                val text = result.toString()
                assertFalse("leaked relay hostname in $text", text.contains("private-relay"))
                assertFalse("leaked secret host in $text", text.contains("secret.example"))
                assertFalse("leaked IP in $text", text.contains("203.0.113.55"))
                assertFalse("leaked token in $text", text.contains("tcSECRETTOKEN"))
                assertFalse("leaked key in $text", text.contains("nodekey:"))
            }
        }
        assertEquals(
            uiText(R.string.share_notif_failed_relay),
            ExitNodeNotificationText.endedText(ExitNodeEnd.FAILED, UiText.Raw("lookup private-relay.example: no such host"))
        )
        assertEquals(
            uiText(R.string.share_notif_failed_vpn),
            ExitNodeNotificationText.endedText(ExitNodeEnd.FAILED, UiText.Raw("Disconnect the VPN first."))
        )
        assertEquals(
            uiText(R.string.share_notif_ended_expired_text),
            ExitNodeNotificationText.endedText(ExitNodeEnd.EXPIRED, UiText.Raw("dial tcp 203.0.113.55:443"))
        )
        assertEquals(
            uiText(R.string.share_notif_ended_stopped_text),
            ExitNodeNotificationText.endedText(ExitNodeEnd.STOPPED)
        )
    }

    @Test
    fun ourOwnMessagesAreClassifiedByResourceNotByTheirWording() {
        fun category(detail: UiText?) = ExitNodeNotificationText.failureCategory(detail)
        assertEquals(FailureCategory.VPN, category(uiText(R.string.share_error_disconnect_vpn_first)))
        assertEquals(FailureCategory.VPN, category(uiText(R.string.share_error_stop_sharing_first)))
        assertEquals(FailureCategory.VPN, category(uiText(R.string.share_ended_vpn_connected)))
        assertEquals(FailureCategory.LOST_CONTACT, category(uiText(R.string.share_ended_lost_contact)))
        assertEquals(FailureCategory.RELAY, category(uiText(R.string.share_relay_error_localhost)))
        assertEquals(FailureCategory.RELAY, category(uiText(R.string.share_config_error_relay_derp_port)))
        assertEquals(FailureCategory.OTHER, category(uiText(R.string.share_error_start_failed)))
        assertEquals(FailureCategory.OTHER, category(uiText(R.string.share_error_native_missing, "startExitNode")))
        assertEquals(FailureCategory.OTHER, category(uiText(R.string.share_config_error_ttl_range)))
        assertEquals(FailureCategory.OTHER, category(null))

        assertEquals(
            uiText(R.string.share_notif_failed_lost_contact),
            ExitNodeNotificationText.endedText(ExitNodeEnd.FAILED, uiText(R.string.share_ended_lost_contact))
        )
        assertEquals(
            uiText(R.string.share_notif_failed_other),
            ExitNodeNotificationText.endedText(ExitNodeEnd.FAILED, uiText(R.string.share_error_start_failed))
        )
    }

    @Test
    fun rawEngineTextIsClassifiedByKeyword() {
        fun category(raw: String) = ExitNodeNotificationText.failureCategory(UiText.Raw(raw))
        assertEquals(FailureCategory.VPN, category("client VPN is running"))
        assertEquals(FailureCategory.LOST_CONTACT, category("Lost contact with the sharing engine."))
        assertEquals(FailureCategory.RELAY, category("dial tcp 203.0.113.55:443: i/o timeout"))
        assertEquals(FailureCategory.RELAY, category("fetching DERP map failed"))
        assertEquals(FailureCategory.OTHER, category("something else broke"))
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
        assertEquals(
            summary(noDevices, "300 B", leftHoursMinutes(1, 0)),
            ExitNodeNotificationText.sharingText(unapproved, now)
        )
    }
}
