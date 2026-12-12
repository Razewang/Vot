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
            IconButton(onClick = openSettings) { Icon(Icons.Outlined.Settings, "设置") }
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
                        settings.official && call.phase == CallPhase.IDLE -> if (ready) "随时呼叫 Dot" else "设置自动拨号"
                        settings.official && call.inConversation && !call.muted -> "Dot 通话中"
                        call.phase == CallPhase.IDLE && !ready -> "连接到 Dot"
                        else -> call.statusTitle
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                val message = if (call.phase == CallPhase.SPEAKING && call.muted) "麦克风已静音"
                    else settings.error ?: call.message ?: when {
                        !settings.official || call.active -> null
                        !ready -> "开启无障碍服务，让 Dot Voice 帮你点按通话按钮。"
                        else -> "通过官方 ChatGPT 通话 · 无需预先打开"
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
        Text("媒体音量 · ${call.inputName ?: "系统麦克风"}", modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant)
    }
    if (call.active && !settings.official && call.playback == PlaybackMode.CALL) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { menuOpen = true }, enabled = call.phase != CallPhase.STOPPING) {
                    Text(call.inputName ?: "选择麦克风", modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.ExpandMore, "切换麦克风", Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    MicrophonePreference.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.title) }, trailingIcon = {
                            if (option == settings.microphone) Icon(Icons.Outlined.Check, "已选择")
                        }, onClick = {
                            menuOpen = false
                            selectMicrophone(option)
                        })
                    }
                }
            }
        }
        if (!settings.showSettings) settings.microphoneError?.let {
            Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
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
                        if (call.muted) "恢复麦克风" else "静音")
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
                call.active -> "挂断"
                !ready && settings.official -> "设置自动拨号"
                !ready -> "设置连接"
                call.phase == CallPhase.ERROR -> "重新通话"
                else -> "开始通话"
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
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回通话") }
        Text("设置", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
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
        SettingsSection("通话方式") {
            if (!active) {
                IslandOptions("使用", listOf(true, false), settings.official,
                    { if (it) "官方 ChatGPT" else "自建服务" }, settings::chooseOfficial)
            }
            if (settings.official) OfficialSettings(settings) else ConnectionSettings(settings)
        }
        if (!settings.official) SettingsSection("音频输出") {
            IslandOptions("默认播放", PlaybackMode.entries, settings.playback, { it.title }, settings::choosePlayback)
            val description = when (settings.playback) {
                PlaybackMode.CALL -> "使用通话音量，可选择手机或蓝牙耳机麦克风。"
                PlaybackMode.MEDIA -> "跟随系统媒体音量和输出设备。麦克风由系统选择，可能使用手机收音。需要耳机麦克风时请选择通话音。"
            }
            Text(if (active) "下次通话生效。$description" else description,
                Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsSection("应用") {
            SettingsLink("默认数字助理", Icons.Outlined.ChevronRight, assistantSettings)
            SettingsDivider()
            AssistantIslandOption(settings, islandSettings)
            SettingsDivider()
            Row(
                Modifier.fillMaxWidth().toggleable(settings.darkMode, role = Role.Switch, onValueChange = settings::setDark)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("深色模式", Modifier.weight(1f))
                Switch(checked = settings.darkMode, onCheckedChange = null)
            }
        }
        if (!settings.official && settings.playback == PlaybackMode.CALL) SettingsSection("麦克风") {
            MicrophoneOption(MicrophonePreference.PHONE, settings.microphone, Icons.Outlined.Mic, selectMicrophone)
            SettingsDivider()
            MicrophoneOption(MicrophonePreference.BLUETOOTH, settings.microphone, Icons.Outlined.BluetoothAudio, selectMicrophone)
            Text(
                settings.microphoneError ?: "耳机支持通话时优先使用耳机麦克风，断开后切回手机。",
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 13.dp),
                color = if (settings.microphoneError != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SettingsSection("关于") {
            SettingsLink("GitHub 仓库", Icons.Outlined.ChevronRight, openRepository)
            SettingsDivider()
            AboutRow("版本", BuildConfig.VERSION_NAME)
            SettingsDivider()
            AboutRow("作者", "Razewang")
            SettingsDivider()
            AboutRow("许可证", "Apache 2.0")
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
            Toast.makeText(context, "请在系统设置中搜索对应权限。", Toast.LENGTH_LONG).show()
        }
    }
    Text("先登录 ChatGPT 并确认可拨打 Dot。首次从首页开始通话，若系统询问是否允许打开 ChatGPT，选择「始终允许」。",
        Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
    SettingsDivider()
    SettingsLink("自动拨号 · " + if (dial) "已开启" else "去开启", Icons.Outlined.ChevronRight) {
        open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }
    Text("在无障碍设置中开启「Dot Voice 自动拨号」。仅在拨号或点按音频时查找 ChatGPT 对应的按钮。",
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsDivider()
    SettingsLink("通话控制 · " + if (listener) "已开启" else "可选", Icons.Outlined.ChevronRight) {
        open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
    Text("通知使用权可读取所有通知。这里只处理 ChatGPT 的 Dot 通话通知，用于光带球和灵动岛的静音、挂断。",
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsDivider()
    if (Build.VERSION.SDK_INT >= 31) {
        ReturnOption("默认扬声器", settings.speakerFirst,
            if (!listener) "需要开启「通话控制」。未连接耳机时，拨号后自动切换到扬声器。"
            else "仅在使用手机听筒时自动外放，耳机优先。仍使用通话音量，通话中可用音量键调整。",
            settings::chooseSpeakerFirst)
        SettingsDivider()
    }
    ReturnOption("拨号后自动返回", settings.autoReturn,
        if (!listener) "需要开启上方「通话控制」以确认通话已开始。"
        else "从桌面唤起就回桌面，从应用唤起则返回原应用。已授权 Shizuku 时优先恢复原任务。仅临时使用前台包名和任务编号。",
        settings::chooseAutoReturn)
    SettingsDivider()
    if (settings.autoReturn && context.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) {
        ReturnOption("尝试小窗启动", settings.smallLaunch,
            "请求以较小窗口启动。系统可能只显示缩放过渡，或仍然全屏打开。", settings::chooseSmallLaunch)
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
            Text("Shizuku 音量律动", Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = null)
        }
        Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text("可选，需授权系统 Shell。麦克风音量控制球体大小，Dot 的声音带动两条光带。安静时球体轻微呼吸。仅读取电平，不录音。",
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
        SettingsDivider()
        SettingsLink("后台弹出界面", Icons.Outlined.ChevronRight) {
            open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}")
        }
        Text("长按电源键前，请在「权限管理 → 其他权限」允许后台弹出界面。无需开启锁屏显示。",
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
        settings.official && !enabled -> "长按唤起底部光带球，开启后改用顶部灵动岛。"
        settings.official -> "点按展开通话卡片，关闭后长按唤起光带球。"
        !enabled -> "长按唤醒后，在屏幕顶部显示通话状态。"
        custom -> "点按灵动岛即可展开或收起通话卡片。"
        access == IslandAccess.UNSUPPORTED -> "此设备不支持系统实时通知，请选择自绘。"
        access == IslandAccess.NOTIFICATIONS_OFF -> "请允许 Dot Voice 发送通知。当前使用语音球。"
        access == IslandAccess.CHANNEL_BLOCKED -> "请开启「语音通话」通知并允许显示状态栏图标。当前使用语音球。"
        access == IslandAccess.PROMOTION_OFF -> "请允许实时通知。系统未允许时使用语音球。"
        else -> "唤醒后，顶部卡片会自动收起。点按通知正文或再次长按可重新展开。"
    }
    Row(
        Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch,
            onValueChange = settings::setIslandEnabled).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("灵动岛")
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
    if (!enabled) return
    if (!settings.official && (access != IslandAccess.UNSUPPORTED || !custom)) {
        IslandOptions("显示方式", IslandStyle.entries, settings.islandStyle, { it.title }, settings::selectIslandStyle)
    }
    if (custom) {
        IslandOptions("收起大小", IslandSize.entries, settings.islandSize, { it.title }, settings::selectIslandSize)
        val summary = when (settings.islandSize) {
            IslandSize.AUTO -> "聆听几秒后缩成小岛，连接、回复和静音时显示大岛。小米热点占用中央时优先显示小岛。"
            IslandSize.LARGE -> "大岛同时显示状态图标和文字。"
            IslandSize.SMALL -> "小岛仅显示状态图标。"
        }
        Text(summary, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().toggleable(settings.belowStatusBar, role = Role.Switch,
                onValueChange = settings::setIslandBelowBar).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("移到状态栏下方")
                Text("与其他系统图标重叠时开启", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = settings.belowStatusBar, onCheckedChange = null)
        }
    } else if (access != IslandAccess.AVAILABLE && access != IslandAccess.UNSUPPORTED) {
        TextButton(onClick = { openSettings(access) }, modifier = Modifier.padding(start = 4.dp)) {
            Text(if (access == IslandAccess.PROMOTION_OFF) "打开实时通知设置" else "打开通知设置")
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
            label = { Text(if (settings.mode == ConnectionMode.ACCESS) "授权接口地址" else "语音服务地址") },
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
                Text("在此设备保存凭据", style = MaterialTheme.typography.bodyMedium)
            }
        }
        settings.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Button(
            onClick = {
                settings.config()?.let {
                    settings.save(it)
                    focus.clearFocus()
                    settings.showSettings = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存连接") }
    }
}
