package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.core.exitnode.ExitNodeStats
import com.tailcat.vpn.core.metrics.TrafficFormat
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.pluralText
import com.tailcat.vpn.ui.text.uiText

/**
 * The words in the sharing notifications, kept pure so they can be tested.
 * Everything is returned as [UiText] and resolved against the current locale
 * when the notification is posted.
 *
 * Nothing here may include a code, a device key, or a destination: a
 * notification is visible to anyone who can see the lock screen.
 */
object ExitNodeNotificationText {
    val TITLE: UiText = uiText(R.string.share_notif_title)
    val STARTING: UiText = uiText(R.string.share_notif_starting)
    val PENDING_TITLE: UiText = uiText(R.string.share_notif_pending_title)
    val PENDING_TEXT: UiText = uiText(R.string.share_notif_pending_text)
    val NO_LIMIT: UiText = uiText(R.string.share_notif_no_time_limit)

    /** Body of the ongoing notification while a session is live. */
    fun sharingText(stats: ExitNodeStats, nowSec: Long): UiText {
        val expires = stats.expiresUnixSec
        val left = if (expires == null) NO_LIMIT else uiText(R.string.share_time_left, formatLeft(expires - nowSec))
        val devices = stats.guests.count { it.approved && it.activeFlows > 0 }
        val who = when {
            stats.pending.isNotEmpty() -> pluralText(R.plurals.share_notif_waiting, stats.pending.size)
            devices > 0 -> pluralText(R.plurals.common_devices, devices)
            else -> uiText(R.string.share_notif_no_devices)
        }
        return uiText(R.string.share_notif_summary, who, TrafficFormat.formatBytes(stats.totalBytes), left)
    }

    /** Title of the notification left behind when a session ends. */
    fun endedTitle(reason: ExitNodeEnd): UiText = when (reason) {
        ExitNodeEnd.EXPIRED -> uiText(R.string.share_notif_ended_expired_title)
        ExitNodeEnd.STOPPED -> uiText(R.string.share_notif_ended_stopped_title)
        ExitNodeEnd.FAILED -> uiText(R.string.share_notif_ended_failed_title)
    }

    /**
     * Body of the ended notification. Always maps to a fixed user-facing
     * category so raw engine errors (such as a custom relay hostname or IP
     * address) never appear on the lock screen.
     */
    fun endedText(reason: ExitNodeEnd, detail: UiText? = null): UiText = when (reason) {
        ExitNodeEnd.EXPIRED -> uiText(R.string.share_notif_ended_expired_text)
        ExitNodeEnd.STOPPED -> uiText(R.string.share_notif_ended_stopped_text)
        ExitNodeEnd.FAILED -> uiText(
            when (failureCategory(detail)) {
                FailureCategory.VPN -> R.string.share_notif_failed_vpn
                FailureCategory.LOST_CONTACT -> R.string.share_notif_failed_lost_contact
                FailureCategory.RELAY -> R.string.share_notif_failed_relay
                FailureCategory.OTHER -> R.string.share_notif_failed_other
            }
        )
    }

    internal enum class FailureCategory { VPN, LOST_CONTACT, RELAY, OTHER }

    /**
     * Classifies why a share failed from stable data, never from translated
     * text: the controller's own messages by resource id, and the native
     * engine's raw (untranslated) error text by keyword.
     */
    internal fun failureCategory(detail: UiText?): FailureCategory = when (detail) {
        is UiText.Res -> when (detail.id) {
            R.string.share_error_disconnect_vpn_first,
            R.string.share_error_stop_sharing_first,
            R.string.share_ended_vpn_connected -> FailureCategory.VPN
            R.string.share_ended_lost_contact -> FailureCategory.LOST_CONTACT
            // A relay setting the service could not use.
            R.string.share_relay_error_empty,
            R.string.share_relay_error_invalid,
            R.string.share_relay_error_localhost,
            R.string.share_relay_error_forbidden_host,
            R.string.share_relay_error_ip,
            R.string.share_relay_error_embedded_ip,
            R.string.share_relay_error_derp_port,
            R.string.share_config_error_relay_derp_port,
            R.string.share_config_error_relay_stun_port -> FailureCategory.RELAY
            else -> FailureCategory.OTHER
        }
        is UiText.Raw -> rawFailureCategory(detail.value)
        is UiText.Plural, null -> FailureCategory.OTHER
    }

    private fun rawFailureCategory(raw: String): FailureCategory {
        val lower = raw.lowercase()
        return when {
            "vpn" in lower || "disconnect" in lower -> FailureCategory.VPN
            "lost contact" in lower -> FailureCategory.LOST_CONTACT
            "relay" in lower || "derp" in lower || "network" in lower ||
                "dns" in lower || "lookup" in lower || "timeout" in lower || "dial" in lower ->
                FailureCategory.RELAY
            else -> FailureCategory.OTHER
        }
    }

    /** A remaining time such as "1 h 5 min", "5 min" or "45 s"; never negative. */
    fun formatLeft(seconds: Long): UiText {
        val s = seconds.coerceAtLeast(0)
        return when {
            s >= 3600 -> uiText(R.string.share_left_hours_minutes, s / 3600, (s % 3600) / 60)
            s >= 60 -> uiText(R.string.share_left_minutes, s / 60)
            else -> uiText(R.string.share_left_seconds, s)
        }
    }
}
