package tv.corebuilds.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.media.tv.TvContract
import android.view.View
import java.util.Locale

/** What an app shares about a show besides its name: every part is often missing. */
internal data class ShowFacts(
    val year: String? = null,
    /** At most two: [TvContract.Programs.Genres] names, or a list's own words for a kind Android has no name for. */
    val genres: List<String> = emptyList(),
    /** "★ 8.4" or "84%". */
    val rating: String? = null,
    val story: String? = null,
    /** How long it runs, from a list; an app's own entries say so in [WatchItem.durationMs]. */
    val minutes: Int? = null,
) {
    companion object {
        private val YEAR = Regex("""(?:18|19|20)\d{2}""")

        /** The provider's raw columns, tidied: anything that does not read as what it should be is left out. */
        fun of(release: String?, genres: String?, rating: String?, style: Int?, story: String?): ShowFacts? = ShowFacts(
            year = release?.trim()?.let { YEAR.matchAt(it, 0)?.value },
            genres = genres?.let { g -> try { TvContract.Programs.Genres.decode(g).filter { it in GENRES }.distinct().take(2) } catch (_: Exception) { null } }.orEmpty(),
            rating = rating(rating, style),
            story = story?.replace(Regex("""\s+"""), " ")?.trim()?.takeIf { it.isNotEmpty() },
        ).takeIf { it != ShowFacts() }

        /** A Top X list's words for the same things: "118 min", a rating out of ten, kinds in the list's own language. */
        fun ofList(year: String?, genres: List<String>, rating: String?, runtime: String?, story: String?): ShowFacts? = ShowFacts(
            year = year,
            genres = genres.map { it.trim().take(24) }.filter { it.isNotEmpty() }.map { g -> g.uppercase(Locale.ROOT).takeIf { it in GENRES } ?: g }.distinct().take(2),
            rating = rating?.trim()?.toFloatOrNull()?.takeIf { it > 0f && it <= 10f }?.let { "\u2605 " + String.format(Locale.getDefault(), "%.1f", it) },
            story = story?.replace(Regex("""\s+"""), " ")?.trim()?.takeIf { it.isNotEmpty() },
            minutes = runtime?.let { r ->
                val hours = Regex("""(\d{1,2})\s*h""").find(r)?.groupValues?.get(1)?.toInt() ?: 0
                val mins = Regex("""(\d{1,3})\s*m""").find(r)?.groupValues?.get(1)?.toInt() ?: 0
                (hours * 60 + mins).takeIf { it in 1..999 }
            },
        ).takeIf { it != ShowFacts() }

        private fun rating(value: String?, style: Int?): String? {
            val n = value?.trim()?.toFloatOrNull()?.takeIf { it > 0f } ?: return null
            return when (style) {
                TvContract.WatchNextPrograms.REVIEW_RATING_STYLE_STARS -> if (n <= 5f) "\u2605 " + String.format(Locale.getDefault(), "%.1f", n) else null
                TvContract.WatchNextPrograms.REVIEW_RATING_STYLE_PERCENTAGE -> if (n <= 100f) "${Math.round(n)}%" else null
                // Thumbs up and down are two counts, which say little on their own.
                else -> null
            }
        }

        val GENRES = mapOf(
            TvContract.Programs.Genres.MOVIES to R.string.genre_movies,
            TvContract.Programs.Genres.DRAMA to R.string.genre_drama,
            TvContract.Programs.Genres.COMEDY to R.string.genre_comedy,
            TvContract.Programs.Genres.FAMILY_KIDS to R.string.genre_family,
            TvContract.Programs.Genres.SPORTS to R.string.genre_sports,
            TvContract.Programs.Genres.NEWS to R.string.genre_news,
            TvContract.Programs.Genres.MUSIC to R.string.genre_music,
            TvContract.Programs.Genres.ENTERTAINMENT to R.string.genre_entertainment,
            TvContract.Programs.Genres.EDUCATION to R.string.genre_education,
            TvContract.Programs.Genres.ANIMAL_WILDLIFE to R.string.genre_wildlife,
            TvContract.Programs.Genres.TECH_SCIENCE to R.string.genre_science,
            TvContract.Programs.Genres.TRAVEL to R.string.genre_travel,
            TvContract.Programs.Genres.LIFE_STYLE to R.string.genre_lifestyle,
            TvContract.Programs.Genres.ARTS to R.string.genre_arts,
            TvContract.Programs.Genres.GAMING to R.string.genre_gaming,
        )
    }
}

