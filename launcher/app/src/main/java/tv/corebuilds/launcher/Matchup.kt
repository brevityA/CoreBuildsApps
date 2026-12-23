package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri

/**
 * A game card's art when the feed sends the two teams' badges but no poster (Stadium Sync does,
 * for every game): both badges on a split field in each team's colour, home on the left.
 *
 * The card keeps a `core-matchup:` address in place of a poster URL, so it is cached, trimmed
 * and redrawn exactly as a poster is; [ContinueWatching.art] draws it through [draw].
 */
internal object Matchup {
    private const val SCHEME = "core-matchup"

    /** The art address for a game with at least one web badge; null when there is none to draw. */
    fun uri(homeBadge: String?, awayBadge: String?, homeColour: String?, awayColour: String?): String? {
        val home = secure(homeBadge)
        val away = secure(awayBadge)
        if (home == null && away == null) return null
        return Uri.Builder().scheme(SCHEME).authority("game").apply {
            home?.let { appendQueryParameter("h", it) }
            away?.let { appendQueryParameter("a", it) }
            colour(homeColour)?.let { appendQueryParameter("hc", it) }
            colour(awayColour)?.let { appendQueryParameter("ac", it) }
        }.build().toString()
    }

    fun isMatchup(uri: String): Boolean = uri.startsWith("$SCHEME:")

    /** Badges load over https, as posters do: an http link is tried over https; anything else is dropped. */
    private fun secure(url: String?): String? = when {
        url == null -> null
        url.startsWith("https://", ignoreCase = true) -> url
        url.startsWith("http://", ignoreCase = true) -> "https://" + url.substring(7)
        else -> null
    }

    /** A drawn card; [complete] is false when a badge it names could not be had, so it is worth trying again later. */
    class Drawn(val bitmap: Bitmap, val complete: Boolean)

    /** "#1D428A", "1D428A" or "#fff" as Core keeps it ("#1D428A"); anything else is dropped. */
    internal fun colour(raw: String?): String? {
        val hex = raw?.trim()?.removePrefix("#") ?: return null
        if (!hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return when (hex.length) {
            6 -> "#" + hex.uppercase()
            3 -> "#" + hex.uppercase().map { "$it$it" }.joinToString("")
            else -> null
        }
    }

    /**
     * The card, [width] wide at 16:9, or null when neither badge could be had (the card then shows
     * the app's own art, as it did before). [badge] fetches and decodes one badge at about [height] tall.
     */
    fun draw(uri: String, width: Int, badge: (url: String, height: Int) -> Bitmap?): Drawn? {
        val u = Uri.parse(uri)
        val height = width * 9 / 16
        // Cards draw their title over the lower part of the art: the badges keep to the top.
        val size = height * 48 / 100
        val homeUrl = u.getQueryParameter("h")
        val awayUrl = u.getQueryParameter("a")
        val home = homeUrl?.let { badge(it, size) }
        val away = awayUrl?.let { badge(it, size) }
        if (home == null && away == null) return null
        val complete = (homeUrl == null || home != null) && (awayUrl == null || away != null)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(NIGHT)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val homeTint = u.getQueryParameter("hc")?.let(::parse) ?: home?.let(::average) ?: HOME_FALLBACK
        val awayTint = u.getQueryParameter("ac")?.let(::parse) ?: away?.let(::average) ?: AWAY_FALLBACK
        // The split leans like a slash, as a broadcast matchup card does.
        val left = Path().apply {
            moveTo(0f, 0f); lineTo(width * 0.56f, 0f); lineTo(width * 0.44f, height.toFloat()); lineTo(0f, height.toFloat()); close()
        }
        val right = Path().apply {
            moveTo(width * 0.56f, 0f); lineTo(width.toFloat(), 0f); lineTo(width.toFloat(), height.toFloat()); lineTo(width * 0.44f, height.toFloat()); close()
        }
        fill.color = dim(homeTint); canvas.drawPath(left, fill)
        fill.color = dim(awayTint); canvas.drawPath(right, fill)
        fill.color = 0x33FFFFFF
        fill.strokeWidth = width / 240f
        canvas.drawLine(width * 0.56f, 0f, width * 0.44f, height.toFloat(), fill)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        home?.let { canvas.drawBitmap(it, null, fit(it, width * 0.25f, height * 0.36f, size.toFloat()), paint) }
        away?.let { canvas.drawBitmap(it, null, fit(it, width * 0.75f, height * 0.36f, size.toFloat()), paint) }
        home?.recycle()
        away?.recycle()
        return Drawn(out, complete)
    }

    private fun fit(b: Bitmap, cx: Float, cy: Float, box: Float): RectF {
        val scale = box / maxOf(b.width, b.height)
        val w = b.width * scale
        val h = b.height * scale
        return RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    private fun parse(hex: String): Int? = try { Color.parseColor(hex) } catch (_: IllegalArgumentException) { null }

    /** The badge's own colour: the average of its solid, not-near-white, not-near-black pixels. */
    internal fun average(b: Bitmap): Int? {
        val small = Bitmap.createScaledBitmap(b, 24, 24, true)
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val p = small.getPixel(x, y)
            if (Color.alpha(p) < 200) continue
            val sum = Color.red(p) + Color.green(p) + Color.blue(p)
            if (sum > 690 || sum < 60) continue
            r += Color.red(p); g += Color.green(p); bl += Color.blue(p); n++
        }
        if (small !== b) small.recycle()
        return if (n < 12) null else Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
    }

    /** Dark enough that a white badge or a light one both read on it. */
    private fun dim(c: Int): Int = Color.rgb(Color.red(c) * 45 / 100, Color.green(c) * 45 / 100, Color.blue(c) * 45 / 100)

    private const val NIGHT = 0xFF0D1117.toInt()
    private const val HOME_FALLBACK = 0xFF1D3A5F.toInt()
    private const val AWAY_FALLBACK = 0xFF5F1D2E.toInt()
}
