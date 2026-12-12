package si.tianze.dotvoice

import android.app.Notification
import android.app.PendingIntent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow

internal data class DotControls(
    val key: String,
    val hangUp: PendingIntent,
    val microphone: PendingIntent?,
    val muted: Boolean,
)

internal enum class DotAction { END, MUTE, UNMUTE }

internal fun dotAction(label: String) = when (label.trim().lowercase()) {
    "挂断", "结束通话", "hang up", "end call" -> DotAction.END
    "静音", "mute" -> DotAction.MUTE
    "取消静音", "恢复麦克风", "unmute" -> DotAction.UNMUTE
    else -> null
}

class DotCallListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected.value = true
        activeNotifications?.firstOrNull { it.isDotCall() }?.let(::onNotificationPosted)
    }

    override fun onListenerDisconnected() {
        connected.value = false
        OfficialCall.removeControls()
    }

    private fun StatusBarNotification.isDotCall() = packageName == CHATGPT &&
        notification.category == Notification.CATEGORY_CALL && Build.VERSION.SDK_INT >= 26 &&
        notification.channelId == "codex_realtime_voice"

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!sbn.isDotCall()) return
        ShizukuAudio.init(this)
        val actions = sbn.notification.actions.orEmpty().filter { it.actionIntent?.creatorPackage == CHATGPT }
            .associateBy { dotAction(it.title.toString()) }
        val end = actions[DotAction.END]?.actionIntent ?: return
        val unmute = actions[DotAction.UNMUTE]?.actionIntent
        OfficialCall.updateControls(DotControls(sbn.key, end,
            unmute ?: actions[DotAction.MUTE]?.actionIntent, unmute != null), applicationContext)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == CHATGPT) OfficialCall.removeControls(sbn.key)
    }

    companion object {
        internal val connected = MutableStateFlow(false)
    }
}
