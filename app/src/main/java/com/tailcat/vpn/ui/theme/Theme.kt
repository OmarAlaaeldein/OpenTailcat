package com.tailcat.vpn.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Every `on*` role is a light text token. [BgDark] is background-only.
 * [AccentMint] is the single accent for text, indicators, focus, and outlines;
 * filled controls use [AccentFill] with [TextPrimary] via [TailcatButtons].
 */
internal val TailcatColorScheme = darkColorScheme(
    primary = AccentMint,
    secondary = AccentMint,
    tertiary = TextSecondary,
    background = BgDark,
    surface = SurfaceDark,
    onPrimary = TextPrimary,
    onSecondary = TextPrimary,
    onTertiary = TextPrimary,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    primaryContainer = AccentFill,
    onPrimaryContainer = TextPrimary,
    secondaryContainer = AccentFill,
    onSecondaryContainer = TextPrimary,
    tertiaryContainer = SurfaceElevated,
    onTertiaryContainer = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = BgDark,
    surfaceContainerLow = SurfaceDark,
    surfaceContainer = SurfaceDark,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = SurfaceElevated,
    surfaceTint = Color.Transparent,
    outline = BorderSubtle,
    outlineVariant = BorderSubtle,
    inverseSurface = SurfaceElevated,
    inverseOnSurface = TextPrimary,
    inversePrimary = AccentMint,
    error = RedDegraded,
    onError = TextPrimary,
    errorContainer = ErrorSurface,
    onErrorContainer = TextPrimary,
    primaryFixed = AccentFill,
    primaryFixedDim = AccentFill,
    onPrimaryFixed = TextPrimary,
    onPrimaryFixedVariant = TextSecondary,
    secondaryFixed = AccentFill,
    secondaryFixedDim = AccentFill,
    onSecondaryFixed = TextPrimary,
    onSecondaryFixedVariant = TextSecondary,
    tertiaryFixed = SurfaceElevated,
    tertiaryFixedDim = SurfaceElevated,
    onTertiaryFixed = TextPrimary,
    onTertiaryFixedVariant = TextSecondary
)

@Composable
fun TailcatTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TailcatColorScheme,
        typography = Typography
    ) {
        // MaterialTheme does not set LocalContentColor; transparent Scaffolds and
        // Modifier.panel() inherit this light default instead of Color.Black.
        CompositionLocalProvider(LocalContentColor provides TextPrimary, content = content)
    }
}

object TailcatButtons {
    /** Primary filled button: light text on deep mint [AccentFill]. */
    @Composable
    fun filled(): ButtonColors = ButtonDefaults.buttonColors(
        containerColor = AccentFill,
        contentColor = TextPrimary,
        disabledContainerColor = SurfaceElevated,
        disabledContentColor = TextMuted
    )

    /** Calm secondary outlined button on dark surfaces. */
    @Composable
    fun outlined(): ButtonColors = ButtonDefaults.outlinedButtonColors(
        contentColor = TextPrimary,
        disabledContentColor = TextMuted
    )

    fun outlinedBorder(color: Color = BorderSubtle): BorderStroke = BorderStroke(1.dp, color)

    /** Destructive or stop outlined button. */
    @Composable
    fun dangerOutlined(): ButtonColors = ButtonDefaults.outlinedButtonColors(
        contentColor = RedDegraded,
        disabledContentColor = TextMuted
    )

    fun dangerBorder(): BorderStroke = BorderStroke(1.dp, ErrorBorder)

    /** Checked box uses [AccentFill] with a [TextPrimary] checkmark. */
    @Composable
    fun checkbox(uncheckedColor: Color = BorderSubtle): CheckboxColors =
        CheckboxDefaults.colors(
            checkedColor = AccentFill,
            checkmarkColor = TextPrimary,
            uncheckedColor = uncheckedColor,
            disabledCheckedColor = SurfaceElevated,
            disabledUncheckedColor = uncheckedColor
        )

    /** Material3 switch using [AccentFill] track and [TextPrimary] thumb when on. */
    @Composable
    fun switchColors(): SwitchColors = SwitchDefaults.colors(
        checkedThumbColor = TextPrimary,
        checkedTrackColor = AccentFill,
        checkedBorderColor = AccentFill,
        uncheckedThumbColor = TextSecondary,
        uncheckedTrackColor = SurfaceElevated,
        uncheckedBorderColor = BorderSubtle,
        disabledCheckedThumbColor = TextMuted,
        disabledCheckedTrackColor = SurfaceElevated,
        disabledUncheckedThumbColor = TextMuted,
        disabledUncheckedTrackColor = SurfaceDark,
        disabledUncheckedBorderColor = BorderSubtle
    )

    /** Filter chip colors keeping light text on [AccentFill] when selected. */
    @Composable
    fun filterChipColors(): SelectableChipColors = FilterChipDefaults.filterChipColors(
        containerColor = SurfaceElevated,
        labelColor = TextSecondary,
        selectedContainerColor = AccentFill,
        selectedLabelColor = TextPrimary,
        disabledContainerColor = SurfaceDark,
        disabledLabelColor = TextMuted
    )
}
