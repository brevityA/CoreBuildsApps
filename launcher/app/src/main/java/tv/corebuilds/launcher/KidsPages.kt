package tv.corebuilds.launcher

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.util.Locale

// Customise › Apps › Kids' limits, and the screen over Home when time is up.
// Part of [LauncherActivity], which holds the state these pages show and change.

/** "45 min", "1 hr, 30 min", in the TV's language. */
internal fun kidsTime(minutes: Int): String = MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT).let { f ->
    val h = Measure(minutes / 60, MeasureUnit.HOUR)
    val m = Measure(minutes % 60, MeasureUnit.MINUTE)
    if (minutes < 60) f.format(m) else if (minutes % 60 == 0) f.format(h) else f.formatMeasures(h, m)
}

internal fun LauncherActivity.kidsValue(who: String): String {
    val rule = KidsLimits.rule(this, who)
    return when {
        !AppLock.hasPin(this) || !rule.on -> getString(R.string.value_off)
        rule.minutes > 0 -> kidsTime(rule.minutes)
        else -> getString(R.string.kids_bed)
    }
}

internal fun LauncherActivity.kidsItem() = PanelItem(getString(R.string.kids_title), meta = getString(R.string.kids_meta), kind = ItemKind.NAV,
    value = if (Profiles.shown(this)) null else kidsValue(KidsLimits.who(this))) { withPin { panel.push { kidsPage() } } }

/** One set of limits for the TV, or one for each profile. */
internal fun LauncherActivity.kidsPage(): PanelPage =
    if (!Profiles.shown(this)) kidsRulePage(KidsLimits.who(this))
    else page(getString(R.string.kids_title), Profiles.list(this).map { p ->
        PanelItem(p.name, value = kidsValue(p.id), kind = ItemKind.NAV) { panel.push { kidsRulePage(p.id) } }
    }, body = kidsBody())

private fun LauncherActivity.kidsBody() = getString(if (Bridge.keysOn(this)) R.string.kids_body else R.string.kids_body_no_keys)

internal fun LauncherActivity.kidsRulePage(who: String): PanelPage {
    val rule = KidsLimits.rule(this, who)
    /** A limit needs a PIN to end it with: the first one asks for it. */
    fun set(change: (KidsLimits.Rule) -> KidsLimits.Rule) {
        fun go() { KidsLimits.setRule(applicationContext, who, change(KidsLimits.rule(this, who))); panel.refresh() }
        if (AppLock.hasPin(this)) go() else askNewPin { go() }
    }
    val items = buildList {
        add(cycle(getString(R.string.kids_daily), KidsLimits.DAILY, if (AppLock.hasPin(this@kidsRulePage)) rule.minutes else 0,
            { if (it == 0) getString(R.string.kids_none) else kidsTime(it) }, default = 0) { v -> set { it.copy(minutes = v) } })
        val bed = rule.bedtime && AppLock.hasPin(this@kidsRulePage)
        add(toggle(getString(R.string.kids_bed), bed, getString(R.string.kids_bed_meta), default = false) { v -> set { it.copy(bedtime = v) } })
        if (bed) {
            val hours = (0..23).toList()
            add(cycle(getString(R.string.kids_bed_from), hours, rule.from, { Widgets.hourLabel(this@kidsRulePage, it) }) { v -> set { it.copy(from = v) } })
            add(cycle(getString(R.string.kids_bed_to), hours, rule.to, { Widgets.hourLabel(this@kidsRulePage, it) }) { v -> set { it.copy(to = v) } })
        }
        if (rule.minutes > 0 && AppLock.hasPin(this@kidsRulePage)) add(PanelItem(getString(R.string.kids_reset), meta = getString(R.string.kids_reset_meta),
            value = kidsTime((KidsLimits.usedMs(this@kidsRulePage, who) / 60_000L).toInt())) { KidsLimits.startAgain(applicationContext, who); panel.refresh() })
    }
    val name = Profiles.list(this).firstOrNull { it.id == who && Profiles.shown(this) }?.name
    return page(name ?: getString(R.string.kids_title), items, body = kidsBody())
}

/** Puts the lock over Home, or takes it away. Given the PIN this visit, Home stays open until it is left. */
internal fun LauncherActivity.showKidsLock(s: KidsLimits.State) {
    val why = s.why
    if (why == null || AppLock.unlocked || isFinishing || isDestroyed) { hideKidsLock(); return }
    if (kidsLock?.isShowing == true && kidsLockFor == s.why to s.again) return
    hideKidsLock()
    saver.end(now = true)
    // A window of its own: nothing of Home behind it can take focus or a key.
    val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    dialog.setCancelable(false)
    dialog.setContentView(kidsLockView(why, s.again))
    dialog.window?.setBackgroundDrawableResource(R.color.cb_background)
    kidsLock = dialog
    kidsLockFor = why to s.again
    dialog.show()
    CoreWindows.note(dialog.window?.decorView)
}

internal fun LauncherActivity.hideKidsLock() {
    val d = kidsLock ?: return
    kidsLock = null
    try { d.dismiss() } catch (_: IllegalArgumentException) { }
}

private fun LauncherActivity.kidsLockView(why: KidsLimits.Why, again: Long): View = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER
    setPadding(dp(48), dp(27), dp(48), dp(27))
    fun line(view: View, gap: Int) = addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(gap) })
    line(text(getString(if (why == KidsLimits.Why.BEDTIME) R.string.kids_bed_now else R.string.kids_up), 40f, getColor(R.color.cb_text), maxLines = 2).apply { typeface = Voice.display; gravity = Gravity.CENTER }, 0)
    val day = if (DateUtils.isToday(again)) 0 else DateUtils.FORMAT_SHOW_WEEKDAY
    line(text(getString(R.string.kids_again, DateUtils.formatDateTime(context, again, DateUtils.FORMAT_SHOW_TIME or day)), 18f, getColor(R.color.cb_text2), maxLines = 2).apply { gravity = Gravity.CENTER }, 12)
    line(text(getString(R.string.kids_ask), 14f, getColor(R.color.cb_text2), maxLines = 2).apply { gravity = Gravity.CENTER }, 40)

    fun button(label: String, done: () -> Unit) = text(label, 15f, getColor(R.color.cb_text), weight = 600).apply {
        background = CorePlate.button(context)
        setTextColor(CorePlate.buttonText(context))
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(12), dp(18), dp(12))
        isFocusable = true
        isClickable = true
        setOnClickListener { askPin(message = getString(R.string.kids_pin)) { done(); hideKidsLock(); KidsLimits.start(applicationContext) } }
    }
    val buttons = listOf(15, 30, 60).map { m -> button(getString(R.string.kids_more, kidsTime(m))) { KidsLimits.more(applicationContext, m * 60_000L) } } +
        button(getString(R.string.kids_rest)) { KidsLimits.more(applicationContext, null) } +
        button(getString(R.string.kids_settings)) { AppLock.unlocked = true }
    // Two rows: five buttons in German do not fit one.
    for (row in listOf(buttons.take(3), buttons.drop(3))) line(LinearLayout(context).apply {
        row.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = dp(10) }) }
    }, 12)
    buttons.first().isFocusedByDefault = true
}
