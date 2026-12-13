package com.tailcat.vpn.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Corner radii shared across every surface so the app reads as one system. */
object TailcatShapes {
    val Card = RoundedCornerShape(16.dp)
    val Tile = RoundedCornerShape(12.dp)
    val Chip = RoundedCornerShape(999.dp)
    val Control = RoundedCornerShape(12.dp)
}

/**
 * A flat hairline surface: tonal fill and a 1 dp border drawn in a single
 * cached pass. Does not clip content; clickable surfaces should add
 * `.clip(shape).clickable { }` after it so ripples stay inside the corners.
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
