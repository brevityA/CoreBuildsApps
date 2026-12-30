package tv.corebuilds.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.TextView

/**
 * Hides the system bars. Safe to call before setContentView(): on Android 11+
 * Window.getInsetsController() reads the window's decor view without creating
 * it, so calling it first in onCreate threw a NullPointerException and the
 * launcher closed the moment it opened (launcher-v0.1.0). The decor view's own
 * controller is asked instead; reading window.decorView creates the decor.
 */
internal fun Activity.enterImmersiveMode() {
    if (Build.VERSION.SDK_INT < 30) {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        return
    }
    window.setDecorFitsSystemWindows(false)
    window.decorView.windowInsetsController?.apply {
        systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsets.Type.systemBars())
    }
}

internal fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
internal fun Context.dp(value: Int): Int = dp(value.toFloat())

/** An outline along [path]. Before Android 11 only a convex one is allowed; any other shape casts no shadow. */
internal fun android.graphics.Outline.setShape(path: android.graphics.Path) {
    if (Build.VERSION.SDK_INT >= 30) setPath(path)
    else @Suppress("DEPRECATION") if (path.isConvex) setConvexPath(path) else setEmpty()
}

// PackageManager's *Flags overloads are API 33; the floor is API 28.

@Suppress("DEPRECATION")
internal fun PackageManager.queryActivities(intent: Intent): List<ResolveInfo> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
        queryIntentActivities(intent, 0)
    }

@Suppress("DEPRECATION")
internal fun PackageManager.packageInfoOrNull(packageName: String): PackageInfo? = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
    } else {
        getPackageInfo(packageName, 0)
    }
} catch (_: PackageManager.NameNotFoundException) {
    null
}

@Suppress("DEPRECATION")
internal fun PackageManager.applicationInfoOrNull(packageName: String): ApplicationInfo? = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
    } else {
        getApplicationInfo(packageName, 0)
    }
} catch (_: PackageManager.NameNotFoundException) {
    null
}

/** Outfit, the Core Builds brand face, at a fixed weight (400-700). */
internal object Type {
    /** The body face (Outfit unless Customise → Text says otherwise). */
    fun outfit(context: Context, weight: Int): Typeface = Fonts.body(context, weight)
}

/** The configurator's two other voices: a serif display face for headings, a mono face for labels. */
internal object Voice {
    /** The headline face; set from the Text settings at start. */
    var display: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    val mono: Typeface = Typeface.MONOSPACE
}

/** The configurator's motion curves: a soft spring for focus, a plain ease-out for everything else. */
/**
 * Whole-launcher looks. Each one is a [Look]: card shape, focus, type, background and motion.
 * Stored by name, so the names stay as they were: CORE is Core Signal, GOOGLE_TV is Studio,
 * APPLE_TV is Depth, MINIMAL is Line, and CLASSIC is the 0.6 Core look.
 */
internal enum class LauncherTheme { CORE, GOOGLE_TV, APPLE_TV, MINIMAL, CLASSIC }

/**
 * The card's outline. LOOK follows the look; the others override it
 * (Customise › Look › Card shape), so any look can take any shape.
 */
internal enum class CardShape(val radiusDp: Int) {
    LOOK(16),
    /** The mark's geometry: corners cut on the hexagon's 30° slope. */
    HEX_CUT(2),
    ROUNDED(16),
    SHARP(4),
    /** Frosted: rounder, the wallpaper shows through, a light hairline. */
    GLASS(24),
    /** No plate at all: icons sit on the canvas. */
    NONE(16),
}

/** How a focused card is marked. */
internal enum class FocusStyle {
    /** Core Classic: the configurator's conic cyan-to-blue ring and a cyan glow. */
    GRADIENT_RING,
    /** Core Signal: a solid accent line traced round the card's own outline, and its glow. */
    EDGE_TRACE,
    /** Studio: four corner brackets, a viewfinder over the art. */
    BRACKETS,
    /** Depth: no ring; a big lift over a violet-to-Ember underglow. */
    LIFT,
    /** Line: an accent bar under the icon. */
    UNDERLINE,
}

