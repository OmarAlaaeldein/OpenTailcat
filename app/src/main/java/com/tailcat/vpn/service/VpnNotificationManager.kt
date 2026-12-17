package com.tailcat.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.tailcat.vpn.R
import com.tailcat.vpn.core.metrics.TrafficFormat
import com.tailcat.vpn.core.model.NetworkMetrics
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.DisconnectActivity
import com.tailcat.vpn.ui.MainActivity
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.resolve

class VpnNotificationManager(private val context: Context) {

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun createNotificationChannels() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.vpn_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.vpn_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    /** [detail] replaces the generic text in non-connected states (e.g. why it is reconnecting). */
    fun buildNotification(
        state: TunnelState,
        profileName: String,
        metrics: NetworkMetrics,
        detail: UiText? = null
    ): Notification {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // An activity, not the service: from a lock-screen notification Android
        // makes the user unlock before starting it, so a locked phone cannot
        // be taken off the VPN.
        val stopIntent = Intent(context, DisconnectActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val stopPendingIntent = PendingIntent.getActivity(
            context,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when (state) {
            TunnelState.CONNECTING -> context.getString(R.string.vpn_notification_connecting, profileName)
            TunnelState.CONNECTED -> context.getString(R.string.vpn_notification_connected, profileName)
            TunnelState.RECONNECTING -> context.getString(R.string.vpn_notification_reconnecting)
            TunnelState.DEGRADED -> context.getString(R.string.vpn_notification_degraded)
            TunnelState.DISCONNECTED -> context.getString(R.string.vpn_notification_disconnected)
        }
        val detailText = detail?.resolve(context)

        // Live rates from TUN pump accounting (txRateKbps/rxRateKbps). Do not use
        // metrics.txBytes/rxBytes — those alias WireGuard peer counters and stay 0
        // without a Client.Status API (see AGENTS.md Phase 7).
        val content = if (state == TunnelState.CONNECTED) {
            TrafficFormat.connectedNotificationContent(metrics).resolve(context)
        } else {
            detailText ?: context.getString(R.string.vpn_notification_open)
        }

        val isActive = state != TunnelState.DISCONNECTED
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_status)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(openPendingIntent)
            .setOngoing(isActive)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (detailText != null && state != TunnelState.CONNECTED) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(detailText))
        }
        if (isActive) {
            builder.addAction(
                R.drawable.ic_vpn_status,
                context.getString(R.string.vpn_notification_disconnect),
                stopPendingIntent
            )
        }
        return builder.build()
    }

    companion object {
        const val CHANNEL_ID = "tailcat_vpn_channel"
        const val NOTIFICATION_ID = 1001
    }
}
