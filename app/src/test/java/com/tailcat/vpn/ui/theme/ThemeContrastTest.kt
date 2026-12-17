package com.tailcat.vpn.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every text/accent token must meet WCAG AA (4.5:1) on every surface the app
 * draws it on, and filled controls must clear both text AA (4.5:1) and
 * boundary contrast (3.0:1).
 */
class ThemeContrastTest {

    private fun channel(c: Float): Double =
        if (c <= 0.04045f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun luminance(c: Color): Double =
        0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private val backgrounds = mapOf(
        "BgDark" to BgDark,
        "BgTop" to BgTop,
        "BgBottom" to BgBottom,
        "SurfaceDark" to SurfaceDark,
        "SurfaceElevated" to SurfaceElevated,
        "SurfaceBar" to SurfaceBar
    )

    private val foregrounds = mapOf(
        "TextPrimary" to TextPrimary,
        "TextSecondary" to TextSecondary,
        "TextMuted" to TextMuted,
        "AccentMint" to AccentMint,
        "ActiveBlue" to ActiveBlue,
        "EmeraldConnected" to EmeraldConnected,
        "YellowWarning" to YellowWarning,
        "RedDegraded" to RedDegraded
    )

    @Test
    fun textAndAccentsMeetAaOnEverySurface() {
        val failures = buildList {
            for ((fn, fg) in foregrounds) for ((bn, bg) in backgrounds) {
                val ratio = contrast(fg, bg)
                if (ratio < 4.5) add("%s on %s = %.2f".format(fn, bn, ratio))
            }
        }
        assertTrue("Below 4.5:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun tintedStatusSurfacesMeetAa() {
        val pairs = listOf(
            Triple("AccentMint on MintSurface", AccentMint, MintSurface),
            Triple("TextPrimary on MintSurface", TextPrimary, MintSurface),
            Triple("YellowWarning on WarningSurface", YellowWarning, WarningSurface),
            Triple("TextPrimary on WarningSurface", TextPrimary, WarningSurface),
            Triple("RedDegraded on ErrorSurface", RedDegraded, ErrorSurface),
            Triple("TextPrimary on ErrorSurface", TextPrimary, ErrorSurface)
        )
        val failures = pairs.mapNotNull { (label, fg, bg) ->
            val ratio = contrast(fg, bg)
            if (ratio < 4.5) "%s = %.2f".format(label, ratio) else null
        }
        assertTrue("Below 4.5:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun filledButtonTextIsLightAndReadable() {
        val ratio = contrast(TextPrimary, AccentFill)
        assertTrue("TextPrimary on AccentFill = %.2f".format(ratio), ratio >= 4.5)
        assertTrue("button text must be the light one", luminance(TextPrimary) > luminance(AccentFill))
    }

    @Test
    fun filledButtonsStandOutFromTheBackground() {
        for ((name, bg) in backgrounds) {
            val ratio = contrast(AccentFill, bg)
            assertTrue("AccentFill on %s = %.2f".format(name, ratio), ratio >= 3.0)
        }
    }

    @Test
    fun mutedTextIsStillQuieterThanSecondary() {
        assertTrue(luminance(TextMuted) < luminance(TextSecondary))
        assertTrue(luminance(TextSecondary) < luminance(TextPrimary))
    }

    @Test
    fun contentRolesAreLightText() {
        val scheme = TailcatColorScheme
        val roles = mapOf(
            "onPrimary" to scheme.onPrimary,
            "onSecondary" to scheme.onSecondary,
            "onTertiary" to scheme.onTertiary,
            "onBackground" to scheme.onBackground,
            "onSurface" to scheme.onSurface,
            "onSurfaceVariant" to scheme.onSurfaceVariant,
            "onPrimaryContainer" to scheme.onPrimaryContainer,
            "onSecondaryContainer" to scheme.onSecondaryContainer,
            "onTertiaryContainer" to scheme.onTertiaryContainer,
            "inverseOnSurface" to scheme.inverseOnSurface,
            "onError" to scheme.onError,
            "onErrorContainer" to scheme.onErrorContainer,
            "onPrimaryFixed" to scheme.onPrimaryFixed,
            "onPrimaryFixedVariant" to scheme.onPrimaryFixedVariant,
            "onSecondaryFixed" to scheme.onSecondaryFixed,
            "onSecondaryFixedVariant" to scheme.onSecondaryFixedVariant,
            "onTertiaryFixed" to scheme.onTertiaryFixed,
            "onTertiaryFixedVariant" to scheme.onTertiaryFixedVariant
        )
        val floor = luminance(TextMuted)
        val surfaceSet = setOf(BgDark, BgTop, BgBottom, SurfaceDark, SurfaceElevated, SurfaceBar)
        val failures = buildList {
            for ((name, color) in roles) {
                if (luminance(color) + 1e-9 < floor) {
                    add("$name is darker than muted text")
                }
                if (color in surfaceSet) add("$name is a background color")
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
        assertEquals(TextPrimary, scheme.onPrimary)
        assertEquals(TextPrimary, scheme.onSecondary)
        assertEquals(TextPrimary, scheme.onPrimaryFixed)
        assertEquals(AccentFill, scheme.primaryFixed)
    }
}
