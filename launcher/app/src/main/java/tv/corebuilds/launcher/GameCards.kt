package tv.corebuilds.launcher

import android.content.Context

/** What a home feed says of a game, beyond its title: the two teams, their league, and how it stands. */
internal data class GameInfo(
    val home: String,
    val away: String,
    val league: String? = null,
    val kind: AppFeeds.Kind = AppFeeds.Kind.UPCOMING,
    /** "112 – 104", when the feed's subtitle is a score. */
    val score: String? = null,
    /** One of the user's teams plays. */
    val favourite: Boolean = false,
)

internal object GameCards {
    private const val SOON_MS = 60 * 60_000L
    private val BETWEEN = Regex("\\s+(?:vs?\\.?|at|@)\\s+", RegexOption.IGNORE_CASE)
    /** "112 – 104" or "MINN 3 – 17 UCF"; the numbers are the score. */
    private val SCORE = Regex("(?:[\\p{Lu}.&]{1,5}\\s+)?(\\d{1,3})\\s*[-\u2013]\\s*(\\d{1,3})(?:\\s+[\\p{Lu}.&]{1,5})?")

    /**
     * The two teams in the order the title has them, which is the order its score is in: "Celtics at Heat" is
     * Celtics first though Heat are at home. From the feed's own columns when the title does not name both.
     */
    fun teams(home: String?, away: String?, title: String): Pair<String, String>? {
        if (home != null && away != null) {
            val at = LiveTv.fold(title).let { t -> t.indexOf(LiveTv.fold(home)) to t.indexOf(LiveTv.fold(away)) }
            if (at.first >= 0 && at.second >= 0) return if (at.second < at.first) away to home else home to away
            // Titles often shorten the names: "Suns at Warriors" for Phoenix Suns and Golden State Warriors.
            val first = title.split(BETWEEN).takeIf { it.size == 2 }?.first()?.let(LiveTv::fold).orEmpty()
            fun short(name: String) = first.isNotEmpty() && " ${LiveTv.fold(name)} ".contains(" $first ")
            return if (short(away) && !short(home)) away to home else home to away
        }
        val sides = title.split(BETWEEN)
        return if (sides.size == 2 && sides.all { it.isNotBlank() }) sides[0].trim() to sides[1].trim() else null
    }

    /** The score in a subtitle, when one of its parts is just that: "NCAAF · MINN 3 – 17 UCF · 4TH" has one, "Week 3-4 preview" and "2:50 - 4TH" do not. */
    fun score(subtitle: String?): String? = subtitle?.split("\u00B7")?.firstNotNullOfOrNull { SCORE.matchEntire(it.trim()) }?.let { "${it.groupValues[1]}\u2013${it.groupValues[2]}" }

    /** A subtitle for a game that has not started, without the "0 - 0" some feeds give it. Null when that was all it said. */
    fun unplayed(subtitle: String): String? = subtitle.split("\u00B7").map { it.trim() }.filterNot { SCORE.matches(it) }.joinToString(" \u00B7 ").ifEmpty { null }

    /** A subtitle's parts with no digits in them, its league say, without the score or the clock. Null when there are none. */
    fun unscored(subtitle: String): String? = subtitle.split("\u00B7").map { it.trim() }.filter { it.isNotEmpty() && it.none(Char::isDigit) }.joinToString(" \u00B7 ").ifEmpty { null }

    /** Any part with two numbers and a dash between them may tell the result: "Final 88 \u2013 79 (OT)". A time ("2:50 - 4TH") is not one. */
    private val TELLS = Regex("(?<![\\d:/.])\\d{1,3}\\s*[-\u2013\u2014]\\s*\\d{1,3}(?![\\d:/.\\p{L}])")
    private val IN_TITLE = Regex("\\s+\\d{1,3}\\s*[-\u2013\u2014]\\s*\\d{1,3}\\s+")

