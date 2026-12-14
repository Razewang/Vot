package si.tianze.dotvoice

import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import moe.shizuku.server.IShizukuService

internal object ShizukuAudio {
    private const val KEY = "shizuku_levels"
    private const val REQUEST = 6231
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ready = MutableStateFlow(false)
    private val samples = MutableStateFlow(VoiceLevels())
    val levels = samples.asStateFlow()
    val enabled = MutableStateFlow(false)
    val status = MutableStateFlow(appText(R.string.disabled))
    private var initialized = false
    private var permissionPending = false

    private fun granted() = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        enabled.value = CallSettings.preferences(app).getBoolean(KEY, false)
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { refresh() }
        Shizuku.addRequestPermissionResultListener { request, result ->
            if (request == REQUEST && permissionPending) {
                permissionPending = false
                if (result == PackageManager.PERMISSION_GRANTED) setEnabled(app, true)
                else status.value = appText(R.string.shizuku_denied)
            }
        }
        refresh()
        scope.launch {
            combine(ready, enabled, OfficialCall.state, samples.subscriptionCount) { ok, on, state, observers ->
                ok && on && state.inConversation && observers > 0
            }.distinctUntilChanged().collectLatest { active ->
                if (active) monitor(app)
            }
        }
    }

    fun refresh() {
        ready.value = granted()
        status.value = when {
            !enabled.value -> appText(R.string.disabled)
            !Shizuku.pingBinder() -> appText(R.string.shizuku_stopped)
            !ready.value -> appText(R.string.shizuku_unauthorized)
            else -> appText(R.string.shizuku_ready)
        }
    }

    fun setEnabled(context: Context, on: Boolean) {
        init(context)
        if (on && !granted()) {
            if (!Shizuku.pingBinder()) {
                status.value = appText(R.string.start_shizuku)
                return
            }
            permissionPending = true
            runCatching { Shizuku.requestPermission(REQUEST) }.onFailure {
                permissionPending = false
                status.value = appText(R.string.shizuku_failed)
            }
            return
        }
        permissionPending = false
        CallSettings.preferences(context).edit { putBoolean(KEY, on) }
        enabled.value = on
        refresh()
    }

    private suspend fun monitor(app: Context) {
        try {
            val uid = app.packageManager.getApplicationInfo(CHATGPT, 0).uid
            val service = IShizukuService.Stub.asInterface(Shizuku.getBinder()) ?: return
            val power = SignalPower()
            val gate = MicLevelGate()
            val screen = app.getSystemService(PowerManager::class.java)
            var reads = 0
            var inputs = 0
            var micActive = 0
            var outputs = 0
            var voiced = 0
            while (currentCoroutineContext().isActive && granted()) {
                if (!screen.isInteractive) {
                    samples.value = VoiceLevels()
                    delay(500)
                    continue
                }
                val before = SystemClock.elapsedRealtime()
                val db = withContext(Dispatchers.IO) {
                    // The v13 user service startup crashes on HyperOS Android 17.
                    // This fixed, read-only command takes no user or network input.
                    val command = arrayOf("/system/bin/dumpsys", "-t", "1", "media.audio_flinger")
                    val process = service.newProcess(command, null, null)
                    try {
                        ParcelFileDescriptor.AutoCloseInputStream(process.inputStream)
                            .bufferedReader().use { power.read(it, uid) }
                    } finally {
                        process.destroy()
                    }
                }
                val now = SystemClock.elapsedRealtime()
                val muted = OfficialCall.state.value.muted
                val mic = gate.strength(if (muted) Float.NaN else db[0])
                val reply = playbackStrength(db[1])
                samples.value = VoiceLevels(mic, reply, now, now, systemMeter = true)
                reads++
                if (!muted && db[0].isFinite()) inputs++
                if (mic > 0.07f) micActive++
                if (db[1].isFinite()) outputs++
                if (reply > 0.15f) voiced++
                if (reads % 12 == 0) {
                    status.value = if (inputs + outputs == 0) appText(R.string.no_levels) else appText(R.string.reading_levels)
                    if (BuildConfig.DEBUG) Log.i("DotLevels",
                        "polls=$reads mic=$inputs micActive=$micActive muted=$muted output=$outputs outputActive=$voiced latency=${now - before}ms")
                }
                delay((200L - (now - before)).coerceAtLeast(75L))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status.value = appText(R.string.shizuku_unavailable)
            if (BuildConfig.DEBUG) Log.w("DotLevels", "reader unavailable: ${e.javaClass.simpleName}")
        } finally {
            samples.value = VoiceLevels()
            if (!OfficialCall.state.value.inConversation) refresh()
        }
    }
}
