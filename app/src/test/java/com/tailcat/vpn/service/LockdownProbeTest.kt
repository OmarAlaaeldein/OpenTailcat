package com.tailcat.vpn.service

import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.uiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockdownProbeTest {

    @Test
    fun unknownUnlessTheServiceReportedIt() {
        // "Status: known only while the VPN is connected."
        assertEquals(uiText(R.string.vpn_lockdown_status_unknown), LockdownProbe.statusText(35, null))
        // "Status: Android 8–9 do not report Always-on state to apps. …"
        assertEquals(
            uiText(R.string.vpn_lockdown_status_unsupported),
            LockdownProbe.statusText(28, AlwaysOnStatus(true, true))
        )
        assertFalse(LockdownProbe.isProtected(null))
    }

    @Test
    fun reportsEachCombination() {
        // "… ‘Block connections without VPN’ is ON for this app."
        assertEquals(
            uiText(R.string.vpn_lockdown_status_protected),
            LockdownProbe.statusText(35, AlwaysOnStatus(alwaysOn = true, lockdown = true))
        )
        // "Status: Always-on VPN is on, but ‘Block connections without VPN’ is off: …"
        assertEquals(
            uiText(R.string.vpn_lockdown_status_no_lockdown),
            LockdownProbe.statusText(35, AlwaysOnStatus(alwaysOn = true, lockdown = false))
        )
        // "Status: Always-on VPN is off for this app."
        assertEquals(
            uiText(R.string.vpn_lockdown_status_off),
            LockdownProbe.statusText(35, AlwaysOnStatus(alwaysOn = false, lockdown = false))
        )
        assertTrue(LockdownProbe.isProtected(AlwaysOnStatus(alwaysOn = true, lockdown = true)))
        assertFalse(LockdownProbe.isProtected(AlwaysOnStatus(alwaysOn = true, lockdown = false)))
    }
}
