package si.tianze.dotvoice

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.delay

internal object SpeakerPreference {
    private const val TAG = "DotOutput"

    fun external(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_HEARING_AID,
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_DOCK,
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC,
        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> true
        else -> false
    }

    @RequiresApi(31)
    private fun hasExternalOutput(audio: AudioManager) =
        audio.availableCommunicationDevices.any { external(it.type) } ||
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { external(it.type) }

    // Use ChatGPT's own button once. Never compete with Telecom for the audio
    // device, change system volume, or reapply the preference on a route change.
    suspend fun applyOnce(context: Context, allowed: () -> Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        repeat(10) {
            delay(100)
            if (!allowed()) return
            try {
                val service = DotDialService.instance ?: return
                if (service.foregroundPackage() != CHATGPT) return
                if (hasExternalOutput(audio)) {
                    if (BuildConfig.DEBUG) Log.i(TAG, "Keeping external output")
                    return
                }
                if (audio.mode != AudioManager.MODE_IN_COMMUNICATION) return@repeat
                val route = audio.communicationDevice?.type ?: return@repeat
                if (route != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) return
                val switched = service.changeOutput {
                    allowed() && !hasExternalOutput(audio) &&
                        audio.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                if (switched) {
                    delay(200)
                    if (BuildConfig.DEBUG) Log.i(TAG, "Requested speaker once, route=${audio.communicationDevice?.type}")
                    return
                }
            } catch (_: RuntimeException) {
                // Unknown routes, permission changes or a stale window leave the native route untouched.
                return
            }
        }
    }
}
