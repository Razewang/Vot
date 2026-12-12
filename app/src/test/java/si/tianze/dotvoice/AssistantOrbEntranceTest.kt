package si.tianze.dotvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantOrbEntranceTest {
    @Test
    fun connectingKeepsMovingAfterTheRiseAndReadySettlesAtTheCenter() {
        val entry = AssistantOrbEntrance(CallPhase.IDLE, startingCall = true)
        entry.updatePhase(CallPhase.AUTHORIZING)
        repeat(8) { entry.advance(16f) }
        assertTrue(entry.scaleY > entry.scaleX)
        assertTrue(entry.ribbonLag > 0f)
        entry.updatePhase(CallPhase.WAITING_FOR_BRIDGE)
        repeat(180) { entry.advance(16f) }
        val before = entry.ribbonYawDegrees
        entry.advance(16f)
        assertTrue(forwardDegrees(before, entry.ribbonYawDegrees) in 2f..6f)
        assertEquals(0f, entry.readyLight, 0f)

        entry.updatePhase(CallPhase.LISTENING)
        val atReady = entry.ribbonYawDegrees
        entry.advance(16f)
        assertTrue(forwardDegrees(atReady, entry.ribbonYawDegrees) in 1f..5f)
        repeat(9) { entry.advance(16f) }
        assertTrue(entry.readyLight > 0.80f)
        repeat(70) { entry.advance(16f) }
        assertAtRest(entry)
        val stopped = entry.ribbonYawDegrees
        entry.updatePhase(CallPhase.SPEAKING)
        entry.advance(16f)
        assertEquals(stopped, entry.ribbonYawDegrees, 0f)
        assertAtRest(entry)
    }

    @Test
    fun greetingCanStartDuringConfirmationWithoutResettingTheRibbon() {
        val entry = AssistantOrbEntrance(CallPhase.CONNECTING, startingCall = false)
        val audio = OrbMotion()
        repeat(5) { entry.advance(16f) }
        val before = entry.ribbonYawDegrees
        entry.updatePhase(CallPhase.SPEAKING)
        assertEquals(before, entry.ribbonYawDegrees, 0f)
        repeat(8) {
            val now = 1200L + it * 16L
            audio.advance(16f, now, VoiceLevels(reply = 0.9f, replyAtMs = now), CallPhase.SPEAKING, false, true)
            entry.advance(16f)
        }
        assertTrue(entry.readyLight > 0.65f && audio.replyEnergy > 0.75f)
        assertTrue(audio.ribbonPhase > 0f)
        entry.updatePhase(CallPhase.LISTENING)
        repeat(25) { entry.advance(16f) }
        assertEquals(0f, entry.readyLight, 0f)
    }

    @Test
    fun cancelledStartupNeverAcknowledgesAndRetryCanSucceed() {
        val entry = AssistantOrbEntrance(CallPhase.IDLE, startingCall = true)
        entry.updatePhase(CallPhase.CONNECTING)
        repeat(35) { entry.advance(16f) }
        entry.updatePhase(CallPhase.ERROR)
        repeat(75) {
            entry.advance(16f)
            assertEquals(0f, entry.readyLight, 0f)
        }
        assertAtRest(entry)
        entry.updatePhase(CallPhase.AUTHORIZING)
        repeat(4) { entry.advance(16f) }
        entry.updatePhase(CallPhase.LISTENING)
        entry.advance(32f)
        assertTrue(entry.readyLight > 0f)
        entry.updatePhase(CallPhase.STOPPING)
        entry.advance(16f)
        assertEquals(0f, entry.readyLight, 0f)
    }

    @Test
    fun reopeningAnExistingCallOrOpeningSetupOnlyPlaysTheReveal() {
        for (phase in listOf(CallPhase.IDLE, CallPhase.SPEAKING)) {
            val entry = AssistantOrbEntrance(phase, startingCall = false)
            repeat(40) {
                entry.advance(16f)
                assertEquals(0f, entry.readyLight, 0f)
            }
            assertAtRest(entry)
            assertEquals(0f, entry.ribbonYawDegrees, 0f)
        }
    }

    private fun assertAtRest(entry: AssistantOrbEntrance) {
        assertEquals(1f, entry.opacity, 0f)
        assertEquals(0f, entry.offsetY, 0f)
        assertEquals(1f, entry.scaleX, 0f)
        assertEquals(1f, entry.scaleY, 0f)
        assertEquals(0f, entry.ribbonLag, 0f)
        assertEquals(0f, entry.rippleX, 0f)
        assertEquals(0f, entry.rippleY, 0f)
        assertEquals(0f, entry.readyLight, 0f)
    }

    private fun forwardDegrees(from: Float, to: Float) = (to - from + 360f) % 360f
}
