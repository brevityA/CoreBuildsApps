package tv.corebuilds.launcher

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import java.io.File

// ---------------------------------------------------------------- per-row layout

/** A row's card size. Auto follows the global Card size; Fit sizes the cards so the whole row is on screen. */
internal enum class RowSize { AUTO, COMPACT, STANDARD, LARGE, FIT }

/** What sits behind icons in one row; Auto follows the global Behind icons setting. */
internal enum class RowPlate { AUTO, SOLID, GLASS, NONE, LOGO }

internal data class RowStyle(
    val size: RowSize = RowSize.AUTO,
    val title: Boolean = true,
    val plate: RowPlate = RowPlate.AUTO,
    /** Carousel: the focused card stays in one place and the row slides under it, wrapping round at the ends. */
    val carousel: Boolean = false,
    /** A size of the row's own in percent ([CardScale]), over [size]; 0 is none. */
    val scale: Int = 0,
    /** Apps' rows: the film or show in focus fills the screen ([ShowArtView]). Off until chosen. */
    val showArt: Boolean = false,
) {
    fun stored() = "${size.name},$title,${plate.name},$carousel,$scale,$showArt"

    companion object {
        fun parse(value: String?): RowStyle {
            val p = value.orEmpty().split(',')
            return RowStyle(
                size = RowSize.entries.firstOrNull { it.name == p.getOrNull(0) } ?: RowSize.AUTO,
                title = p.getOrNull(1)?.toBooleanStrictOrNull() ?: true,
                plate = RowPlate.entries.firstOrNull { it.name == p.getOrNull(2) } ?: RowPlate.AUTO,
                carousel = p.getOrNull(3)?.toBooleanStrictOrNull() ?: false,
                scale = CardScale.valid(p.getOrNull(4)?.toIntOrNull()),
                showArt = p.getOrNull(5)?.toBooleanStrictOrNull() ?: false,
            )
        }
    }
}

// ---------------------------------------------------------------- continue watching

/** Pills (artwork and text side by side), wide cards with the artwork filling them, or Full art: big 16:9 cards, the name over the art. */
internal enum class WatchLayout { PILL, CARD, FULL }

/** Where a Continue Watching card's colour comes from: the show's artwork (tuned to the theme), the theme, or plain white and glass. */
internal enum class WatchColour { SHOW, THEME, NEUTRAL }

/** What a Continue Watching card and its headline show. */
/** How long a show stays in Continue watching after it was last watched. */
internal enum class WatchAge(val days: Int) { ANY(0), WEEK(7), MONTH(30), QUARTER(90) }

internal data class WatchInfo(
    val layout: WatchLayout = WatchLayout.PILL,
    val episode: Boolean = true,
    val timeLeft: Boolean = true,
    val doneBy: Boolean = true,
    val progress: Boolean = true,
    val appName: Boolean = false,
    val colour: WatchColour = WatchColour.SHOW,
    /** The focused show grows into a hero over the rows above. */
    val hero: Boolean = true,
    /** Shows last watched longer ago than this leave the row. */
    val age: WatchAge = WatchAge.ANY,
    /** Only shows you have started: watchlist and "next episode" entries stay out. */
    val startedOnly: Boolean = false,
    /** The hero fills the screen with the show's art, its details beside it. Off until chosen, so an update changes no one's Home. */
    val showArt: Boolean = false,
    /** Core's hexagon lines over the hero's picture, and over Show art's. */
    val honeycomb: Boolean = true,
) {
    fun stored() = listOf(layout.name, episode, timeLeft, doneBy, progress, appName, colour.name, hero, age.name, startedOnly, showArt, honeycomb).joinToString(",")

    /** The shows this row keeps of [items], as of [now]. */
    fun keep(items: List<WatchItem>, now: Long): List<WatchItem> = items.filter { w ->
        (!startedOnly || w.started) && (age.days == 0 || w.engagedMs <= 0L || now - w.engagedMs <= age.days * 86_400_000L)
    }

    companion object {
        fun parse(value: String?): WatchInfo {
            val p = value.orEmpty().split(',')
            val d = WatchInfo()
            fun b(i: Int, fallback: Boolean) = p.getOrNull(i)?.toBooleanStrictOrNull() ?: fallback
            return WatchInfo(
                layout = WatchLayout.entries.firstOrNull { it.name == p.getOrNull(0) } ?: d.layout,
                episode = b(1, d.episode), timeLeft = b(2, d.timeLeft), doneBy = b(3, d.doneBy),
                progress = b(4, d.progress), appName = b(5, d.appName),
                colour = WatchColour.entries.firstOrNull { it.name == p.getOrNull(6) } ?: d.colour,
                hero = b(7, d.hero),
                age = WatchAge.entries.firstOrNull { it.name == p.getOrNull(8) } ?: d.age,
                startedOnly = b(9, d.startedOnly),
                showArt = b(10, d.showArt),
                honeycomb = b(11, d.honeycomb),
            )
        }
    }
}

