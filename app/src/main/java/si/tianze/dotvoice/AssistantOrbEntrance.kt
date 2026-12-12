package si.tianze.dotvoice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Extra motion for a visible assistant session, layered over the live audio pose. */
internal class AssistantOrbEntrance(initialPhase: CallPhase, startingCall: Boolean) {
    private var phase = initialPhase
    private var waiting = initialPhase.isConnecting || (startingCall && !initialPhase.inConversation)
    private var riseMs = 0f
    private var confirmMs = CONFIRM_MS
    private var drive = 0f
    private var wave = 0f
    private var spin = 0f

    var opacity = 0f
        private set
    var offsetY = 0.18f // Fraction of view height (the orb's view is square).
        private set
    var scaleX = 0.73f
        private set
    var scaleY = 0.73f
        private set
    var rippleX = 0f
        private set
    var rippleY = 0f
        private set
    var ribbonYawDegrees = REVEAL_YAW
        private set
    var ribbonLag = 0f // In the renderer's 100-unit sphere coordinates.
        private set
    var readyLight = 0f
        private set
    var readyRingScale = 1f
        private set

    fun updatePhase(next: CallPhase) {
        if (phase == next) return
        phase = next
        when {
            next.isConnecting -> {
                waiting = true
                confirmMs = CONFIRM_MS
            }
            next.inConversation -> {
                if (waiting) confirmMs = 0f
                waiting = false
            }
            else -> {
                waiting = false
                confirmMs = CONFIRM_MS
            }
        }
    }

    fun advance(dtMs: Float) {
        if (riseMs == RISE_MS && !waiting && drive == 0f && confirmMs == CONFIRM_MS && readyLight == 0f) return
        riseMs = (riseMs + dtMs).coerceAtMost(RISE_MS)
        confirmMs = (confirmMs + dtMs).coerceAtMost(CONFIRM_MS)
        val oldDrive = drive
        val target = if (waiting) 1f else 0f
        val responseMs = if (waiting) 115f else 80f
        drive += (target - drive) * (1f - exp(-dtMs / responseMs))
        if (!waiting && drive < 0.001f) drive = 0f
        // Brake in place. Keeping the accumulated angle avoids rewinding the
        // ribbon when a greeting starts halfway through a turn.
        spin = (spin + (oldDrive + drive) * 0.5f * dtMs * 0.26f) % 360f
        wave = (wave + dtMs * (0.004f + drive * 0.002f)) % (2f * PI.toFloat())

        val left = 1f - riseMs / RISE_MS
        val travel = left * left * left
        val impulse = sin(PI.toFloat() * left * left).let { it * it }
        val confirm = confirmMs / CONFIRM_MS
        readyLight = if (confirm < 1f) sin(PI.toFloat() * confirm).let { it * it } else 0f
        readyRingScale = 1f - 0.085f * (1f - confirm) * (1f - confirm)

        val stretch = 1f + 0.18f * impulse + drive * (0.035f + 0.045f * sin(wave)) - 0.065f * readyLight
        val zoom = 1f - 0.27f * travel
        scaleX = zoom / stretch
        scaleY = zoom * stretch
        offsetY = 0.18f * travel - drive * (0.018f + 0.007f * sin(wave)) + 0.009f * readyLight
        opacity = (riseMs / 140f).coerceAtMost(1f)
        val ripple = 0.85f * impulse + 0.72f * drive
        rippleX = ripple * cos(wave)
        rippleY = ripple * sin(wave)
        // Keep the three-quarter view visible through the fade, then unfold it.
        ribbonYawDegrees = spin + REVEAL_YAW * left * left * (3f - 2f * left)
        ribbonLag = 13f * impulse + drive * (3f + 3f * sin(wave)) - 4f * readyLight
    }

    private companion object {
        const val REVEAL_YAW = -76f
        const val RISE_MS = 450f
        const val CONFIRM_MS = 380f
    }
}
