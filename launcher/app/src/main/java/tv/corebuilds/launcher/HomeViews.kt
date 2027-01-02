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
internal enum class RowKind { FAVOURITES, CONTINUE, INPUTS, RECENT, CHANNELS, ALL_APPS, MY_1, MY_2, MY_3, WIDGETS, MY_4, MY_5, MY_6 }

/**
 * Every focusable card: a rounded 16:9 tile that lifts 1.1x on focus (the TV
 * focus system's card scale) and draws a 3dp ring inside its own bounds, so a
 * parent can never clip the ring off. Containers leave room for the lift.
 */
@SuppressLint("ViewConstructor")
internal open class FocusCard(context: Context, val kind: RowKind) : FrameLayout(context), GlideMark {
    private val ringWidth get() = context.dp(if (Palette.boldFocus) 4.5f else 2.5f).toFloat()
    /** A ring in this colour instead of the look's own: a show's, under its full-screen art. */
    open val ringTone: Int? get() = null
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
    /** Cut or round for this card alone; null follows the look. */
    private var ownCut: Boolean? = null
    private var outlinedCut: Boolean? = null
    private val cut get() = ownCut ?: Look.current.cut
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringWidth
    }
    private val chevron = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var ringShader: Shader? = null
    private var ringShaderSize = 0
    private val shaderFit = android.graphics.Matrix()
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
        cutCorners(null)
        // Plate-less looks still draw their focus mark in onDrawForeground.
        setWillNotDraw(false)
        // The active glow under the lifted card (Depth: violet over Ember).
        outlineSpotShadowColor = Look.current.glow
        outlineAmbientShadowColor = Look.current.ambient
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

    /** Hex-cut corners or round ones for this card, whatever the look's are; null is the look's. */
    protected fun cutCorners(own: Boolean?) {
        ownCut = own
        if (outlinedCut == cut) return
        outlinedCut = cut
        // A hex-cut card casts its shadow in its own shape; the others follow their plate.
        outlineProvider = if (cut) object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                if (view.width == 0 || view.height == 0) return
                outlinePath(outlineShape, 0f)
                outline.setShape(outlineShape)
            }
        } else ViewOutlineProvider.BACKGROUND
        // A hex-cut card already clips everything it draws to the cut in draw(); clipping to the
        // path outline as well made the GPU build a second mask for every card on every frame.
        clipToOutline = !cut
    }

    /** Draws the resting border this card was given; false leaves it to the look. */
    protected open fun drawBorder(canvas: Canvas): Boolean = false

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
        removeCallbacks(cacheLater)
        settling = !gainFocus
        if (gainFocus) {
            syncLayer()
            // The page is about to scroll to this card: the rows it brings in get their pictures first.
            CardLayers.soon()
        } else postDelayed(cacheLater, Motion.ms(look.focusMs).toLong() + 80)
    }

    /**
     * A resting card is kept as one cached picture (a hardware layer), so scrolling Home moves
     * pictures instead of re-clipping and redrawing every card each frame: on the XGIMI that
     * redraw was most of a 28 ms scroll frame. The focused card draws live, so its ring, sweep
     * and lift look as before; a card that loses focus is cached once it has settled back to
     * its size, not mid-shrink. See-through cards are never cached: a layer would fade the
     * card as one picture, not each thing it draws.
     *
     * Each cached card is a texture in the GPU's memory, so only [CardLayers.MAX] are kept, and
     * they follow the screen ([CardLayers.arrange]): the cards on it and a row either side. They
     * used to go to the first cards built, so one long row (a section of 21 games, 5 of them on
     * screen) took them, and the widgets and the rows below were redrawn on every frame.
     */
    private val cacheLater = Runnable { settling = false; syncLayer(evict = true) }

    /** Just left, still shrinking back to its size: cached once it is there. */
    private var settling = false

    private fun syncLayer(evict: Boolean = false) {
        val want = if (cacheable && CardLayers.take(this, evict)) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE
        if (want == LAYER_TYPE_NONE) CardLayers.drop(this)
        if (layerType != want) setLayerType(want, null)
    }

    private val cacheable get() = !isFocused && !settling && restOpacity >= 0.99f && cacheCards

    /** [near]: on screen or about to be. Only then is a picture of this card worth its memory. */
    internal fun cacheNear(near: Boolean) {
        if (near) { if (layerType == LAYER_TYPE_NONE && cacheable) syncLayer() }
        else if (layerType != LAYER_TYPE_NONE) { CardLayers.drop(this); setLayerType(LAYER_TYPE_NONE, null) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CardLayers.attached(this)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(cacheLater)
        settling = false
        CardLayers.detached(this)
        // Off screen for good or for now: its texture goes, and its place in the budget with it.
        CardLayers.drop(this)
        if (layerType != LAYER_TYPE_NONE) setLayerType(LAYER_TYPE_NONE, null)
        super.onDetachedFromWindow()
    }

    /** The card's outline at [inset] from its edge: the look's hex cut, or a rounded rectangle. */
    protected fun outlinePath(p: Path, inset: Float, w: Float = width.toFloat(), h: Float = height.toFloat()) {
        p.reset()
        val l = inset
        val t = inset
        val r = w - inset
        val b = h - inset
        if (cut) {
            val cx = cutX(w, h)
            val cy = cx * HEX_SLOPE
            p.moveTo(l + cx, t); p.lineTo(r - cx, t); p.lineTo(r, t + cy); p.lineTo(r, b - cy)
            p.lineTo(r - cx, b); p.lineTo(l + cx, b); p.lineTo(l, b - cy); p.lineTo(l, t + cy); p.close()
        } else {
            rect.set(l, t, r, b)
            val rr = (radius - inset).coerceAtLeast(0f)
            p.addRoundRect(rect, rr, rr, Path.Direction.CW)
        }
    }

    /** The top edge alone, for the edge light: across the top and down each cut corner. */
    private fun topEdge(p: Path, inset: Float) {
        p.reset()
        val l = inset
        val r = width - inset
        if (cut) {
            val cx = cutX()
            val cy = cx * HEX_SLOPE
            p.moveTo(l, inset + cy); p.lineTo(l + cx, inset); p.lineTo(r - cx, inset); p.lineTo(r, inset + cy)
        } else {
            val rr = radius.coerceAtMost(width / 2f)
            p.moveTo(l + rr, inset); p.lineTo(r - rr, inset)
        }
    }

    /** How far the hex cut runs along each edge: the mark's corner, scaled down on small cards. */
    private fun cutX(w: Float = width.toFloat(), h: Float = height.toFloat()) = minOf(context.dp(13).toFloat(), h * 0.16f, w * 0.16f)

    /** The cut of this card's corners; 0 when they are round. */
    val cornerCut: Float get() = if (cut) cutX() else 0f

    /** The colour of this card's edge light: the app's own colour where it has one. */
    open val edgeAccent: Int get() = Accent.primary

    private val clip = Path()
    private val outlineShape = Path()
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var edgeShaderKey = 0
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (cut) invalidateOutline()
        CardLayers.soon()
    }

    /** A hex-cut card clips everything it draws (plate, art, focus) to the cut; the edge line covers the step. */
    override fun draw(canvas: Canvas) {
        if (bare || !cut || width == 0) return super.draw(canvas)
        outlinePath(clip, 0f)
        val saved = canvas.save()
        canvas.clipPath(clip)
        super.draw(canvas)
        canvas.restoreToCount(saved)
    }

    /** While [LaunchMotion.picture] draws this card: no cut corners, focus mark or edge, only the card itself. */
    var bare = false

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        if (bare) return
        val look = Look.current
        if (sweep in 0f..1f && width > 0) {
            // A soft diagonal light crossing the card once, left to right.
            val band = width * 0.45f
            val x = -band + (width + band * 2) * sweep
            sweepPaint.shader = android.graphics.LinearGradient(x - band, 0f, x + band, height * 0.4f,
                intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            outlinePath(path, 0f)
            canvas.drawPath(path, sweepPaint)
        }
        if (!isFocused && !moving && !lit) {
            drawRest(canvas, look)
            return
        }
        // On its way here: FocusGlide draws it.
        if (!markAway || moving) drawMark(canvas, width.toFloat(), height.toFloat())
    }

    /** Drawn as it looks with focus, without having it: an app's picture in its own menu. */
    open var lit = false
        set(value) { field = value; invalidate() }

    /** The focus mark is still gliding here from the last card. */
    override var markAway = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** This card has a mark that can travel: not the looks that only lift, nor cards that fill instead. */
    override val marks get() = showsRing && (Palette.boldFocus || Look.current.focus != FocusStyle.LIFT)

    /** The focus mark, at [w] by [h]: the card's own size, or a size on the way to it. */
    override fun drawMark(canvas: Canvas, w: Float, h: Float) {
        val look = Look.current
        if (!moving && !showsRing) return
        val bold = Palette.boldFocus
        if (!moving && !bold) when (look.focus) {
            FocusStyle.LIFT -> return
            FocusStyle.UNDERLINE -> { drawUnderline(canvas, w, h); return }
            FocusStyle.BRACKETS -> { drawBrackets(canvas, w, h); return }
            else -> Unit
        }
        if (moving) {
            ring.shader = null
            ring.color = Color.WHITE
            ring.strokeWidth = ringWidth
        } else if (ringTone != null) {
            ring.shader = null
            ring.color = ringTone ?: Accent.primary
            ring.strokeWidth = ringWidth
        } else if (look.focus == FocusStyle.GRADIENT_RING) {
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
        } else {
            // Core Signal (and bold focus in the ringless looks): one solid accent line round the card's own outline.
            // With the Core Builds theme the line runs in the mark's gradient, blue through violet to Ember.
            ring.shader = null
            ring.color = Accent.primary
            ring.strokeWidth = ringWidth
            if (BrandFocus.on && !bold) {
                val key = -((width * 10_000 + height) * 31 + 7)
                if (ringShaderSize != key) {
                    ringShaderSize = key
                    ringShader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), BrandFocus.MARK, null, android.graphics.Shader.TileMode.CLAMP)
                }
                ring.shader = ringShader
            }
        }
        // Built for the card's size; stretched while the mark is on its way from a card of another.
        ring.shader?.setLocalMatrix(if (w == width.toFloat() && h == height.toFloat()) null else shaderFit.apply { setScale(w / width, h / height) })
        val inset = ringWidth / 2f
        outlinePath(path, inset, w, h)
        canvas.drawPath(path, ring)
        if (bold && !moving) {
            outlinePath(path, ringWidth + inner.strokeWidth / 2f, w, h)
            canvas.drawPath(path, inner)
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

    /** At rest: a hairline round the card, and in Core Signal a line of the card's colour along its top edge. */
    private fun drawRest(canvas: Canvas, look: Look) {
        if (drawBorder(canvas)) return
        if (!showsEdge || look.shape == CardShape.NONE) return
        if (look.edges || cut) {
            hairline.color = when {
                look.shape == CardShape.GLASS -> 0x2EE6EDF3
                look.edgeLight -> 0x17E6EDF3
                else -> context.getColor(R.color.cb_line)
            }
            outlinePath(path, hairline.strokeWidth / 2f)
            canvas.drawPath(path, hairline)
        }
        if (look.edgeLight) {
            val c = edgeAccent
            val key = (width * 31 + c) * 31 + Accent.generation
            if (edgeShaderKey != key) {
                edgeShaderKey = key
                edgePaint.shader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), 0f,
                    intArrayOf(Accent.withAlpha(c, 0), Accent.withAlpha(c, 0xE6), Accent.withAlpha(c, 0)), null, Shader.TileMode.CLAMP)
            }
            edgePaint.strokeWidth = context.dp(1.5f).toFloat()
            topEdge(path, edgePaint.strokeWidth / 2f)
            canvas.drawPath(path, edgePaint)
        }
    }

    /** Line: an accent bar under the icon. */
    private fun drawUnderline(canvas: Canvas, w: Float, h: Float) {
        val long = w * 0.36f
        val thick = context.dp(3).toFloat()
        val y = h - thick - context.dp(3)
        barPaint.color = Accent.primary
        rect.set((w - long) / 2f, y, (w + long) / 2f, y + thick)
        canvas.drawRoundRect(rect, thick / 2f, thick / 2f, barPaint)
    }

    /** Studio: four corner brackets, a viewfinder over the art. */
    private fun drawBrackets(canvas: Canvas, w: Float, h: Float) {
        ring.shader = null
        val stroke = context.dp(3).toFloat()
        val i = stroke / 2f + context.dp(2)
        val len = minOf(w, h) * 0.2f
        val r = w - i
        val b = h - i
        path.reset()
        path.moveTo(i, i + len); path.lineTo(i, i); path.lineTo(i + len, i)
        path.moveTo(r - len, i); path.lineTo(r, i); path.lineTo(r, i + len)
        path.moveTo(r, b - len); path.lineTo(r, b); path.lineTo(r - len, b)
        path.moveTo(i + len, b); path.lineTo(i, b); path.lineTo(i, b - len)
        // A dark halo under the white, so the brackets read on white art as well as dark.
        ring.strokeCap = Paint.Cap.ROUND
        ring.color = 0x99000000.toInt()
        ring.strokeWidth = stroke + context.dp(3)
        canvas.drawPath(path, ring)
        ring.color = Color.WHITE
        ring.strokeWidth = stroke
        canvas.drawPath(path, ring)
        ring.strokeCap = Paint.Cap.BUTT
    }

    protected fun roundedBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radius
        setColor(color)
    }

    /** Whether the lifted card casts its glow; false where the card is see-through. */
    open val castsShadow: Boolean get() = restOpacity >= 0.99f

    companion object {
        /** tan 30°: the slope of the mark's hexagon, so the cut corners match it. */
        const val HEX_SLOPE = 0.577f

        /** Resting opacity for every card, from the Card opacity setting. Set before cards are built. */
        var restOpacity = 1f

        /** Resting cards as cached pictures; see [syncLayer]. */
        var cacheCards = true
    }
}