// ---------------------------------------------------------------- type

/** A typeface choice. The system families exist on every Android TV; Custom is a font file the user picked. */
internal enum class FontChoice(val family: String?) {
    CORE_SERIF("serif"), OUTFIT(null), SANS("sans-serif"), CONDENSED("sans-serif-condensed"),
    SERIF("serif"), MONO("monospace"), CASUAL("casual"), CUSTOM(null),
}

/** Headline or body: two font slots, each its own choice and its own imported file. */
internal enum class FontRole { HEADLINE, BODY }

/**
 * The launcher's fonts. Every text view takes its face from here, so a change
 * is one recreate away. Imported files live in the app's own storage
 * (files/fonts/headline.ttf and body.ttf): they survive the source file
 * being deleted and are never read from shared storage again.
 */
internal object Fonts {
    var headline = FontChoice.CORE_SERIF
        private set
    var body = FontChoice.OUTFIT
        private set
    private val cache = HashMap<String, Typeface>()

    fun file(context: Context, role: FontRole) = File(context.filesDir, "fonts/${role.name.lowercase()}.ttf")

    fun hasFile(context: Context, role: FontRole) = file(context, role).let { it.isFile && it.length() > 0 }

    fun use(context: Context, headline: FontChoice, body: FontChoice) {
        if (this.headline != headline || this.body != body) {
            this.headline = headline
            this.body = body
            cache.clear()
        }
        Voice.display = headline(context)
    }

    /** Forget cached faces after a new file is imported. */
    fun reload() = cache.clear()

    private fun base(context: Context, choice: FontChoice, role: FontRole): Typeface = when (choice) {
        FontChoice.OUTFIT -> try { context.resources.getFont(R.font.outfit) } catch (_: RuntimeException) { Typeface.SANS_SERIF }
        FontChoice.CUSTOM -> try {
            file(context, role).takeIf { it.isFile }?.let { Typeface.createFromFile(it) } ?: Typeface.SANS_SERIF
        } catch (_: RuntimeException) { Typeface.SANS_SERIF }
        else -> Typeface.create(choice.family, Typeface.NORMAL)
    }

    /** The body face at [weight] (400 to 700). */
    fun body(context: Context, weight: Int): Typeface = cache.getOrPut("b$body$weight") {
        Typeface.create(base(context, body, FontRole.BODY), weight, false)
    }

    /** The headline face: bold, as the configurator's serif display. */
    fun headline(context: Context): Typeface = cache.getOrPut("h$headline") {
        Typeface.create(base(context, headline, FontRole.HEADLINE), if (headline == FontChoice.CORE_SERIF) 700 else 600, false)
    }

    /** True when [bytes] start like a TrueType or OpenType font. */
    fun looksLikeFont(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val tag = String(bytes, 0, 4, Charsets.ISO_8859_1)
        return tag == "OTTO" || tag == "true" || tag == "ttcf" ||
            (bytes[0] == 0.toByte() && bytes[1] == 1.toByte() && bytes[2] == 0.toByte() && bytes[3] == 0.toByte())
    }
}

// ---------------------------------------------------------------- colour

/** How much the launcher moves: everything, the essentials only (no drift or sweeps), or nothing. */
internal enum class MotionLevel { FULL, REDUCED, OFF }

/** Card plates, Continue Watching pills and the side panel: the configurator's night, tinted by the accent, or light. */
internal enum class SurfaceTone { DARK, TINTED, LIGHT }

/** Text on Home: bright white, a softer grey-white, or white warmed by the accent. */
internal enum class TextTone { BRIGHT, SOFT, TINTED }

/**
 * Core Builds colour themes: a focus pair, card surfaces and text tone picked
 * together. The Clear themes are for colour-blind viewers: pairs from Okabe
 * and Ito's palette that stay apart under red-green or blue-yellow colour
 * blindness (Clear mono uses brightness alone), and they switch on Bold focus
 * so focus is shown by shape and brightness, never by hue only.
 */
