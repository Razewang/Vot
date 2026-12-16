package si.tianze.dotvoice

import android.app.KeyguardManager
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// The system hides the assistant session when the next task comes forward.
// Keep the bounded hand-off in the application process, independent of that window.
internal object OfficialCall {
    private const val TAG = "DotDial"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val current = MutableStateFlow(CallUiState())
    val state = current.asStateFlow()
    private var pending: Job? = null
    private var origin: ReturnPoint? = null
    private var returning: Job? = null
    private var manualRoute = false
    private var controls: DotControls? = null
    private var reopen = false
    private var clicked = false
    private var launchCount = 0

    // HyperOS can silently refuse to open even the assistant's own activity.
    fun checkLaunch(app: Context) {
        val count = launchCount
        scope.launch {
            delay(2_200)
            if (count == launchCount && app.unlocked() && !current.value.active) {
                Toast.makeText(app, appText(R.string.background_failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun Context.unlocked() = getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun start(context: Activity, fromAssistant: Boolean,
              origin: ReturnPoint? = ReturnPoint(context.packageName, context.taskId)) {
        val app = context.applicationContext
        if (!app.unlocked() || current.value.active || CallService.state.value.active) return
        launchCount++
        manualRoute = false
        this.origin = origin?.takeIf { CallSettings.autoReturnEnabled(app) && DotCallListener.connected.value }
        val target = Intent(Intent.ACTION_VIEW, "https://chatgpt.com/dots".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(CHATGPT)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // A long press always has an assistant UI. The session chooses its style.
        reopen = fromAssistant
        clicked = false
        current.value = CallUiState(CallPhase.CONNECTING, island = if (reopen) IslandStatus.CUSTOM else IslandStatus.OFF)
        Log.i(TAG, "Opening Dot (assistant=$fromAssistant)")
        try {
            CallReturn.launch(context, target, returning = this.origin != null)
        } catch (_: RuntimeException) {
            fail(app, appText(R.string.dot_failed))
            return
        }
        val start = SystemClock.elapsedRealtime()
        pending = scope.launch {
            val attempt = DialAttempt()
            var requestOrb = fromAssistant && !CallSettings.officialIslandEnabled(app)
            while (true) {
                delay(200)
                val elapsed = SystemClock.elapsedRealtime() - start
                if (!app.unlocked() || !CallSettings.useOfficial(app)) {
                    clearPending()
                    return@launch
                }
                val service = DotDialService.instance
                if (service == null) {
                    if (elapsed < 2_000) continue
                    fail(app, appText(R.string.manual_call))
                    return@launch
                }
                if (requestOrb) {
                    requestOrb = false
                    DotAssistantService.requestControls()
                }
                val step = try {
                    service.advance(attempt, elapsed)
                } catch (_: RuntimeException) {
                    attempt.issue = DialIssue.INSPECTION
                    DialStep.TIMEOUT
                }
                if (step != DialStep.WAIT) Log.i(TAG, "Step $step after ${elapsed}ms")
                when (step) {
                    DialStep.WAIT, DialStep.TAB -> continue
                    DialStep.CALL -> {
                        clicked = true
                        // Only a matching official notification can confirm the call.
                        delay(if (DotCallListener.connected.value) 8_000 else 800)
                    }
                    DialStep.TIMEOUT -> {
                        Log.i(TAG, "Dial stopped: ${attempt.issue}; ${attempt.summary}")
                        fail(app, appText(attempt.issue.messageId))
                        return@launch
                    }
                    DialStep.CANCEL -> Unit
                }
                clearPending()
                return@launch
            }
        }
    }

    private fun fail(context: Context, message: String) {
        clearPending()
        current.value = CallUiState(CallPhase.ERROR, message = message)
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun clearPending() {
        origin = null
        returning?.cancel()
        returning = null
        pending?.cancel()
        pending = null
        reopen = false
        clicked = false
        current.value = CallUiState()
    }

    fun updateControls(next: DotControls, app: Context) {
        val show = reopen && controls == null
        val previous = origin?.takeIf { clicked && controls == null }
        val speaker = clicked && controls == null && CallSettings.speakerFirstEnabled(app)
        origin = null
        pending?.cancel()
        pending = null
        controls = next
        current.value = CallUiState(CallPhase.LISTENING, muted = next.muted, island = IslandStatus.CUSTOM)
        Log.i(TAG, "Call notification, muted=${next.muted}")
        if (previous != null || speaker) {
            returning = scope.launch {
                if (speaker) SpeakerPreference.applyOnce(app) {
                    !manualRoute && app.unlocked() && current.value.inConversation &&
                        CallSettings.speakerFirstEnabled(app)
                }
                try {
                    if (previous != null) CallReturn.restore(app, previous)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: RuntimeException) {
                    Log.w(TAG, "Unable to restore previous task")
                }
                delay(350)
                if (show && current.value.active && app.unlocked() && !assistantControlsVisible)
                    DotAssistantService.requestControls()
            }
        } else if (show && !assistantControlsVisible) DotAssistantService.requestControls()
    }

    fun removeControls(key: String? = null) {
        val previous = controls ?: return
        if (key != null && key != previous.key) return
        controls = null
        clearPending()
        Log.i(TAG, "Call notification removed")
    }

    fun toggleMute(context: Context) = send(context, controls?.microphone)

    fun changeOutput(): Boolean {
        manualRoute = true
        return runCatching { DotDialService.instance?.changeOutput() == true }.getOrDefault(false)
    }

    fun hangUp(context: Context) {
        if (controls == null && !clicked) clearPending() else send(context, controls?.hangUp)
    }

    private fun send(context: Context, action: PendingIntent?) {
        try {
            if (action != null) {
                action.send()
                return
            }
        } catch (_: PendingIntent.CanceledException) {
            removeControls()
        }
        Toast.makeText(context, appText(R.string.use_chatgpt), Toast.LENGTH_SHORT).show()
    }
}
