package si.tianze.dotvoice

import org.junit.Assert.*
import org.junit.Test

class SignalPowerTest {
    private val reader = SignalPower()
    private fun read(time: String, uid: Int = 10535, count: Int = 1, bins: String = "-81.6 -61.9 -59.2") = reader.read("""
        Output thread 0x1, name AudioOut, type 0 (MIXER):
          Standby: no
          Signal power history (resolution: 50.0 ms):
            12-12 11:16:$time.011: [ -100.0 -42.0 -55.0 ] sum(23.0)
          2 Tracks of which $count are active
            326 yes 26057/  $uid 2425 558 A
        Input thread 0x2, name AudioIn, type 3 (RECORD):
          Standby: no
          Signal power history (resolution: 50.0 ms):
            12-12 11:16:$time.045: [  $bins
          1 Tracks of which $count are active
             yes 327 26057/  $uid 2433 560 A
    """.trimIndent().reader().buffered(), 10535)

    @Test fun onlyNewSamplesOfTheMatchingThreadAreUsed() {
        assertTrue(read("10").all(Float::isNaN))
        assertArrayEquals(floatArrayOf(-61.9f, -42f), read("11"), 0.01f)
        assertTrue(read("11").all(Float::isNaN))
        assertTrue(read("12", uid = 12345).all(Float::isNaN))
        assertTrue(read("13", count = 2).all(Float::isNaN))
    }

    @Test fun rejectsIsolatedClicksButPreservesSustainedInputAndOutput() {
        read("10")
        val db = read("11", bins = "-82 -89 -12 -90")
        assertEquals(-82f, db[0], 0f)
        assertEquals(-42f, db[1], 0.001f)
        assertTrue(read("12", bins = "-15")[0].isNaN())
        assertEquals(-31f, read("13", bins = "-80 -29 -31 -32")[0], 0f)
    }

    @Test fun gateAdaptsToSteadyBackgroundAndReopensForLouderSpeech() {
        val gate = MicLevelGate()
        repeat(20) { gate.strength(-58f) }
        assertEquals(0f, gate.strength(-56f))
        assertTrue(gate.strength(-32f) > 0.6f)
        assertTrue(gate.strength(-50f) > 0f)
        assertEquals(0f, gate.strength(-58f))
        assertEquals(0f, gate.strength(-50f))
    }

    @Test fun idleAndInvalidSignalsNeverDriveTheOrb() {
        val gate = MicLevelGate()
        assertEquals(0f, gate.strength(Float.NaN))
        assertEquals(0f, playbackStrength(-122f))
        assertEquals(0f, gate.strength(-90f))
        assertEquals(1f, playbackStrength(-20f))
        assertTrue(gate.strength(-40f) > 0.5f)
    }

    @Test fun diagnosticsBridgeThePollingGapButFadeWhenStopped() {
        val motion = OrbMotion()
        val level = VoiceLevels(1f, 1f, 1000, 1000, systemMeter = true)
        motion.advance(50f, 1200, level, CallPhase.LISTENING, false, true)
        assertTrue(motion.replyEnergy > 0f)
        assertTrue(motion.orbScale > motion.breathScale)
        val output = motion.replyEnergy
        motion.advance(50f, 1250, level, CallPhase.LISTENING, true, true)
        assertTrue(motion.replyEnergy > output)
        repeat(60) { motion.advance(50f, 1500L + 50 * it, level, CallPhase.LISTENING, false, true) }
        assertTrue(motion.replyEnergy < 0.01f)
        assertEquals(motion.breathScale, motion.orbScale, 0.001f)
    }
}
