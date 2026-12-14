package si.tianze.dotvoice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.twilio.audioswitch.AudioDevice
import io.livekit.android.AudioType
import io.livekit.android.audio.AudioSwitchHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import livekit.org.webrtc.AudioTrackSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

internal enum class MicrophonePreference(private val titleId: Int) {
    PHONE(R.string.phone_only),
    BLUETOOTH(R.string.prefer_bluetooth);

    val title get() = appText(titleId)
}

internal enum class PlaybackMode(private val titleId: Int, val mode: Int, val usage: Int, val stream: Int) {
    CALL(R.string.call_volume, AudioManager.MODE_IN_COMMUNICATION, AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioManager.STREAM_VOICE_CALL),
    MEDIA(R.string.media_volume, AudioManager.MODE_NORMAL, AudioAttributes.USAGE_MEDIA, AudioManager.STREAM_MUSIC);

    val title get() = appText(titleId)

    companion object {
        fun restore(value: String?) = entries.firstOrNull { it.name == value } ?: CALL
    }
}

internal class CallAudioRouting(
    private val context: Context,
    preference: MicrophonePreference,
    val playback: PlaybackMode,
    private val reportInput: (String?) -> Unit,
) {
    // Use the same attributes for WebRTC, AudioTrack, and the custom focus handler.
    // AudioSwitch avoids forcing a communication device in MODE_NORMAL.
    val outputType = AudioType.CustomAudioType(
        playback.mode,
        AudioAttributes.Builder().setUsage(playback.usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        playback.stream,
    )
    val handler = AudioSwitchHandler(context).apply {
        audioMode = playback.mode
        audioStreamType = playback.stream
        audioAttributeUsageType = playback.usage
        audioAttributeContentType = AudioAttributes.CONTENT_TYPE_SPEECH
    }
    private val audio = context.getSystemService(AudioManager::class.java)
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null
    private var lastRecordingSession: Int? = null

    init {
        select(preference)
    }

    fun select(preference: MicrophonePreference) {
        if (playback == PlaybackMode.MEDIA) return
        val phone = listOf(AudioDevice.Speakerphone::class.java, AudioDevice.Earpiece::class.java)
        val bluetoothPermitted = Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        handler.preferredDeviceList = if (preference == MicrophonePreference.BLUETOOTH && bluetoothPermitted) {
            listOf(AudioDevice.BluetoothHeadset::class.java) + phone
        } else {
            phone
        }
    }

    /** WebRTC owns its recorder. Exclude sessions already active before publishing its track. */
    private fun recordings(): List<AudioRecordingConfiguration> = try {
        audio.activeRecordingConfigurations
    } catch (_: SecurityException) {
        emptyList()
    }

    fun activeSessions(): Set<Int> = recordings().mapTo(mutableSetOf()) { it.clientAudioSessionId }

    fun observeInput(sessionId: Int? = null, existingSessions: Set<Int> = emptySet()) {
        stopObservingInput()
        val callback = object : AudioManager.AudioRecordingCallback() {
            private var boundSession = sessionId

            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                if (recordingCallback !== this) return
                val recording = if (boundSession != null) {
                    configs.find { it.clientAudioSessionId == boundSession }
                } else {
                    configs.singleOrNull {
                        it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION &&
                            (it.clientAudioSessionId !in existingSessions || it.clientAudioSessionId == lastRecordingSession)
                    }?.also {
                        boundSession = it.clientAudioSessionId
                        lastRecordingSession = it.clientAudioSessionId
                    }
                }
                val label = recording?.audioDevice?.let { device ->
                    when (device.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_MIC -> appText(R.string.phone_mic)
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET ->
                            device.productName.toString().ifBlank { appText(R.string.bluetooth_mic) }
                        AudioDeviceInfo.TYPE_WIRED_HEADSET -> appText(R.string.wired_mic)
                        else -> device.productName.toString().ifBlank { appText(R.string.external_mic) }
                    }
                }
                reportInput(label)
            }
        }
        try {
            audio.registerAudioRecordingCallback(callback, Handler(Looper.getMainLooper()))
        } catch (_: SecurityException) {
            return
        }
        recordingCallback = callback
        callback.onRecordingConfigChanged(recordings())
    }

    fun stopObservingInput() {
        val callback = recordingCallback ?: return
        recordingCallback = null
        audio.unregisterAudioRecordingCallback(callback)
        reportInput(null)
    }
}

internal data class VoiceLevels(
    val microphone: Float = 0f,
    val reply: Float = 0f,
    val microphoneAtMs: Long = 0L,
    val replyAtMs: Long = 0L,
    val systemMeter: Boolean = false,
) {
    val freshnessMs get() = if (systemMeter) 400L else 120L
}

internal class CallAudioLevels {
    private val levels = MutableStateFlow(VoiceLevels())
    val state = levels.asStateFlow()
    private var lastMic = 0L
    private var lastReply = 0L

    val microphoneSink = AudioTrackSink { samples, bits, _, _, _, _ ->
        if (bits == 16) sample(samples, microphone = true)
    }
    val replySink = AudioTrackSink { samples, bits, _, _, _, _ ->
        if (bits == 16) sample(samples, microphone = false)
    }

    fun sample(pcm: ByteArray, microphone: Boolean) = sample(ByteBuffer.wrap(pcm), microphone)

    private fun sample(pcm: ByteBuffer, microphone: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (microphone) {
            if (now - lastMic < 24) return
            lastMic = now
        } else {
            if (now - lastReply < 24) return
            lastReply = now
        }
        val level = voiceLevel(pcm)
        // A stopped/DTX track may never deliver a final silent buffer.
        val sampledAt = if (level > 0f) now else 0L
        levels.update {
            if (microphone) it.copy(microphone = level, microphoneAtMs = sampledAt)
            else it.copy(reply = level, replyAtMs = sampledAt)
        }
    }

    fun clearReply() = levels.update { it.copy(reply = 0f, replyAtMs = 0L) }

    fun reset() {
        levels.value = VoiceLevels()
    }
}

internal fun voiceLevel(pcm: ByteBuffer): Float {
    val samples = pcm.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val count = samples.remaining() / 2
    if (count == 0) return 0f
    var squares = 0.0
    while (samples.remaining() >= 2) {
        val value = samples.short.toDouble() / 32768.0
        squares += value * value
    }
    val rms = sqrt(squares / count)
    if (rms == 0.0) return 0f
    return ((20 * log10(rms) + 55) / 45).toFloat().coerceIn(0f, 1f)
}