    /** [item] with no score anywhere Home shows it: its chip, its title and the line under it. For Hide scores. */
    fun withoutScore(item: WatchItem): WatchItem = item.copy(
        title = if (item.startMs > 0) item.title.replace(IN_TITLE, " vs ") else item.title,
        episodeTitle = item.episodeTitle?.split(" \u00B7 ")?.filterNot { TELLS.containsMatchIn(it) }?.joinToString(" \u00B7 ")?.ifEmpty { null },
        game = item.game?.copy(score = null),
    )

    /** A live game from a copy kept earlier: still on, but its score and clock have moved since. Anything else is as it was. */
    fun outdated(item: WatchItem): WatchItem {
        if (!item.live) return item
        val league = item.game?.league
        return withoutScore(item).copy(episodeTitle = item.episodeTitle?.split(" \u00B7 ")?.firstOrNull { it == league })
    }

    /** Happening now: by the feed's word, or because its start has passed since the feed was read. */
    fun live(item: WatchItem, now: Long): Boolean = item.live ||
        item.game?.kind == AppFeeds.Kind.UPCOMING && item.startMs in 1..now && (item.endMs == 0L || now < item.endMs)

    /** The one line a game's card carries besides its teams: LIVE, "In 45 min", "Tomorrow 1:00 AM", Final or Replay. */
    fun status(context: Context, item: WatchItem, now: Long): String {
        val game = item.game ?: return item.badge.orEmpty()
        val word = when {
            live(item, now) -> context.getString(R.string.feed_live)
            game.kind == AppFeeds.Kind.REPLAY -> context.getString(R.string.feed_replay)
            item.startMs > now && item.startMs - now <= SOON_MS -> context.getString(R.string.feed_in_min, ((item.startMs - now + 59_999) / 60_000).toInt())
            item.startMs > now -> AppFeeds.whenText(context, item.startMs, now)
            else -> item.episodeTitle?.substringBefore(" \u00B7 ")?.takeIf { it == context.getString(R.string.feed_final) } ?: context.getString(R.string.feed_ended)
        }
        return listOfNotNull("\u2605".takeIf { game.favourite }, word, game.score.takeIf { game.kind == AppFeeds.Kind.LIVE || game.kind == AppFeeds.Kind.RESULT }).joinToString(" ")
    }

    /** The same game sent twice, as feeds built from two sources do: "Ipswich vs Brentford" beside "Ipswich Town vs Brentford". */
    fun same(a: WatchItem, b: WatchItem): Boolean {
        val x = a.game ?: return false
        val y = b.game ?: return false
        return a.startMs > 0 && a.startMs == b.startMs && x.league == y.league && x.kind == y.kind && begins(x.home, y.home) && begins(x.away, y.away)
    }

    /** The same game from two apps, which may put either team first and differ on the start by some minutes. */
    fun twins(a: WatchItem, b: WatchItem): Boolean {
        if (a.id == b.id && a.packageName == b.packageName) return true
        val x = a.game ?: return false
        val y = b.game ?: return false
        return kotlin.math.abs(a.startMs - b.startMs) < 3 * 60 * 60_000L &&
            (begins(x.home, y.home) && begins(x.away, y.away) || begins(x.home, y.away) && begins(x.away, y.home))
    }

    private fun begins(a: String, b: String): Boolean {
        val p = LiveTv.fold(a); val q = LiveTv.fold(b)
        return p == q || p.startsWith("$q ") || q.startsWith("$p ")
    }

    /** [items] with each game once: the best copy by [rank], in the first one's place. */
    fun <T> once(items: List<T>, of: (T) -> WatchItem): List<T> {
        val out = ArrayList<T>()
        for (item in items) {
            val i = out.indexOfFirst { same(of(it), of(item)) }
            if (i < 0) out += item
            else if (rank(of(item)) > rank(of(out[i]))) out[i] = item
        }
        return out
    }

    /**
     * The first [max] of [items], live ones first and then by start, with each game once however many apps and rows
     * have it: the best copy by [rank] in the first one's place. A live one is never traded for one that is not.
     */
    fun next(items: List<WatchItem>, max: Int): List<WatchItem> {
        val out = ArrayList<WatchItem>()
        for (item in items) {
            val i = out.indexOfFirst { twins(it, item) && !otherLeague(it, item) }
            if (i < 0) { if (out.size < max) out += item }
            else if (out[i].live == item.live && rank(item) > rank(out[i])) out[i] = item
        }
        return out
    }

