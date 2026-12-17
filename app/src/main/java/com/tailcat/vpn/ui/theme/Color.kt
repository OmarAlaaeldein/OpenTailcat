package com.tailcat.vpn.ui.theme

import androidx.compose.ui.graphics.Color

// Neutral charcoal surfaces — no blue-tinted slate or decorative glow. Never use BgDark for text.
val BgDark = Color(0xFF0E0E10)
val BgTop = BgDark
val BgBottom = BgDark

val SurfaceDark = Color(0xFF161619)
val SurfaceElevated = Color(0xFF202024)
val SurfaceBar = Color(0xFF121215)
val BorderSubtle = Color(0xFF28282E)

// Restrained emerald accent for verified active state and primary filled actions.
// AccentFill clears >= 4.5:1 with TextPrimary and >= 3.0:1 against SurfaceElevated (ThemeContrastTest).
val AccentMint = Color(0xFF3DD68C)
val AccentFill = Color(0xFF1A7D4D)
val MintSurface = Color(0xFF13221B)
val MintBorder = Color(0xFF224534)

// Blue marks a tab whose feature is running (Connect while the tunnel is up,
// Share while this device is sharing), whichever tab is selected.
val ActiveBlue = Color(0xFF5AA9FF)

// Semantic status tokens (used only for real state, warnings, and errors).
val EmeraldConnected = AccentMint
val YellowWarning = Color(0xFFE5B349)
val WarningSurface = Color(0xFF211C12)
val WarningBorder = Color(0xFF47391A)
val RedDegraded = Color(0xFFEF6C6C)
val ErrorSurface = Color(0xFF231516)
val ErrorBorder = Color(0xFF4F282B)

// Light neutral text tokens; every pair clears WCAG AA (>= 4.5:1) on every surface.
val TextPrimary = Color(0xFFF4F4F6)
val TextSecondary = Color(0xFFA1A1AC)
val TextMuted = Color(0xFF8C8C98)
