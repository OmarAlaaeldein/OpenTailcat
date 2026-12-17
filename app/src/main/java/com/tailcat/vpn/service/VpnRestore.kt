package com.tailcat.vpn.service

import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.ui.text.UiText

object VpnRestore {
    fun shouldRestore(
        vpnWanted: Boolean,
        state: TunnelState,
        validationError: UiText?
    ): Boolean {
        if (!vpnWanted) return false
        if (validationError != null) return false
        return state == TunnelState.DISCONNECTED
    }
}
