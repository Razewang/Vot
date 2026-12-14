package si.tianze.dotvoice

import com.google.gson.JsonObject
import java.nio.ByteBuffer

internal object DotWire {
    const val SAMPLE_RATE = 16000
    const val FRAME_BYTES = 640
    private const val HEADER_BYTES = 5
    private val audioFormat = JsonObject().apply {
        addProperty("encoding", "pcm_s16le")
        addProperty("sample_rate", SAMPLE_RATE)
        addProperty("channels", 1)
        addProperty("frame_ms", 20)
    }

    fun hello() = JsonObject().apply {
        addProperty("type", "hello")
        addProperty("protocol_version", 1)
        addProperty("device_id", "dot-voice-android")
        addProperty("muted", false)
        add("audio_format", audioFormat)
    }.toString()

    fun validateWelcome(welcome: JsonObject) {
        if (welcome.string("type") != "welcome" || welcome.get("protocol_version")?.toString() != "1" ||
            welcome.get("audio_format") != audioFormat
        ) {
            throw CallFailure(appText(R.string.ws_format))
        }
        if (welcome.string("session_state") != "idle") throw bridgeError("dotdot_busy")
    }

    fun trigger(action: String) = JsonObject().apply {
        addProperty("type", "trigger")
        addProperty("source", "button")
        addProperty("action", action)
    }.toString()

    fun mute(muted: Boolean) = JsonObject().apply {
        addProperty("type", "mute")
        addProperty("muted", muted)
    }.toString()

    fun microphone(sequence: Int, pcm: ByteArray): ByteArray {
        require(pcm.size == FRAME_BYTES)
        return ByteBuffer.allocate(HEADER_BYTES + FRAME_BYTES)
            .put(1.toByte())
            .putInt(sequence)
            .put(pcm)
            .array()
    }

    fun playback(bytes: ByteArray): ByteArray? =
        if (bytes.size == FRAME_BYTES + HEADER_BYTES && bytes[0] == 2.toByte()) {
            bytes.copyOfRange(HEADER_BYTES, bytes.size)
        } else null
}
