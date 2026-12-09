package com.tailcat.vpn.ui.screens.home

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class PowerRingSizeTest {

    @Test
    fun theRingTakesTheFreeHeightBetweenItsBounds() {
        assertEquals(260.dp, powerRingSize(260.dp, 360.dp))
        assertEquals(180.dp, powerRingSize(40.dp, 360.dp))
        assertEquals(340.dp, powerRingSize(900.dp, 600.dp))
        assertEquals(320.dp, powerRingSize(900.dp, 320.dp))
    }

    @Test
    fun aWindowNarrowerThanTheFloorDoesNotThrow() {
        // Split screen and small foldable panes can be under 180 dp wide.
        assertEquals(120.dp, powerRingSize(300.dp, 120.dp))
        assertEquals(120.dp, powerRingSize((-50).dp, 120.dp))
        assertEquals(0.dp, powerRingSize(300.dp, 0.dp))
    }
}
