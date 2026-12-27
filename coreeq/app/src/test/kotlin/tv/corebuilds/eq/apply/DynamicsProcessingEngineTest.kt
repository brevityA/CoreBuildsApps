package tv.corebuilds.eq.apply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import tv.corebuilds.eq.ui.screens.ScreenSeed

/**
 * The 25-band engine against Android's own DynamicsProcessing code. Up to
 * 1.14.0 the read-back check refused Android's default for an unused stage
 * ("not in use, enabled"), so the engine could not start and Equalizer's few
 * bands were used instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], shadows = [ControlledEffect::class, PlainDynamics::class])
class DynamicsProcessingEngineTest {
    @Test fun `the engine accepts its own configuration and leaves the other stages off`() {
        val applied = DynamicsProcessingEngine.create(0, ScreenSeed.livingRoom())
        try {
            assertEquals(DpBandLayout.specs().size, applied.bandGainsDb.size)
            assertTrue(applied.effect.enabled)
            for (channel in 0 until applied.effect.channelCount) {
                val mbc = applied.effect.getMbcByChannelIndex(channel)
                val postEq = applied.effect.getPostEqByChannelIndex(channel)
                assertFalse(mbc.isInUse && mbc.isEnabled)
                assertFalse(postEq.isInUse && postEq.isEnabled)
            }
        } finally {
            applied.effect.release()
        }
    }
}

@Implements(android.media.audiofx.DynamicsProcessing::class)
class PlainDynamics : ControlledEffect()
