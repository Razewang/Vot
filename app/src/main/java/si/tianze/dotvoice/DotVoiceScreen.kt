package si.tianze.dotvoice

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BluetoothAudio
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.PhoneDisabled
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect

private val lightColors = lightColorScheme(
    primary = Color(0xFF27243D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE6E3FA),
    onPrimaryContainer = Color(0xFF252146),
    background = Color(0xFFF9F8FC),
    onBackground = Color(0xFF1D1B27),
    surface = Color(0xFFF9F8FC),
    onSurface = Color(0xFF1D1B27),
    surfaceContainer = Color(0xFFEFEDF5),
    surfaceContainerLow = Color(0xFFF1EFF7),
    surfaceVariant = Color(0xFFEBE8F1),
    onSurfaceVariant = Color(0xFF555263),
    outline = Color(0xFF807B8E),
    outlineVariant = Color(0xFFDAD6E4),
    error = Color(0xFFB12C49),
    errorContainer = Color(0xFFF9DCE4),
    onErrorContainer = Color(0xFF741733),
)

private val darkColors = darkColorScheme(
    primary = Color(0xFFE4DFFF),
    onPrimary = Color(0xFF262139),
    primaryContainer = Color(0xFF3A335A),
    onPrimaryContainer = Color(0xFFE7E0FF),
    background = Color(0xFF15141C),
    onBackground = Color(0xFFF0EDF7),
    surface = Color(0xFF15141C),
    onSurface = Color(0xFFF0EDF7),
    surfaceContainer = Color(0xFF24222F),
    surfaceContainerLow = Color(0xFF1F1E29),
    surfaceVariant = Color(0xFF2B2939),
    onSurfaceVariant = Color(0xFFC5C0D3),
    outline = Color(0xFF908A9F),
    outlineVariant = Color(0xFF423E52),
    error = Color(0xFFFFAFC0),
    errorContainer = Color(0xFF592632),
    onErrorContainer = Color(0xFFFFD9E3),
)

