package com.tailcat.vpn.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Tight, consistent radii across controls and surfaces. */
object TailcatShapes {
    val Card = RoundedCornerShape(12.dp)
    val Tile = RoundedCornerShape(10.dp)
    val Chip = RoundedCornerShape(999.dp)
    val Control = RoundedCornerShape(10.dp)
}

/**
 * Flat tonal surface with a crisp hairline border drawn in a single cached pass.
 * Clickable surfaces should clip after this modifier so ripples stay inside corners.
 */
fun Modifier.panel(
    shape: Shape = TailcatShapes.Card,
    fill: Color = SurfaceDark,
    border: Color = BorderSubtle
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val hairline = Stroke(width = 1.dp.toPx())
    onDrawBehind {
        drawOutline(outline, color = fill)
        drawOutline(outline, color = border, style = hairline)
    }
}
