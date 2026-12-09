package com.tailcat.vpn.service

import org.junit.Assert.assertEquals
import org.junit.Test

class SplitTunnelExclusionsTest {

    private val installed = setOf("com.alpha", "com.beta", "com.gamma")

    private fun isInstalled(pkg: String) = pkg in installed

    @Test
    fun skipsBlankAndUninstalledEntries() {
        assertEquals(
            listOf("com.alpha", "com.beta"),
            SplitTunnelExclusions.validPackages(
                excluded = setOf("com.beta", "", "  ", "com.alpha", "com.uninstalled"),
                ownPackage = "com.tailcat.vpn",
                isInstalled = ::isInstalled
            )
        )
    }

    @Test
    fun returnsInstalledEntriesInDeterministicOrder() {
        assertEquals(
            listOf("com.alpha", "com.beta", "com.gamma"),
            SplitTunnelExclusions.validPackages(
                excluded = setOf("com.gamma", "com.alpha", "com.beta"),
                ownPackage = "com.tailcat.vpn",
                isInstalled = ::isInstalled
            )
        )
    }

    @Test
    fun emptySelectionStaysEmpty() {
        assertEquals(
            emptyList<String>(),
            SplitTunnelExclusions.validPackages(
                excluded = emptySet(),
                ownPackage = "com.tailcat.vpn",
                isInstalled = ::isInstalled
            )
        )
    }

    @Test
    fun everythingUninstalledStaysEmpty() {
        assertEquals(
            emptyList<String>(),
            SplitTunnelExclusions.validPackages(
                excluded = setOf("com.gone.one", "com.gone.two"),
                ownPackage = "com.tailcat.vpn",
                isInstalled = ::isInstalled
            )
        )
    }

    @Test
    fun theAppNeverExcludesItself() {
        // A stale or imported preference must not get past the settings UI.
        assertEquals(
            listOf("com.alpha"),
            SplitTunnelExclusions.validPackages(
                excluded = setOf("com.tailcat.vpn", "com.alpha"),
                ownPackage = "com.tailcat.vpn",
                isInstalled = { true }
            )
        )
    }
}
