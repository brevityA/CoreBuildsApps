package tv.corebuilds.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.util.TypedValue
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Which shelf a card sits on; the info area and the options panel read it. */
/** Home's rows. CHANNELS is one slot that becomes a row per app channel (YouTube's, Plex's...). */
internal enum class RowKind { FAVOURITES, CONTINUE, INPUTS, RECENT, CHANNELS, ALL_APPS, MY_1, MY_2, MY_3, WIDGETS }

/**
 * Every focusable card: a rounded 16:9 tile that lifts 1.1x on focus (the TV
 * focus system's card scale) and draws a 3dp ring inside its own bounds, so a
 * parent can never clip the ring off. Containers leave room for the lift.
 */
@SuppressLint("ViewConstructor")
internal open class FocusCard(context: Context, val kind: RowKind) : FrameLayout(context) {
    private val ringWidth get() = context.dp(if (Palette.boldFocus) 4.5f else 2.5f).toFloat()
    /** Bold focus: a white line inside the ring, so focus reads by brightness whatever the hue. */
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1.5f).toFloat()
        color = Color.WHITE
    }
    /** The configurator's resting edge: a 1dp line in the border colour. */
    private val hairline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat()
        color = context.getColor(R.color.cb_line)
    }

    /** Cards with no fill of their own (transparent icons) draw no resting edge either. */
    open val showsEdge: Boolean get() = true

    /** Cards whose focused state is a fill change of their own draw no ring. */
    open val showsRing: Boolean get() = true
    /** Corner radius of the card, its hairline and its focus ring. A pill card sets it to half its height. */
    var radius = context.dp(Look.current.radiusDp).toFloat()
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringWidth
    }
    private val chevron = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var ringShader: Shader? = null
    private var ringShaderSize = 0
    private val rect = RectF()
    private val path = Path()

    /** Move mode: a white ring and arrows on both sides, instead of the cyan focus ring. */
    var moving = false
        set(value) {
            field = value
            invalidate()
        }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        // The home scrolls rows itself so the focused row lands in one place;
        // the scroll views must not jump to reveal the card first.
        revealOnFocusHint = false
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        // The configurator's active glow: a soft cyan light under the lifted card.
        outlineSpotShadowColor = Look.current.glow
        outlineAmbientShadowColor = Look.current.glow
        alpha = restOpacity
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /**
     * A see-through card (Cards › Opacity under 100 %) fades each thing it
     * draws, not the card as one picture: with overlapping rendering on, the
     * GPU drew every such card into its own offscreen layer each frame, which
     * on the XGIMI (MT5896) cost most of a scroll frame.
     */
    override fun hasOverlappingRendering() = false

    /** 0 to 1 while the light sweeps across a newly focused card; -1 when there is none. */
    private var sweep = -1f
    private var sweepAnim: android.animation.ValueAnimator? = null
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Pressed: the card dips a little under OK, the TV focus system's pressed state, and springs back on release. */
    override fun setPressed(pressed: Boolean) {
        val was = isPressed
        super.setPressed(pressed)
        if (was == pressed || Motion.off) return
        val focusScale = if (isFocused) Look.current.scale else 1f
        animate().scaleX(if (pressed) focusScale * 0.95f else focusScale).scaleY(if (pressed) focusScale * 0.95f else focusScale)
            .setDuration(if (pressed) 90 else 220).setInterpolator(if (pressed) Motion.EASE else Motion.SPRING).start()
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        sweepAnim?.cancel()
        sweep = -1f
        if (gainFocus && Motion.full && showsRing && Performance.richEffects) {
            sweepAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = 60
                duration = 650
                interpolator = Motion.EASE
                addUpdateListener { sweep = it.animatedValue as Float; invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { sweep = -1f; invalidate() }
                })
                start()
            }
        }
        // The configurator's active row: a lift, its gradient ring and a cyan glow; a see-through card turns solid.
        val look = Look.current
        animateFocus(gainFocus, look.scale, restOpacity)
        if (look.glow == Accent.CORE_PRIMARY) {
            outlineSpotShadowColor = Accent.primary
            outlineAmbientShadowColor = Accent.primary
        }
        animate().translationZ(if (gainFocus && castsShadow && Performance.richEffects) context.dp(look.liftDp).toFloat() else 0f)
    }

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        if (sweep in 0f..1f && width > 0) {
            // A soft diagonal light crossing the card once, left to right.
            val band = width * 0.45f
            val x = -band + (width + band * 2) * sweep
            sweepPaint.shader = android.graphics.LinearGradient(x - band, 0f, x + band, height * 0.4f,
                intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, radius, radius, sweepPaint)
        }
        val look = Look.current
        if (!isFocused && !moving) {
            if (!showsEdge || !look.edges) return
            val h = hairline.strokeWidth / 2f
            rect.set(h, h, width - h, height - h)
            canvas.drawRoundRect(rect, radius - h, radius - h, hairline)
            return
        }
        if (!moving && !showsRing) return
        val bold = Palette.boldFocus
        if (!moving && !bold && look.focus == FocusStyle.TINT) {
            canvas.drawColor(0x1FFFFFFF)
            return
        }
        if (!moving && !bold && look.focus == FocusStyle.LIFT) return
        if (moving || look.focus == FocusStyle.WHITE_RING) {
            ring.shader = null
            ring.color = Color.WHITE
            ring.strokeWidth = if (moving) ringWidth else context.dp(3).toFloat()
        } else {
            ring.strokeWidth = ringWidth
            // The configurator's conic border: cyan, link blue, a faint stretch, back to cyan.
            val key = (width * 10_000 + height) * 31 + Accent.generation
            if (ringShaderSize != key) {
                ringShaderSize = key
                val a = Accent.primary
                ringShader = android.graphics.SweepGradient(width / 2f, height / 2f,
                    intArrayOf(a, Accent.secondary, Accent.withAlpha(Accent.secondary, 0x26), a), floatArrayOf(0f, 0.35f, 0.7f, 1f))
            }
            ring.shader = ringShader
        }
        val inset = ringWidth / 2f
        rect.set(inset, inset, width - inset, height - inset)
        canvas.drawRoundRect(rect, radius - inset, radius - inset, ring)
        if (bold && !moving) {
            val i = ringWidth + inner.strokeWidth / 2f
            rect.set(i, i, width - i, height - i)
            canvas.drawRoundRect(rect, (radius - i).coerceAtLeast(0f), (radius - i).coerceAtLeast(0f), inner)
        }
        if (moving) {
            val size = height * 0.14f
            val cy = height / 2f
            val margin = ringWidth * 3
            path.reset()
            path.moveTo(margin, cy)
            path.lineTo(margin + size, cy - size)
            path.lineTo(margin + size, cy + size)
            path.close()
            path.moveTo(width - margin, cy)
            path.lineTo(width - margin - size, cy - size)
            path.lineTo(width - margin - size, cy + size)
            path.close()
            canvas.drawPath(path, chevron)
        }
    }

    protected fun roundedBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radius
        setColor(color)
    }

    /** Whether the lifted card casts its glow; false where the card is see-through. */
    open val castsShadow: Boolean get() = restOpacity >= 0.99f

    companion object {

        /** Resting opacity for every card, from the Card opacity setting. Set before cards are built. */
        var restOpacity = 1f
    }
}

