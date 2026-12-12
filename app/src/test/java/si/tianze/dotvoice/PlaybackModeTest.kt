package si.tianze.dotvoice

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackModeTest {
    @Test fun neverSelectSpeakerOverHeadsetAudio() {
        for (type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_HEARING_AID)) {
            assertEquals(true, SpeakerPreference.external(type))
        }
        assertEquals(false, SpeakerPreference.external(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE))
        assertEquals(false, SpeakerPreference.external(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
    }

    @Test fun upgradesAndUnknownValuesKeepTheOriginalCallPath() {
        assertEquals(PlaybackMode.CALL, PlaybackMode.restore(null))
        assertEquals(PlaybackMode.CALL, PlaybackMode.restore("unknown"))
        assertEquals(PlaybackMode.CALL, CallUiState(CallPhase.LISTENING).playback)
        for (mode in ConnectionMode.entries) {
            assertEquals(PlaybackMode.CALL, CallConfig(mode, "", "").playback)
        }
    }

    @Test fun mediaRoutingAndVolumeKeysUseTheSameStream() {
        val selected = PlaybackMode.restore("MEDIA")
        assertEquals(AudioManager.MODE_NORMAL, selected.mode)
        assertEquals(AudioAttributes.USAGE_MEDIA, selected.usage)
        assertEquals(AudioManager.STREAM_MUSIC, selected.stream)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, PlaybackMode.CALL.mode)
        assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, PlaybackMode.CALL.usage)
        assertEquals(AudioManager.STREAM_VOICE_CALL, PlaybackMode.CALL.stream)
    }

    @Test fun activeCallKeepsItsPlaybackProfileAcrossStateChanges() {
        for (mode in ConnectionMode.entries) {
            val config = CallConfig(mode, "", "", playback = PlaybackMode.MEDIA)
            val state = CallUiState(CallPhase.AUTHORIZING, mode, playback = config.playback)
            assertEquals(PlaybackMode.MEDIA, state.copy(phase = CallPhase.LISTENING, muted = true).playback)
        }
    }
}
