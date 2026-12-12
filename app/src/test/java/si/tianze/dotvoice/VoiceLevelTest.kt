package si.tianze.dotvoice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLevelTest {
    @Test
    fun silenceIsZeroAndLouderPcmRaisesTheMeter() {
        assertEquals(0f, voiceLevel(pcm(0)), 0f)
        assertTrue(voiceLevel(pcm(1200)) > 0f)
        assertTrue(voiceLevel(pcm(10000)) > voiceLevel(pcm(1200)))
    }

    @Test
    fun measuringASliceLeavesTheAudioBufferUnchanged() {
        val samples = pcm(1200).apply {
            position(2)
            order(ByteOrder.BIG_ENDIAN)
        }
        assertEquals(voiceLevel(pcm(1200)), voiceLevel(samples), 0.0001f)
        assertEquals(2, samples.position())
        assertEquals(ByteOrder.BIG_ENDIAN, samples.order())
    }

    private fun pcm(value: Int): ByteBuffer =
        ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(6) { putShort((if (it % 2 == 0) value else -value).toShort()) }
            flip()
        }
}
