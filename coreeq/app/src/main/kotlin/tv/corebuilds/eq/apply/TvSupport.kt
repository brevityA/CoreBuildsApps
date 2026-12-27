package tv.corebuilds.eq.apply

import android.content.Context
import tv.corebuilds.eq.export.ProfileStore

/**
 * What this TV lets Core EQ do, for the "What this TV supports" screen.
 *
 * While a correction is attached, that is the answer and nothing is probed:
 * effects of one kind on one session share an engine, so creating a trial
 * effect on the output mix resets the running one to six flat bands. Up to
 * 1.14.0, opening the screen silently switched the correction off that way.
 */
data class TvSupport(
    /** The engine applied right now, or null when nothing is. */
    val engine: String?,
    /** Bands the correction has, or would get; 0 when no effect could be made. */
    val bands: Int,
    /** One effect can cover every app. Known to be true or false only when [engine] is null. */
    val allApps: Boolean
) {
    val working: Boolean get() = engine != null

    companion object {
        /** Off the main thread: probing talks to the audio server. */
        fun read(context: Context, store: ProfileStore): TvSupport {
            val engine = if (EqService.running) store.appliedEngine else null
            val bands = store.runtimeBands().size
            return if (engine != null) TvSupport(engine, bands, allApps = true) else of(EffectLadder.probe(context))
        }

        fun of(probe: ProbeVerdict) = TvSupport(
            engine = null,
            bands = when {
                probe.dynamicsProcessingSupported -> DpBandLayout.specs().size
                probe.platformEqualizerSupported -> probe.bandCount
                else -> 0
            },
            allApps = probe.session0Supported
        )
    }
}
