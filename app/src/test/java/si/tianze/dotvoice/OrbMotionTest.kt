package si.tianze.dotvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbMotionTest {
    @Test
    fun replyEndingFadesItsRibbonWhileSilentListeningKeepsMoving() {
        val motion = OrbMotion()
        var now = 1000L
        repeat(90) {
            now += 16
            motion.advance(16f, now, VoiceLevels(reply = 1f, replyAtMs = now), CallPhase.SPEAKING, false, true)
        }
        val lastAngle = motion.ribbonPhase
        motion.advance(16f, now + 16, VoiceLevels(), CallPhase.LISTENING, false, true)
        assertTrue(motion.replyEnergy in 0.90f..0.99f)
        assertTrue(motion.ribbonPhase > lastAngle)
        repeat(180) {
            now += 16
            motion.advance(16f, now + 16, VoiceLevels(), CallPhase.LISTENING, false, true)
        }
        assertTrue(motion.replyEnergy < 0.002f)
        val silentAngle = motion.ribbonPhase
        motion.advance(16f, now + 32, VoiceLevels(), CallPhase.LISTENING, false, true)
        assertTrue(motion.ribbonPhase > silentAngle)
    }

    @Test
    fun missingFinalPcmBufferDecaysEvenWhenTheOtherChannelIsFresh() {
        val motion = OrbMotion()
        val levels = VoiceLevels(reply = 1f, replyAtMs = 1000L)
        repeat(8) { motion.advance(16f, 1000L + it * 16, levels, CallPhase.SPEAKING, true, true) }
        assertTrue(motion.replyEnergy > 0.8f)
        repeat(80) {
            val now = 1128L + it * 16
            motion.advance(16f, now, levels.copy(microphone = 1f, microphoneAtMs = now), CallPhase.SPEAKING, true, true)
        }
        assertTrue(motion.replyEnergy < 0.06f)
    }

    @Test
    fun microphoneScalesTheWholeOrbWithoutChangingBreathingOrEitherRibbon() {
        val mic = OrbMotion()
        val silence = OrbMotion()
        val reply = OrbMotion()
        val both = OrbMotion()
        repeat(70) {
            val now = 1000L + 16L * it
            val levels = VoiceLevels(0.78f, 0.86f, now, now)
            mic.advance(16f, now, levels.copy(reply = 0f), CallPhase.LISTENING, false, true)
            silence.advance(16f, now, VoiceLevels(), CallPhase.LISTENING, false, true)
            reply.advance(16f, now, levels.copy(microphone = 0f), CallPhase.LISTENING, false, true)
            both.advance(16f, now, levels, if (it % 2 == 0) CallPhase.LISTENING else CallPhase.SPEAKING, false, true)
        }
        assertTrue(both.replyEnergy > 0.8f)
        assertEquals(0f, mic.replyEnergy, 0f)
        assertEquals(silence.breathScale, mic.breathScale, 0f)
        assertTrue(mic.orbScale > silence.orbScale + 0.08f)
        assertTrue(both.orbScale > reply.orbScale + 0.08f)
        assertTrue(mic.orbScale <= mic.breathScale + 0.13f)
        assertEquals(silence.ribbonPhase, mic.ribbonPhase, 0f)
        assertEquals(silence.flutterPhase, mic.flutterPhase, 0f)
        assertEquals(reply.replyEnergy, both.replyEnergy, 0f)
        assertEquals(reply.breathScale, both.breathScale, 0f)
        assertEquals(reply.flutterPhase, both.flutterPhase, 0f)
        assertEquals(reply.ribbonPhase, both.ribbonPhase, 0f)
    }

    @Test fun idleBreathingIsSubtleContinuousAndPeriodic() {
        val motion = OrbMotion()
        var smallest = 1f
        var largest = 1f
        repeat(220) {
            val previous = motion.breathScale
            motion.advance(20f, it * 20L, VoiceLevels(), CallPhase.IDLE, false, true)
            assertEquals(previous, motion.breathScale, 0.0011f)
            smallest = minOf(smallest, motion.breathScale)
            largest = maxOf(largest, motion.breathScale)
        }
        assertTrue(smallest in 0.970f..0.980f && largest in 1.020f..1.030f)
        assertEquals(1f, motion.breathScale, 0.0001f)
    }

    @Test
    fun muteReturnsToTheBreathingSizeEvenWithLoudFreshSamples() {
        val motion = OrbMotion()
        repeat(60) {
            val now = 2000L + it * 16
            motion.advance(16f, now, VoiceLevels(microphone = 1f, microphoneAtMs = now),
                CallPhase.LISTENING, it >= 20, true)
            if (it == 19) assertTrue(motion.orbScale > motion.breathScale + 0.11f)
        }
        assertEquals(motion.breathScale, motion.orbScale, 0.001f)
    }

    @Test
    fun mutedMicAndStaleMicBothLeaveTheReplyRibbonActive() {
        val motion = OrbMotion()
        repeat(40) {
            val now = 4000L + it * 16
            val muted = it < 20
            val levels = VoiceLevels(1f, 1f, if (muted) now else now - 250, now)
            motion.advance(16f, now, levels, CallPhase.LISTENING, muted, true)
        }
        assertTrue(motion.replyEnergy > 0.99f)
        assertEquals(motion.breathScale, motion.orbScale, 0f)
    }

    @Test
    fun reducedMotionKeepsAStillPoseDuringSpeech() {
        val motion = OrbMotion()
        motion.advance(16f, 1000L, VoiceLevels(1f, 1f, 1000L, 1000L), CallPhase.SPEAKING, false, false)
        assertEquals(1f, motion.orbScale, 0f)
        assertEquals(1f, motion.breathScale, 0f)
        assertEquals(0f, motion.flutterPhase, 0f)
        assertEquals(0f, motion.ribbonPhase, 0f)
        assertEquals(0f, motion.replyEnergy, 0f)
    }
}
