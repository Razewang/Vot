package si.tianze.dotvoice

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

internal class OrbMotion {
    private var breathPhase = 0f
    var breathScale = 1f
        private set
    private var micEnergy = 0f
    val orbScale get() = breathScale + 0.13f * micEnergy
    var flutterPhase = 0f
        private set
    var ribbonPhase = 0f
        private set
    var replyEnergy = 0f
        private set
    var activity = 0f
        private set
    var quiet = 0f
        private set
    var error = 0f
        private set

    fun advance(dtMs: Float, nowMs: Long, levels: VoiceLevels, phase: CallPhase, muted: Boolean, animate: Boolean) {
        val drive = when (phase) {
            CallPhase.AUTHORIZING, CallPhase.JOINING, CallPhase.WAITING_FOR_BRIDGE, CallPhase.CONNECTING -> 1f
            CallPhase.LISTENING, CallPhase.SPEAKING -> 0.45f
            else -> 0f
        }
        val fade = if (animate) 1f - exp(-dtMs / 300f) else 1f
        activity += (drive - activity) * fade
        quiet += ((if (muted) 1f else 0f) - quiet) * fade
        error += ((if (phase == CallPhase.ERROR) 1f else 0f) - error) * fade
        if (animate) {
            // Mic energy changes the whole globe, never either ribbon's shape or phase.
            val mic = if (phase.inConversation && !muted)
                freshLevel(levels.microphone, levels.microphoneAtMs, nowMs, levels.freshnessMs) else 0f
            micEnergy = follow(micEnergy, mic, dtMs, 78f, if (muted) 75f else 245f)
            val reply = if (phase.inConversation) freshLevel(levels.reply, levels.replyAtMs, nowMs, levels.freshnessMs) else 0f
            replyEnergy = follow(replyEnergy, reply, dtMs, 48f, 245f)
            breathPhase = (breathPhase + TURN * dtMs / 4400f) % TURN
            val inhale = sin(breathPhase) + 0.10f * sin(2f * breathPhase)
            breathScale = 1f + 0.027f * inhale * (1f - 0.7f * replyEnergy)
            ribbonPhase = (ribbonPhase + dtMs * (0.00032f + 0.00022f * activity + 0.0038f * replyEnergy)) % TURN
            flutterPhase = (flutterPhase + dtMs * (0.00083f + 0.00068f * replyEnergy)) % TURN
        } else {
            micEnergy = 0f
            breathScale = 1f
            replyEnergy = 0f
        }
    }

    private fun freshLevel(level: Float, sampledAt: Long, now: Long, freshnessMs: Long): Float =
        if (sampledAt > 0L && now - sampledAt in 0L..freshnessMs) ((level - 0.07f) / 0.93f).coerceIn(0f, 1f) else 0f

    private fun follow(current: Float, target: Float, dt: Float, attack: Float, release: Float): Float {
        val response = if (target > current) attack else release
        return current + (target - current) * (1f - exp(-dt / response))
    }

    private companion object {
        val TURN = (2 * PI).toFloat()
    }
}
