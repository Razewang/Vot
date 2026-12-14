package si.tianze.dotvoice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var call: Job? = null
    private var muteChange: Job? = null
    private var transport: CallTransport? = null
    private var audioRouting: CallAudioRouting? = null
    private var endMessage: String? = null
    private var destroyed = false
    private var lastNotice: CallNotice? = null
    // HyperOS renders its own preview before sending the content intent. Render a single
    // still of the same orb for the system call template, never per audio frame.
    private val islandAvatar by lazy(LazyThreadSafetyMode.NONE) {
        val image = createBitmap(192, 192)
        val canvas = Canvas(image)
        canvas.drawColor(0xFF141421.toInt())
        VoiceOrbView(this).apply {
            layout(0, 0, image.width, image.height)
            updateAppearance(dark = true, phase = CallPhase.LISTENING, muted = false)
            draw(canvas)
        }
        IconCompat.createWithBitmap(image)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(startId)
            ACTION_HANG_UP -> {
                val running = call
                if (running == null) {
                    stopSelf(startId)
                } else {
                    transition(CallPhase.STOPPING)
                    muteChange?.cancel()
                    running.cancel()
                }
            }
            ACTION_DISMISS_ISLAND -> {
                if (call == null) stopSelf(startId)
                else currentState.value = currentState.value.copy(island = IslandStatus.OFF)
            }
            ACTION_MUTE -> {
                val current = currentState.value
                val activeTransport = transport
                val muted = intent.getBooleanExtra(EXTRA_MUTED, !current.muted)
                if (call == null) stopSelf(startId)
                if (muted == current.muted) return START_NOT_STICKY
                if (current.inConversation && activeTransport != null && muteChange?.isActive != true) {
                    muteChange = scope.launch {
                        try {
                            if (withTimeoutOrNull(4_000) { activeTransport.setMuted(muted); true } != true) {
                                throw CallFailure(appText(R.string.mic_update_failed))
                            }
                            currentState.value = currentState.value.copy(muted = muted)
                            refreshNotification()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            endMessage = (e as? CallFailure)?.message ?: appText(R.string.mic_update_failed)
                            call?.cancel()
                        }
                    }
                }
            }
            ACTION_ROUTE -> audioRouting?.select(CallSettings.microphonePreference(this))
            else -> if (call == null) stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun begin(startId: Int) {
        if (call?.isActive == true) return
        val config = nextCall
        nextCall = null
        if (config == null) {
            stopSelf(startId)
            return
        }
        try {
            createNotificationChannel()
            val notice = currentState.value.notice()
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(notice),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
            lastNotice = notice
        } catch (_: RuntimeException) {
            currentState.value = CallUiState(CallPhase.ERROR, message = appText(R.string.start_mic_failed))
            stopSelf(startId)
            return
        }
        val routing = CallAudioRouting(applicationContext, config.microphone, config.playback) { name ->
            if (!destroyed && currentState.value.active) {
                currentState.value = currentState.value.copy(inputName = name)
            }
        }
        audioRouting = routing
        val selected = when (config.mode) {
            ConnectionMode.ACCESS, ConnectionMode.JWT -> LiveKitCall(applicationContext, config, routing, audioLevels)
            ConnectionMode.WEBSOCKET -> WebSocketCall(config, routing, audioLevels)
        }
        transport = selected
        call = scope.launch {
            val confirmation = if (currentState.value.island == IslandStatus.REQUESTED) launch {
                val promoted = isCallPromoted(this@CallService)
                val state = currentState.value
                if (state.island == IslandStatus.REQUESTED) {
                    currentState.value = state.copy(island = if (promoted) IslandStatus.PROMOTED else IslandStatus.OFF)
                    if (!promoted) refreshNotification()
                }
            } else null
            var failure: String? = null
            try {
                selected.run(::transition)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = when (e) {
                    is CallFailure -> e.message
                    is SecurityException -> appText(R.string.mic_unavailable)
                    else -> appText(R.string.connection_failed)
                }
            } finally {
                confirmation?.cancel()
                routing.stopObservingInput()
                transport = null
                audioRouting = null
                audioLevels.reset()
                muteChange?.cancel()
                if (!destroyed) {
                    val message = endMessage ?: failure
                    endMessage = null
                    if (message != null && currentState.value.island == IslandStatus.PROMOTED) {
                        Toast.makeText(this@CallService, message, Toast.LENGTH_SHORT).show()
                    }
                    ServiceCompat.stopForeground(this@CallService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    currentState.value = if (message == null) {
                        CallUiState(message = appText(R.string.call_ended))
                    } else {
                        CallUiState(CallPhase.ERROR, message = message)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        scope.cancel()
        if (call != null && currentState.value.active && nextCall == null) {
            currentState.value = CallUiState(CallPhase.ERROR, message = appText(R.string.system_ended))
        }
        super.onDestroy()
    }

    private fun transition(phase: CallPhase) {
        if (currentState.value.phase == CallPhase.STOPPING && phase != CallPhase.STOPPING) return
        currentState.value = currentState.value.copy(phase = phase)
        refreshNotification()
    }

    private fun refreshNotification() {
        val notice = currentState.value.notice()
        if (notice == lastNotice) return
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(notice))
            lastNotice = notice
        } catch (_: SecurityException) {
            // The user may revoke notification access while the call is running.
            if (currentState.value.island != IslandStatus.CUSTOM) {
                currentState.value = currentState.value.copy(island = IslandStatus.OFF)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, appText(R.string.voice_calls), NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun notification(notice: CallNotice): android.app.Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val target = if (notice.chip != null) {
            Intent(this, ReopenIslandActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        } else {
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        fun action(name: String, muted: Boolean? = null): PendingIntent {
            val intent = Intent(this, CallService::class.java).setAction(name)
            if (muted != null) intent.putExtra(EXTRA_MUTED, muted)
            return PendingIntent.getService(this, if (muted == true) 2 else 1, intent, flags)
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(notice.chip?.icon ?: R.drawable.ic_call)
            .setContentTitle(appText(R.string.app_name))
            .setContentText(notice.text)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(PendingIntent.getActivity(this, 0, target, flags))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        val hangUp = action(ACTION_HANG_UP)
        if (notice.chip != null && !notice.custom) {
            val dot = Person.Builder()
                .setName("Dot · ${notice.chip.label}")
                .setBot(true)
                .setKey("dot-voice")
                .setIcon(islandAvatar)
                .build()
            builder.setStyle(NotificationCompat.CallStyle.forOngoingCall(dot, hangUp))
                .setColor(0xFF8DFADE.toInt())
                .setContentText(notice.islandHint)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(notice.chip.label)
                .setShowWhen(false)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setDeleteIntent(action(ACTION_DISMISS_ISLAND))
        }
        notice.muteAction?.let { muted ->
            val label = appText(if (muted) R.string.assistant_mute else R.string.assistant_unmute)
            val icon = if (muted) R.drawable.ic_island_muted else R.drawable.ic_island_mic
            builder.addAction(NotificationCompat.Action.Builder(icon, label, action(ACTION_MUTE, muted))
                .setAuthenticationRequired(!muted).build())
        }
        if (notice.chip == null || notice.custom) {
            builder.addAction(R.drawable.ic_island_hang_up, appText(R.string.assistant_hang_up), hangUp)
        }
        return builder.build()
    }

    companion object {
        private const val ACTION_START = "si.tianze.dotvoice.START"
        private const val ACTION_HANG_UP = "si.tianze.dotvoice.HANG_UP"
        private const val ACTION_MUTE = "si.tianze.dotvoice.MUTE"
        private const val ACTION_DISMISS_ISLAND = "si.tianze.dotvoice.DISMISS_ISLAND"
        private const val EXTRA_MUTED = "muted"
        private const val ACTION_ROUTE = "si.tianze.dotvoice.ROUTE"
        const val CHANNEL_ID = "dot_voice_call"
        const val NOTIFICATION_ID = 501
        private val currentState = MutableStateFlow(CallUiState())
        val state = currentState.asStateFlow()
        private val audioLevels = CallAudioLevels()
        val levels = audioLevels.state

        // The Activity and Service run on the main thread in the same process.
        // Hand off credentials in memory so they never enter an Intent or saved state.
        private var nextCall: CallConfig? = null

        fun start(context: Context, config: CallConfig, island: IslandStatus = IslandStatus.OFF) {
            if (currentState.value.active) return
            nextCall = config
            currentState.value = CallUiState(CallPhase.AUTHORIZING, config.mode, island = island, playback = config.playback)
            try {
                ContextCompat.startForegroundService(
                    context, Intent(context, CallService::class.java).setAction(ACTION_START),
                )
            } catch (_: RuntimeException) {
                nextCall = null
                currentState.value = CallUiState(CallPhase.ERROR, message = appText(R.string.start_failed))
            }
        }

        fun hangUp(context: Context) = command(context, ACTION_HANG_UP)
        fun toggleMute(context: Context) = command(context, ACTION_MUTE)
        fun updateMicrophone(context: Context) = command(context, ACTION_ROUTE)

        private fun command(context: Context, action: String) {
            if (currentState.value.active) {
                context.startService(Intent(context, CallService::class.java).setAction(action))
            }
        }
    }
}