/**
 * The cards holding a cached picture (a hardware layer), oldest first; see [FocusCard]. Main
 * thread only. Cards leave on detach, so the set never keeps a card that is gone.
 */
internal object CardLayers {
    const val MAX = 40
    private val held = LinkedHashSet<View>()

    val count: Int get() = held.size

    /**
     * A layer for [card]: yes while there is room; when full, only with [evict], which takes
     * the room of the card cached longest ago (it draws live from then on).
     */
    fun take(card: View, evict: Boolean): Boolean {
        if (held.remove(card)) { held.add(card); return true }
        if (held.size >= MAX) {
            if (!evict) return false
            val oldest = held.first()
            held.remove(oldest)
            if (oldest.layerType != View.LAYER_TYPE_NONE) oldest.setLayerType(View.LAYER_TYPE_NONE, null)
        }
        held.add(card)
        return true
    }

    fun drop(card: View) { held.remove(card) }

    private val cards = LinkedHashSet<FocusCard>()
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val run = Runnable { arrange() }
    private val rest = Runnable { arrange() }
    private const val REST_MS = 160L
    private val at = IntArray(2)

    fun attached(card: FocusCard) { cards.add(card); soon() }
    fun detached(card: FocusCard) { cards.remove(card) }

    /** [arrange], once, after what is happening now. */
    fun soon() {
        ui.removeCallbacks(run)
        ui.post(run)
    }

