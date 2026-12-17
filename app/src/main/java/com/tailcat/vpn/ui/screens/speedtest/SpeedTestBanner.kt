package com.tailcat.vpn.ui.screens.speedtest

import androidx.annotation.StringRes
import com.tailcat.vpn.R
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.core.speedtest.SpeedTestStage

/** Which path the speed test measures, stated before and after a run. */
object SpeedTestBanner {
    @StringRes
    val GATEWAY: Int = R.string.speed_banner_gateway

    @StringRes
    val DEVICE: Int = R.string.speed_banner_device

    @StringRes
    val HALF_UP: Int = R.string.speed_banner_half_up

    /**
     * Whether a run started now measures through the gateway. The banner and
     * the run share this: DEGRADED still has live pumps and a running engine.
     */
    fun measuresViaGateway(tunnelState: TunnelState): Boolean =
        tunnelState == TunnelState.CONNECTED || tunnelState == TunnelState.DEGRADED

    /** The banner's string resource. */
    @StringRes
    fun text(stage: SpeedTestStage, viaGateway: Boolean, tunnelState: TunnelState): Int = when {
        // A started or finished run reports the path it actually used.
        stage != SpeedTestStage.IDLE && viaGateway -> GATEWAY
        stage == SpeedTestStage.IDLE && measuresViaGateway(tunnelState) -> GATEWAY
        tunnelState == TunnelState.DISCONNECTED -> DEVICE
        else -> HALF_UP
    }
}