internal enum class ColourTheme(val primary: Int, val secondary: Int, val surface: SurfaceTone, val text: TextTone, val clearSight: Boolean = false) {
    /** The mark's own colours: Core blue to violet, with Ember on the diamonds. New installs start here. */
    BRAND(CB_BLUE, 0xFF8A4890.toInt(), SurfaceTone.DARK, TextTone.BRIGHT),
    CORE(0xFF22D3EE.toInt(), CB_BLUE, SurfaceTone.DARK, TextTone.BRIGHT),
    AURORA(0xFF34D399.toInt(), 0xFF22D3EE.toInt(), SurfaceTone.DARK, TextTone.BRIGHT),
    EMBER(0xFFF59E0B.toInt(), 0xFFFB7185.toInt(), SurfaceTone.DARK, TextTone.BRIGHT),
    ORCHID(0xFFA78BFA.toInt(), 0xFFF472B6.toInt(), SurfaceTone.TINTED, TextTone.BRIGHT),
    MIDNIGHT(CB_BLUE, 0xFFA78BFA.toInt(), SurfaceTone.TINTED, TextTone.SOFT),
    GLACIER(0xFFE0F2FE.toInt(), 0xFF7DD3FC.toInt(), SurfaceTone.DARK, TextTone.SOFT),
    DAYLIGHT(0xFF38BDF8.toInt(), CB_BLUE, SurfaceTone.LIGHT, TextTone.BRIGHT),
    /** Protanopia and deuteranopia: sky blue and orange. */
    CLEAR_RED_GREEN(0xFF56B4E9.toInt(), 0xFFE69F00.toInt(), SurfaceTone.DARK, TextTone.BRIGHT, clearSight = true),
    /** Tritanopia: vermillion and reddish purple. */
    CLEAR_BLUE_YELLOW(0xFFFF7F50.toInt(), 0xFFCC79A7.toInt(), SurfaceTone.DARK, TextTone.BRIGHT, clearSight = true),
    /** Any colour vision, achromatopsia included: white and grey, told apart by brightness. */
    CLEAR_MONO(0xFFFFFFFF.toInt(), 0xFF9AA5B1.toInt(), SurfaceTone.DARK, TextTone.BRIGHT, clearSight = true),
}

/** Where a custom focus colour's gradient goes. */
internal enum class GradientStop { NEIGHBOUR, SAME, COMPLEMENT, CORE_BLUE }

/** Focus colours to pick from when the focus colour is Custom. */
internal val ACCENT_SWATCHES = listOf(
    0xFF22D3EE.toInt(), 0xFF4FACFE.toInt(), 0xFFA78BFA.toInt(), 0xFFF472B6.toInt(), 0xFFFB7185.toInt(),
    0xFFF59E0B.toInt(), 0xFFA3E635.toInt(), 0xFF34D399.toInt(), 0xFFFFFFFF.toInt(),
    // The mark's violet and Ember; Core blue is second above.
    0xFF8A4890.toInt(), 0xFFC03A20.toInt(),
)

/** Customise › Look › Diamonds: the mark's diamond in Ember, in the focus colour, or none. */
internal enum class DiamondStyle { EMBER, FOCUS, OFF }

/**
 * Customise › Look › App opening: how an app comes onto the screen from its card.
 * LIFT (the default) carries the card to the middle while its colour spreads, HEXAGON does
 * so inside the mark, GROW fills the screen with the card: all drawn by Core (Android's own
 * scale-up on Reduced animations and light TVs). COVER is the card's colour alone. These four
 * play on any TV and cover a slow app's start.
 */
internal enum class LaunchStyle { LIFT, GROW, HEXAGON, CARD, REVEAL, ZOOM, SLIDE, COVER, FADE }

/** The diamonds Home draws (row titles, the rail, the layouts), set from [StyleSettings.diamonds]. */
internal object Diamonds {
    var style = DiamondStyle.EMBER
    const val EMBER = 0xFFC03A20.toInt()
    val on get() = style != DiamondStyle.OFF
    /** The diamond's colour; transparent when off, so nothing around it moves. */
    val color get() = when (style) {
        DiamondStyle.EMBER -> EMBER
        DiamondStyle.FOCUS -> Accent.primary
        DiamondStyle.OFF -> 0
    }
    /** "◆  " before an eyebrow, or nothing when off. */
    val prefix get() = if (on) "\u25c6  " else ""

