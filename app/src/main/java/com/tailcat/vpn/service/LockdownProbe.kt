package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiText
import com.tailcat.vpn.ui.text.uiText

/**
 * Always-on VPN and "Block connections without VPN" state, as reported by
 * the running [android.net.VpnService] (`isAlwaysOn()` / `isLockdownEnabled()`,
 * API 29+). Apps cannot read it otherwise: the `always_on_vpn_*` secure
 * settings are hidden and unreadable for apps targeting Android 12+, and
 * `isLockdownEnabled()` needs a live VPN network.
 */
data class AlwaysOnStatus(val alwaysOn: Boolean, val lockdown: Boolean)

object LockdownProbe {
    /** API level where VpnService reports Always-on and lockdown. */
    const val STATUS_API = 29

    /** Settings text for [status], which is null unless the VPN service is running. */
    fun statusText(sdkInt: Int, status: AlwaysOnStatus?): UiText = when {
        sdkInt < STATUS_API -> uiText(R.string.vpn_lockdown_status_unsupported)
        status == null -> uiText(R.string.vpn_lockdown_status_unknown)
        status.alwaysOn && status.lockdown -> uiText(R.string.vpn_lockdown_status_protected)
        status.alwaysOn -> uiText(R.string.vpn_lockdown_status_no_lockdown)
        else -> uiText(R.string.vpn_lockdown_status_off)
    }

    fun isProtected(status: AlwaysOnStatus?): Boolean = status?.alwaysOn == true && status.lockdown
}