internal data class Look(
    val focus: FocusStyle,
    val scale: Float,
    val radiusDp: Int,
    /** Raised height of a focused card; its shadow colour comes from [glow]. */
    val liftDp: Int,
    val glow: Int,
    /** A 1dp line round resting cards. */
    val edges: Boolean,
    /** The configurator's honeycomb and top wash on the background. */
    val pattern: Boolean,
    /** Serif headline (Core) or the sans. */
    val serif: Boolean,
    /** Mono caps row titles and the tag chip over the headline (Core), or plain sans titles. */
    val mono: Boolean,
    val titleSp: Float,
    val focusMs: Long,
    val curve: android.view.animation.Interpolator,
    /** How far a new headline slides in; 0 is a plain cross-fade. */
    val slideDp: Int,
    val shape: CardShape = CardShape.ROUNDED,
    /** A line of the card's accent along its top edge, at rest. */
    val edgeLight: Boolean = false,
    /** One mono line (the signal rail) in place of the large headline. */
    val rail: Boolean = false,
    /** Ember diamonds on the rail and the focused row's title. */
    val diamonds: Boolean = false,
    /** App names under icon cards, in mono caps. */
    val labels: Boolean = false,
    /** Icons on every card, never banners (Line). */
    val icons: Boolean = false,
    /** Shadow colour under the glow's spot, when it differs from [glow] (Depth: Ember under violet). */
    val ambient: Int = glow,
) {
    val cut get() = shape == CardShape.HEX_CUT

    companion object {
        fun of(theme: LauncherTheme): Look = when (theme) {
            LauncherTheme.CORE -> Look(FocusStyle.EDGE_TRACE, 1.05f, CardShape.HEX_CUT.radiusDp, 12, Accent.CORE_PRIMARY, edges = true, pattern = true,
                serif = true, mono = true, titleSp = 12f, focusMs = 220, curve = PathInterpolator(0.2f, 0.8f, 0.2f, 1.1f), slideDp = 10,
                shape = CardShape.HEX_CUT, edgeLight = true, rail = true, diamonds = true)
            LauncherTheme.CLASSIC -> Look(FocusStyle.GRADIENT_RING, 1.06f, 16, 12, 0xFF22D3EE.toInt(), edges = true, pattern = true,
                serif = true, mono = true, titleSp = 12f, focusMs = 240, curve = PathInterpolator(0.2f, 0.8f, 0.2f, 1.15f), slideDp = 14)
            LauncherTheme.GOOGLE_TV -> Look(FocusStyle.BRACKETS, 1.07f, CardShape.SHARP.radiusDp, 16, 0xFF000000.toInt(), edges = false, pattern = false,
                serif = false, mono = true, titleSp = 12f, focusMs = 160, curve = DecelerateInterpolator(1.6f), slideDp = 0,
                shape = CardShape.SHARP, labels = true)
            LauncherTheme.APPLE_TV -> Look(FocusStyle.LIFT, 1.12f, CardShape.GLASS.radiusDp, 24, 0xFF8A4890.toInt(), edges = true, pattern = false,
                serif = false, mono = false, titleSp = 15f, focusMs = 320, curve = PathInterpolator(0.25f, 0.9f, 0.25f, 1.06f), slideDp = 0,
                shape = CardShape.GLASS, ambient = 0xFFC03A20.toInt())
            LauncherTheme.MINIMAL -> Look(FocusStyle.UNDERLINE, 1.03f, CardShape.NONE.radiusDp, 0, 0, edges = false, pattern = false,
                serif = false, mono = true, titleSp = 12f, focusMs = 180, curve = PathInterpolator(0.2f, 0.8f, 0.2f, 1f), slideDp = 6,
                shape = CardShape.NONE, labels = true, icons = true)
        }

        /** The theme in use. Set before cards are built; views read it as they are made. */
        var current: Look = of(LauncherTheme.CORE)
    }

    /** This look with another card shape, or itself when [override] is LOOK. */
    fun withShape(override: CardShape): Look =
        if (override == CardShape.LOOK || override == shape) this else copy(shape = override, radiusDp = override.radiusDp)

    /** This look's focus timing, unless [feel] replaces it. */
    fun withFeel(feel: MotionFeel): Look =
        if (feel.focusMs == null || feel.curve == null) this else copy(focusMs = feel.focusMs, curve = feel.curve)
}

/**
 * How motion feels, apart from how much there is (Animations): the focus lift's
 * timing and curve, and how rows rise in when Home opens. LOOK keeps each
 * look's own (Core springy, Google TV quick, Apple TV slow); the others apply
 * the same feel to every look.
 */
internal enum class MotionFeel(
    val focusMs: Long?,
    val curve: android.view.animation.Interpolator?,
    val riseMs: Long,
    val staggerMs: Long,
    val liftDp: Int,
    val riseCurve: android.view.animation.Interpolator,
) {
    LOOK(null, null, 520, 70, 36, PathInterpolator(0.2f, 0.8f, 0.2f, 1f)),
    /** A clear overshoot on focus; rows bounce up a little further. */
    SPRINGY(260, PathInterpolator(0.18f, 0.9f, 0.2f, 1.3f), 600, 85, 44, PathInterpolator(0.2f, 0.9f, 0.25f, 1.12f)),
    /** Slow and even: no overshoot anywhere. */
    CALM(380, PathInterpolator(0.4f, 0f, 0.2f, 1f), 720, 110, 24, PathInterpolator(0.4f, 0f, 0.2f, 1f)),
    /** Quick and crisp: focus lands in 120 ms; rows barely rise. */
    SNAPPY(120, DecelerateInterpolator(2f), 300, 35, 18, DecelerateInterpolator(2f)),
}

