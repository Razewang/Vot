package si.tianze.dotvoice

import android.Manifest
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val settings by viewModels<CallSettings>()

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) {
            requestNotification()
        } else {
            settings.pendingCall = null
            settings.error = R.string.mic_permission
        }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        placePendingCall()
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) {
            selectMicrophone(MicrophonePreference.BLUETOOTH)
        } else {
            settings.microphoneError = R.string.nearby_permission
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as DotVoiceApplication).refreshLanguage()
        ShizukuAudio.init(this)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 26) {
            window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        openSettingsFrom(intent)
        setContent {
            val legacy by CallService.state.collectAsState()
            val official by OfficialCall.state.collectAsState()
            val useOfficial = settings.official && !legacy.active
            val state = if (useOfficial) official else legacy
            val light = !settings.darkMode
            SideEffect {
                volumeControlStream = when {
                    state.active -> state.playback.stream
                    useOfficial -> AudioManager.USE_DEFAULT_STREAM_TYPE
                    else -> settings.playback.stream
                }
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            DotVoiceScreen(
                settings = settings,
                call = state,
                start = ::requestCall,
                hangUp = { if (useOfficial) OfficialCall.hangUp(this) else CallService.hangUp(this) },
                toggleMute = { if (useOfficial) OfficialCall.toggleMute(this) else CallService.toggleMute(this) },
                assistantSettings = ::openAssistantSettings,
                islandSettings = ::openIslandSettings,
                selectMicrophone = ::selectMicrophone,
                openRepository = ::openRepository,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openSettingsFrom(intent)
    }

    private fun openSettingsFrom(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) == true) {
            settings.showSettings = true
            if (!settings.official) settings.config()
            intent.removeExtra(EXTRA_OPEN_SETTINGS)
        }
    }

    private fun requestCall() {
        if (settings.pendingCall != null || CallService.state.value.active) return
        if (settings.official) {
            if (!DotDialService.connected.value) settings.showSettings = true
            else OfficialCall.start(this, fromAssistant = false)
            return
        }
        settings.pendingCall = settings.config() ?: return
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            requestNotification()
        }
    }

    private fun requestNotification() {
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS) &&
            !getPreferences(MODE_PRIVATE).getBoolean("notification_requested", false)
        ) {
            getPreferences(MODE_PRIVATE).edit { putBoolean("notification_requested", true) }
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            placePendingCall()
        }
    }

    private fun placePendingCall() {
        lifecycleScope.launch {
            lifecycle.withResumed {
                val config = settings.pendingCall ?: return@withResumed
                settings.pendingCall = null
                settings.save(config)
                settings.showSettings = false
                CallService.start(this@MainActivity, config)
            }
        }
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun openAssistantSettings() {
        try {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            if (Build.VERSION.SDK_INT >= 29) {
                val roles = getSystemService(RoleManager::class.java)
                if (roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                    try {
                        startActivity(roles.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                        return
                    } catch (_: ActivityNotFoundException) {
                        // Some devices omit the role controller's selection activity.
                    }
                }
            }
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }

    private fun openIslandSettings(access: IslandAccess) {
        if (Build.VERSION.SDK_INT < 36) return
        val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        val target = when (access) {
            IslandAccess.PROMOTION_OFF -> Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            IslandAccess.CHANNEL_BLOCKED -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, CallService.CHANNEL_ID)
            else -> notifications
        }
        // Some ROMs only expose the generic app notification or app details screen.
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
        for (intent in listOf(target, notifications, details).distinct()) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        settings.error = R.string.notification_permission
    }

    private fun selectMicrophone(preference: MicrophonePreference) {
        if (preference == MicrophonePreference.BLUETOOTH && Build.VERSION.SDK_INT >= 31 &&
            !granted(Manifest.permission.BLUETOOTH_CONNECT)
        ) {
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            settings.selectMicrophone(preference)
            CallService.updateMicrophone(this)
        }
    }

    private fun openRepository() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Razewang/Vot")))
        } catch (_: ActivityNotFoundException) {
            settings.error = R.string.browser_missing
        }
    }

    companion object {
        internal const val EXTRA_OPEN_SETTINGS = "si.tianze.dotvoice.OPEN_SETTINGS"
    }
}
