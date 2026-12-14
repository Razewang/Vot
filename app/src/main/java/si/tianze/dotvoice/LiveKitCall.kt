package si.tianze.dotvoice

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import io.livekit.android.AudioOptions
import io.livekit.android.ConnectOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.track.LocalAudioTrack
import io.livekit.android.room.track.RemoteAudioTrack
import io.livekit.android.room.track.RemoteTrackPublication
import io.livekit.android.room.track.Track
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val bridgeIdentity = Participant.Identity("dot-bridge")
private const val REPLY_NAME = "dot-reply"
private const val CONTROL_TOPIC = "dotdot.control"
private const val STATE_TOPIC = "dotdot.state"

internal class LiveKitCall(
    private val context: Context,
    private val config: CallConfig,
    private val routing: CallAudioRouting,
    private val levels: CallAudioLevels,
) : CallTransport {
    private var room: Room? = null
    private var localTrack: LocalAudioTrack? = null

    override suspend fun run(update: (CallPhase) -> Unit) = coroutineScope {
        val startMillis = SystemClock.elapsedRealtime()
        val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        fun mark(stage: String) {
            if (debug) Log.i("DotVoiceTiming", "$stage ${SystemClock.elapsedRealtime() - startMillis}ms")
        }

        update(CallPhase.AUTHORIZING)
        val credentials = liveKitCredentials(config)
        update(CallPhase.JOINING)
        val target = LiveKit.create(context, overrides = LiveKitOverrides(
            audioOptions = AudioOptions(audioOutputType = routing.outputType, audioHandler = routing.handler),
        ))
        room = target
        val connected = Channel<Unit>(Channel.CONFLATED)
        val detected = Channel<Unit>(Channel.CONFLATED)
        val states = Channel<Pair<String, String?>>(16)
        val disconnected = Channel<CallFailure>(Channel.CONFLATED)
        var started = false
        var replyTrack: RemoteAudioTrack? = null
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            target.events.collect { event ->
                when (event) {
                    is RoomEvent.Connected -> connected.trySend(Unit)
                    is RoomEvent.ParticipantConnected -> if (event.participant.identity == bridgeIdentity) {
                        detected.trySend(Unit)
                    }
                    is RoomEvent.TrackPublished -> if (event.participant.identity == bridgeIdentity) {
                        (event.publication as? RemoteTrackPublication)?.let(::subscribeToReply)
                    }
                    is RoomEvent.TrackSubscribed -> if (
                        event.participant.identity == bridgeIdentity && event.publication.name == REPLY_NAME
                    ) {
                        replyTrack?.removeSink(levels.replySink)
                        replyTrack = (event.track as? RemoteAudioTrack)?.also { it.addSink(levels.replySink) }
                    }
                    is RoomEvent.TrackUnsubscribed -> if (event.track === replyTrack) {
                        replyTrack?.removeSink(levels.replySink)
                        replyTrack = null
                        levels.clearReply()
                    }
                    is RoomEvent.DataReceived -> if (
                        event.participant?.identity == bridgeIdentity && event.topic == STATE_TOPIC && event.data.size <= 1024
                    ) {
                        val payload = parseObject(event.data.decodeToString())
                        payload?.string("state")?.let { states.trySend(it to payload.string("code")) }
                    }
                    is RoomEvent.ParticipantDisconnected -> if (event.participant.identity == bridgeIdentity) {
                        disconnected.trySend(CallFailure(appText(R.string.bridge_left)))
                    }
                    is RoomEvent.Disconnected, is RoomEvent.Reconnecting -> {
                        disconnected.trySend(CallFailure(appText(R.string.network_lost)))
                    }
                    else -> Unit
                }
            }
        }
        try {
            val joined = withTimeoutOrNull(20_000) {
                target.connect(credentials.url, credentials.token, ConnectOptions(autoSubscribe = false))
                // SDK 2.28 returns null on a successful signaling handshake.
                true
            } == true
            if (!joined) throw CallFailure(appText(R.string.signal_timeout))
            mark("signaling")
            if (target.remoteParticipants[bridgeIdentity] == null) {
                update(CallPhase.WAITING_FOR_BRIDGE)
                withTimeoutOrNull(10_000) {
                    select<Unit> {
                        disconnected.onReceive { throw it }
                        detected.onReceive { }
                    }
                } ?: throw CallFailure(appText(R.string.bridge_missing))
            }
            val bridge = target.remoteParticipants[bridgeIdentity]
                ?: throw CallFailure(appText(R.string.bridge_left))
            bridge.trackPublications.values.filterIsInstance<RemoteTrackPublication>().forEach(::subscribeToReply)

            suspend fun nextState() = select {
                disconnected.onReceive { throw it }
                states.onReceive { it }
            }
            coroutineScope {
                // The join response identifies the bridge before ICE finishes. Prepare the
                // audio track alongside that handshake and probe the bridge as soon as RTC is up.
                val microphone = async(start = CoroutineStart.UNDISPATCHED) {
                    val existingSessions = routing.activeSessions()
                    if (withTimeoutOrNull(18_000) { target.localParticipant.setMicrophoneEnabled(true) } != true) {
                        throw CallFailure(appText(R.string.publish_failed))
                    }
                    bindMicrophoneMeter(target)
                    routing.observeInput(existingSessions = existingSessions)
                    mark("microphone")
                }
                if (target.state != Room.State.CONNECTED) {
                    withTimeoutOrNull(18_000) {
                        select<Unit> {
                            disconnected.onReceive { throw it }
                            connected.onReceive { }
                        }
                    } ?: throw CallFailure(appText(R.string.webrtc_timeout))
                }
                mark("media")
                val ready = withTimeoutOrNull(8_000) {
                    var state: String? = null
                    while (state == null) {
                        control(target, "status")
                        state = withTimeoutOrNull(1500) { nextState().first }
                    }
                    state
                } ?: throw CallFailure(appText(R.string.bridge_timeout))
                if (ready in setOf("connecting", "listening", "speaking")) throw bridgeError("dotdot_busy")
                microphone.await()
            }

            update(CallPhase.CONNECTING)
            started = true
            control(target, "start")
            mark("ringing")
            val initial = withTimeoutOrNull(65_000) {
                var state = nextState()
                while (state.first != "listening" && state.first != "speaking" && state.first != "error") {
                    state = nextState()
                }
                state
            } ?: throw bridgeError("bridge_timeout")
            mark("ready")
            var state = initial
            while (true) {
                when (state.first) {
                    "listening" -> update(CallPhase.LISTENING)
                    "speaking" -> update(CallPhase.SPEAKING)
                    "error" -> throw bridgeError(state.second)
                    "idle" -> break
                }
                state = nextState()
            }
        } finally {
            observer.cancel()
            room = null
            runCatching { localTrack?.removeSink(levels.microphoneSink) }
            localTrack = null
            runCatching { replyTrack?.removeSink(levels.replySink) }
            try {
                withContext(NonCancellable) {
                    withTimeoutOrNull(900) {
                        if (target.state == Room.State.CONNECTED) {
                            runCatching { target.localParticipant.setMicrophoneEnabled(false) }
                            if (started) runCatching { control(target, "stop") }
                        }
                    }
                }
            } finally {
                target.disconnect()
                target.release()
            }
        }
    }

    override suspend fun setMuted(muted: Boolean) {
        val target = room ?: return
        if (muted) {
            if (!target.localParticipant.setMicrophoneEnabled(false)) throw CallFailure(appText(R.string.mute_failed))
            routing.stopObservingInput()
            control(target, "mute", true)
        } else {
            control(target, "mute", false)
            val existingSessions = routing.activeSessions()
            if (!target.localParticipant.setMicrophoneEnabled(true)) throw CallFailure(appText(R.string.unmute_failed))
            bindMicrophoneMeter(target)
            routing.observeInput(existingSessions = existingSessions)
        }
    }

    private fun bindMicrophoneMeter(target: Room) {
        val track = target.localParticipant.getTrackPublication(Track.Source.MICROPHONE)?.track as? LocalAudioTrack
        if (track === localTrack) return
        localTrack?.removeSink(levels.microphoneSink)
        localTrack = track
        track?.addSink(levels.microphoneSink)
    }

    private fun subscribeToReply(publication: RemoteTrackPublication) {
        if (publication.name == REPLY_NAME && publication.kind == Track.Kind.AUDIO) {
            publication.setSubscribed(true)
        }
    }

    private suspend fun control(target: Room, action: String, muted: Boolean? = null) {
        val payload = com.google.gson.JsonObject().apply {
            addProperty("action", action)
            if (muted != null) addProperty("muted", muted)
        }
        target.localParticipant.publishData(
            payload.toString().encodeToByteArray(),
            topic = CONTROL_TOPIC,
            identities = listOf(bridgeIdentity),
        ).getOrThrow()
    }
}