internal object Motion {
    /** Customise → Look → Animations. Off turns every transition into a cut; Reduced keeps only the essentials. */
    var level = MotionLevel.FULL
    /** Customise → Look → Motion feel. */
    var feel = MotionFeel.LOOK
    /** Customise → Look → App opening. */
    var launch = LaunchStyle.LIFT
    val full get() = level == MotionLevel.FULL
    val off get() = level == MotionLevel.OFF

    /** [ms], or nothing when animations are off. */
    fun ms(ms: Long) = if (off) 0L else ms

    /** cubic-bezier(.2,.8,.2,1.15): settles with a little overshoot. */
    val SPRING = PathInterpolator(0.2f, 0.8f, 0.2f, 1.15f)
    /** cubic-bezier(.2,.8,.2,1). */
    val EASE = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
    const val FOCUS_MS = 240L
    const val SHEET_MS = 260L
}

/** A small caps label in the mono voice: the configurator's eyebrows and tags. */
internal fun Context.eyebrow(value: CharSequence, color: Int, sizeSp: Float = 11f, tracking: Float = 0.2f): TextView =
    text(value.toString().uppercase(java.util.Locale.getDefault()), sizeSp, color, tracking = tracking).apply {
        typeface = Voice.mono
    }

/** A TextView in the launcher's type: Outfit at [weight], [sizeSp], one colour. */
internal fun Context.text(
    value: CharSequence = "",
    sizeSp: Float,
    color: Int,
    weight: Int = 400,
    maxLines: Int = 1,
    tracking: Float = 0f,
): TextView = TextView(this).apply {
    text = value
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    // The two text colours follow Customise → Colours; anything else is used as given.
    setTextColor(when (color) {
        getColor(R.color.cb_text) -> Palette.text(this@text)
        getColor(R.color.cb_text2) -> Palette.text2(this@text)
        else -> color
    })
    typeface = Type.outfit(context, weight)
    includeFontPadding = false
    letterSpacing = tracking
    this.maxLines = maxLines
    ellipsize = TextUtils.TruncateAt.END
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** The configurator's link blue, the far end of its cyan gradient. */
internal const val CB_BLUE = 0xFF4FACFE.toInt()

/** Paints text with the configurator's 100deg cyan-to-blue gradient ("Builds" in the wordmark). */
internal class GradientSpan(private val from: Int, private val to: Int) : android.text.style.CharacterStyle(), android.text.style.UpdateAppearance {
    override fun updateDrawState(tp: android.text.TextPaint) {
        val w = tp.textSize * 3.2f
        tp.shader = android.graphics.LinearGradient(0f, 0f, w, tp.textSize * 0.4f, from, to, android.graphics.Shader.TileMode.MIRROR)
    }
}

/** The configurator's tag: mono caps in a thin cyan-bordered chip ("SETUP", "NEW HERE"). */
internal fun Context.tagChip(value: String = "", sizeSp: Float = 10f): TextView =
    eyebrow(value, Accent.primary, sizeSp = sizeSp, tracking = 0.12f).apply {
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setStroke(dp(1), Accent.withAlpha(Accent.primary, 0x66))
        }
    }

/** The focus lift every focusable shares: a soft spring up to [scale], an ease back down. */
internal fun View.animateFocus(focused: Boolean, scale: Float, restAlpha: Float = 1f) {
    val look = Look.current
    animate().cancel()
    animate()
        .alpha(if (focused) 1f else restAlpha)
        .scaleX(if (focused) scale else 1f)
        .scaleY(if (focused) scale else 1f)
        .setDuration(Motion.ms(if (focused) look.focusMs else (look.focusMs * 3 / 4)))
        .setInterpolator(if (focused) look.curve else DecelerateInterpolator())
        .start()
}

/**
 * The time (or date) in [pattern12] / [pattern24], re-read at each minute
 * while on screen. Not a TextClock: that registers a settings observer the
 * system can keep hold of after its screen is gone, and with it the whole old
 * Home (seen in a heap dump after a few theme changes), and it works out its
 * date pattern on the main thread as Home starts. A 12/24-hour change shows
 * from the next minute.
 */
internal class CoreClock(context: android.content.Context, private var pattern12: String, private var pattern24: String = pattern12) :
    android.widget.TextView(context) {
    private val tick = object : Runnable {
        override fun run() {
            update()
            val now = System.currentTimeMillis()
            postDelayed(this, 60_000 - now % 60_000 + 20)
        }
    }

    /** New patterns (a locale's best date pattern, worked out off the main thread), shown at once. */
    fun setPatterns(twelve: String, twentyFour: String = twelve) {
        pattern12 = twelve; pattern24 = twentyFour; update()
    }

    fun update() {
        val pattern = if (android.text.format.DateFormat.is24HourFormat(context)) pattern24 else pattern12
        val now = android.text.format.DateFormat.format(pattern, System.currentTimeMillis())
        if (text?.toString() != now.toString()) text = now
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tick)
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}
