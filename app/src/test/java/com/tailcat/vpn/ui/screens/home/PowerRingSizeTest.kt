package com.tailcat.vpn.ui.screens.home

import androidx.compose.ui.unit.dp
import com.tailcat.vpn.ui.screens.home.components.powerRingSize
import org.junit.Assert.assertEquals
import org.junit.Test

class PowerRingSizeTest {

    @Test
    fun theRingScalesBetweenCompactAndTallBounds() {
        // Tall 20:9 viewport (~718 dp) -> ~179.5 dp
        assertEquals(180.dp, powerRingSize(720.dp, 380.dp))
        // Compact 16:9 viewport (~452 dp) -> clamped to 144 dp floor
        assertEquals(144.dp, powerRingSize(452.dp, 328.dp))
        // Extra-tall tablet viewport -> capped at 188 dp ceiling
        assertEquals(188.dp, powerRingSize(1000.dp, 600.dp))
    }

    @Test
    fun aWindowNarrowerThanTheFloorDoesNotThrow() {
        assertEquals(120.dp, powerRingSize(700.dp, 120.dp))
        assertEquals(120.dp, powerRingSize((-50).dp, 120.dp))
        assertEquals(0.dp, powerRingSize(700.dp, 0.dp))
    }
}