    /** The diamond drawable in [color]; transparent when off. */
    fun drawable(context: Context): android.graphics.drawable.Drawable? =
        context.getDrawable(R.drawable.core_diamond)?.mutate()?.apply {
            if (on) setTint(color) else alpha = 0
        }
}

/**
 * The brand theme's Core Signal: the focus line drawn in the mark's gradient (Core blue, violet,
 * Ember) in place of one accent colour. On while the Core Builds theme is the colour theme.
 */
internal object BrandFocus {
    var on = false
    val MARK = intArrayOf(CB_BLUE, 0xFF8A4890.toInt(), 0xFFC03A20.toInt())
}

/**
 * Colours worked out from the live accent, kept readable: every pairing is
 * checked against WCAG contrast (4.5:1 for text, 3:1 for the focus ring, 7:1
 * and 4.5:1 with High contrast on) and its lightness moved until it passes.
 * This is the method of Material's dynamic colour, a hue kept, tone moved
 * for contrast, done with plain relative luminance so no library is needed.
 */
internal object Palette {
    var surface = SurfaceTone.DARK
    var textTone = TextTone.BRIGHT
    var highContrast = false
    /** Thicker focus ring with a white inner line, on every focus style: focus told by shape, not hue. */
    var boldFocus = false

    /** Bumped on every change so built views know to repaint. */
    var generation = 0
        private set

    fun use(surface: SurfaceTone, text: TextTone, highContrast: Boolean, boldFocus: Boolean = this.boldFocus) {
        if (this.surface == surface && textTone == text && this.highContrast == highContrast && this.boldFocus == boldFocus) return
        this.boldFocus = boldFocus
        this.surface = surface
        textTone = text
        this.highContrast = highContrast
        generation++
    }

    private const val NIGHT = 0xFF11161B.toInt()
    private const val BACKGROUND = 0xFF0A0D10.toInt()

    /** A resting card plate, from the icon's [tint] (null for plain cards). */
    fun plateTop(tint: Int): Int = when (surface) {
        SurfaceTone.DARK -> mix(tint, NIGHT, 0.55f)
        SurfaceTone.TINTED -> mix(mix(tint, Accent.primary, 0.5f), NIGHT, 0.62f)
        SurfaceTone.LIGHT -> mix(tint, 0xFFF1F4F7.toInt(), 0.82f)
    }

    fun plateBottom(tint: Int): Int = when (surface) {
        SurfaceTone.DARK -> mix(tint, 0xFF050608.toInt(), 0.8f)
        SurfaceTone.TINTED -> mix(Accent.primary, BACKGROUND, 0.84f)
        SurfaceTone.LIGHT -> mix(tint, 0xFFDCE3EA.toInt(), 0.86f)
    }

    /** A resting pill or glass panel fill, see-through at [alpha]. */
    fun glass(alpha: Int): Int = when (surface) {
        SurfaceTone.DARK -> Accent.withAlpha(NIGHT, alpha)
        SurfaceTone.TINTED -> Accent.withAlpha(mix(Accent.primary, NIGHT, 0.82f), alpha)
        SurfaceTone.LIGHT -> Accent.withAlpha(0xFFEEF3F7.toInt(), alpha)
    }

    /** Text drawn on [glass] or a plate: dark on light surfaces. */
    fun onSurface(context: Context) = if (surface == SurfaceTone.LIGHT) 0xFF0A0D10.toInt() else text(context)

    fun onSurface2(context: Context) = if (surface == SurfaceTone.LIGHT) 0xFF4A5563.toInt() else text2(context)

    /** Primary text on the dark home. */
    fun text(context: Context): Int = readable(when (textTone) {
        TextTone.BRIGHT -> if (highContrast) Color.WHITE else context.getColor(R.color.cb_text)
        TextTone.SOFT -> 0xFFC9D1DA.toInt()
        TextTone.TINTED -> mix(Accent.primary, Color.WHITE, 0.82f)
    }, BACKGROUND, if (highContrast) 7.0 else 4.5)

    /** Secondary text. */
    fun text2(context: Context): Int = readable(when (textTone) {
        TextTone.BRIGHT -> context.getColor(R.color.cb_text2)
        TextTone.SOFT -> 0xFF9AA5B1.toInt()
        TextTone.TINTED -> mix(Accent.primary, 0xFFAAB4C0.toInt(), 0.78f)
    }, BACKGROUND, if (highContrast) 7.0 else 4.5)

