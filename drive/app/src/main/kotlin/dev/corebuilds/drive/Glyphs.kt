package dev.corebuilds.drive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp

/** Core Drive's own line glyphs, drawn rather than pulled from an icon library. */
enum class Glyph { NAVIGATE, HOME, WORK, MUSIC, ADD, SETTINGS, SUN, MOON, PLAY, PAUSE, NEXT, PREVIOUS, BACK, CAR }

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { draw(glyph, color) }
}

private fun DrawScope.draw(glyph: Glyph, c: Color) {
    val w = size.width
    val sw = w * 0.09f
    val line = Stroke(width = sw, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    fun p(vararg pts: Float, close: Boolean = false) = Path().apply {
        moveTo(pts[0] * w, pts[1] * w)
        var i = 2
        while (i < pts.size) { lineTo(pts[i] * w, pts[i + 1] * w); i += 2 }
        if (close) close()
    }
    when (glyph) {
        Glyph.NAVIGATE -> drawPath(p(0.5f, 0.1f, 0.85f, 0.9f, 0.5f, 0.7f, 0.15f, 0.9f, close = true), c, style = line)
        Glyph.HOME -> drawPath(p(0.12f, 0.48f, 0.5f, 0.14f, 0.88f, 0.48f, 0.78f, 0.48f, 0.78f, 0.88f, 0.22f, 0.88f, 0.22f, 0.48f, close = true), c, style = line)
        Glyph.WORK -> {
            drawRoundRect(c, Offset(0.12f * w, 0.32f * w), Size(0.76f * w, 0.54f * w), androidx.compose.ui.geometry.CornerRadius(0.08f * w), style = line)
            drawPath(p(0.36f, 0.32f, 0.36f, 0.18f, 0.64f, 0.18f, 0.64f, 0.32f), c, style = line)
        }
        Glyph.MUSIC -> {
            drawPath(p(0.38f, 0.74f, 0.38f, 0.18f, 0.82f, 0.1f, 0.82f, 0.64f), c, style = line)
            drawCircle(c, 0.12f * w, Offset(0.26f * w, 0.76f * w))
            drawCircle(c, 0.12f * w, Offset(0.7f * w, 0.66f * w))
        }
        Glyph.ADD -> {
            drawLine(c, Offset(0.5f * w, 0.18f * w), Offset(0.5f * w, 0.82f * w), sw, StrokeCap.Round)
            drawLine(c, Offset(0.18f * w, 0.5f * w), Offset(0.82f * w, 0.5f * w), sw, StrokeCap.Round)
        }
        Glyph.SETTINGS -> {
            // Sliders: three tracks with a knob each, unlike the sun beside it.
            for ((y, x) in listOf(0.24f to 0.66f, 0.5f to 0.34f, 0.76f to 0.58f)) {
                drawLine(c, Offset(0.12f * w, y * w), Offset(0.88f * w, y * w), sw, StrokeCap.Round)
                drawCircle(c, 0.1f * w, Offset(x * w, y * w))
            }
        }
        Glyph.SUN -> {
            drawCircle(c, 0.18f * w, Offset(0.5f * w, 0.5f * w), style = line)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                drawLine(c, Offset(0.5f * w + (0.32f * w * Math.cos(a)).toFloat(), 0.5f * w + (0.32f * w * Math.sin(a)).toFloat()),
                    Offset(0.5f * w + (0.44f * w * Math.cos(a)).toFloat(), 0.5f * w + (0.44f * w * Math.sin(a)).toFloat()), sw, StrokeCap.Round)
            }
        }
        Glyph.MOON -> {
            val moon = Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(0.14f * w, 0.14f * w, 0.86f * w, 0.86f * w))
                val cut = Path().apply { addOval(androidx.compose.ui.geometry.Rect(0.36f * w, 0.02f * w, 1.0f * w, 0.66f * w)) }
                op(this, cut, androidx.compose.ui.graphics.PathOperation.Difference)
            }
            drawPath(moon, c)
        }
        Glyph.PLAY -> drawPath(p(0.28f, 0.16f, 0.84f, 0.5f, 0.28f, 0.84f, close = true), c)
        Glyph.PAUSE -> {
            drawRoundRect(c, Offset(0.24f * w, 0.18f * w), Size(0.17f * w, 0.64f * w), androidx.compose.ui.geometry.CornerRadius(0.04f * w))
            drawRoundRect(c, Offset(0.59f * w, 0.18f * w), Size(0.17f * w, 0.64f * w), androidx.compose.ui.geometry.CornerRadius(0.04f * w))
        }
        Glyph.NEXT -> {
            drawPath(p(0.18f, 0.2f, 0.66f, 0.5f, 0.18f, 0.8f, close = true), c)
            drawRoundRect(c, Offset(0.7f * w, 0.2f * w), Size(0.12f * w, 0.6f * w), androidx.compose.ui.geometry.CornerRadius(0.03f * w))
        }
        Glyph.PREVIOUS -> {
            drawPath(p(0.82f, 0.2f, 0.34f, 0.5f, 0.82f, 0.8f, close = true), c)
            drawRoundRect(c, Offset(0.18f * w, 0.2f * w), Size(0.12f * w, 0.6f * w), androidx.compose.ui.geometry.CornerRadius(0.03f * w))
        }
        Glyph.BACK -> drawPath(p(0.62f, 0.16f, 0.28f, 0.5f, 0.62f, 0.84f), c, style = line)
        Glyph.CAR -> {
            drawPath(p(0.1f, 0.62f, 0.2f, 0.36f, 0.8f, 0.36f, 0.9f, 0.62f, 0.9f, 0.76f, 0.1f, 0.76f, close = true), c, style = line)
            drawCircle(c, 0.08f * w, Offset(0.28f * w, 0.78f * w))
            drawCircle(c, 0.08f * w, Offset(0.72f * w, 0.78f * w))
        }
    }
}
