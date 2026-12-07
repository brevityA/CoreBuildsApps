package tv.corebuilds.launcher

/**
 * The glance line under the clock (Pixel's At a Glance, for a TV): one short
 * line, the most useful thing right now, changing every tick. What is live
 * beats what is new beats what is waiting. Pure: the launcher passes in what
 * it already has, so this reads nothing itself.
 */
internal object Glance {
    data class Inputs(
        /** A Home feed item marked live now: "LIVE · Storm v Broncos". */
        val live: List<String> = emptyList(),
        /** The newest show you have started: "Family Guy · S24 E10". */
        val resume: String? = null,
        /** "Core 0.4.2 is ready" when an update is offered. */
        val update: String? = null,
        /** "21° and rain" from the cached weather. */
        val weather: String? = null,
        /** What is playing through Core Keys, already shown in the top bar, so only as a last resort. */
        val nowPlaying: String? = null,
    )

    /** Every line worth showing now, most useful first. */
    fun lines(i: Inputs): List<String> = buildList {
        i.live.take(2).forEach { add("LIVE  ·  $it") }
        i.update?.let { add(it) }
        i.resume?.let { add("Continue  ·  $it") }
        i.weather?.let { add(it) }
        if (isEmpty()) i.nowPlaying?.let { add(it) }
    }

    /** The line for this [tick]: live lines hold the slot twice as often. */
    fun pick(lines: List<String>, tick: Int): String? {
        if (lines.isEmpty()) return null
        val weighted = lines.flatMap { if (it.startsWith("LIVE")) listOf(it, it) else listOf(it) }
        return weighted[Math.floorMod(tick, weighted.size)]
    }
}