    /** The focus colour, lifted until it stands out from the background as a ring. */
    fun focus(color: Int): Int = readable(color, BACKGROUND, if (highContrast) 4.5 else 3.0)

    fun mix(a: Int, b: Int, t: Float): Int {
        val u = 1f - t
        return Color.rgb(
            (Color.red(a) * u + Color.red(b) * t).toInt(),
            (Color.green(a) * u + Color.green(b) * t).toInt(),
            (Color.blue(a) * u + Color.blue(b) * t).toInt(),
        )
    }

    /** WCAG relative luminance of an opaque colour. */
    fun luminance(color: Int): Double {
        fun ch(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(Color.red(color)) + 0.7152 * ch(Color.green(color)) + 0.0722 * ch(Color.blue(color))
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** [color] moved toward white in small steps until it reaches [ratio] against the dark [background]. */
    fun readable(color: Int, background: Int, ratio: Double): Int {
        var c = color or 0xFF000000.toInt()
        var step = 0
        while (contrast(c, background) < ratio && step < 20) {
            c = mix(c, Color.WHITE, 0.12f)
            step++
        }
        return c
    }
}

// ---------------------------------------------------------------- stored as one group

/** The styling settings, stored beside the rest of HomeSettings in the same preferences file. */
internal data class StyleSettings(
    val rows: Map<RowKind, RowStyle> = emptyMap(),
    val watch: WatchInfo = WatchInfo(),
    val headlineFont: FontChoice = FontChoice.CORE_SERIF,
    val bodyFont: FontChoice = FontChoice.OUTFIT,
    /** Text size, percent of normal. */
    val textScale: Int = 100,
    val accentColor: Int = ACCENT_SWATCHES[0],
    val surface: SurfaceTone = SurfaceTone.DARK,
    val textTone: TextTone = TextTone.BRIGHT,
    val highContrast: Boolean = false,
    val colourTheme: ColourTheme = ColourTheme.BRAND,
    val gradient: GradientStop = GradientStop.NEIGHBOUR,
    val boldFocus: Boolean = false,
    /** The "+ Add" card at the end of Favourites. Off, favourites are added from an app's options or Customise. */
    val addCard: Boolean = true,
    val motion: MotionLevel = MotionLevel.FULL,
    val feel: MotionFeel = MotionFeel.LOOK,
    /** Customise › Look › Card shape: the look's own, or one shape for every look. */
    val cardShape: CardShape = CardShape.LOOK,
    val diamonds: DiamondStyle = DiamondStyle.EMBER,
    val launch: LaunchStyle = LaunchStyle.LIFT,
    /** Customise › Look › Transparent icons. */
    val iconEffect: IconEffect = IconEffect.SOFT,
    val effectColour: EffectColour = EffectColour.AUTO,
    val effectStrength: EffectStrength = EffectStrength.STANDARD,
) {
    fun row(kind: RowKind) = rows[kind] ?: RowStyle()

    fun withRow(kind: RowKind, style: RowStyle) = copy(rows = if (style == RowStyle()) rows - kind else rows + (kind to style))

    fun write(editor: SharedPreferences.Editor) {
        RowKind.entries.forEach { editor.putString("row_style_${it.name}", row(it).stored()) }
        editor.putString(KEY_WATCH, watch.stored())
            .putString(KEY_HEAD_FONT, headlineFont.name)
            .putString(KEY_BODY_FONT, bodyFont.name)
            .putInt(KEY_TEXT_SCALE, textScale)
            .putInt(KEY_ACCENT_COLOR, accentColor)
            .putString(KEY_SURFACE, surface.name)
            .putString(KEY_TEXT_TONE, textTone.name)
            .putBoolean(KEY_HIGH_CONTRAST, highContrast)
            .putBoolean(KEY_ADD_CARD, addCard)
            .putString(KEY_COLOUR_THEME, colourTheme.name)
            .putString(KEY_GRADIENT, gradient.name)
            .putBoolean(KEY_BOLD_FOCUS, boldFocus)
            .putString(KEY_MOTION, motion.name)
            .putString(KEY_FEEL, feel.name)
            .putString(KEY_DIAMONDS, diamonds.name)
            .putString(KEY_CARD_SHAPE, cardShape.name)
            .putString(KEY_LAUNCH, launch.name)
            .putString(KEY_ICON_EFFECT, iconEffect.name)
            .putString(KEY_EFFECT_COLOUR, effectColour.name)
            .putString(KEY_EFFECT_STRENGTH, effectStrength.name)
    }

    companion object {
        const val KEY_TEXT_SCALE = "text_scale"
        const val TEXT_MIN = 85
        const val TEXT_MAX = 130
        private const val KEY_WATCH = "watch_info"
        private const val KEY_HEAD_FONT = "font_headline"
        private const val KEY_BODY_FONT = "font_body"
        private const val KEY_ACCENT_COLOR = "accent_color"
        private const val KEY_SURFACE = "surface_tone"
        private const val KEY_TEXT_TONE = "text_tone"
        private const val KEY_HIGH_CONTRAST = "high_contrast"
        private const val KEY_ADD_CARD = "add_card"
        private const val KEY_COLOUR_THEME = "colour_theme"
        private const val KEY_GRADIENT = "accent_gradient"
        private const val KEY_BOLD_FOCUS = "bold_focus"
        private const val KEY_MOTION = "motion_level"
        private const val KEY_FEEL = "motion_feel"
        const val KEY_CARD_SHAPE = "card_shape"
        private const val KEY_DIAMONDS = "diamonds"
        const val KEY_LAUNCH = "launch_style"
        private const val KEY_ICON_EFFECT = "icon_effect"
        private const val KEY_EFFECT_COLOUR = "icon_effect_colour"
        private const val KEY_EFFECT_STRENGTH = "icon_effect_strength"

        fun read(p: SharedPreferences): StyleSettings {
            val d = StyleSettings()
            return StyleSettings(
                rows = RowKind.entries.associateWith { RowStyle.parse(p.getString("row_style_${it.name}", null)) }.filterValues { it != RowStyle() },
                watch = WatchInfo.parse(p.getString(KEY_WATCH, null)),
                headlineFont = FontChoice.entries.firstOrNull { it.name == p.getString(KEY_HEAD_FONT, null) } ?: d.headlineFont,
                bodyFont = FontChoice.entries.firstOrNull { it.name == p.getString(KEY_BODY_FONT, null) } ?: d.bodyFont,
                textScale = p.getInt(KEY_TEXT_SCALE, d.textScale).coerceIn(TEXT_MIN, TEXT_MAX),
                accentColor = p.getInt(KEY_ACCENT_COLOR, d.accentColor),
                surface = SurfaceTone.entries.firstOrNull { it.name == p.getString(KEY_SURFACE, null) } ?: d.surface,
                textTone = TextTone.entries.firstOrNull { it.name == p.getString(KEY_TEXT_TONE, null) } ?: d.textTone,
                highContrast = p.getBoolean(KEY_HIGH_CONTRAST, d.highContrast),
                addCard = p.getBoolean(KEY_ADD_CARD, d.addCard),
                colourTheme = ColourTheme.entries.firstOrNull { it.name == p.getString(KEY_COLOUR_THEME, null) }
                    // Before 0.8.0 the theme was only stored once changed: an older install that never
                    // changed it keeps Core; a new one starts on the Core Builds theme.
                    ?: if (p.contains("backdrop_dim") || p.contains("show_widgets")) ColourTheme.CORE else d.colourTheme,
                gradient = GradientStop.entries.firstOrNull { it.name == p.getString(KEY_GRADIENT, null) } ?: d.gradient,
                boldFocus = p.getBoolean(KEY_BOLD_FOCUS, d.boldFocus),
                motion = MotionLevel.entries.firstOrNull { it.name == p.getString(KEY_MOTION, null) } ?: d.motion,
                feel = MotionFeel.entries.firstOrNull { it.name == p.getString(KEY_FEEL, null) } ?: d.feel,
                cardShape = CardShape.entries.firstOrNull { it.name == p.getString(KEY_CARD_SHAPE, null) } ?: d.cardShape,
                diamonds = DiamondStyle.entries.firstOrNull { it.name == p.getString(KEY_DIAMONDS, null) } ?: d.diamonds,
                launch = LaunchStyle.entries.firstOrNull { it.name == p.getString(KEY_LAUNCH, null) } ?: d.launch,
                iconEffect = IconEffect.entries.firstOrNull { it.name == p.getString(KEY_ICON_EFFECT, null) } ?: d.iconEffect,
                effectColour = EffectColour.entries.firstOrNull { it.name == p.getString(KEY_EFFECT_COLOUR, null) } ?: d.effectColour,
                effectStrength = EffectStrength.entries.firstOrNull { it.name == p.getString(KEY_EFFECT_STRENGTH, null) } ?: d.effectStrength,
            )
        }
    }
}
