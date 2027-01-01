package tv.corebuilds.iconpack

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * The Core Premium page (Google Play build only): what it is and the way to get
 * it on the left, a picture of it on the right, and the six extras as cards
 * along the bottom.
 *
 * The card under the cursor describes itself: its picture fills the right of the
 * screen and its sentence takes the place of the page's. Moving back up to the
 * buttons puts the page's own words back. OK on a card opens that extra once it
 * is on (bought or on trial); before that it shows the way to get it.
 *
 * Opened by a locked control ([Plus.unlocked]), the page starts by naming what
 * was pressed, and offers the trial first when the trial covers it.
 *
 * It shows a [PlusState] and nothing else: [SupportActivity] owns the store.
 * The pictures ship in the play build's own assets, so nothing is fetched.
 */
class PremiumPage(
    private val activity: SupportActivity,
    /** The extra whose locked control opened this page, if one did. */
    private var asked: Plus.Extra?,
    private val buy: () -> Unit,
    private val retry: () -> Unit,
) {
    /** What one of the two buttons says and does; no [run] draws a button that is only a status. */
    private class Action(val text: String, val run: (() -> Unit)?)

    private class Card(val extra: Plus.Extra, val view: Int, val title: Int, val sub: Int,
                       val about: Int, val locked: Int)

    private val back = activity.findViewById<View>(R.id.support_back)
    private val title = activity.findViewById<TextView>(R.id.premium_title)
    private val body = activity.findViewById<TextView>(R.id.premium_body)
    private val note = activity.findViewById<TextView>(R.id.premium_note)
    private val first = activity.findViewById<TextView>(R.id.premium_first)
    private val second = activity.findViewById<TextView>(R.id.premium_second)
    private val hero = activity.findViewById<ImageView>(R.id.premium_hero)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false

    private var state: PlusState? = PlusState.Loading
    /** The card under the cursor, while one is. */
    private var looking: Plus.Extra? = null
    /** Try again was pressed and Google Play has not answered yet. */
    private var asking = false
    /** The cursor has been put where the first real answer wants it. */
    private var landed = false
    private var heroShown: String? = null

    init {
        // Android TV's larger text sizes: the words need the room the pictures have.
        if (activity.resources.configuration.fontScale > LARGE_TEXT) {
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                activity.resources.getDimension(R.dimen.cb_premium_title_large_text))
        }
        // The picture fades into the page, which Pure black makes darker.
        if (Prefs.amoled(activity)) {
            activity.findViewById<View>(R.id.premium_fade).backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.cb_void))
        }
        for (card in CARDS) bind(card)
        for (view in listOf(back, first, second)) {
            view.setOnFocusChangeListener { _, focused -> if (focused) look(null) }
        }
    }

    private fun bind(card: Card) {
        val view = activity.findViewById<View>(card.view)
        view.findViewById<TextView>(R.id.premium_card_title).setText(card.title)
        view.setOnFocusChangeListener { _, focused -> if (focused) look(card.extra) }
        view.setOnClickListener { open(card) }
        // UP is named: the buttons sit over the first cards only, and Back over the last.
        view.nextFocusUpId = R.id.premium_first
        // The row's two ends stop there: geometry would jump up to Back.
        if (card === CARDS.first()) view.nextFocusLeftId = card.view
        if (card === CARDS.last()) view.nextFocusRightId = card.view
        val art = view.findViewById<ImageView>(R.id.premium_card_art)
        when (card.extra) {
            Plus.Extra.PRIORITY -> art.setImageResource(R.drawable.art_premium_priority)
            Plus.Extra.REQUESTS -> art.setImageResource(R.drawable.art_premium_requests)
            else -> load(art, { cardArt(card.extra) }) { !closed }
        }
    }

    private fun look(extra: Plus.Extra?) {
        if (extra == looking) return
        looking = extra
        words()
    }

    // ---- The state ----------------------------------------------------------

    /** One Premium state; null means Premium is not on sale in this build yet. */
    fun render(answer: PlusState?) {
        state = Plus.settled(answer, Plus.owned(activity))
        asking = false
        show()
    }

    /** The screen came back: a trial may have run out, or a setting changed. */
    fun refresh() = show()

    private fun show() {
        // A view that stops being focusable hands the cursor to whatever Android
        // picks next, so Back takes it first, deliberately.
        val (one, two) = actions()
        val lost = (first.hasFocus() && one?.run == null) || (second.hasFocus() && two == null)
        if (lost) back.requestFocus()
        apply(first, one)
        apply(second, two)
        words()
        for (card in CARDS) state(card)
        val settled = state != PlusState.Loading
        if (lost || (settled && !landed && (activity.currentFocus == null || back.hasFocus()))) land()
        if (settled) landed = true
    }

    /** Where the cursor starts: the way to get Premium, or the extras once they are on. */
    private fun land() {
        if (first.isFocusable && first.visibility == View.VISIBLE &&
            Plus.trial(Plus.trialStart(activity), System.currentTimeMillis()) !is Plus.Trial.Running
        ) {
            first.requestFocus()
        } else if (Plus.active(activity)) {
            activity.findViewById<View>((CARDS.firstOrNull { it.extra == asked } ?: CARDS.first()).view).requestFocus()
        } else {
            back.requestFocus()
        }
    }

    private fun apply(button: TextView, action: Action?) {
        button.visibility = if (action == null) View.GONE else View.VISIBLE
        button.text = action?.text
        val live = action?.run != null
        button.isEnabled = live
        button.isFocusable = live
        button.isClickable = live
        button.setOnClickListener(if (live) View.OnClickListener { action?.run?.invoke() } else null)
    }

    private fun actions(): Pair<Action?, Action?> {
        val trial = Plus.trial(Plus.trialStart(activity), System.currentTimeMillis())
        val tryIt = if (trial is Plus.Trial.Unused) {
            Action(text(R.string.plus_trial_button)) { startTrial() }
        } else null
        return when (val now = state) {
            PlusState.Loading -> Action(text(R.string.plus_loading), null) to null
            is PlusState.ForSale -> {
                val get = Action(activity.getString(R.string.plus_buy_fmt, now.price), buy)
                // The trial goes first only for something it switches on.
                if (tryIt != null && asked?.purchase == false) tryIt to get else get to tryIt
            }
            // The trial is this TV's own, so it does not wait for Google Play.
            PlusState.Away ->
                Action(text(if (asking) R.string.plus_loading else R.string.plus_retry_button)) { again() } to tryIt
            else -> null to null
        }
    }

    private fun words() {
        val now = state
        val trial = Plus.trial(Plus.trialStart(activity), System.currentTimeMillis())
        val running = trial as? Plus.Trial.Running
        val card = CARDS.firstOrNull { it.extra == looking }
        val wanted = CARDS.firstOrNull { it.extra == asked }

        title.text = when {
            now == PlusState.Owned -> text(R.string.plus_owned_title)
            card != null -> text(card.title)
            now == PlusState.Pending -> text(R.string.plus_pending_title)
            now == PlusState.Away -> text(R.string.plus_away_title)
            now is PlusState.Unavailable -> text(R.string.plus_unavailable_title)
            now == null -> text(R.string.plus_not_yet_title)
            running != null -> text(R.string.plus_trial_title)
            wanted != null -> text(wanted.locked)
            else -> text(R.string.plus_offer_title)
        }
        body.text = when {
            card != null -> text(card.about)
            now == PlusState.Owned -> text(R.string.plus_owned)
            now == PlusState.Pending -> text(R.string.plus_pending)
            now == PlusState.Away -> text(R.string.plus_away)
            now is PlusState.Unavailable ->
                text(if (now.notSoldHere) R.string.plus_unavailable_here else R.string.plus_unavailable_tv)
            now == null -> text(R.string.plus_not_yet)
            running != null -> text(R.string.plus_trial_body)
            wanted != null -> text(wanted.about)
            else -> text(R.string.plus_offer_body)
        }
        note.text = when {
            now == PlusState.Owned -> text(R.string.plus_owned_note)
            running != null -> activity.getString(R.string.plus_trial_running_fmt,
                Plus.trialLeftLabel(activity, running.leftMs))
            now == PlusState.Away -> text(R.string.plus_away_note)
            now is PlusState.ForSale && trial is Plus.Trial.Ended ->
                text(R.string.plus_trial_ended) + " " + text(R.string.plus_for_sale) + " " + text(R.string.plus_code_note)
            now is PlusState.ForSale -> text(R.string.plus_for_sale) + " " + text(R.string.plus_trial_without) +
                " " + text(R.string.plus_code_note)
            now == PlusState.Loading -> text(R.string.plus_for_sale)
            else -> ""
        }
        note.visibility = if (note.text.isEmpty()) View.GONE else View.VISIBLE
        showHero(when {
            looking != null -> looking!!.key
            now == PlusState.Away -> "away"
            wanted != null && now != PlusState.Owned -> wanted.extra.key
            else -> "offer"
        })
    }

    /** A card's second line: what the extra is, or how it is set once it is on. */
    private fun state(card: Card) {
        val sub = when {
            !Plus.active(activity) -> text(card.sub)
            else -> when (card.extra) {
                Plus.Extra.WALLS -> text(R.string.premium_walls_open)
                Plus.Extra.LOOP -> text(when (Prefs.liveRotateHours(activity)) {
                    1 -> R.string.settings_rotate_hour
                    6 -> R.string.settings_rotate_6h
                    24 -> R.string.settings_rotate_day
                    else -> R.string.settings_rotate_off
                })
                Plus.Extra.NIGHT -> Prefs.nightLoopId(activity)?.let { LiveLoop.byId(it).title }
                    ?: text(R.string.settings_rotate_off)
                Plus.Extra.PROJECTIVY ->
                    ProjectivyWalls.label(activity, Prefs.wallsSource(activity), walls)
                Plus.Extra.PRIORITY -> text(
                    if (Plus.owned(activity)) R.string.premium_priority_open else R.string.premium_with_purchase)
                Plus.Extra.REQUESTS -> RequestLog.all(activity).size.let {
                    if (it == 0) text(R.string.premium_requests_none)
                    else activity.resources.getQuantityString(R.plurals.premium_requests_fmt, it, it)
                }
            }
        }
        val view = activity.findViewById<View>(card.view)
        view.findViewById<TextView>(R.id.premium_card_sub).text = sub
        view.contentDescription = text(card.title) + ", " + sub
    }

    private val walls by lazy { WallpaperCatalog.load(activity) + WallpaperCatalog.loadPlus(activity) }

    // ---- What a press does --------------------------------------------------

    private fun again() {
        if (asking) return
        asking = true
        first.text = text(R.string.plus_loading)
        retry()
    }

    private fun startTrial() {
        if (Plus.startTrial(activity)) {
            Toast.makeText(activity, activity.getString(R.string.plus_trial_started_fmt,
                                                        Plus.trialLeftLabel(activity, Plus.TRIAL_MS)),
                           Toast.LENGTH_LONG).show()
        }
        show()
        land()
    }

    private fun open(card: Card) {
        val extra = card.extra
        val on = if (extra.purchase) Plus.owned(activity) else Plus.active(activity)
        when {
            // The walls can be looked through before they are bought.
            extra == Plus.Extra.WALLS && (on || Plus.shown(activity)) ->
                go(Intent(activity, WallpapersActivity::class.java)
                    .putExtra(WallpapersActivity.EXTRA_PREMIUM, true))
            !on -> {
                asked = extra
                show()
                if (first.visibility == View.VISIBLE && first.isFocusable) first.requestFocus()
            }
            extra == Plus.Extra.PRIORITY -> go(Intent(activity, AuditorActivity::class.java))
            extra == Plus.Extra.REQUESTS -> go(Intent(activity, RequestsActivity::class.java))
            else -> go(Intent(activity, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_PLUS_ROW, extra.key))
        }
    }

    /** Back to the screen if this page was opened from it, rather than a second copy on top. */
    private fun go(intent: Intent) = activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))

    fun close() {
        closed = true
        io.shutdownNow()
    }

    // ---- Pictures -----------------------------------------------------------

    private fun showHero(name: String) {
        if (name == heroShown) return
        heroShown = name
        val still = Prefs.reduceMotion(activity)
        hero.animate().cancel()
        load(hero, { decode("$HEROES/$name.jpg") }) {
            // Only the newest: the cursor may have crossed three cards meanwhile.
            val current = !closed && heroShown == name
            if (current) {
                hero.alpha = if (still) 1f else 0f
                if (!still) hero.animate().alpha(1f).setDuration(FADE_MS).start()
            }
            current
        }
    }

    private fun load(into: ImageView, make: () -> Bitmap?, wanted: () -> Boolean) {
        if (closed) return
        io.execute {
            if (closed) return@execute
            val picture = make()
            main.post { if (wanted()) into.setImageBitmap(picture) }
        }
    }

    private fun decode(asset: String): Bitmap? = try {
        activity.assets.open(asset).use { BitmapFactory.decodeStream(it) }
    } catch (e: Exception) {
        Log.w(TAG, "picture $asset not read", e)
        null
    }

    /** An extra's card picture: slices of the walls or loops it is about, side by side. */
    private fun cardArt(extra: Plus.Extra): Bitmap {
        val slices = when (extra) {
            Plus.Extra.WALLS -> listOf(PLUS + "168-moonbow", PLUS + "169-sunburst")
            Plus.Extra.LOOP -> listOf(LIVE + "11-deep-space-event-horizon",
                LIVE + "21-deep-space-cyan-supernova", LIVE + "31-molten-orbit")
            Plus.Extra.NIGHT -> listOf(LIVE + "11-deep-space-event-horizon", LIVE + "22-deep-space-dark-side-moon")
            else -> listOf(PLUS + "180-gold-rain", PLUS + "160-soap-film")
        }.mapNotNull { decode("$it.jpg") }
        val density = activity.resources.displayMetrics.density
        val width = (CARD_W * density).toInt()
        val height = (CARD_H * density).toInt()
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (slices.isEmpty()) return out
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val lean = height * 0.12f
        val gap = density
        val step = width.toFloat() / slices.size
        val card = Path().apply {
            addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()),
                         CARD_R * density, CARD_R * density, Path.Direction.CW)
        }
        slices.forEachIndexed { i, wall ->
            val from = if (i == 0) -lean else i * step + gap
            val to = if (i == slices.lastIndex) width + lean else (i + 1) * step - gap
            val slice = Path().apply {
                moveTo(from + lean, 0f); lineTo(to + lean, 0f)
                lineTo(to - lean, height.toFloat()); lineTo(from - lean, height.toFloat()); close()
            }
            slice.op(card, Path.Op.INTERSECT)
            // Each picture fills the card's height and is centred on its slice.
            val scale = maxOf(height / wall.height.toFloat(), (step + 2 * lean) / wall.width)
            paint.shader = BitmapShader(wall, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((i + 0.5f) * step - wall.width * scale / 2, (height - wall.height * scale) / 2)
                })
            }
            canvas.drawPath(slice, paint)
        }
        return out
    }

    private fun text(id: Int): String = activity.getString(id)

    private companion object {
        const val TAG = "CoreBuilds/Premium"
        /** tools/build_premium_heroes.py draws these, one per extra and two for the page. */
        const val HEROES = "premium"
        const val PLUS = WallpaperCatalog.PLUS_THUMB_DIR + "/corebuilds-"
        const val LIVE = "live_thumbs/coremotion-live-"
        const val FADE_MS = 220L
        const val LARGE_TEXT = 1.1f
        // The card picture's box in item_premium_card, in dp.
        const val CARD_W = 128
        const val CARD_H = 72
        const val CARD_R = 10

        val CARDS = listOf(
            Card(Plus.Extra.WALLS, R.id.premium_walls, R.string.plus_feature_walls_title,
                 R.string.plus_feature_walls_sub, R.string.plus_feature_walls_about, R.string.plus_feature_walls_locked),
            Card(Plus.Extra.LOOP, R.id.premium_loop, R.string.plus_feature_rotation_title,
                 R.string.plus_feature_rotation_sub, R.string.plus_feature_rotation_about, R.string.plus_feature_rotation_locked),
            Card(Plus.Extra.NIGHT, R.id.premium_night, R.string.plus_feature_night_title,
                 R.string.plus_feature_night_sub, R.string.plus_feature_night_about, R.string.plus_feature_night_locked),
            Card(Plus.Extra.PROJECTIVY, R.id.premium_projectivy, R.string.plus_feature_projectivy_title,
                 R.string.plus_feature_projectivy_sub, R.string.plus_feature_projectivy_about, R.string.plus_feature_projectivy_locked),
            Card(Plus.Extra.PRIORITY, R.id.premium_priority, R.string.plus_feature_priority_title,
                 R.string.plus_feature_priority_sub, R.string.plus_feature_priority_about, R.string.plus_feature_priority_locked),
            Card(Plus.Extra.REQUESTS, R.id.premium_requests, R.string.plus_feature_tracker_title,
                 R.string.plus_feature_tracker_sub, R.string.plus_feature_tracker_about, R.string.plus_feature_tracker_locked),
        )
    }
}
