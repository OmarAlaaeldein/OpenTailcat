package com.tailcat.vpn.ui.screens.home

import androidx.compose.ui.unit.dp
import com.tailcat.vpn.ui.screens.home.components.powerRingSize
import org.junit.Assert.assertEquals
import org.junit.Test

class PowerRingSizeTest {

    @Test
    fun theRingFillsTheHeroSpaceAcrossPhoneAspectRatios() {
        // 20:9 tall phone (~760 dp height, 380 dp width) -> capped at 280 dp
        assertEquals(280.dp, powerRingSize(760.dp, 380.dp))
        // S24 19.5:9 (~640 dp height, 328 dp width) -> width-capped cleanly at ~255.84 dp
        assertEquals(328.dp * 0.78f, powerRingSize(640.dp, 328.dp))
        // Compact 16:9 (~500 dp height, 328 dp width) -> 200 dp
        assertEquals(200.dp, powerRingSize(500.dp, 328.dp))
        // Short viewport -> clamped to 180 dp floor
        assertEquals(180.dp, powerRingSize(320.dp, 328.dp))
    }

    @Test
    fun aWindowNarrowerThanTheFloorDoesNotThrow() {
        assertEquals(120.dp, powerRingSize(700.dp, 120.dp))
        assertEquals(120.dp, powerRingSize((-50).dp, 120.dp))
        assertEquals(0.dp, powerRingSize(700.dp, 0.dp))
    }
}