/** "2025 · Drama, Comedy · 52 min · ★ 4.2", or whatever part of it is known; empty when nothing is. */
internal fun Context.factsLine(item: WatchItem): String {
    val facts = item.facts
    val minutes = facts?.minutes?.toLong() ?: (item.durationMs / 60_000)
    val length = if (minutes < 1) null else {
        val f = android.icu.text.MeasureFormat.getInstance(resources.configuration.locales[0], android.icu.text.MeasureFormat.FormatWidth.SHORT)
        val hour = android.icu.util.Measure(minutes / 60, android.icu.util.MeasureUnit.HOUR)
        val minute = android.icu.util.Measure(minutes % 60, android.icu.util.MeasureUnit.MINUTE)
        when {
            minutes < 60 -> f.formatMeasures(minute)
            minutes % 60 == 0L -> f.formatMeasures(hour)
            else -> f.formatMeasures(hour, minute)
        }
    }
    val genres = facts?.genres?.map { ShowFacts.GENRES[it]?.let(::getString) ?: it }?.joinToString(", ")?.takeIf { it.isNotEmpty() }
    // The length alone says little beside "31 min left".
    if (facts?.year == null && genres == null && facts?.rating == null) return ""
    return listOfNotNull(facts.year, genres, length, facts.rating).joinToString(" \u00B7 ")
}

/**
 * A fade and rise of a view's own, apart from [View.animate]: Customise's live preview scales every
 * layer of Home with that one, and a layer that cancelled it to come back was left at the small size.
 */
internal class OwnFade(private val view: View) {
    private var running: android.animation.Animator? = null

    fun stop() {
        running?.let { it.removeAllListeners(); it.cancel() }
        running = null
    }

    fun to(alpha: Float, rise: Float, ms: Long, done: () -> Unit = {}) {
        stop()
        running = android.animation.ObjectAnimator.ofPropertyValuesHolder(view,
            android.animation.PropertyValuesHolder.ofFloat(View.ALPHA, alpha), android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, rise)).apply {
            duration = ms
            interpolator = Motion.EASE
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { running = null; done() }
            })
            start()
        }
    }
}

/**
 * Show art: the focused show's picture over the whole screen, behind the rows. It sits over the
 * background and only ever shows a picture already loaded, so moving along the row costs nothing
 * until it stops. Still, it is one cached texture, as [BackdropView] is; fading, it draws directly.
 */
internal class ShowArtView(context: Context) : View(context) {
    /** Told true once the picture hides everything behind it, and false before that stops being so. */
    var onCovers: (Boolean) -> Unit = {}

    private class Picture(val bitmap: Bitmap, val tone: Int) {
        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val matrix = Matrix()
        /** Behind a poster that does not fill the screen, and what its edge fades into. */
        val base = CardArtFactory.mix(CardArtFactory.VOID, tone, 0.14f)
        val edge = LinearGradient(0f, 0f, 1f, 0f, base, base and 0x00FFFFFF, Shader.TileMode.CLAMP)
    }

    private var current: Picture? = null
    private var previous: Picture? = null
    private var fade = 1f
    private var animator: ValueAnimator? = null
    private val own = OwnFade(this)
    /** The picture is all there is to see: what is behind it is not drawn. */
    var covers = false
        private set

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hexes = Path()
    /** The hexagon lines over the picture's open side. */
    var honeycomb = true
        set(on) { if (field != on) { field = on; invalidate() } }
    private var scrims: List<Shader> = emptyList()
    private val sideMatrix = Matrix()

