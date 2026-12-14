package si.tianze.dotvoice

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Region
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

private const val REOPEN_ISLAND = "si.tianze.dotvoice.REOPEN_ISLAND"

class DotAssistantService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
        ready = WeakReference(this)
    }

    override fun onShutdown() {
        if (ready.get() === this) ready.clear()
        super.onShutdown()
    }

    override fun onDestroy() {
        if (ready.get() === this) ready.clear()
        super.onDestroy()
    }

    companion object {
        private var ready = WeakReference<DotAssistantService>(null)

        internal fun requestControls(): Boolean {
            val service = ready.get() ?: return false
            return try {
                service.showSession(Bundle().apply { putBoolean(REOPEN_ISLAND, true) }, 0)
                true
            } catch (_: RuntimeException) {
                false
            }
        }
    }
}

// A notification activity PendingIntent dismisses the shade. Keep the previous task underneath
// the assistant and never turn a delayed tap after hang-up into a new call.
internal class ReopenIslandActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (CallService.state.value.canReopenIsland && !DotAssistantService.requestControls()) {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
        finish()
    }
}

// A foreground assistant activity makes this a user launch even when both apps
// have no visible task. Keep ChatGPT in its own normal task.
class DotLaunchActivity : Activity() {
    private var launched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) finish()
    }

    // HyperOS may resume this translucent activity without ever giving it input
    // focus, particularly during the Home animation.
    override fun onPostResume() {
        super.onPostResume()
        if (launched || isFinishing) return
        launched = true
        if (CallSettings.useOfficial(this)) OfficialCall.start(this, fromAssistant = true, origin = ReturnPoint.from(intent))
        finish()
    }
}

class DotAssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = DotAssistantSession(this, application)
}

// Android requires this registration for a default assistant. Dot Voice sends audio through its call service.
class DotRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent, listener: Callback) = listener.error(SpeechRecognizer.ERROR_CLIENT)
    override fun onStopListening(listener: Callback) = Unit
    override fun onCancel(listener: Callback) = Unit
}

private var shownAssistant by mutableStateOf<DotAssistantSession?>(null)
internal val assistantControlsVisible get() = shownAssistant != null

private class DotAssistantSession(context: Context, private val application: Application) : VoiceInteractionSession(context) {
    private lateinit var panel: LinearLayout
    private lateinit var controlPanel: LinearLayout
    private lateinit var officialControls: OfficialOrbControls
    private lateinit var orb: VoiceOrbView
    private lateinit var status: TextView
    private lateinit var primary: TextView
    private lateinit var mute: TextView
    private var observer: Job? = null
    private var cardLevels: Job? = null
    private var config: CallConfig? = null
    private var dark = false
    private var visible = false
    private var officialOrb = false
    private lateinit var root: FrameLayout
    private lateinit var launchLayout: FrameLayout.LayoutParams
    private var launchCard: IslandLaunchView? = null
    private var customIsland: CustomIslandView? = null

    override fun onCreate() {
        setTheme(R.style.Theme_DotVoice_Assistant)
        super.onCreate()
    }

