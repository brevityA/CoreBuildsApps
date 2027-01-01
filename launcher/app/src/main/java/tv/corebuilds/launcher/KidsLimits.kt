package tv.corebuilds.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * A day's TV time and a bedtime, for the whole TV or for one profile. Five minutes before the end
 * Core says so; then Home is locked until the PIN lock's PIN gives more time, or the time comes round.
 *
 * Time is counted in Core's process only, while the TV is awake and no screensaver runs. Core Keys,
 * which Android keeps running under any app, asks [tick] every [TICK_MS] and so keeps the count
 * going, and leaves an open app when time is up. Without Core Keys the count runs while Android
 * keeps Core alive, and only Home is locked.
 *
 * It is a limit for a child, not a safe: the TV's own settings stay open, so nobody can be shut out
 * of the TV. Without a PIN there is no limit.
 */
internal object KidsLimits {
    const val FILE = "kids"
    /** In the bridge's file: Core Keys asks for the time only while this is on. */
    const val KEY_ON = "kids_on"
    const val TICK_MS = 30_000L
    const val WARN_MS = 5 * 60_000L
    const val LAST_MS = 60_000L
    /** Two looks further apart than this had Core stopped or the TV asleep between them: not counted. */
    private const val GAP_MS = 150_000L
    /** Whoever uses the TV, when there are no profiles; also what a profile with no limits of its own gets. */
    const val EVERYONE = "tv"
    val DAILY = listOf(0, 30, 45, 60, 90, 120, 150, 180, 240, 300)

    data class Rule(val minutes: Int = 0, val bedtime: Boolean = false, val from: Int = 20, val to: Int = 7) {
        val on get() = minutes > 0 || bedtime && from != to
        fun stored() = "$minutes;$bedtime;$from;$to"

        companion object {
            fun parse(stored: String?): Rule? {
                val p = stored?.split(';')?.takeIf { it.size == 4 } ?: return null
                return Rule(p[0].toIntOrNull()?.takeIf { it in DAILY } ?: 0, p[1].toBoolean(),
                    p[2].toIntOrNull()?.takeIf { it in 0..23 } ?: 20, p[3].toIntOrNull()?.takeIf { it in 0..23 } ?: 7)
            }
        }
    }

    enum class Why { LIMIT, BEDTIME }

    /** [leftMs]: time until the lock, null with no limit; [why]: locked now, and for what; [again]: when TV time starts again. */
    data class State(val leftMs: Long? = null, val why: Why? = null, val again: Long = 0L)

    /** What one day holds. [openUntil]: a parent gave time up to then, whatever else says. */
    internal data class Day(val day: Long, val usedMs: Long = 0L, val openUntil: Long = 0L) {
        fun stored() = "$day;$usedMs;$openUntil"

        /** This day's count at [today]; a clock set back does not start it again, one far ahead that was put right does. */
        fun at(today: Long) = if (today > day || day > today + 1) Day(today, 0L, openUntil) else this