    /** [arrange] once the page has stopped moving: it may have gone further than a row (Back to the top). */
    fun settled() {
        ui.removeCallbacks(rest)
        ui.postDelayed(rest, REST_MS)
    }

    /**
     * The pictures go where the screen is: first the cards on it, then those within a row of
     * it, which the next press brings in. Every other card gives its texture back.
     */
    fun arrange() {
        val on = ArrayList<FocusCard>()
        val near = ArrayList<FocusCard>()
        for (card in cards) {
            val root = card.rootView
            if (card.width == 0 || root.width == 0) continue
            if (!card.isShown) { card.cacheNear(false); continue }
            card.getLocationInWindow(at)
            val x = at[0]
            val y = at[1]
            val across = x < root.width && x + card.width > 0
            val beside = x < root.width + card.width * 1.3f && x + card.width * 2.3f > 0
            val reach = card.height * 2
            when {
                across && y < root.height && y + card.height > 0 -> on += card
                beside && y < root.height + reach && y + card.height + reach > 0 -> near += card
                else -> card.cacheNear(false)
            }
        }
        if (on.size + near.size > MAX) near.drop((MAX - on.size).coerceAtLeast(0)).forEach { it.cacheNear(false) }
        on.forEach { it.cacheNear(true) }
        near.take((MAX - on.size).coerceAtLeast(0)).forEach { it.cacheNear(true) }
    }
}