    init {
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The picture on screen, for tests and for telling a repeat from a change. */
    val showing: Bitmap? get() = current?.bitmap

    /** A layout's large words reach further over the picture than a row's do, so the shade behind them does too. */
    private var wide = false

    /** [wideWords]: see [wide]. */
    fun show(bitmap: Bitmap, tone: Int, wideWords: Boolean = false) {
        if (wide != wideWords) { wide = wideWords; shade(width, height); invalidate() }
        if (visibility == VISIBLE && current?.bitmap === bitmap) return
        val arriving = visibility != VISIBLE
        animator?.cancel()
        previous = if (arriving) null else current
        current = Picture(bitmap, tone)
        visibility = VISIBLE
        own.stop()
        if (arriving) alpha = 0f
        if (Motion.off || !isAttachedToWindow) { settle(); return }
        if (arriving) {
            fade = 1f
            invalidate()
            still(true)
            own.to(1f, 0f, Motion.ms(FADE_MS)) { settle() }
            return
        }
        // A picture changed while the first was still arriving carries on from where that was.
        if (alpha < 1f) own.to(1f, 0f, Motion.ms(FADE_MS))
        fade = 0f
        still(false)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(FADE_MS)
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) settle() }
            })
            start()
        }
    }

    fun hide() {
        if (visibility != VISIBLE) return
        cover(false)
        animator?.cancel()
        own.stop()
        if (Motion.off || !isAttachedToWindow) { gone(); return }
        own.to(0f, 0f, Motion.ms(200)) { gone() }
    }

    private fun gone() {
        visibility = GONE
        // Nothing on screen holds the pictures: only the small cache does.
        current = null
        previous = null
        setLayerType(LAYER_TYPE_NONE, null)
    }

    private fun settle() {
        previous = null
        fade = 1f
        alpha = 1f
        still(true)
        invalidate()
        cover(true)
    }

    private fun still(on: Boolean) {
        val want = if (on) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE
        if (layerType != want) setLayerType(want, null)
    }

    private fun cover(on: Boolean) {
        if (covers == on) return
        covers = on
        onCovers(on)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        own.stop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shade(w, h)
        lattice(w.toFloat(), h.toFloat())
    }

    private fun shade(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        fun void(alpha: Int) = CardArtFactory.VOID and 0x00FFFFFF or (alpha shl 24)
        val fw = w.toFloat()
        val fh = h.toFloat()
        // The words' side, the rows' end, and a little for the top bar: readable over a white picture too.
        scrims = listOf(
            LinearGradient(0f, 0f, fw * (if (wide) 0.95f else 0.7f), 0f, intArrayOf(void(236), void(184), void(0)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP),
            LinearGradient(0f, fh, 0f, fh * 0.42f, intArrayOf(void(246), void(214), void(0)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP),
            LinearGradient(0f, 0f, 0f, fh * 0.2f, void(150), void(0), Shader.TileMode.CLAMP),
        )
    }

    /** Core's hexes over the picture's open side, one path built per size. */
    private fun lattice(w: Float, h: Float) {
        hexes.reset()
        val r = resources.displayMetrics.density * 26f
        val dx = r * 1.732f
        var row = 0
        var y = 0f
        while (y < h * 0.72f) {
            var x = w * 0.58f + if (row % 2 == 1) dx / 2 else 0f
            while (x < w + dx) {
                for (k in 0..5) {
                    val a = Math.toRadians(60.0 * k - 90.0)
                    val px = x + r * 0.92f * Math.cos(a).toFloat()
                    val py = y + r * 0.92f * Math.sin(a).toFloat()
                    if (k == 0) hexes.moveTo(px, py) else hexes.lineTo(px, py)
                }
                hexes.close()
                x += dx
            }
            y += r * 1.5f
            row++
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        previous?.let { picture(canvas, it, 255, w, h) }
        current?.let { picture(canvas, it, (fade * 255).toInt(), w, h) }
        for (s in scrims) { paint.shader = s; canvas.drawRect(0f, 0f, w, h, paint) }
        paint.shader = null
        if (!honeycomb) return
        val tone = current?.tone ?: return
        line.strokeWidth = resources.displayMetrics.density
        line.color = ShowTone.lift(tone) and 0x00FFFFFF or 0x14000000
        canvas.drawPath(hexes, line)
    }

    private fun picture(canvas: Canvas, p: Picture, alpha: Int, w: Float, h: Float) {
        val b = p.bitmap
        val base = p.base
        if (b.width < b.height * TALL) {
            // A tall poster cropped to a wide screen is a blurred strip of it: it stands whole on the right instead.
            canvas.drawColor(base and 0x00FFFFFF or (alpha shl 24))
            val scale = h / b.height
            val left = w - b.width * scale
            p.matrix.setScale(scale, scale)
            p.matrix.postTranslate(left, 0f)
            p.shader.setLocalMatrix(p.matrix)
            paint.shader = p.shader
            paint.alpha = alpha
            canvas.drawRect(left, 0f, w, h, paint)
            sideMatrix.setScale((w - left) * 0.5f, 1f)
            sideMatrix.postTranslate(left, 0f)
            p.edge.setLocalMatrix(sideMatrix)
            paint.shader = p.edge
            canvas.drawRect(left, 0f, w, h, paint)
        } else {
            val scale = maxOf(w / b.width, h / b.height)
            p.matrix.setScale(scale, scale)
            p.matrix.postTranslate((w - b.width * scale) / 2f, (h - b.height * scale) / 2f)
            p.shader.setLocalMatrix(p.matrix)
            // A picture with see-through parts must not let the rows' background through.
            if (b.hasAlpha()) canvas.drawColor(base and 0x00FFFFFF or (alpha shl 24))
            paint.shader = p.shader
            paint.alpha = alpha
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        paint.shader = null
        paint.alpha = 255
    }

    companion object {
        private const val FADE_MS = 320L
        /** Narrower than this for its height, a picture is a poster, not a scene. */
        private const val TALL = 1.2f
    }
}