        companion object {
            fun parse(stored: String?, today: Long): Day {
                val p = stored?.split(';')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 3 } ?: return Day(today)
                return Day(p[0], p[1].coerceAtLeast(0L), p[2]).at(today)
            }
        }
    }

    internal fun state(rule: Rule, day: Day, now: Long, zone: ZoneId = ZoneId.systemDefault()): State {
        if (!rule.on) return State()
        val at = Instant.ofEpochMilli(now).atZone(zone)
        fun hour(date: LocalDate, h: Int) = date.atTime(LocalTime.of(h, 0)).atZone(zone).toInstant().toEpochMilli()
        val today = at.toLocalDate()
        /** When the bedtime under way at [t] ends; null outside bedtime. */
        fun bedEnd(t: Long): Long? {
            if (!rule.bedtime || rule.from == rule.to) return null
            val d = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
            // Last night's, or tonight's: most bedtimes run over midnight.
            return listOf(d.minusDays(1), d).firstNotNullOfOrNull { start ->
                val end = hour(if (rule.to > rule.from) start else start.plusDays(1), rule.to)
                end.takeIf { t >= hour(start, rule.from) && t < end }
            }
        }
        val bed = bedEnd(now)
        val spare = if (rule.minutes > 0) rule.minutes * 60_000L - day.usedMs else null
        val toBed = if (!rule.bedtime || rule.from == rule.to) null else if (bed != null) 0L
            else hour(today, rule.from).let { if (it > now) it else hour(today.plusDays(1), rule.from) } - now
        val left = maxOf(listOfNotNull(spare, toBed).min(), day.openUntil - now)
        if (left > 0) return State(left)
        val spent = spare != null && spare <= 0
        // With today's time used up, the morning bedtime ends in is no use until a new day.
        val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val again = if (spent && (bed == null || bed < midnight)) bedEnd(midnight) ?: midnight else bed ?: midnight
        return State(0L, if (bed != null) Why.BEDTIME else Why.LIMIT, again)
    }

    // ---------------------------------------------------------------- kept on the TV

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Whose limits count now. */
    fun who(c: Context): String = Profiles.active(c)?.id ?: EVERYONE

    fun rule(c: Context, who: String = who(c)): Rule = Rule.parse(prefs(c).getString("rule:$who", null))
        ?: Rule.parse(prefs(c).getString("rule:$EVERYONE", null)) ?: Rule()

    fun setRule(c: Context, who: String, rule: Rule) { prefs(c).edit().putString("rule:$who", rule.stored()).apply(); start(c) }

    /** There is a PIN to end it with, and something to keep to. */
    fun on(c: Context) = AppLock.hasPin(c) && rule(c).on

    private fun today(now: Long) = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
    private fun day(c: Context, who: String, now: Long) = prefs(c).let { p ->
        // A profile's first day goes on from the TV's: adding one gives no fresh time.
        Day.parse(p.getString("day:$who", null) ?: p.getString("day:$EVERYONE", null), today(now))
    }
    private fun save(c: Context, who: String, d: Day) = prefs(c).edit().putString("day:$who", d.stored()).apply()

    fun usedMs(c: Context, who: String, now: Long = System.currentTimeMillis()) = synchronized(this) { day(c, who, now).usedMs }

    fun now(c: Context, now: Long = System.currentTimeMillis()): State =
        if (!on(c)) State() else synchronized(this) { who(c).let { state(rule(c, it), day(c, it, now), now) } }

    /** [ms] more from now, also during bedtime; null: until TV time would start again anyway. */
    fun more(c: Context, ms: Long?, now: Long = System.currentTimeMillis()) {
        synchronized(this) {
            val who = who(c)
            val d = day(c, who, now)
            val until = if (ms != null) now + ms else state(rule(c, who), d.copy(openUntil = 0L), now).again
            save(c, who, d.copy(openUntil = until))
        }
        start(c)
    }

    fun startAgain(c: Context, who: String, now: Long = System.currentTimeMillis()) {
        synchronized(this) { save(c, who, Day(today(now))) }
        start(c)
    }

    // ---------------------------------------------------------------- the count

    private val main = Handler(Looper.getMainLooper())
    private var lastAt = 0L
    private var toldLeft = Long.MAX_VALUE
    private var listening = false
    @Volatile private var dreaming = false

    /** Home, while it is in front: shows or takes away the lock. On the main thread. */
    @Volatile var onState: ((State) -> Unit)? = null

    /** Which warning falls between two looks: [WARN_MS], [LAST_MS] or none (0). */
    fun warning(before: Long, left: Long): Long = when {
        left <= 0 -> 0L
        left <= LAST_MS && before > LAST_MS -> LAST_MS
        left in LAST_MS + 1..WARN_MS && before > WARN_MS -> WARN_MS
        else -> 0L
    }

    fun warningText(c: Context, left: Long): String = c.getString(R.string.kids_left, kidsTime(((left + 59_999L) / 60_000L).toInt().coerceAtLeast(1)))

    /** Counts the time since the last look and says what is left. From any thread. */
    fun tick(context: Context, now: Long = System.currentTimeMillis()): State {
        val c = context.applicationContext
        if (!on(c)) return State().also { lastAt = 0L; tell(c, it) }
        val s = synchronized(this) {
            val who = who(c)
            val rule = rule(c, who)
            var d = day(c, who, now)
            // Core may have been started again since: the last look is kept with the count.
            val before = if (lastAt > 0) lastAt else prefs(c).getLong("at", 0L)
            val gone = now - before
            if (gone in 1..GAP_MS && watching(c) && state(rule, d, now).why == null) d = d.copy(usedMs = d.usedMs + gone)
            lastAt = now
            prefs(c).edit().putString("day:$who", d.stored()).putLong("at", now).apply()
            state(rule, d, now)
        }
        tell(c, s)
        return s
    }

    private fun tell(c: Context, s: State) {
        val left = s.leftMs ?: Long.MAX_VALUE
        val warn = warning(toldLeft, left)
        toldLeft = left
        main.post {
            // Over an app Core Keys says it.
            if (warn > 0 && (LauncherActivity.inFront || !Bridge.keysOn(c))) Notice.show(c, warningText(c, left), long = true)
            onState?.invoke(s)
        }
    }

    /** Awake, and not showing a screensaver. */
    private fun watching(c: Context) = !dreaming && c.getSystemService(PowerManager::class.java)?.isInteractive == true

    private val dream = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { dreaming = intent.action == Intent.ACTION_DREAMING_STARTED }
    }

    /** Begins, or ends, the count: when Home opens and whenever a limit, the PIN or the profile changes. */
    fun start(context: Context) {
        val c = context.applicationContext
        val on = on(c)
        c.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE).let { if (it.getBoolean(KEY_ON, false) != on) it.edit().putBoolean(KEY_ON, on).apply() }
        if (on && !listening) {
            listening = true
            val f = IntentFilter(Intent.ACTION_DREAMING_STARTED).apply { addAction(Intent.ACTION_DREAMING_STOPPED) }
            // Sent only by the system.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) c.registerReceiver(dream, f, Context.RECEIVER_NOT_EXPORTED) else c.registerReceiver(dream, f)
        }
        main.removeCallbacksAndMessages(this)
        val s = tick(c)
        if (on) main.postAtTime({ start(c) }, this, android.os.SystemClock.uptimeMillis() + next(s))
    }

    /** When to look again: every half minute, or the moment the time is up or comes back. */
    fun next(s: State, now: Long = System.currentTimeMillis()): Long =
        minOf(TICK_MS, if (s.why != null) s.again - now else s.leftMs ?: TICK_MS).coerceAtLeast(500L)

    internal fun forgetForTest() { lastAt = 0L; toldLeft = Long.MAX_VALUE; main.removeCallbacksAndMessages(this) }
}