/** An app's card: its banner filling the card, or its icon and name on a plate tinted from the icon. */
@SuppressLint("ViewConstructor")
internal class AppCard(
    context: Context,
    val app: LaunchableApp,
    kind: RowKind,
    showName: Boolean = true,
    private val plate: IconPlate = IconPlate.SOLID,
) : FocusCard(context, kind) {
    override val castsShadow: Boolean get() = plate == IconPlate.SOLID && super.castsShadow
    override val showsEdge: Boolean get() = app.art.banner != null || (plate != IconPlate.NONE && plate != IconPlate.LOGO)

    /** Logo + glow: the logo floats with no plate, and focus blooms a soft accent light behind it instead of a ring. */
    private val glows = plate == IconPlate.LOGO && app.art.banner == null
    /** A banner (its own art, edge to edge) glows from outside instead: an accent halo under the lifted card. */
    private val halo = plate == IconPlate.LOGO && app.art.banner != null
    override val showsRing: Boolean get() = !glows && !halo
    private var glow = 0f
    private var glowAnim: android.animation.ValueAnimator? = null
    private val glowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (halo) {
            outlineSpotShadowColor = Accent.primary
            outlineAmbientShadowColor = Accent.primary
            animate().translationZ(if (gainFocus) context.dp(HALO_DP).toFloat() else 0f)
        }
        if (!glows) return
        glowAnim?.cancel()
        glowAnim = android.animation.ValueAnimator.ofFloat(glow, if (gainFocus) 1f else 0f).apply {
            duration = Motion.ms(if (gainFocus) 260 else 160)
            interpolator = Motion.EASE
            addUpdateListener { glow = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (glows && glow > 0f && width > 0) {
            // An ellipse the card's shape that fades to nothing inside its edges, so no box shows.
            val a = Accent.primary
            val r = height * 0.5f
            glowPaint.shader = android.graphics.RadialGradient(width / 2f, height / 2f, r,
                intArrayOf(Accent.withAlpha(a, (0xA6 * glow).toInt()), Accent.withAlpha(a, (0x30 * glow).toInt()), 0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.save()
            canvas.scale(width.toFloat() / height * 0.9f, 1f, width / 2f, height / 2f)
            canvas.drawCircle(width / 2f, height / 2f, r, glowPaint)
            canvas.restore()
        }
        super.dispatchDraw(canvas)
    }

    init {
        tag = app.packageName
        val art = app.art
        if (art.banner != null) {
            background = roundedBackground(context.getColor(R.color.cb_night))
            addView(ImageView(context).apply {
                setImageBitmap(art.banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            background = when (plate) {
                IconPlate.SOLID -> GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Palette.plateTop(art.tint), Palette.plateBottom(art.tint)),
                ).apply { cornerRadius = radius }
                // Frosted: the configurator's card colour at half strength, the wallpaper shows through.
                IconPlate.GLASS -> roundedBackground(Palette.glass(0x8C))
                // Nothing behind the icon: it floats on the wallpaper; a faint fill appears only on focus.
                IconPlate.LOGO -> null
                IconPlate.NONE -> android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), roundedBackground(0x4D11161B))
                    addState(intArrayOf(), roundedBackground(Color.TRANSPARENT))
                }
            }
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
            }
            column.addView(ImageView(context).apply {
                setImageBitmap(art.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { iconView = it }, LinearLayout.LayoutParams(art.icon?.width ?: 0, art.icon?.height ?: 0))
            // The focused app's name is the headline above the rows, so the card needs none by default.
            if (showName) column.addView(context.text(app.label, 12f, if (plate == IconPlate.NONE || plate == IconPlate.LOGO) Palette.text(context) else Palette.onSurface(context), weight = 500).apply {
                gravity = Gravity.CENTER
                tag = CARD_LABEL
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(6)
            })
            addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        describe()
    }

    private var iconView: ImageView? = null

    /** Rows have their own sizes now: the icon keeps the share of the card it was drawn for (42% of its height). */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val icon = iconView ?: return
        val bitmap = app.art.icon ?: return
        val target = (h * 0.42f).toInt().coerceAtLeast(1)
        val lp = icon.layoutParams
        val width = (bitmap.width * target.toFloat() / bitmap.height).toInt().coerceAtMost((w * 0.8f).toInt())
        if (lp.height != target || lp.width != width) {
            lp.height = target
            lp.width = width
            icon.post { icon.layoutParams = lp }
        }
    }

    fun describe() {
        contentDescription = context.getString(
            when {
                moving -> R.string.card_description_moving
                app.tvOptimized -> R.string.card_description_tv
                else -> R.string.card_description
            },
            app.label,
        )
    }

    companion object {
        /** Marks the name on an icon card; a long app name may end in an ellipsis there, never elsewhere. */
        const val CARD_LABEL = "card_label"
        /** How far a Logo + glow banner lifts; its accent shadow is the halo. */
        const val HALO_DP = 26
    }
}

/** The last card in Favourites: opens the favourites picker. */
@SuppressLint("ViewConstructor")
internal class AddCard(context: Context) : FocusCard(context, RowKind.FAVOURITES) {
    init {
        background = GradientDrawable().apply {
            cornerRadius = radius
            setColor(0x6611161B)
            setStroke(context.dp(1), context.getColor(R.color.cb_line_strong), context.dp(6).toFloat(), context.dp(5).toFloat())
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        column.addView(context.text("+", 30f, Accent.primary, weight = 400).apply { gravity = Gravity.CENTER })
        column.addView(context.text(context.getString(R.string.add_card), 13f, context.getColor(R.color.cb_text), weight = 500).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(2)
        })
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        contentDescription = context.getString(R.string.add_card_description)
    }
}

/** An HDMI input on the Inputs shelf: Monet's "HDMI Source" tile, in Core's card language. */
@SuppressLint("ViewConstructor")
internal class InputCard(
    context: Context,
    val input: HdmiInput,
    /** The user's icon for this input; a wide picture fills the card, anything squarer sits in the hex. */
    art: android.graphics.drawable.Drawable? = null,
    /** True when [art] is a one-colour glyph that should take the accent. */
    glyph: Boolean = false,
) : FocusCard(context, RowKind.INPUTS) {
    private var hex: HexIcon? = null
    private val row: LinearLayout
    private val kicker: TextView
    private val name: TextView

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        hex?.active = gainFocus
    }

    init {
        tag = input.id
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(CardArtFactory.mix(context.getColor(R.color.cb_night), context.getColor(R.color.cb_accent), 0.10f), context.getColor(R.color.cb_night)),
        ).apply { cornerRadius = radius }
        row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(18), 0, context.dp(14), 0)
        }
        val banner = art != null && !glyph && art.intrinsicHeight > 0 && art.intrinsicWidth.toFloat() / art.intrinsicHeight >= 1.5f
        if (banner) {
            // A banner fills the card, darkened on the left where the name sits.
            addView(ImageView(context).apply {
                setImageDrawable(art)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xE6080C10.toInt(), 0x66080C10, 0x00080C10)).apply { cornerRadius = radius }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            val icon = art ?: context.getDrawable(if (TvInputs.cecDevice(input) != null) R.drawable.qs_game else R.drawable.qs_input)?.mutate()
            row.addView(HexIcon(context, icon, tinted = art == null || glyph).also { hex = it },
                LinearLayout.LayoutParams(context.dp(46), context.dp(52)).apply { marginEnd = context.dp(14) })
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        // A named input ("Netflix") keeps its port in the kicker, so HDMI 1 is still findable.
        kicker = context.eyebrow(if (input.named) TvInputs.portLabel(input) else context.getString(R.string.input_kicker), Accent.primary, sizeSp = 9f, tracking = 0.16f)
        column.addView(kicker)
        // The name shrinks to fit (down to 11sp) and may take two lines before it is ever cut.
        name = context.text(input.label, 17f, context.getColor(R.color.cb_text), weight = 600, maxLines = 2).apply {
            setAutoSizeTextTypeUniformWithConfiguration(11, 17, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        column.addView(name, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(3) })
        row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        contentDescription = context.getString(R.string.input_description, input.label)
    }

    /** Everything scales with the card, so a narrow card in a full row still holds the whole name. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) return
        val hexH = (h * 0.42f).toInt().coerceAtMost(context.dp(52))
        val hexW = hexH * 46 / 52
        val pad = (w * 0.07f).toInt().coerceIn(context.dp(10), context.dp(18))
        val gap = (w * 0.05f).toInt().coerceIn(context.dp(8), context.dp(14))
        post {
            row.setPadding(pad, 0, pad * 3 / 4, 0)
            hex?.layoutParams = (hex?.layoutParams as LinearLayout.LayoutParams).apply { width = hexW; height = hexH; marginEnd = gap }
            // Very narrow cards: the kicker steps aside so the name gets the room.
            kicker.visibility = if (h < context.dp(70)) GONE else VISIBLE
            row.requestLayout()
        }
    }
}

/** Monet's status capsule button: a round icon that fills with signal cyan on focus. */
internal fun Context.circleButton(iconRes: Int, description: String): FrameLayout = FrameLayout(this).apply {
    isFocusable = true
    isFocusableInTouchMode = true
    isClickable = true
    contentDescription = description
    val icon = ImageView(context).apply {
        setImageResource(iconRes)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    addView(icon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
    fun paint(focused: Boolean) {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (focused) getColor(R.color.cb_cyan) else getColor(R.color.cb_panel))
        }
        icon.imageTintList = android.content.res.ColorStateList.valueOf(if (focused) 0xFF04131A.toInt() else getColor(R.color.cb_text))
    }
    paint(false)
    setOnFocusChangeListener { view, focused -> paint(focused); view.animateFocus(focused, 1.14f) }
}

/** The pill in the top bar: an icon and a word, a ring on focus. */
internal fun Context.pillButton(iconRes: Int, label: String, description: String): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(8), dp(18), dp(8))
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        contentDescription = description
        background = StateListDrawable().apply {
            fun pill(fill: Int, stroke: Int, width: Int) = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(fill)
                setStroke(dp(width), stroke)
            }
            addState(intArrayOf(android.R.attr.state_focused), pill(CardArtFactory.mix(getColor(R.color.cb_night), getColor(R.color.cb_accent), 0.16f), getColor(R.color.cb_cyan), 2))
            addState(intArrayOf(), pill(0xE611161B.toInt(), getColor(R.color.cb_line), 1))
        }
        addView(ImageView(context).apply {
            setImageResource(iconRes)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        addView(text(label, 15f, getColor(R.color.cb_text), weight = 500))
        setOnFocusChangeListener { view, focused -> view.animateFocus(focused, 1.06f) }
    }

/**
 * The full-screen background. In [Backdrop.FOCUSED_APP] it shows the focused
 * app's art (its softened banner, or a glow in its icon's colour) and
 * cross-fades when focus moves; the brand mode draws Void with a cyan and a
 * violet glow; Void is flat. Two scrims keep the info text and the shelves
 * readable on any art: one from the left, one from the bottom.
 */
internal class BackdropView(context: Context) : View(context) {
    /** Ken Burns: wallpapers and app art drift and zoom very slowly (Animations: Full). */
    var drift = false
        set(value) { field = value; if (value) startDrift() else stopDrift() }
    private var driftT = 0f
    private var driftAnim: ValueAnimator? = null

    fun startDrift() {
        if (!drift || driftAnim != null) return
        driftAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 45_000
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            setCurrentFraction(driftT)
            addUpdateListener {
                driftT = it.animatedValue as Float
                if (mode == Backdrop.WALLPAPER || mode == Backdrop.FOCUSED_APP) invalidate()
            }
            start()
        }
        syncLayer()
    }

    fun stopDrift() {
        driftAnim?.cancel()
        driftAnim = null
        syncLayer()
    }

    /** Scales and pans the cover image a little: up to 6% larger, drifting left and up. */
    private fun driftCover() {
        if (!drift) return
        val s = 1f + 0.06f * driftT
        val cx = dst.centerX() - width * 0.02f * driftT
        val cy = dst.centerY() - height * 0.015f * driftT
        val hw = dst.width() * s / 2f
        val hh = dst.height() * s / 2f
        dst.set(cx - hw, cy - hh, cx + hw, cy + hh)
    }

    /** One background: softened art, or a glow in the icon's colour built once at this view's size. */
    private class Layer(val bitmap: Bitmap?, val tint: Int) {
        var glow: Shader? = null
        var glowWidth = 0
    }

    /**
     * Still, the backdrop is one cached texture: its colour, art, dim, glow and honeycomb are
     * five or six full-screen fills, and without the layer a weak GPU repaints all of them on
     * every frame of every card animation. While it fades or drifts it draws directly instead,
     * since a layer redrawn each frame would cost one pass more.
     */
    private fun syncLayer() {
        val moving = animator?.isRunning == true || wallAnimator?.isRunning == true || previewAnimator?.isRunning == true ||
            driftAnim != null || mode == Backdrop.MOTION
        val want = if (moving) LAYER_TYPE_NONE else LAYER_TYPE_HARDWARE
        if (layerType != want) setLayerType(want, null)
    }

    private val layerSync = object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationStart(animation: android.animation.Animator) = syncLayer()
        override fun onAnimationEnd(animation: android.animation.Animator) { post { syncLayer() } }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncLayer()
    }

    private var current: Layer? = null
    private var previous: Layer? = null
    private var fade = 1f
    private var animator: ValueAnimator? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val src = Rect()
    private val dst = RectF()

    // Built when the size is known, never while drawing.
    private var leftScrim: Shader? = null
    private var bottomScrim: Shader? = null
    private var cyanGlow: Shader? = null
    private var violetGlow: Shader? = null
    private var topGlow: Shader? = null
    private var hexes: Shader? = null

    var mode: Backdrop = Backdrop.FOCUSED_APP
        set(value) {
            field = value
            syncLayer()
            invalidate()
        }

    /** The saved wallpaper, drawn in [Backdrop.WALLPAPER]; a new one cross-fades over the old. */
    var wallpaper: Bitmap? = null
        set(value) {
            if (field === value) return
            val old = field
            field = value
            if (old != null && value != null && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) {
                oldWallpaper = old
                wallFade = 0f
                wallAnimator?.cancel()
                wallAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1200
                    addUpdateListener { wallFade = it.animatedValue as Float; invalidate() }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) { oldWallpaper = null }
                    })
                    addListener(layerSync)
                    start()
                }
            }
            invalidate()
        }
    private var oldWallpaper: Bitmap? = null
    private var wallFade = 1f
    private var wallAnimator: ValueAnimator? = null

    /** Wallpaper blur, 0 (sharp) to 3 (strong). */
    var blur = 0
        set(value) {
            if (field == value) return
            field = value
            softCache.clear()
            invalidate()
        }
    private val softCache = HashMap<Bitmap, Bitmap>()

    /** [source] blurred for the current level: shrunk, box-blurred three times, drawn back up filtered. Kept per bitmap. */
    private fun soft(source: Bitmap): Bitmap {
        if (blur == 0) return source
        softCache[source]?.let { return it }
        val factor = intArrayOf(1, 10, 18, 30)[blur]
        val small = Bitmap.createScaledBitmap(source, maxOf(16, source.width / factor), maxOf(9, source.height / factor), true)
            .copy(Bitmap.Config.ARGB_8888, true)
        boxBlur(small, 2, 3)
        if (softCache.size > 3) softCache.clear()
        softCache[source] = small
        return small
    }

    /** A wallpaper being browsed: drawn over any mode until cleared. */
    var preview: Bitmap? = null
        set(value) {
            if (field === value) return
            field = value
            previewFade = 0f
            previewAnimator?.cancel()
            if (value != null) {
                previewAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 320
                    addUpdateListener { previewFade = it.animatedValue as Float; invalidate() }
                    addListener(layerSync)
                    start()
                }
            }
            invalidate()
        }
    private var previewFade = 1f
    private var previewAnimator: ValueAnimator? = null

    var dim: Dim = Dim.MEDIUM
        set(value) {
            field = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val void = CardArtFactory.VOID
        leftScrim = LinearGradient(0f, 0f, w * 0.72f, 0f, withAlpha(void, 215), withAlpha(void, 0), Shader.TileMode.CLAMP)
        bottomScrim = LinearGradient(0f, h.toFloat(), 0f, h * 0.38f, withAlpha(void, 240), withAlpha(void, 0), Shader.TileMode.CLAMP)
        cyanGlow = radial(w * 0.82f, h * 0.12f, w * 0.62f, context.getColor(R.color.cb_cyan), 70)
        violetGlow = radial(w * 0.12f, h * 0.95f, w * 0.55f, context.getColor(R.color.cb_violet), 90)
        // The configurator's page: a faint grid and a cyan wash from the top.
        topGlow = radial(w * 0.5f, -h * 0.15f, w * 0.55f, context.getColor(R.color.cb_accent), 46)
        hexes = hexShader(context.dp(28).toFloat())
    }

    private var pending: CardArt? = null
    private val showPending = Runnable { apply(pending) }

    /**
     * Fades to [art]'s backdrop once focus settles: holding a direction across
     * a row no longer starts a fade per card, which is what made fast scrolling
     * flicker. The very first backdrop is immediate.
     */
    fun show(art: CardArt?) {
        removeCallbacks(showPending)
        if (current == null || !isAttachedToWindow) { apply(art); return }
        pending = art
        postDelayed(showPending, SETTLE_MS)
    }

    private fun apply(art: CardArt?) {
        val now = current
        val bitmap = art?.backdrop
        val tint = art?.tint ?: CardArtFactory.NIGHT
        if (now != null && now.bitmap === bitmap && now.tint == tint) return
        val next = Layer(bitmap, tint)
        if (bitmap == null && width > 0) {
            next.glow = radial(width * 0.78f, height * 0.22f, width * 0.75f, tint, 150)
            next.glowWidth = width
        }
        previous = now
        current = next
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280
            addUpdateListener {
                fade = it.animatedValue as Float
                invalidate()
            }
            addListener(layerSync)
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        // Core Motion plays underneath: keep it visible.
        if (mode != Backdrop.MOTION) canvas.drawColor(CardArtFactory.VOID)
        when (mode) {
            Backdrop.MOTION -> canvas.drawColor(withAlpha(Color.BLACK, dim.scrimAlpha / 2))
            Backdrop.FOCUSED_APP -> {
                previous?.let { drawLayer(canvas, it, 255) }
                current?.let { drawLayer(canvas, it, (fade * 255).toInt()) }
                canvas.drawColor(withAlpha(Color.BLACK, dim.scrimAlpha))
            }
            Backdrop.CORE_BUILDS -> {
                fill(canvas, cyanGlow, 255)
                fill(canvas, violetGlow, 255)
                canvas.drawColor(withAlpha(Color.BLACK, dim.scrimAlpha / 2))
            }
            Backdrop.WALLPAPER -> {
                oldWallpaper?.let { drawCover(canvas, soft(it), 255) }
                wallpaper?.let { drawCover(canvas, soft(it), if (oldWallpaper != null) (wallFade * 255).toInt() else 255) }
                canvas.drawColor(withAlpha(Color.BLACK, dim.scrimAlpha / 2))
            }
            Backdrop.VOID -> Unit
        }
        preview?.let {
            drawCover(canvas, soft(it), (previewFade * 255).toInt())
            canvas.drawColor(withAlpha(Color.BLACK, (previewFade * 50).toInt()))
        }
        // The configurator's page: a faint honeycomb and a cyan wash from the top.
        if (Look.current.pattern) {
            fill(canvas, hexes, 255)
            fill(canvas, topGlow, if (mode == Backdrop.FOCUSED_APP || mode == Backdrop.WALLPAPER) 140 else 255)
        }
        // Left scrim for the info text, bottom scrim for the shelves.
        fill(canvas, leftScrim, 255)
        fill(canvas, bottomScrim, 255)
    }

    private fun drawLayer(canvas: Canvas, layer: Layer, alpha: Int) {
        val bitmap = layer.bitmap
        if (bitmap != null) {
            // Centre-crop the 16:9 art to the screen; filtering the upscale is the blur.
            val scale = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            src.set(0, 0, bitmap.width, bitmap.height)
            dst.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
            driftCover()
            bitmapPaint.alpha = alpha
            canvas.drawBitmap(bitmap, src, dst, bitmapPaint)
        } else if (layer.glowWidth == width) {
            fill(canvas, layer.glow, alpha)
        }
    }

    private fun drawCover(canvas: Canvas, bitmap: Bitmap, alpha: Int) {
        val scale = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        src.set(0, 0, bitmap.width, bitmap.height)
        dst.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        driftCover()
        bitmapPaint.alpha = alpha
        canvas.drawBitmap(bitmap, src, dst, bitmapPaint)
        bitmapPaint.alpha = 255
    }

    private fun fill(canvas: Canvas, shader: Shader?, alpha: Int) {
        shader ?: return
        shaderPaint.shader = shader
        shaderPaint.alpha = alpha
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shaderPaint)
        shaderPaint.shader = null
        shaderPaint.alpha = 255
    }

    /** One tile of flat-top honeycomb lines at the configurator's faintness, repeated across the screen. */
    private fun hexShader(r: Float): Shader? {
        if (r <= 0f) return null
        val w = (r * 3f).toInt()
        val h = (r * Math.sqrt(3.0)).toInt()
        val tile = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = Color.argb(11, 34, 211, 238)
        }
        val c = Canvas(tile)
        fun hex(cx: Float, cy: Float) {
            val p = Path()
            for (i in 0..5) {
                val a = Math.toRadians(60.0 * i)
                val x = cx + r * Math.cos(a).toFloat()
                val y = cy + r * Math.sin(a).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            c.drawPath(p, line)
        }
        val hh = h / 2f
        hex(0f, 0f); hex(0f, h.toFloat()); hex(w.toFloat(), 0f); hex(w.toFloat(), h.toFloat())
        hex(r * 1.5f, hh)
        return android.graphics.BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    /** In-place box blur of a small bitmap: [passes] of radius [r] approach a Gaussian. */
    private fun boxBlur(bitmap: Bitmap, r: Int, passes: Int) {
        val w = bitmap.width
        val h = bitmap.height
        var a = IntArray(w * h)
        var b = IntArray(w * h)
        bitmap.getPixels(a, 0, w, 0, 0, w, h)
        fun pass(src: IntArray, dst: IntArray, horizontal: Boolean) {
            val lines = if (horizontal) h else w
            val len = if (horizontal) w else h
            for (line in 0 until lines) {
                fun at(i: Int) = src[if (horizontal) line * w + i.coerceIn(0, len - 1) else i.coerceIn(0, len - 1) * w + line]
                var sr = 0; var sg = 0; var sb = 0
                for (i in -r..r) { val c = at(i); sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
                val n = 2 * r + 1
                for (i in 0 until len) {
                    dst[if (horizontal) line * w + i else i * w + line] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
                    val add = at(i + r + 1); val sub = at(i - r)
                    sr += ((add shr 16) and 255) - ((sub shr 16) and 255)
                    sg += ((add shr 8) and 255) - ((sub shr 8) and 255)
                    sb += (add and 255) - (sub and 255)
                }
            }
        }
        repeat(passes) {
            pass(a, b, true); pass(b, a, false)
        }
        bitmap.setPixels(a, 0, w, 0, 0, w, h)
    }

    private fun radial(cx: Float, cy: Float, radius: Float, color: Int, alpha: Int): Shader? =
        if (radius <= 0f) null else RadialGradient(cx, cy, radius, withAlpha(color, alpha), withAlpha(color, 0), Shader.TileMode.CLAMP)

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}

/** The title above a shelf: the configurator's mono caps, quiet, aligned with the cards. */
internal fun Context.shelfTitle(value: String): TextView {
    val look = Look.current
    val view = if (look.mono) eyebrow(value, getColor(R.color.cb_text), sizeSp = look.titleSp, tracking = 0.18f)
    else text(value, look.titleSp, getColor(R.color.cb_text), weight = 600)
    return view.apply {
        tag = SHELF_TITLE
        alpha = SHELF_TITLE_REST
    }
}

/**
 * The configurator's hexagon icon tile: dark at rest, its cyan-to-blue
 * gradient with a dark glyph when active.
 */
internal class HexIcon(context: Context, private val icon: android.graphics.drawable.Drawable?, private val tinted: Boolean = true) : View(context) {
    constructor(context: Context, iconRes: Int) : this(context, context.getDrawable(iconRes)?.mutate())
    private val clip = Path()
    /** A picture with opaque corners is a photo or a tile, not a logo on a clear background. */
    private val solid = (icon as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { b ->
        b.width > 1 && b.height > 1 && listOf(b.getPixel(0, 0), b.getPixel(b.width - 1, 0), b.getPixel(0, b.height - 1), b.getPixel(b.width - 1, b.height - 1))
            .all { Color.alpha(it) > 200 }
    } ?: false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    /** The active gradient, rebuilt only when the size or the accent changes. */
    private var glow: Shader? = null
    private var glowW = -1f
    private var glowH = -1f
    private var glowFrom = 0
    private var glowTo = 0
    var active = false
        set(value) { field = value; invalidate() }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        path.reset()
        path.moveTo(w / 2f, 0f); path.lineTo(w, h * 0.25f); path.lineTo(w, h * 0.75f)
        path.lineTo(w / 2f, h); path.lineTo(0f, h * 0.75f); path.lineTo(0f, h * 0.25f); path.close()
        fill.shader = if (!active) null else {
            val from = Accent.primary
            val to = Accent.secondary
            if (glow == null || glowW != w || glowH != h || glowFrom != from || glowTo != to) {
                glow = LinearGradient(0f, 0f, w, h * 0.2f, from, to, Shader.TileMode.CLAMP)
                glowW = w; glowH = h; glowFrom = from; glowTo = to
            }
            glow
        }
        fill.color = if (active) Color.WHITE else 0xFF0C1116.toInt()
        canvas.drawPath(path, fill)
        val d = icon ?: return
        if (!tinted && solid) {
            // A solid picture fills the hex inside a thin ring of the hex colour.
            val inset = w * 0.07f
            clip.reset()
            clip.moveTo(w / 2f, inset); clip.lineTo(w - inset, h * 0.25f + inset / 2); clip.lineTo(w - inset, h * 0.75f - inset / 2)
            clip.lineTo(w / 2f, h - inset); clip.lineTo(inset, h * 0.75f - inset / 2); clip.lineTo(inset, h * 0.25f + inset / 2); clip.close()
            val save = canvas.save()
            canvas.clipPath(clip)
            val scale = maxOf(w / d.intrinsicWidth, h / d.intrinsicHeight)
            val dw = d.intrinsicWidth * scale; val dh = d.intrinsicHeight * scale
            d.setBounds(((w - dw) / 2).toInt(), ((h - dh) / 2).toInt(), ((w + dw) / 2).toInt(), ((h + dh) / 2).toInt())
            d.draw(canvas)
            canvas.restoreToCount(save)
            return
        }
        // A glyph takes the accent; a logo on a clear background keeps its own colours and a little more room.
        val s = (w * if (tinted) 0.46f else 0.6f).toInt()
        val l = ((w - s) / 2f).toInt()
        val t = ((h - s) / 2f).toInt()
        d.setBounds(l, t, l + s, t + s)
        if (tinted) d.setTint(if (active) 0xFF04131A.toInt() else Accent.primary)
        d.draw(canvas)
    }
}

/** How long focus must rest on a card before the background fades to it. */
private const val SETTLE_MS = 110L

internal const val SHELF_TITLE = "shelf_title"
internal const val SHELF_TITLE_REST = 0.5f
