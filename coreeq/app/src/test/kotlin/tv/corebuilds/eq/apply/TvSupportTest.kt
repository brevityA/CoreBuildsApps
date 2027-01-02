package tv.corebuilds.eq.apply

import org.junit.Assert.assertEquals
import org.junit.Test

/** The band count shown is the engine Core EQ would use, not always the fallback's. */
class TvSupportTest {
    private fun probe(dp: Boolean, eq: Boolean) = ProbeVerdict(
        session0Supported = dp || eq, sessionBroadcastSupported = false, dynamicsProcessingSupported = dp,
        platformEqualizerSupported = eq, bandCount = 5, bandCentresHz = emptyList(), minMillibel = -1500,
        maxMillibel = 1500, recommendedRung = LadderRung.GLOBAL_MIX
    )

    @Test fun `the fine engine wins, then the fallback, then nothing is claimed`() {
        assertEquals(25, TvSupport.of(probe(dp = true, eq = true)).bands)
        assertEquals(5, TvSupport.of(probe(dp = false, eq = true)).bands)
        assertEquals(TvSupport(engine = null, bands = 0, allApps = false), TvSupport.of(probe(dp = false, eq = false)))
    }
}
