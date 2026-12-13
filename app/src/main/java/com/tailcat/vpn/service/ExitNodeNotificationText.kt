package com.tailcat.vpn.service

import com.tailcat.vpn.core.exitnode.ExitNodeStats
import com.tailcat.vpn.core.metrics.TrafficFormat

/**
 * The words in the sharing notifications, kept pure so they can be tested.
 * Nothing here may include a code, a device key, or a destination: a
 * notification is visible to anyone who can see the lock screen.
 */
object ExitNodeNotificationText {
    const val TITLE = "Sharing this phone"
    const val STARTING = "Starting…"
    const val PENDING_TITLE = "Device connection request"
    const val PENDING_TEXT = "Open OpenTailcat to review the request."
    const val NO_LIMIT = "no time limit"

    /** Body of the ongoing notification while a session is live. */
    fun sharingText(stats: ExitNodeStats, nowSec: Long): String {
        val expires = stats.expiresUnixSec
        val left = if (expires == null) NO_LIMIT else formatLeft(expires - nowSec) + " left"
        val devices = stats.guests.count { it.approved && it.activeFlows > 0 }
        val who = when {
            stats.pending.isNotEmpty() -> "${stats.pending.size} waiting for approval"
            devices == 1 -> "1 device"
            devices > 1 -> "$devices devices"
            else -> "no devices"
        }
        return "$who · ${TrafficFormat.formatBytes(stats.totalBytes)} · $left"
    }

    /** Title of the notification left behind when a session ends. */
    fun endedTitle(reason: ExitNodeEnd): String = when (reason) {
        ExitNodeEnd.EXPIRED -> "Sharing finished"
        ExitNodeEnd.STOPPED -> "Sharing stopped"
        ExitNodeEnd.FAILED -> "Sharing could not continue"
    }

    /**
     * Body of the ended notification. Always maps to a fixed user-facing
     * category so raw engine errors (such as a custom relay hostname or IP
     * address) never appear on the lock screen.
     */
    fun endedText(reason: ExitNodeEnd, detail: String? = null): String = when (reason) {
        ExitNodeEnd.EXPIRED -> "The sharing period ended. The code is no longer valid."
        ExitNodeEnd.STOPPED -> "Sharing stopped. The code is no longer valid."
        ExitNodeEnd.FAILED -> {
            val lower = detail.orEmpty().lowercase()
            when {
                "vpn" in lower || "disconnect" in lower ->
                    "Disconnect the VPN before sharing."
                "lost contact" in lower ->
                    "Lost contact with the sharing engine. Open OpenTailcat for details."
                "relay" in lower || "derp" in lower || "network" in lower ||
                    "dns" in lower || "lookup" in lower || "timeout" in lower || "dial" in lower ->
                    "Could not reach a relay. Open OpenTailcat for details."
                else ->
                    "Sharing stopped due to an error. Open OpenTailcat for details."
            }
        }
    }

    fun formatLeft(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return when {
            s >= 3600 -> "${s / 3600} h ${(s % 3600) / 60} min"
            s >= 60 -> "${s / 60} min"
            else -> "$s s"
        }
    }
}
