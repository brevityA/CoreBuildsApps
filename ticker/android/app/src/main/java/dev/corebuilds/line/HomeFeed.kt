package dev.corebuilds.line

import java.net.URLEncoder
import java.util.Locale

/**
 * The Home feed's one row, "Core Line": which games go in and how each card reads. Pure, so
 * HomeFeedTest checks it without a TV.
 *
 * Live games first, then the next 24 hours, then games that finished in about the last 12
 * hours (started within the last 15). Within each, the viewer's favourite teams lead. At most
 * 20 cards, the launcher's own cap for a feed row.
 */
object HomeFeed {
    /** The feed's name; the launcher heads the row "<app> · [ROW]". */
    const val TITLE = "Core Line"
    const val ROW = "Games"
    const val MAX_CARDS = 20
    const val AHEAD_MS = 24 * 60 * 60_000L
    /** About 12 hours of results: a game is over roughly 3 hours after its start. */
    const val RESULTS_MS = 15 * 60 * 60_000L
    /** Not started 6 hours after its start time is a stale board, not a delay worth showing. */
    private const val STALE_MS = 6 * 60 * 60_000L

    data class Card(
        val id: Long,
        val title: String,
        val subtitle: String,
        val state: String,
        val startMs: Long,
        val category: String,
        val link: String,
    )

    fun cards(games: List<EspnFeed.Game>, config: HomeFeedConfig, now: Long): List<Card> {
        val shown = games.filter { g ->
            g.away != null && g.home != null && when (g.state) {
                EspnFeed.State.LIVE -> true
                EspnFeed.State.UPCOMING -> g.startMs > 0 && g.startMs in (now - STALE_MS)..(now + AHEAD_MS)
                EspnFeed.State.FINAL -> g.startMs > 0 && g.startMs >= now - RESULTS_MS
            }
        }.distinctBy { it.leagueId to it.id }
        val ordered = shown.sortedWith(
            compareBy<EspnFeed.Game> { it.state.ordinal }
                .thenBy { if (favourite(it, config.favorites)) 0 else 1 }
                .thenBy { if (it.state == EspnFeed.State.FINAL) -it.startMs else it.startMs },
        )
        return ordered.take(MAX_CARDS).map { card(it, config) }
    }

    private fun card(g: EspnFeed.Game, config: HomeFeedConfig): Card {
        val away = g.away!!
        val home = g.home!!
        val score = if (g.state != EspnFeed.State.UPCOMING && away.score != null && home.score != null)
            "${away.abbr} ${away.score} – ${home.score} ${home.abbr}" else null
        // Upcoming games show no detail: ESPN writes it in US Eastern time, and the launcher
        // shows the start in the TV's own time from start_time.
        val detail = if (g.state == EspnFeed.State.UPCOMING) null else g.detail.takeIf { it.isNotBlank() }
        val subtitle = listOfNotNull(g.league, score, detail, config.channelFor(g.networks)).joinToString(" · ")
        return Card(
            id = cardId(g),
            title = "${away.name} at ${home.name}",
            subtitle = subtitle,
            state = when (g.state) { EspnFeed.State.LIVE -> "live"; EspnFeed.State.UPCOMING -> "upcoming"; EspnFeed.State.FINAL -> "final" },
            startMs = g.startMs,
            category = g.league,
            link = link(g),
        )
    }

    /** A stable positive id per game, so the launcher keeps focus on a card across reloads. */
    fun cardId(g: EspnFeed.Game): Long = ("${g.leagueId}/${g.id}").hashCode().toLong() and 0x7FFFFFFFL

    /** coreline://game: what the page needs to find the game (lib/home-feed.mjs parseGameLink). */
    fun link(g: EspnFeed.Game): String = "coreline://game?" + listOf(
        "id" to g.id,
        "league" to g.league,
        "away" to g.away?.name.orEmpty(),
        "home" to g.home?.name.orEmpty(),
        "start" to g.startMs.toString(),
    ).joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }

    /** lib/favorites.mjs matchesFavorite: an exact abbreviation, or a whole word of a team's name. */
    fun favourite(g: EspnFeed.Game, favorites: List<String>): Boolean {
        if (favorites.isEmpty()) return false
        val abbrs = listOfNotNull(g.home?.abbr, g.away?.abbr).map { it.uppercase(Locale.ROOT) }
        val names = listOfNotNull(g.home?.name, g.away?.name).map { it.uppercase(Locale.ROOT) }
        return favorites.any { fav ->
            fav in abbrs || names.any { name -> name.split(NON_WORD).contains(fav) }
        }
    }

    private val NON_WORD = Regex("[^A-Z0-9]+")
}
