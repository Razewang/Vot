package si.tianze.dotvoice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val PCM = AudioFormat.ENCODING_PCM_16BIT

internal class PcmAudio(private val routing: CallAudioRouting, private val levels: CallAudioLevels) {
    @SuppressLint("MissingPermission")
    suspend fun run(playback: ReceiveChannel<ByteArray>, onReady: () -> Unit, microphone: (ByteArray) -> Unit) {
        val attributes = routing.outputType.audioAttributes
        val lostFocus = CompletableDeferred<Unit>()
        val focusChange = AudioManager.OnAudioFocusChangeListener { focus ->
            if (focus < 0) lostFocus.complete(Unit)
        }
        val handler = routing.handler
        handler.focusMode = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        handler.registerOnAudioFocusChangeListener(focusChange)
        var recorder: AudioRecord? = null
        var player: AudioTrack? = null
        try {
            handler.start()
            val rate = DotWire.SAMPLE_RATE
            val frame = DotWire.FRAME_BYTES
            val recordSize = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, PCM)
            val playSize = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, PCM)
            if (recordSize <= 0 || playSize <= 0) throw CallFailure("此设备不支持 WebSocket 通话的音频格式。")
            val input = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, PCM,
                maxOf(recordSize, frame * 4),
            ).also { recorder = it }
            val output = AudioTrack.Builder()
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(PCM).setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setAudioAttributes(attributes)
                .setBufferSizeInBytes(maxOf(playSize, frame * 4))
                .setTransferMode(AudioTrack.MODE_STREAM).build().also { player = it }
            if (input.state != AudioRecord.STATE_INITIALIZED || output.state != AudioTrack.STATE_INITIALIZED) {
                throw CallFailure("无法初始化手机的通话音频。")
            }
            input.startRecording()
            if (input.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw CallFailure("麦克风未能开始录音。")
            }
            routing.observeInput(sessionId = input.audioSessionId)
            output.play()
            coroutineScope {
                val capture = launch(Dispatchers.IO) {
                    val pcm = ByteArray(frame)
                    var firstFrame = true
                    while (isActive) {
                        var offset = 0
                        while (isActive && offset < pcm.size) {
                            val size = input.read(pcm, offset, pcm.size - offset, AudioRecord.READ_BLOCKING)
                            if (size <= 0) {
                                ensureActive() // stop() also unblocks a cancelled read.
                                throw CallFailure("麦克风录音中断。")
                            }
                            offset += size
                        }
                        if (isActive) {
                            if (firstFrame) {
                                firstFrame = false
                                onReady()
                            }
                            levels.sample(pcm, microphone = true)
                            microphone(pcm)
                        }
                    }
                }
                val render = launch(Dispatchers.IO) {
                    for (pcm in playback) {
                        levels.sample(pcm, microphone = false)
                        var offset = 0
                        while (isActive && offset < pcm.size) {
                            val size = output.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                            if (size <= 0) {
                                ensureActive()
                                throw CallFailure("语音播放中断。")
                            }
                            offset += size
                        }
                    }
                }
                try {
                    lostFocus.await()
                    throw CallFailure("系统音频被打断。请重新通话。")
                } finally {
                    capture.cancel()
                    render.cancel()
                    // Interrupt native blocking I/O before coroutineScope waits for its children.
                    runCatching { input.stop() }
                    runCatching { output.pause() }
                }
            }
        } finally {
            runCatching { player?.stop() }
            player?.release()
            runCatching { recorder?.stop() }
            recorder?.release()
            handler.unregisterOnAudioFocusChangeListener(focusChange)
            handler.stop()
        }
    }
}
