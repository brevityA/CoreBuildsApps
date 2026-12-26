package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Color

/** Where the focus colour comes from: Core cyan, from the wallpaper, from the focused app, or a colour the user picked. */
internal enum class AccentMode { CORE, WALLPAPER, APP, CUSTOM }

/**
 * The launcher's live accent: the focus ring, its glow, tag chips and the
 * active hexagon read it. Core is the configurator's cyan to link blue; the
 * other modes take the colour from the wallpaper or from the focused app's
 * artwork, kept bright and saturated enough to read as a focus colour on the
 * dark home.
 */
internal object Accent {
    const val CORE_PRIMARY = 0xFF22D3EE.toInt()
    const val CORE_SECONDARY = CB_BLUE

    var primary = CORE_PRIMARY
        private set
    var secondary = CORE_SECONDARY
        private set

    /** Bumped on every change, so cached shaders know to rebuild. */
    var generation = 0
        private set

    /** The colour theme's pair: what "Theme colours" and every fallback show. */
    var themePrimary = CORE_PRIMARY
        private set
    var themeSecondary = CORE_SECONDARY
        private set

    fun useTheme(a: Int, b: Int) { themePrimary = a; themeSecondary = b }

    fun reset() = set(themePrimary, themeSecondary)

    /** A picked colour with its gradient stop chosen by [stop]. */
    fun custom(color: Int, stop: GradientStop) {
        if (stop == GradientStop.NEIGHBOUR) { exact(color); return }
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val second = when (stop) {
            GradientStop.SAME -> color
            GradientStop.CORE_BLUE -> CB_BLUE
            else -> { hsv[0] = (hsv[0] + 180f) % 360f; Color.HSVToColor(hsv) }
        }
        set(color, second)
    }

    /** A pair the launcher published (the Core Keys add-on draws Quick settings in the colours Home last showed). */
    fun restore(a: Int, b: Int) = set(a, b)

    /** A focus pair from any colour: the hue kept, lifted to a readable brightness, a neighbour hue as the second stop. */
    fun from(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        // Greys have no hue worth keeping: fall back to Core.
        if (hsv[1] < 0.18f) { reset(); return }
        hsv[1] = hsv[1].coerceIn(0.55f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.88f, 1f)
        val a = Color.HSVToColor(hsv)
        hsv[0] = (hsv[0] + 28f) % 360f
        hsv[2] = 1f
        set(a, Color.HSVToColor(hsv))
    }

    /** A picked colour as it is (white and greys included), its neighbour hue as the second stop. */
    fun exact(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        if (hsv[1] < 0.18f) { set(color, Palette.mix(color, CB_BLUE, 0.35f)); return }
        hsv[0] = (hsv[0] + 28f) % 360f
        hsv[2] = 1f
        set(color, Color.HSVToColor(hsv))
    }

    /** Re-applies the contrast rule (after High contrast changes). */
    fun refresh() {
        val a = primary
        val b = secondary
        primary = 0
        set(a, b)
    }

    private fun set(a0: Int, b0: Int) {
        // Every source is kept readable as a ring on the dark home.
        val a = Palette.focus(a0)
        val b = Palette.focus(b0)
        if (a == primary && b == secondary) return
        primary = a
        secondary = b
        generation++
    }

    /** [color] at [alpha] (0..255). */
    fun withAlpha(color: Int, alpha: Int) = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    /**
     * The most vivid colour in [bitmap]: hues bucketed in 15 degree steps,
     * weighted by saturation and brightness, so a small bright subject beats a
     * large dull sky. Null when the image is essentially grey.
     */
    fun dominant(bitmap: Bitmap): Int? {
        val pixels = GpuBitmaps.readable(bitmap)
        val small = Bitmap.createScaledBitmap(pixels, 48, 27, true)
        if (pixels !== bitmap && pixels !== small) pixels.recycle()
        val weights = FloatArray(24)
        val sums = Array(24) { FloatArray(3) }
        val hsv = FloatArray(3)
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val c = small.getPixel(x, y)
            Color.colorToHSV(c, hsv)
            if (hsv[1] < 0.25f || hsv[2] < 0.2f) continue
            val w = hsv[1] * hsv[1] * hsv[2]
            val i = (hsv[0] / 15f).toInt().coerceIn(0, 23)
            weights[i] += w
            sums[i][0] += Color.red(c) * w; sums[i][1] += Color.green(c) * w; sums[i][2] += Color.blue(c) * w
        }
        if (small !== bitmap) small.recycle()
        val best = weights.indices.maxByOrNull { weights[it] } ?: return null
        val w = weights[best]
        if (w < 0.5f) return null
        return Color.rgb((sums[best][0] / w).toInt(), (sums[best][1] / w).toInt(), (sums[best][2] / w).toInt())
    }
}
