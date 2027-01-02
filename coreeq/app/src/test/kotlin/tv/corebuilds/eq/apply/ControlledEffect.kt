package tv.corebuilds.eq.apply

import android.media.audiofx.AudioEffect
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioEffect
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Optional

/**
 * Robolectric's effect, except that it has control (Robolectric answers no) and
 * reports two channels. Parameters are stored and read back as Android's own
 * DynamicsProcessing code writes them.
 */
@Implements(AudioEffect::class)
open class ControlledEffect : ShadowAudioEffect() {
    @Suppress("FunctionName")
    @Implementation
    protected fun native_hasControl(): Boolean = true

    override fun getDefaultParameter(parameter: ByteBuffer): Optional<ByteBuffer> {
        val key = parameter.duplicate().order(ByteOrder.nativeOrder())
        val isChannelCount = key.remaining() == 4 && key.getInt(key.position()) == PARAM_GET_CHANNEL_COUNT
        if (!isChannelCount) return Optional.empty()
        val value = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder())
        value.putInt(0, 2)
        return Optional.of(value)
    }

    private companion object {
        /** DynamicsProcessing.PARAM_GET_CHANNEL_COUNT */
        const val PARAM_GET_CHANNEL_COUNT = 0x10
    }
}