@Composable
internal fun DotVoiceScreen(
    settings: CallSettings,
    call: CallUiState,
    start: () -> Unit,
    hangUp: () -> Unit,
    toggleMute: () -> Unit,
    assistantSettings: () -> Unit,
    islandSettings: (IslandAccess) -> Unit,
    selectMicrophone: (MicrophonePreference) -> Unit,
    openRepository: () -> Unit,
) {
    MaterialTheme(colorScheme = if (settings.darkMode) darkColors else lightColors) {
        BackHandler(enabled = settings.showSettings) { settings.showSettings = false }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 22.dp)) {
                    val dialEnabled by DotDialService.connected.collectAsState()
                    val ready = !settings.showSettings && !call.active && settings.connectionReady &&
                        (!settings.official || dialEnabled)
                    if (settings.showSettings) {
                        SettingsHeader { settings.showSettings = false }
                        SettingsContent(settings, call.active, assistantSettings, islandSettings, selectMicrophone, openRepository)
                    } else {
                        VoiceHeader { settings.showSettings = true }
                        if (!assistantControlsVisible) VoiceContent(settings, call, ready)
                    }
                    if (!assistantControlsVisible && (!settings.showSettings || call.active)) {
                        CallControls(settings, call, ready, start, hangUp, toggleMute, selectMicrophone)
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceHeader(openSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Surface(shape = RoundedCornerShape(10.dp), color = Color.Transparent, shadowElevation = 2.dp) {
            Image(painterResource(R.drawable.dot_icon), contentDescription = null, modifier = Modifier.size(38.dp))
        }
        Text("Dot Voice", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Surface(shape = CircleShape, color = colors.surfaceContainer, contentColor = colors.onSurface) {
            IconButton(onClick = openSettings) { Icon(Icons.Outlined.Settings, appText(R.string.settings)) }
        }
    }
}

@Composable
private fun ColumnScope.VoiceContent(
    settings: CallSettings,
    call: CallUiState,
    ready: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        val size = minOf(maxHeight * 0.62f, maxWidth * 0.90f, 300.dp).coerceAtLeast(105.dp)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            VoiceOrb(size, settings.darkMode, call, settings.official)
            Column(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    when {
                        settings.official && call.phase == CallPhase.IDLE -> if (ready) appText(R.string.ready_dot) else appText(R.string.setup_dial)
                        settings.official && call.inConversation && !call.muted -> appText(R.string.on_call)
                        call.phase == CallPhase.IDLE && !ready -> appText(R.string.connect_dot)
                        else -> call.statusTitle
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                val message = if (call.phase == CallPhase.SPEAKING && call.muted) appText(R.string.assistant_muted)
                    else settings.error?.let { appText(it) } ?: call.message ?: when {
                        !settings.official || call.active -> null
                        !ready -> appText(R.string.enable_accessibility)
                        else -> appText(R.string.official_hint)
                    }
                if (message != null) {
                    Text(
                        message,
                        color = if (call.phase == CallPhase.ERROR || settings.error != null) colors.error else colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun CallControls(
    settings: CallSettings,
    call: CallUiState,
    ready: Boolean,
    start: () -> Unit,
    hangUp: () -> Unit,
    toggleMute: () -> Unit,
    selectMicrophone: (MicrophonePreference) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (call.active && !settings.official && call.playback == PlaybackMode.MEDIA) {
        Text(appText(R.string.media_input, call.inputName ?: appText(R.string.system_mic)), modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant)
    }
    if (call.active && !settings.official && call.playback == PlaybackMode.CALL) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { menuOpen = true }, enabled = call.phase != CallPhase.STOPPING) {
                    Text(call.inputName ?: appText(R.string.choose_mic), modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.ExpandMore, appText(R.string.switch_mic), Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    MicrophonePreference.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.title) }, trailingIcon = {
                            if (option == settings.microphone) Icon(Icons.Outlined.Check, appText(R.string.selected))
                        }, onClick = {
                            menuOpen = false
                            selectMicrophone(option)
                        })
                    }
                }
            }
        }
        if (!settings.showSettings) settings.microphoneError?.let {
            Text(appText(it), color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (call.active) {
            Surface(shape = CircleShape, color = colors.surfaceContainer) {
                IconButton(onClick = toggleMute, modifier = Modifier.size(58.dp), enabled = call.inConversation) {
                    Icon(if (call.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                        if (call.muted) appText(R.string.assistant_unmute) else appText(R.string.assistant_mute))
                }
            }
        }
        Button(
            onClick = if (call.active) hangUp else start,
            modifier = Modifier.weight(1f).height(58.dp),
            enabled = call.phase != CallPhase.STOPPING,
            shape = CircleShape,
            colors = if (call.active) ButtonDefaults.buttonColors(
                containerColor = colors.errorContainer, contentColor = colors.onErrorContainer,
            ) else ButtonDefaults.buttonColors(),
        ) {
            val action = when {
                call.active -> appText(R.string.assistant_hang_up)
                !ready && settings.official -> appText(R.string.setup_dial)
                !ready -> appText(R.string.assistant_open_settings)
                call.phase == CallPhase.ERROR -> appText(R.string.call_again)
                else -> appText(R.string.assistant_start)
            }
            Icon(when {
                call.active -> Icons.Outlined.PhoneDisabled
                !ready -> Icons.Outlined.Settings
                else -> Icons.Outlined.GraphicEq
            }, null)
            Spacer(Modifier.width(9.dp))
            Text(action, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun VoiceOrb(size: androidx.compose.ui.unit.Dp, dark: Boolean, call: CallUiState, official: Boolean) {
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val levels by (if (official && resumed) ShizukuAudio.levels else CallService.levels).collectAsState()
    AndroidView(
        factory = ::VoiceOrbView,
        modifier = Modifier.size(size),
        update = { orb ->
            orb.updateAppearance(dark, call.phase, call.muted)
            orb.updateLevels(levels)
        },
    )
}

@Composable
private fun SettingsHeader(back: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, appText(R.string.back_call)) }
        Text(appText(R.string.settings), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ColumnScope.SettingsContent(
    settings: CallSettings,
    active: Boolean,
    assistantSettings: () -> Unit,
    islandSettings: (IslandAccess) -> Unit,
    selectMicrophone: (MicrophonePreference) -> Unit,
    openRepository: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SettingsSection(appText(R.string.call_method)) {
            if (!active) {
                IslandOptions(appText(R.string.use), listOf(true, false), settings.official,
                    { if (it) appText(R.string.official_chatgpt) else appText(R.string.self_hosted) }, settings::chooseOfficial)
            }
            if (settings.official) OfficialSettings(settings) else ConnectionSettings(settings)
        }
        if (!settings.official) SettingsSection(appText(R.string.audio_output)) {
            IslandOptions(appText(R.string.playback), PlaybackMode.entries, settings.playback, { it.title }, settings::choosePlayback)
            val description = when (settings.playback) {
                PlaybackMode.CALL -> appText(R.string.call_hint)
                PlaybackMode.MEDIA -> appText(R.string.media_hint)
            }
            Text(if (active) appText(R.string.next_call, description) else description,
                Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsSection(appText(R.string.app_settings)) {
            LanguageSetting()
            SettingsDivider()
            SettingsLink(appText(R.string.default_assistant), Icons.Outlined.ChevronRight, assistantSettings)
            SettingsDivider()
            AssistantIslandOption(settings, islandSettings)
            SettingsDivider()
            Row(
                Modifier.fillMaxWidth().toggleable(settings.darkMode, role = Role.Switch, onValueChange = settings::setDark)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(appText(R.string.dark_mode), Modifier.weight(1f))
                Switch(checked = settings.darkMode, onCheckedChange = null)
            }
        }
        if (!settings.official && settings.playback == PlaybackMode.CALL) SettingsSection(appText(R.string.microphone)) {
            MicrophoneOption(MicrophonePreference.PHONE, settings.microphone, Icons.Outlined.Mic, selectMicrophone)
            SettingsDivider()
            MicrophoneOption(MicrophonePreference.BLUETOOTH, settings.microphone, Icons.Outlined.BluetoothAudio, selectMicrophone)
            Text(
                settings.microphoneError?.let { appText(it) } ?: appText(R.string.headset_hint),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 13.dp),
                color = if (settings.microphoneError != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SettingsSection(appText(R.string.about)) {
            SettingsLink(appText(R.string.repository), Icons.Outlined.ChevronRight, openRepository)
            SettingsDivider()
            AboutRow(appText(R.string.version), BuildConfig.VERSION_NAME)
            SettingsDivider()
            AboutRow(appText(R.string.author), "Razewang")
            SettingsDivider()
            AboutRow(appText(R.string.license), "Apache 2.0")
        }
    }
}

@Composable
private fun OfficialSettings(settings: CallSettings) {
    val context = LocalContext.current
    val dial by DotDialService.connected.collectAsState()
    val listener by DotCallListener.connected.collectAsState()
    fun open(action: String, data: String? = null) {
        runCatching { context.startActivity(Intent(action, data?.toUri())) }.onFailure {
            Toast.makeText(context, appText(R.string.search_permission), Toast.LENGTH_LONG).show()
        }
    }
    Text(appText(R.string.official_setup),
        Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
    SettingsDivider()
    SettingsLink(appText(R.string.auto_dial) + " · " + if (dial) appText(R.string.enabled) else appText(R.string.enable), Icons.Outlined.ChevronRight) {
        open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }
    Text(appText(R.string.dial_hint),
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsDivider()
    SettingsLink(appText(R.string.call_controls) + " · " + if (listener) appText(R.string.enabled) else appText(R.string.optional), Icons.Outlined.ChevronRight) {
        open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
    Text(appText(R.string.controls_hint),
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsDivider()
    if (Build.VERSION.SDK_INT >= 31) {
        ReturnOption(appText(R.string.speaker_default), settings.speakerFirst,
            if (!listener) appText(R.string.speaker_requires)
            else appText(R.string.speaker_hint),
            settings::chooseSpeakerFirst)
        SettingsDivider()
    }
    ReturnOption(appText(R.string.auto_return), settings.autoReturn,
        if (!listener) appText(R.string.return_requires)
        else appText(R.string.return_hint),
        settings::chooseAutoReturn)
    SettingsDivider()
    if (settings.autoReturn && context.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) {
        ReturnOption(appText(R.string.small_window), settings.smallLaunch,
            appText(R.string.window_hint), settings::chooseSmallLaunch)
        SettingsDivider()
    }
    val enabled by ShizukuAudio.enabled.collectAsState()
    val status by ShizukuAudio.status.collectAsState()
    LifecycleResumeEffect(context) {
        ShizukuAudio.refresh()
        onPauseOrDispose { }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch,
            onValueChange = { ShizukuAudio.setEnabled(context, it) }),
            verticalAlignment = Alignment.CenterVertically) {
            Text(appText(R.string.shizuku_levels), Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = null)
        }
        Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(appText(R.string.shizuku_hint),
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
        SettingsDivider()
        SettingsLink(appText(R.string.background_windows), Icons.Outlined.ChevronRight) {
            open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}")
        }
        Text(appText(R.string.background_hint),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ReturnOption(title: String, enabled: Boolean, hint: String, choose: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = choose)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Composable
private fun AssistantIslandOption(settings: CallSettings, openSettings: (IslandAccess) -> Unit) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(islandAccess(context)) }
    LifecycleResumeEffect(context) {
        access = islandAccess(context)
        onPauseOrDispose { }
    }
    val enabled = if (settings.official) settings.officialIsland else settings.assistantIsland
    val custom = settings.official || settings.islandStyle == IslandStyle.CUSTOM
    val hint = when {
        settings.official && !enabled -> appText(R.string.official_orb)
        settings.official -> appText(R.string.official_island)
        !enabled -> appText(R.string.island_disabled)
        custom -> appText(R.string.island_tap)
        access == IslandAccess.UNSUPPORTED -> appText(R.string.island_unsupported)
        access == IslandAccess.NOTIFICATIONS_OFF -> appText(R.string.notifications_off)
        access == IslandAccess.CHANNEL_BLOCKED -> appText(R.string.channel_off)
        access == IslandAccess.PROMOTION_OFF -> appText(R.string.promotion_off)
        else -> appText(R.string.island_hint)
    }
    Row(
        Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch,
            onValueChange = settings::setIslandEnabled).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(appText(R.string.island))
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
    if (!enabled) return
    if (!settings.official && (access != IslandAccess.UNSUPPORTED || !custom)) {
        IslandOptions(appText(R.string.island_style), IslandStyle.entries, settings.islandStyle, { it.title }, settings::selectIslandStyle)
    }
    if (custom) {
        IslandOptions(appText(R.string.island_size), IslandSize.entries, settings.islandSize, { it.title }, settings::selectIslandSize)
        val summary = when (settings.islandSize) {
            IslandSize.AUTO -> appText(R.string.auto_hint)
            IslandSize.LARGE -> appText(R.string.large_hint)
            IslandSize.SMALL -> appText(R.string.small_hint)
        }
        Text(summary, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().toggleable(settings.belowStatusBar, role = Role.Switch,
                onValueChange = settings::setIslandBelowBar).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(appText(R.string.below_bar))
                Text(appText(R.string.overlap_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = settings.belowStatusBar, onCheckedChange = null)
        }
    } else if (access != IslandAccess.AVAILABLE && access != IslandAccess.UNSUPPORTED) {
        TextButton(onClick = { openSettings(access) }, modifier = Modifier.padding(start = 4.dp)) {
            Text(if (access == IslandAccess.PROMOTION_OFF) appText(R.string.live_settings) else appText(R.string.notification_settings))
        }
    }
}

@Composable
private fun <T> IslandOptions(title: String, options: List<T>, selected: T, label: (T) -> String, select: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Surface(Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Row(Modifier.padding(3.dp)) {
                options.forEach { item ->
                    val chosen = item == selected
                    Surface(
                        modifier = Modifier.weight(1f).selectable(chosen, role = Role.RadioButton) { select(item) },
                        color = if (chosen) MaterialTheme.colorScheme.primary else Color.Transparent,
                        contentColor = if (chosen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = RoundedCornerShape(13.dp),
                    ) {
                        Text(label(item), Modifier.padding(vertical = 10.dp), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(19.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SettingsLink(label: String, icon: ImageVector, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MicrophoneOption(
    preference: MicrophonePreference,
    current: MicrophonePreference,
    icon: ImageVector,
    select: (MicrophonePreference) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().selectable(preference == current, role = Role.RadioButton, onClick = { select(preference) })
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(preference.title, Modifier.weight(1f))
        if (preference == current) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ConnectionSettings(settings: CallSettings) {
    var menuOpen by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val addressFocus = remember { FocusRequester() }
    val credentialFocus = remember { FocusRequester() }
    val issue = settings.fieldIssue
    LaunchedEffect(settings.validationAttempt) {
        when (settings.fieldIssue?.field) {
            ConnectionField.ADDRESS -> addressFocus.requestFocus()
            ConnectionField.CREDENTIAL -> credentialFocus.requestFocus()
            null -> Unit
        }
    }
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box {
            SettingsLink(settings.mode.title, Icons.Outlined.ChevronRight) { menuOpen = true }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                for (mode in ConnectionMode.entries) {
                    DropdownMenuItem(text = { Text(mode.title) }, onClick = {
                        settings.select(mode)
                        menuOpen = false
                    })
                }
            }
        }
        OutlinedTextField(
            value = settings.endpoint,
            onValueChange = { settings.editConnection(ConnectionField.ADDRESS, it) },
            label = { Text(if (settings.mode == ConnectionMode.ACCESS) appText(R.string.auth_url) else appText(R.string.voice_url)) },
            modifier = Modifier.fillMaxWidth().focusRequester(addressFocus),
            isError = issue?.field == ConnectionField.ADDRESS,
            supportingText = issue?.takeIf { it.field == ConnectionField.ADDRESS }?.let { { Text(it.message) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            singleLine = true,
        )
        OutlinedTextField(
            value = settings.secret,
            onValueChange = { settings.editConnection(ConnectionField.CREDENTIAL, it) },
            label = { Text(settings.mode.credentialLabel) },
            modifier = Modifier.fillMaxWidth().focusRequester(credentialFocus),
            isError = issue?.field == ConnectionField.CREDENTIAL,
            supportingText = issue?.takeIf { it.field == ConnectionField.CREDENTIAL }?.let { { Text(it.message) } },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
        )
        if (settings.mode != ConnectionMode.JWT) {
            Row(
                Modifier.fillMaxWidth().toggleable(settings.remember, role = Role.Checkbox,
                    onValueChange = settings::setRememberSecret).padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(settings.remember, onCheckedChange = null)
                Text(appText(R.string.save_credentials), style = MaterialTheme.typography.bodyMedium)
            }
        }
        settings.error?.let { Text(appText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Button(
            onClick = {
                settings.config()?.let {
                    settings.save(it)
                    focus.clearFocus()
                    settings.showSettings = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(appText(R.string.save_connection)) }
    }
}

@Composable
private fun LanguageSetting() {
    val activity = androidx.activity.compose.LocalActivity.current ?: return
    var current by remember(activity) { mutableStateOf(AppLanguage.current(activity)) }
    LifecycleResumeEffect(activity) {
        current = AppLanguage.current(activity)
        onPauseOrDispose { }
    }
    var expanded by remember { mutableStateOf(false) }
    fun label(language: AppLanguage) = when (language) {
        AppLanguage.SYSTEM -> appText(R.string.follow_system)
        AppLanguage.CHINESE -> "简体中文"
        AppLanguage.ENGLISH -> "English"
    }
    Box {
        SettingsLink(appText(R.string.language) + " · " + label(current), Icons.Outlined.ExpandMore) {
            expanded = true
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AppLanguage.entries.forEach { language ->
                DropdownMenuItem(
                    text = { Text(label(language)) },
                    trailingIcon = {
                        if (language == current) Icon(Icons.Outlined.Check, appText(R.string.selected))
                    },
                    onClick = {
                        expanded = false
                        language.applyTo(activity)
                        current = language
                    },
                )
            }
        }
    }
}
