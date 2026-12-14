package si.tianze.dotvoice

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal enum class IslandAccess {
    UNSUPPORTED, NOTIFICATIONS_OFF, CHANNEL_BLOCKED, PROMOTION_OFF, AVAILABLE,
}

internal enum class IslandStatus { OFF, REQUESTED, PROMOTED, CUSTOM }

internal enum class OfficialOverlay { NONE, ORB, ISLAND }

internal fun CallUiState.officialOverlay(islandEnabled: Boolean) = when {
    !active || phase == CallPhase.STOPPING -> OfficialOverlay.NONE
    islandEnabled -> OfficialOverlay.ISLAND
    else -> OfficialOverlay.ORB
}

internal enum class IslandStyle(private val titleId: Int) {
    CUSTOM(R.string.island_custom), SYSTEM(R.string.island_system);

    val title get() = appText(titleId)
}

internal enum class IslandSize(private val titleId: Int) {
    AUTO(R.string.size_auto), LARGE(R.string.size_large), SMALL(R.string.size_small);

    val title get() = appText(titleId)
}

internal fun IslandSize.showLabel(chip: IslandChip, settled: Boolean) = when (this) {
    IslandSize.LARGE -> true
    IslandSize.SMALL -> false
    IslandSize.AUTO -> chip != IslandChip.LISTENING || !settled
}

internal fun islandAccess(context: Context): IslandAccess {
    if (Build.VERSION.SDK_INT < 36) return IslandAccess.UNSUPPORTED
    return try {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(CallService.CHANNEL_ID)
        when {
            !manager.areNotificationsEnabled() -> IslandAccess.NOTIFICATIONS_OFF
            channel != null && channel.importance <= NotificationManager.IMPORTANCE_MIN -> IslandAccess.CHANNEL_BLOCKED
            !manager.canPostPromotedNotifications() -> IslandAccess.PROMOTION_OFF
            else -> IslandAccess.AVAILABLE
        }
    } catch (_: RuntimeException) {
        IslandAccess.UNSUPPORTED
    }
}

// Only a new, ready assistant call may request promotion. Reopening never needs credentials.
internal inline fun islandOnWake(
    enabled: Boolean, style: IslandStyle, canStart: Boolean, active: Boolean, access: () -> IslandAccess,
) = when {
    !enabled || !canStart || active -> IslandStatus.OFF
    style == IslandStyle.CUSTOM -> IslandStatus.CUSTOM
    access() == IslandAccess.AVAILABLE -> IslandStatus.REQUESTED
    else -> IslandStatus.OFF
}

internal val CallUiState.canReopenIsland: Boolean
    get() = active && phase != CallPhase.STOPPING && island != IslandStatus.OFF

// SystemUI can still decline a structurally valid Live Update. Give the asynchronous
// foreground notification time to appear, then let the session fall back to the orb.
internal suspend fun isCallPromoted(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 36) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    for (wait in listOf(120L, 250L, 450L)) {
        delay(wait)
        val promoted = withContext(Dispatchers.IO) {
            try {
                manager.activeNotifications.any {
                    it.id == CallService.NOTIFICATION_ID && it.tag == null &&
                        it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0
                }
            } catch (_: RuntimeException) {
                false
            }
        }
        if (promoted) return true
    }
    return false
}

// Some devices show just the small icon when another live activity shares the status bar.
internal enum class IslandChip(private val labelId: Int, val icon: Int) {
    CONNECTING(R.string.chip_connecting, R.drawable.ic_island_connecting),
    LISTENING(R.string.chip_listening, R.drawable.ic_island_dot),
    MUTED(R.string.chip_muted, R.drawable.ic_island_muted),
    SPEAKING(R.string.chip_speaking, R.drawable.ic_island_dot_reply),
    STOPPING(R.string.chip_stopping, R.drawable.ic_island_hang_up);

    val label get() = appText(labelId)
}

internal enum class IslandLaunch { VERIFYING, CONNECTING, READY, SHOW_ORB, DISMISS }

internal val CallUiState.islandLaunch: IslandLaunch
    get() = when {
        phase == CallPhase.IDLE || phase == CallPhase.STOPPING -> IslandLaunch.DISMISS
        phase == CallPhase.ERROR || island == IslandStatus.OFF -> IslandLaunch.SHOW_ORB
        island == IslandStatus.REQUESTED -> IslandLaunch.VERIFYING
        inConversation -> IslandLaunch.READY
        else -> IslandLaunch.CONNECTING
    }

// Give fast connections a readable confirmation and avoid covering a slow connection indefinitely.
internal fun IslandLaunch.remainingMs(elapsedMs: Long, reopened: Boolean = false): Long {
    if (reopened) return (5_000L - elapsedMs).coerceAtLeast(0L)
    val limit = (4_500L - elapsedMs).coerceAtLeast(0L)
    return if (this == IslandLaunch.READY) maxOf(1_250L, 2_200L - elapsedMs).coerceAtMost(limit) else limit
}

internal data class CallNotice(
    val text: String,
    val chip: IslandChip?,
    val muteAction: Boolean?,
    val custom: Boolean = false,
) {
    val islandHint: String
        get() = if (chip == IslandChip.SPEAKING && muteAction == false) appText(R.string.expand_muted)
            else appText(R.string.expand_orb)
}

internal fun CallUiState.notice(): CallNotice {
    if (island == IslandStatus.OFF) return CallNotice(statusTitle, null, null)
    val chip = when (phase) {
        CallPhase.AUTHORIZING, CallPhase.JOINING, CallPhase.WAITING_FOR_BRIDGE, CallPhase.CONNECTING -> IslandChip.CONNECTING
        CallPhase.LISTENING -> if (muted) IslandChip.MUTED else IslandChip.LISTENING
        CallPhase.SPEAKING -> IslandChip.SPEAKING
        CallPhase.STOPPING -> IslandChip.STOPPING
        CallPhase.IDLE, CallPhase.ERROR -> null
    }
    val text = if (phase == CallPhase.SPEAKING && muted) appText(R.string.status_muted, statusTitle) else statusTitle
    return CallNotice(text, chip, if (inConversation) !muted else null, custom = island == IslandStatus.CUSTOM)
}