    /** One app calls its own leagues by one name each, so two names there are two games: the men's and the women's, say. */
    private fun otherLeague(a: WatchItem, b: WatchItem): Boolean {
        val x = a.game?.league ?: return false
        val y = b.game?.league ?: return false
        return a.packageName == b.packageName && x != y
    }

    /** The copy marked as a favourite team's first, then one with a poster, then badges, then names alone. */
    private fun rank(item: WatchItem): Int = (if (item.game?.favourite == true) 4 else 0) + when {
        item.art == null -> 0
        !Matchup.isMatchup(item.art) -> 3
        Matchup.hasBadge(item.art) -> 2
        else -> 1
    }
}

/** Held on a game: its two teams to follow, its league to hide, then the row's and section's settings. */
internal fun LauncherActivity.gamePage(item: WatchItem, row: AppChannel): PanelPage {
    val game = item.game!!
    val pkg = row.packageName
    val teams = FeedFilters.teams(this)
    fun follow(name: String): PanelItem = toggle(getString(R.string.game_follow, name), FeedFilters.isFavourite(name, teams), getString(R.string.game_follow_meta).takeIf { name == game.home }) { on ->
        if (on && teams.size >= FeedFilters.TEAMS_MAX) toast(getString(R.string.game_follow_full, FeedFilters.TEAMS_MAX))
        else {
            // Off takes every name that marked it: "Celtics", typed in settings, follows "Boston Celtics" too.
            FeedFilters.setTeams(this, if (on) teams + name else teams.filterNot { FeedFilters.isFavourite(name, listOf(it)) })
            loadChannels()
            panel.refresh()
        }
    }
    val items = buildList {
        add(follow(game.home))
        add(follow(game.away))
        // The last league stays, as the last kind of card does: with none the row would just disappear.
        val shown = channels.filter { it.packageName == pkg }.flatMap { it.items }.mapNotNullTo(HashSet()) { it.game?.league }
        if (game.league != null && (shown - game.league).isNotEmpty()) add(PanelItem(getString(R.string.game_hide_league, game.league), meta = getString(R.string.game_hide_league_meta)) {
            FeedFilters.setHiddenLeague(this@gamePage, pkg, game.league, true)
            panel.close()
            loadChannels()
            toast(getString(R.string.game_league_hidden, game.league))
        })
        add(hideScoresItem())
        add(PanelItem(getString(R.string.game_more), meta = getString(R.string.game_more_meta), kind = ItemKind.NAV) { panel.push { rowStylePage(RowKind.CHANNELS, row) } })
    }
    return PanelPage(eyebrow = game.league ?: getString(R.string.customise_eyebrow), title = getString(R.string.feed_games), items = items)
}

/** "Hidden leagues", in a feed row's settings once one has been hidden from a game's card. */
internal fun LauncherActivity.hiddenLeaguesItem(pkg: String): PanelItem? {
    val hidden = FeedFilters.hiddenLeagues(this, pkg)
    if (hidden.isEmpty()) return null
    return PanelItem(getString(R.string.feed_hidden_leagues), meta = apps.firstOrNull { it.packageName == pkg }?.label, value = hidden.size.toString(), kind = ItemKind.NAV) {
        // The leagues hidden when the page opened stay listed, so one switched on by mistake can go back.
        panel.push { hiddenLeaguesPage(pkg, hidden.sorted()) }
    }
}

private fun LauncherActivity.hiddenLeaguesPage(pkg: String, leagues: List<String>): PanelPage {
    val hidden = FeedFilters.hiddenLeagues(this, pkg)
    return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = getString(R.string.feed_hidden_leagues), body = getString(R.string.feed_hidden_leagues_body),
        items = leagues.map { name -> toggle(name, name !in hidden) { on ->
            FeedFilters.setHiddenLeague(this, pkg, name, !on)
            loadChannels()
            panel.refresh()
        } })
}
