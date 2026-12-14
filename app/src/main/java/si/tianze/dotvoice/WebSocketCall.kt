package si.tianze.dotvoice

import com.google.gson.JsonObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

private val socketClient = secureHttp.newBuilder().pingInterval(15, TimeUnit.SECONDS).build()

internal class WebSocketCall(
    private val config: CallConfig,
    private val routing: CallAudioRouting,
    private val levels: CallAudioLevels,
) : CallTransport {
    private var socket: WebSocket? = null
    @Volatile private var muted = false

    override suspend fun run(update: (CallPhase) -> Unit) = coroutineScope {
        update(CallPhase.JOINING)
        val url = secureUrl(config.endpoint, "wss") ?: throw CallFailure(appText(R.string.ws_invalid))
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${config.secret}").build()
        val opened = CompletableDeferred<Unit>()
        val failed = CompletableDeferred<CallFailure>()
        val controls = Channel<JsonObject>(16)
        val playback = Channel<ByteArray>(10, BufferOverflow.DROP_OLDEST)
        val firstAudio = CompletableDeferred<Unit>()
        val connection = socketClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > 8192) return
                val packet = parseObject(text) ?: return
                if (packet.string("type") in setOf("welcome", "state", "error") && controls.trySend(packet).isFailure) {
                    failed.complete(CallFailure(appText(R.string.too_many_updates)))
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (bytes.size != DotWire.FRAME_BYTES + 5) return
                val frame = DotWire.playback(bytes.toByteArray()) ?: return
                playback.trySend(frame)
                firstAudio.complete(Unit)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                failed.complete(CallFailure(appText(R.string.ws_closed)))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val detail = when (response?.code) {
                    401, 403 -> appText(R.string.ws_denied)
                    404 -> appText(R.string.ws_missing)
                    else -> appText(R.string.ws_failed)
                }
                failed.complete(CallFailure(detail))
            }
        })
        socket = connection
        var started = false
        suspend fun nextControl() = select {
            failed.onAwait { throw it }
            controls.onReceive { it }
        }
        try {
            withTimeoutOrNull(12_000) {
                select<Unit> {
                    failed.onAwait { throw it }
                    opened.onAwait { }
                }
            } ?: throw CallFailure(appText(R.string.ws_timeout))
            send(connection, DotWire.hello())
            val welcome = withTimeoutOrNull(5_000) {
                var packet = nextControl()
                while (packet.string("type") != "welcome") {
                    if (packet.string("type") == "error") throw bridgeError(packet.string("code"))
                    packet = nextControl()
                }
                packet
            } ?: throw CallFailure(appText(R.string.ws_handshake))
            DotWire.validateWelcome(welcome)

            update(CallPhase.CONNECTING)
            started = true
            send(connection, DotWire.trigger("start"))
            val initial = withTimeoutOrNull(60_000) {
                var phase: CallPhase? = null
                while (phase == null) {
                    phase = select {
                        failed.onAwait { throw it }
                        controls.onReceive { event -> phaseOf(event) }
                        firstAudio.onAwait { CallPhase.LISTENING }
                    }
                }
                phase
            } ?: throw bridgeError("bridge_timeout")
            if (initial == CallPhase.IDLE) return@coroutineScope
            val captureReady = CompletableDeferred<Unit>()
            val audio = launch {
                var sequence = 0
                PcmAudio(routing, levels).run(playback, onReady = { captureReady.complete(Unit) }) { pcm ->
                    if (!muted && connection.queueSize() < DotWire.FRAME_BYTES * 10) {
                        if (!connection.send(DotWire.microphone(sequence++, pcm).toByteString())) {
                            throw CallFailure(appText(R.string.mic_send))
                        }
                    }
                }
            }
            try {
                withTimeoutOrNull(5_000) {
                    select<Unit> {
                        failed.onAwait { throw it }
                        captureReady.onAwait { }
                    }
                } ?: throw CallFailure(appText(R.string.mic_empty))
                update(initial)
                while (true) {
                    val phase = phaseOf(nextControl()) ?: continue
                    if (phase == CallPhase.IDLE) break
                    update(phase)
                }
            } finally {
                audio.cancel()
            }
        } finally {
            socket = null
            if (started) connection.send(DotWire.trigger("stop"))
            if (!opened.isCompleted || !connection.close(1000, null)) connection.cancel()
        }
    }

    override suspend fun setMuted(muted: Boolean) {
        val target = socket ?: return
        if (muted) this.muted = true
        send(target, DotWire.mute(muted))
        if (!muted) this.muted = false
    }

    private fun phaseOf(packet: JsonObject): CallPhase? {
        if (packet.string("type") == "error") throw bridgeError(packet.string("code"))
        return when (packet.string("state")) {
            "listening" -> CallPhase.LISTENING
            "speaking" -> CallPhase.SPEAKING
            "idle" -> CallPhase.IDLE
            "error" -> throw bridgeError(packet.string("reason"))
            else -> null
        }
    }

    private fun send(target: WebSocket, message: String) {
        if (!target.send(message)) throw CallFailure(appText(R.string.ws_closed))
    }
}
