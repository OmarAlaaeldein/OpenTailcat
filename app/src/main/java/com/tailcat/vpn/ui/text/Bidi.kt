package com.tailcat.vpn.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection

private const val LEFT_TO_RIGHT_ISOLATE = '\u2066'
private const val POP_DIRECTIONAL_ISOLATE = '\u2069'

/**
 * Wraps a technical value (IP address, hostname, port, key, version, token
 * prefix) in Unicode left-to-right isolates when the layout is right to left,
 * so it keeps its own character order inside an Arabic, Hebrew, Persian or
 * Urdu sentence. In left-to-right layouts the value is returned unchanged.
 *
 * Use it on format arguments, not on whole sentences.
 */
@Composable
@ReadOnlyComposable
fun ltr(value: String): String =
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) isolateLtr(value) else value

/** Context-free form of [ltr] for notifications and other non-Compose text. */
fun isolateLtr(value: String): String = "$LEFT_TO_RIGHT_ISOLATE$value$POP_DIRECTIONAL_ISOLATE"

/**
 * Text style for fields and labels that always hold left-to-right technical
 * content (tokens, IP addresses, hostnames, ports, keys), so they are laid out
 * left to right and start-aligned to the left even in a right-to-left UI.
 */
fun TextStyle.ltrContent(): TextStyle = copy(textDirection = TextDirection.Ltr)
