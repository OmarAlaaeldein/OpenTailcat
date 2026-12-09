package com.tailcat.vpn.ui.screens.speedtest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tailcat.vpn.TailcatApplication
import com.tailcat.vpn.core.model.TunnelState
import com.tailcat.vpn.core.speedtest.SpeedTestEngine
import com.tailcat.vpn.core.speedtest.SpeedTestResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SpeedTestViewModel : ViewModel() {

    private val engine = SpeedTestEngine()
    val testState: StateFlow<SpeedTestResult> = engine.testState
    val tunnelState: StateFlow<TunnelState> = TailcatApplication.instance.tunnelController.tunnelState

    private var activeJob: Job? = null

    fun startSpeedTest() {
        activeJob?.cancel()
        val state = TailcatApplication.instance.tunnelController.tunnelState.value
        val viaGateway = SpeedTestBanner.measuresViaGateway(state)
        activeJob = viewModelScope.launch {
            engine.runSpeedTest(viaGateway)
        }
    }

    fun reset() {
        activeJob?.cancel()
        engine.reset()
    }

    /**
     * A run that is still measuring is abandoned: left in the background, a
     * device-route run would keep going after a Connect and report a path it
     * no longer used. A finished result stays on screen.
     */
    fun onScreenLeft() {
        if (activeJob?.isActive == true) reset()
    }
}
