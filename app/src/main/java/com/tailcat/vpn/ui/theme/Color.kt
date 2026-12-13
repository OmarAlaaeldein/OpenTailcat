package com.tailcat.vpn.ui.theme

import androidx.compose.ui.graphics.Color

// Neutral dark slate backdrop and surfaces. Never use BgDark for text or icons.
val BgTop = Color(0xFF0C1016)
val BgBottom = Color(0xFF0A0D12)
val BgDark = Color(0xFF0B0F14)

val SurfaceDark = Color(0xFF121820)
val SurfaceElevated = Color(0xFF1A222B)
val SurfaceBar = Color(0xFF0E1319)
val BorderSubtle = Color(0xFF24303D)

// Single primary accent: calm mint.
// AccentMint is for text, indicators, proven route hops, outlines, and focus.
// AccentFill is darker so TextPrimary stays >= 4.5:1 on filled controls while
// AccentFill stays >= 3.0:1 against every dark surface (ThemeContrastTest).
val AccentMint = Color(0xFF4AD295)
val AccentFill = Color(0xFF167C60)
val MintSurface = Color(0xFF10231D)
val MintBorder = Color(0xFF1F4D3D)

// Semantic status tokens (used only for real status, warnings, and errors).
val EmeraldConnected = AccentMint
val YellowWarning = Color(0xFFE8B44B)
val WarningSurface = Color(0xFF211B11)
val WarningBorder = Color(0xFF4D3B18)
val RedDegraded = Color(0xFFF07171)
val ErrorSurface = Color(0xFF231416)
val ErrorBorder = Color(0xFF54292D)

// Light text tokens. Every foreground on every surface meets WCAG AA (>= 4.5:1).
val TextPrimary = Color(0xFFF2F6FA)
val TextSecondary = Color(0xFFAAB6C4)
val TextMuted = Color(0xFF8795A6)