    override fun onCreateContentView(): View {
        window.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (Build.VERSION.SDK_INT >= 28) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        val display = context.resources.configuration
        val panelWidth = minOf(display.screenWidthDp - 28, 330).coerceAtLeast(200)
        val orbSize = minOf(panelWidth, (display.screenHeightDp * 0.43f).toInt(), 250).coerceAtLeast(105)
        panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, dp(5))
            clipToPadding = false
        }
        orb = VoiceOrbView(context)
        panel.addView(orb, LinearLayout.LayoutParams(dp(orbSize), dp(orbSize)))
        controlPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(10))
            elevation = dp(3).toFloat()
        }
        panel.addView(controlPanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))
        officialControls = OfficialOrbControls(context) { hide() }.apply { visibility = View.GONE }
        panel.addView(officialControls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))

        status = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(dp(13), dp(6), dp(13), dp(6))
        }
        controlPanel.addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        mute = control {
            CallService.toggleMute(context)
        }
        primary = control {
            if (CallService.state.value.active) {
                CallService.hangUp(context)
                hide()
            } else {
                startOrConfigure()
            }
        }
        controls.addView(mute, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)).apply {
            marginEnd = dp(10)
        })
        controls.addView(primary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)))
        controlPanel.addView(controls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))

        launchLayout = FrameLayout.LayoutParams(dp(minOf(display.screenWidthDp - 24, 364)),
            FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        root = FrameLayout(context).apply {
            val layout = FrameLayout.LayoutParams(dp(minOf(display.screenWidthDp - 20, 430)), FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            layout.bottomMargin = dp(28)
            addView(panel, layout)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionIsland() }
            ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                val margin = maxOf(dp(28), bars.bottom + dp(16))
                if (layout.bottomMargin != margin) {
                    layout.bottomMargin = margin
                    panel.requestLayout()
                }
                positionIsland()
                insets
            }
        }
        return root
    }

    private fun positionIsland() {
        if (!::root.isInitialized || root.width == 0) return
        val insets = ViewCompat.getRootWindowInsets(root) ?: return
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        customIsland?.position()
        val island = customIsland?.layoutParams as? FrameLayout.LayoutParams
        val top = maxOf(bars.top, island?.let { it.topMargin + it.height } ?: 0) + dp(6)
        val width = (root.width - dp(24)).coerceIn(1, dp(364))
        if (launchLayout.topMargin != top || launchLayout.width != width) {
            launchLayout.topMargin = top
            launchLayout.width = width
            launchCard?.requestLayout()
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (!::panel.isInitialized) return
        val position = IntArray(2)
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.setEmpty()
        fun include(target: View) {
            if (target.visibility != View.VISIBLE) return
            target.getLocationInWindow(position)
            outInsets.touchableRegion.op(position[0], position[1],
                position[0] + target.width, position[1] + target.height, Region.Op.UNION)
        }
        include(panel)
        customIsland?.let(::include)
        launchCard?.let(::include)
    }

    override fun onCloseSystemDialogs() {
        if (customIsland != null && (CallService.state.value.canReopenIsland ||
                OfficialCall.state.value.canReopenIsland)) {
            removeLaunchCard()
        } else {
            super.onCloseSystemDialogs()
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        observer?.cancel()
        val state = CallService.state.value
        if (state.canReopenIsland) {
            showIsland(reopened = true)
            return
        }
        if (!state.active && CallSettings.useOfficial(application)) {
            if (context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
                hide()
                return
            }
            val active = OfficialCall.state.value.active
            if (!active && args?.getBoolean(REOPEN_ISLAND) != true) {
                panel.visibility = View.GONE
                val returning = CallSettings.autoReturnEnabled(context) && DotCallListener.connected.value
                val fallback = if (returning) DotDialService.instance?.foregroundPackage() else null
                observer = CoroutineScope(Dispatchers.Main.immediate).launch {
                    val target = Intent(context, DotLaunchActivity::class.java)
                    if (returning) CallReturn.capture(application, fallback)?.putInto(target)
                    try {
                        if (Build.VERSION.SDK_INT >= 26) startAssistantActivity(target) else startVoiceActivity(target)
                        OfficialCall.checkLaunch(application)
                    } catch (_: RuntimeException) {
                        Toast.makeText(context, appText(R.string.assistant_failed), Toast.LENGTH_SHORT).show()
                    }
                    hide()
                }
                return
            }
            when (OfficialCall.state.value.officialOverlay(CallSettings.officialIslandEnabled(context))) {
                OfficialOverlay.ISLAND -> showIsland(reopened = active, official = true)
                OfficialOverlay.ORB -> {
                    dark = CallSettings.isDarkMode(application)
                    showOrb(autoStart = false, official = true)
                }
                OfficialOverlay.NONE -> hide()
            }
            return
        }
        if (args?.getBoolean(REOPEN_ISLAND) == true) {
            hide()
            return
        }
        val settings = CallSettings(application)
        dark = settings.darkMode
        config = settings.config()
        val mode = islandOnWake(settings.assistantIsland, settings.islandStyle, canStart(), state.active) {
            islandAccess(context)
        }
        if (!visible && mode != IslandStatus.OFF) {
            CallService.start(context, checkNotNull(config), island = mode)
            showIsland(reopened = false)
        } else {
            showOrb(autoStart = !state.active)
        }
    }

    private fun showIsland(reopened: Boolean, official: Boolean = false) {
        val states = if (official) OfficialCall.state else CallService.state
        if (visible) {
            visible = false
            officialOrb = false
            orb.endAssistantEntrance()
            if (shownAssistant === this) shownAssistant = null
        }
        removeLaunchCard()
        panel.visibility = View.GONE
        if (states.value.island == IslandStatus.CUSTOM && customIsland == null) {
            // The underlying app keeps keyboard focus. Only the island and open card receive touches.
            window.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            val chip = CustomIslandView(context)
            customIsland = chip
            root.addView(chip)
            chip.render(states.value)
            chip.setOnClickListener {
                if (launchCard != null) {
                    removeLaunchCard()
                } else if (states.value.canReopenIsland) {
                    observer?.cancel()
                    showIsland(reopened = true, official = official)
                }
            }
        }
        positionIsland()
        val card = IslandLaunchView(context, official)
        launchCard = card
        root.addView(card, launchLayout)
        val started = SystemClock.elapsedRealtime()
        card.open(states.value)
        observer = CoroutineScope(Dispatchers.Main).launch {
            if (launchCard === card) {
                val levels = if (official) ShizukuAudio.levels else CallService.levels
                cardLevels = launch { levels.collect(card::updateLevels) }
            }
            launch {
                states.collect {
                    customIsland?.render(it)
                    launchCard?.render(it)
                }
            }
            // Replies, mute and route changes shouldn't keep restarting the dismissal timer.
            states.map { it.islandLaunch }.distinctUntilChanged().collectLatest { step ->
                when (step) {
                    IslandLaunch.VERIFYING -> Unit
                    IslandLaunch.DISMISS -> hide()
                    IslandLaunch.SHOW_ORB -> {
                        if (official) {
                            hide()
                            return@collectLatest
                        }
                        observer?.cancel()
                        if (reopened) {
                            dark = CallSettings.isDarkMode(application)
                            config = CallSettings(application).config()
                        }
                        showOrb(autoStart = false)
                    }
                    IslandLaunch.CONNECTING, IslandLaunch.READY -> {
                        delay(step.remainingMs(SystemClock.elapsedRealtime() - started, reopened))
                        if (launchCard === card) card.close {
                            if (customIsland == null) hide() else removeLaunchCard()
                        }
                    }
                }
            }
        }
    }

    private fun removeLaunchCard() {
        cardLevels?.cancel()
        cardLevels = null
        launchCard?.let {
            it.reset()
            root.removeView(it)
            launchCard = null
        }
    }

    private fun removeIsland() {
        removeLaunchCard()
        customIsland?.let {
            root.removeView(it)
            customIsland = null
            window.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
    }

    private fun showOrb(autoStart: Boolean, official: Boolean = false) {
        removeIsland()
        officialOrb = official
        controlPanel.visibility = if (official) View.GONE else View.VISIBLE
        officialControls.visibility = if (official) View.VISIBLE else View.GONE
        // Keep ChatGPT's window active for the semantic dial action.
        if (official) window.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val states = if (official) OfficialCall.state else CallService.state
        panel.visibility = View.VISIBLE
        val reopening = visible
        visible = true
        shownAssistant = this
        if (!reopening) {
            val state = states.value
            orb.beginAssistantEntrance(state.phase, startingCall = autoStart && !state.active && canStart())
        }
        observer = CoroutineScope(Dispatchers.Main.immediate).launch {
            launch {
                states.collect {
                    if (official && !it.active) hide() else render(it)
                }
            }
            launch {
                val levels = if (official) ShizukuAudio.levels else CallService.levels
                levels.collect { orb.updateLevels(it) }
            }
        }
        if (autoStart && !reopening && canStart()) {
            // Start once the system has attached the visible assistant window.
            panel.post {
                if (visible && canStart() && !CallService.state.value.active) {
                    config?.let { CallService.start(context, it) }
                }
            }
        }
    }

    override fun onHide() {
        visible = false
        if (officialOrb) window.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        officialOrb = false
        removeIsland()
        if (shownAssistant === this) shownAssistant = null
        observer?.cancel()
        if (::orb.isInitialized) orb.endAssistantEntrance()
        config = null
        super.onHide()
    }

    override fun onDestroy() {
        visible = false
        removeIsland()
        if (::orb.isInitialized) orb.endAssistantEntrance()
        if (shownAssistant === this) shownAssistant = null
        observer?.cancel()
        super.onDestroy()
    }

    private fun render(state: CallUiState) {
        if (!::orb.isInitialized) return
        orb.updateAppearance(dark, state.phase, state.muted)
        orb.updateLevels(if (officialOrb) ShizukuAudio.levels.value else CallService.levels.value)
        if (officialOrb) {
            officialControls.render(state)
            return
        }
        val text = when {
            state.active -> state.statusTitle
            state.phase == CallPhase.ERROR -> state.message ?: state.statusTitle
            canStart() -> appText(R.string.assistant_ready)
            config != null -> appText(R.string.open_mic)
            else -> appText(R.string.assistant_setup_hint)
        }
        if (status.text != text) status.text = text
        val hasMute = state.active
        mute.visibility = if (hasMute) View.VISIBLE else View.GONE
        mute.isEnabled = state.inConversation
        val muteText = if (state.muted) R.string.assistant_unmute else R.string.assistant_mute
        if (mute.text != appText(muteText)) mute.text = appText(muteText)
        val actionText = when {
            state.active -> R.string.assistant_hang_up
            canStart() && state.phase == CallPhase.ERROR -> R.string.assistant_retry
            canStart() -> R.string.assistant_start
            config != null -> R.string.app_open
            else -> R.string.assistant_open_settings
        }
        if (primary.text != appText(actionText)) primary.text = appText(actionText)
        primary.isEnabled = state.phase != CallPhase.STOPPING

        val ink = if (dark) 0xFFF6F1FF.toInt() else 0xFF251F36.toInt()
        // Replace the drawables only when the call state changes.
        val style = dark to state.active
        if (status.tag != style) {
            status.tag = style
            status.setTextColor(ink)
            controlPanel.background = capsule(if (dark) 0xFC211F2D.toInt() else 0xFCFAF9FF.toInt(), ripple = false)
            mute.setTextColor(ink)
            mute.background = capsule(if (dark) 0xFF383544.toInt() else 0xFFE9E6F2.toInt())
            primary.setTextColor(if (state.active || !dark) Color.WHITE else 0xFF262139.toInt())
            primary.background = capsule(when {
                state.active -> 0xFFAA3355.toInt()
                dark -> 0xFFE4DFFF.toInt()
                else -> 0xFF27243D.toInt()
            })
        }
    }

    private fun canStart() = config != null &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startOrConfigure() {
        val prepared = config
        if (prepared != null && canStart()) {
            CallService.start(context, prepared)
        } else {
            val target = Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, prepared == null)
            if (Build.VERSION.SDK_INT >= 26) startAssistantActivity(target) else startVoiceActivity(target)
            hide()
        }
    }

    private fun control(onPress: () -> Unit) = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minimumWidth = dp(74)
        setPadding(dp(15), 0, dp(15), 0)
        isFocusable = true
        setOnClickListener { onPress() }
    }

    private fun capsule(color: Int, ripple: Boolean = true): android.graphics.drawable.Drawable {
        val shape = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(26).toFloat()
        }
        return if (ripple) RippleDrawable(ColorStateList.valueOf(0x279889B0), shape, null) else shape
    }

    private fun dp(value: Int) = (context.resources.displayMetrics.density * value).roundToInt()
}