/** An app's card: its banner filling the card, or its icon and name on a plate tinted from the icon. */
@SuppressLint("ViewConstructor")
internal class AppCard(
    context: Context,
    val app: LaunchableApp,
    kind: RowKind,
    showName: Boolean = true,
    chosenPlate: IconPlate = IconPlate.SOLID,
) : FocusCard(context, kind) {
    /** Pack art on a clear ground ([CardArt.clear]): no plate, frame, edge or shadow, on any plate; focus glows. */
    private val transparent = app.art.clear

    /** The Glass and None card shapes take the plate with them; Logo + glow stays the user's. */
    private val plate: IconPlate = when (Look.current.shape) {
        CardShape.GLASS -> if (chosenPlate == IconPlate.SOLID) IconPlate.GLASS else chosenPlate
        CardShape.NONE -> if (chosenPlate == IconPlate.SOLID || chosenPlate == IconPlate.GLASS) IconPlate.NONE else chosenPlate
        else -> chosenPlate
    }

    /**
     * A banner drawn as a logo on a clear ground (an icon pack's, such as Core Builds'), not edge to
     * edge like an app's own TV banner: it sits on the chosen plate the way an icon does. Solid draws
     * every banner on the night plate as before, so its pixels are only read for the other plates.
     */
    private val clearBanner = transparent || plate != IconPlate.SOLID && app.art.banner?.let { !ArtBounds.of(it).filled } == true

    /** Transparent icons' effect, on an icon or logo with no plate: drawn by [IconFx], and no plate, frame or shadow with it. */
    private val fx = IconFx.drawn && (transparent || (plate == IconPlate.NONE || plate == IconPlate.LOGO) && (app.art.banner == null || clearBanner))
    private val floating = transparent || fx
    private var fxView: IconFxView? = null

    /** The edge light in the app's own colour, lifted until it reads on the night canvas. */
    override val edgeAccent: Int get() = Palette.readable(app.art.tint, context.getColor(R.color.cb_night), 3.0)

    override val castsShadow: Boolean get() = !floating && plate == IconPlate.SOLID && super.castsShadow
    override val showsEdge: Boolean get() = !floating && ((app.art.banner != null && !clearBanner) || (plate != IconPlate.NONE && plate != IconPlate.LOGO))

    /** Logo + glow: the logo floats with no plate, and focus blooms a soft accent light behind it instead of a ring. */
    private val glows = floating || plate == IconPlate.LOGO && (app.art.banner == null || clearBanner)
    /** A banner (its own art, edge to edge) glows from outside instead: an accent halo under the lifted card. */
    private val halo = !transparent && plate == IconPlate.LOGO && app.art.banner != null && !clearBanner
    override val showsRing: Boolean get() = !glows && !halo || Palette.boldFocus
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
            addUpdateListener { glow = it.animatedValue as Float; fxView?.let { v -> v.focus = glow } ?: invalidate() }
            start()
        }
    }

    override var lit: Boolean
        get() = super.lit
        set(value) { super.lit = value; if (glows) { glow = if (value) 1f else 0f; fxView?.let { it.focus = glow } ?: invalidate() } }

    override fun dispatchDraw(canvas: Canvas) {
        if (glows && !fx && !bare && glow > 0f && width > 0) {
            // An ellipse the card's shape that fades to nothing inside its edges, so no box shows.
            val a = IconFx.light(app.art.icon ?: app.art.banner, app.art.tint)
            val k = glow * IconFx.strength.factor
            val r = height * 0.5f
            glowPaint.shader = android.graphics.RadialGradient(width / 2f, height / 2f, r,
                intArrayOf(Accent.withAlpha(a, (0xA6 * k).toInt().coerceAtMost(0xFF)), Accent.withAlpha(a, (0x30 * k).toInt()), 0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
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
        val banner = art.banner
        val icon = art.icon
        if (banner != null) {
            // Solid keeps the night plate a pack's banner was drawn for; the other plates show the wallpaper.
            background = when {
                floating -> null
                clearBanner -> plateBackground(art.tint)
                else -> roundedBackground(context.getColor(R.color.cb_night))
            }
            if (fx) addView(IconFxView(context, banner, art.tint) { _, _ -> }.also { fxView = it }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            else addView(ImageView(context).apply {
                setImageBitmap(banner)
                // Clear art is shown whole, never cropped by a card it no longer sits on.
                scaleType = if (transparent) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { bannerView = it }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            background = if (floating) null else plateBackground(art.tint)
            // Under the icon's own place in the column, over the whole card, so its light has room.
            var name: View? = null
            if (fx && icon != null) addView(IconFxView(context, icon, art.tint) { at, room ->
                iconView?.let { at.set(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
                name?.let { room.bottom = it.top.toFloat() }
            }.also { fxView = it }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
            }
            column.addView(ImageView(context).apply {
                if (fxView == null) setImageBitmap(icon)
                else addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fxView?.invalidate() }
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { iconView = it }, LinearLayout.LayoutParams(0, 0))
            // The focused app's name is the headline above the rows, so the card needs none by default.
            val nameColour = if (floating || plate == IconPlate.NONE || plate == IconPlate.LOGO) Palette.text(context) else Palette.onSurface(context)
            // Studio and Line name every icon card, in the mono caps of their row titles.
            if (showName || Look.current.labels) column.addView((if (Look.current.labels) context.eyebrow(app.label, nameColour, sizeSp = 10f, tracking = 0.16f).apply {
                ellipsize = android.text.TextUtils.TruncateAt.END
            } else context.text(app.label, 12f, nameColour, weight = 500)).apply {
                gravity = Gravity.CENTER
                tag = CARD_LABEL
                name = this
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(6)
            })
            addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        describe()
    }

    private var iconView: ImageView? = null
    private var bannerView: ImageView? = null

    /** The app's pictures have moved to graphics memory ([CardArt.toGpu]): draw them from there. */
    fun artMoved() {
        val art = app.art
        val picture = art.banner ?: art.icon ?: return
        val fx = fxView
        if (fx != null) fx.bitmap = picture else (if (art.banner != null) bannerView else iconView)?.setImageBitmap(picture)
    }

    /** The icon's size goes by the card, not by its bitmap: the layouts draw the same bitmap larger. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        iconView?.layoutParams?.let { p ->
            val side = if (app.art.icon == null) 0 else (MeasureSpec.getSize(heightMeasureSpec) * ICON_SHARE).toInt()
            p.width = side
            p.height = side
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** What sits behind an icon, or a pack's clear banner, for the chosen plate. */
    private fun plateBackground(tint: Int): android.graphics.drawable.Drawable? = when (plate) {
        // Core Signal keeps the plate Panel Ink: the app's colour arrives as the edge light instead.
        IconPlate.SOLID -> GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (Look.current.edgeLight) intArrayOf(Palette.plateTop(PANEL_INK), Palette.plateBottom(PANEL_INK))
            else intArrayOf(Palette.plateTop(tint), Palette.plateBottom(tint)),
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
        /** An icon's height as a share of the card's. */
        const val ICON_SHARE = 0.42f
        /** How far a Logo + glow banner lifts; its accent shadow is the halo. */
        const val HALO_DP = 26
        /** The brand guide's raised-card colour. */
        const val PANEL_INK = 0xFF151923.toInt()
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
        background = when (Look.current.shape) {
            CardShape.NONE -> null
            CardShape.GLASS -> roundedBackground(Palette.glass(0x8C))
            else -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(CardArtFactory.mix(context.getColor(R.color.cb_night), context.getColor(R.color.cb_accent), 0.10f), context.getColor(R.color.cb_night)),
            ).apply { cornerRadius = radius }
        }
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
            val icon = art ?: context.getDrawable(TvInputs.icon(input))?.mutate()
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

/** The top bar's profile button: the profile's initial on its colour, a cyan ring on focus. */
internal class ProfileButton(context: Context) : FrameLayout(context) {
    private val letter = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 17f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        setTextColor(0xFF04131A.toInt())
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var colour = 0xFF22D3EE.toInt()
    private var focusedNow = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        addView(letter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        paint()
    }

    fun show(initial: String, colour: Int, description: String) {
        letter.text = initial
        this.colour = colour
        contentDescription = description
        paint()
    }

    fun focusChanged(focused: Boolean) {
        focusedNow = focused
        paint()
        animateFocus(focused, 1.14f)
    }

    private fun paint() {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colour)
            if (focusedNow) setStroke(context.dp(3), context.getColor(R.color.cb_text))
        }
    }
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
    /** Where in the 90 s there-and-back the drift is: 0..1 out, 1..2 back. */
    private var driftPhase = 0f
    private var drifting = false
    private var driftAt = 0L

    /**
     * The drift moves the picture about 2 px a second at most, so it is redrawn ten times a
     * second, not on every display frame: a step is a fifth of a pixel, which filtering hides.
     * At 60 frames a second this full-screen redraw was the biggest cost of an idle Home.
     */
    private val driftStep = object : Runnable {
        override fun run() {
            if (!drifting) return
            val now = android.os.SystemClock.uptimeMillis()
            driftPhase = IdleTicks.driftPhase(driftPhase, now - driftAt)
            driftAt = now
            driftT = IdleTicks.driftEase(driftPhase)
            if (mode == Backdrop.WALLPAPER || mode == Backdrop.FOCUSED_APP) invalidate()
            postDelayed(this, IdleTicks.DRIFT_FRAME_MS)
        }
    }

    fun startDrift() {
        if (!drift || drifting) return
        drifting = true
        driftAt = android.os.SystemClock.uptimeMillis()
        post(driftStep)
        syncLayer()
    }

    fun stopDrift() {
        drifting = false
        removeCallbacks(driftStep)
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
            drifting || mode == Backdrop.MOTION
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
        val pixels = GpuBitmaps.readable(source)
        val small = Bitmap.createScaledBitmap(pixels, maxOf(16, source.width / factor), maxOf(9, source.height / factor), true)
            .copy(Bitmap.Config.ARGB_8888, true)
        if (pixels !== source) pixels.recycle()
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
    /** The honeycomb lines; the top wash stays with the look either way. */
    var honeycomb = true
        set(value) { if (field != value) { field = value; invalidate() } }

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
        // Only Focused app draws the layers: in any other mode a fade changes no pixel, but while it
        // runs the cached layer is off and a weak GPU repaints every full-screen fill each frame.
        if (mode != Backdrop.FOCUSED_APP) {
            previous = null
            current = next
            fade = 1f
            return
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
        // Core Motion plays underneath: keep it visible. An opaque wallpaper covers the whole
        // view (cover fit; drift only enlarges it), so the base fill under it would be overdraw.
        val opaqueWall = mode == Backdrop.WALLPAPER && (oldWallpaper ?: wallpaper)?.hasAlpha() == false
        if (mode != Backdrop.MOTION && mode != Backdrop.LIVE && !opaqueWall) canvas.drawColor(CardArtFactory.VOID)
        when (mode) {
            Backdrop.MOTION, Backdrop.LIVE -> canvas.drawColor(withAlpha(Color.BLACK, dim.scrimAlpha / 2))
            Backdrop.FOCUSED_APP -> {
                // A glow is see-through: the art it follows leaves as it comes, instead of staying under it.
                previous?.let { drawLayer(canvas, it, if (current?.bitmap == null) ((1f - fade) * 255).toInt() else 255) }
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
            if (honeycomb) fill(canvas, hexes, 255)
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
        // Core Signal: the mark's diamond, lit only on the focused row (see lightTitles), so titles never shift.
        if (look.diamonds && Diamonds.on) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(Diamonds.drawable(this@shelfTitle)?.apply { alpha = 0 }, null, null, null)
            compoundDrawablePadding = dp(8)
        }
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
