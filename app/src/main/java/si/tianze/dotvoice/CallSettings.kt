package si.tianze.dotvoice

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class CallSettings(application: Application) : AndroidViewModel(application) {
    private val prefs = preferences(application)
    var official by mutableStateOf(useOfficial(application))
        private set

    fun chooseOfficial(enabled: Boolean) {
        official = enabled
        error = null
        prefs.edit { putBoolean("official", enabled) }
    }

    var mode by mutableStateOf(
        ConnectionMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: ConnectionMode.JWT,
    )
        private set
    var endpoint by mutableStateOf(readEndpoint(mode))
    var secret by mutableStateOf(readSecret(mode))
    var remember by mutableStateOf(mode != ConnectionMode.JWT && secret.isNotEmpty())
        private set
    var showSettings by mutableStateOf(false)
    var error by mutableStateOf<Int?>(null)
    private var invalidField by mutableStateOf<ConnectionField?>(null)
    val fieldIssue get() = invalidField?.let { field ->
        draft().validationIssue()?.takeIf { it.field == field }
    }
    var validationAttempt by mutableIntStateOf(0)
        private set
    var darkMode by mutableStateOf(isDarkMode(application))
        private set
    var assistantIsland by mutableStateOf(prefs.getBoolean("assistant_island", false))
        private set
    var officialIsland by mutableStateOf(officialIslandEnabled(application))
        private set
    var autoReturn by mutableStateOf(autoReturnEnabled(application))
        private set
    var speakerFirst by mutableStateOf(speakerFirstEnabled(application))
        private set

    fun chooseSpeakerFirst(enabled: Boolean) {
        speakerFirst = enabled
        prefs.edit { putBoolean("official_speaker_first", enabled) }
    }
    var smallLaunch by mutableStateOf(smallLaunchEnabled(application))
        private set

    fun chooseAutoReturn(enabled: Boolean) {
        autoReturn = enabled
        prefs.edit { putBoolean("auto_return", enabled) }
    }

    fun chooseSmallLaunch(enabled: Boolean) {
        smallLaunch = enabled
        prefs.edit { putBoolean("small_launch", enabled) }
    }
    var islandStyle by mutableStateOf(IslandStyle.entries.firstOrNull {
        it.name == prefs.getString("island_style", null)
    } ?: IslandStyle.CUSTOM)
        private set
    var islandSize by mutableStateOf(islandSizePreference(application))
        private set
    var belowStatusBar by mutableStateOf(belowStatusBarPreference(application))
        private set
    var microphone by mutableStateOf(microphonePreference(application))
        private set
    var playback by mutableStateOf(PlaybackMode.restore(prefs.getString("playback", null)))
        private set
    fun choosePlayback(next: PlaybackMode) {
        playback = next
        prefs.edit { putString("playback", next.name) }
    }
    var microphoneError by mutableStateOf<Int?>(null)
    var pendingCall: CallConfig? = null

    fun setDark(enabled: Boolean) {
        darkMode = enabled
        prefs.edit { putBoolean("dark_mode", enabled) }
    }

    fun setIslandEnabled(enabled: Boolean) {
        if (official) {
            officialIsland = enabled
            prefs.edit { putBoolean("official_island", enabled) }
            return
        }
        assistantIsland = enabled
        prefs.edit { putBoolean("assistant_island", enabled) }
    }

    fun selectIslandStyle(style: IslandStyle) {
        islandStyle = style
        prefs.edit { putString("island_style", style.name) }
    }

    fun selectIslandSize(size: IslandSize) {
        islandSize = size
        prefs.edit { putString("island_size", size.name) }
    }

    fun setIslandBelowBar(enabled: Boolean) {
        belowStatusBar = enabled
        prefs.edit { putBoolean("island_below", enabled) }
    }

    fun selectMicrophone(preference: MicrophonePreference) {
        microphone = preference
        microphoneError = null
        prefs.edit { putString("microphone", preference.name) }
    }

    fun select(next: ConnectionMode) {
        if (mode == next) return
        prefs.edit {
            putString("endpoint_${mode.name}", endpoint.trim())
            putString("mode", next.name)
        }
        mode = next
        endpoint = readEndpoint(mode)
        secret = readSecret(mode)
        remember = mode != ConnectionMode.JWT && secret.isNotEmpty()
        error = null
        invalidField = null
    }

    fun setRememberSecret(value: Boolean) {
        remember = value && mode != ConnectionMode.JWT
        if (!remember) prefs.edit { remove(secretKey(mode)) }
    }

    private fun draft() = CallConfig(mode, endpoint.trim(), secret.trim(), microphone, playback)
    val connectionReady get() = official || draft().validationIssue() == null

    fun editConnection(field: ConnectionField, value: String) {
        when (field) {
            ConnectionField.ADDRESS -> endpoint = value
            ConnectionField.CREDENTIAL -> secret = value
        }
        if (invalidField == field) invalidField = null
        error = null
    }

    fun config(): CallConfig? {
        val config = draft()
        invalidField = config.validationIssue()?.field
        error = null
        if (invalidField != null) {
            showSettings = true
            validationAttempt++
            return null
        }
        return config
    }

    fun save(config: CallConfig) {
        if (config.mode == ConnectionMode.JWT) sessionJwt = config.secret
        val editor = prefs.edit().putString("mode", config.mode.name)
            .putString("endpoint_${config.mode.name}", config.endpoint)
        val name = secretKey(config.mode)
        if (remember && config.mode != ConnectionMode.JWT) {
            try {
                editor.putString(name, CredentialsStore.encrypt(name, config.secret))
            } catch (_: Exception) {
                editor.remove(name)
                remember = false
                error = R.string.save_failed
            }
        } else {
            editor.remove(name)
        }
        editor.apply()
    }

    private fun readEndpoint(mode: ConnectionMode) =
        prefs.getString("endpoint_${mode.name}", mode.defaultEndpoint).orEmpty()

    private fun readSecret(mode: ConnectionMode): String {
        if (mode == ConnectionMode.JWT) return sessionJwt
        val name = secretKey(mode)
        val stored = prefs.getString(name, null) ?: return ""
        return try {
            CredentialsStore.decrypt(name, stored)
        } catch (_: Exception) {
            prefs.edit { remove(name) }
            ""
        }
    }

    private fun secretKey(mode: ConnectionMode) = "secret_${mode.name}"

    companion object {
        private var sessionJwt = ""

        fun useOfficial(context: Context) = preferences(context).getBoolean("official", true)
        fun officialIslandEnabled(context: Context) = preferences(context).getBoolean("official_island", true)
        fun autoReturnEnabled(context: Context) = preferences(context).getBoolean("auto_return", false)
        fun speakerFirstEnabled(context: Context) = preferences(context).getBoolean("official_speaker_first", false)
        fun smallLaunchEnabled(context: Context) = preferences(context).getBoolean("small_launch", false)

        internal fun preferences(context: Context) =
            context.getSharedPreferences("voice_settings", Context.MODE_PRIVATE)

        fun islandSizePreference(context: Context): IslandSize {
            val saved = preferences(context).getString("island_size", null)
            return IslandSize.entries.firstOrNull { it.name == saved } ?: IslandSize.AUTO
        }

        fun belowStatusBarPreference(context: Context) = preferences(context).getBoolean("island_below", false)

        fun isDarkMode(context: Context): Boolean {
            val systemDark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            return preferences(context).getBoolean("dark_mode", systemDark)
        }

        fun microphonePreference(context: Context): MicrophonePreference {
            val saved = preferences(context).getString("microphone", null)
            return MicrophonePreference.entries.firstOrNull { it.name == saved } ?: MicrophonePreference.PHONE
        }
    }
}

private object CredentialsStore {
    private const val ALIAS = "dot_voice_connection"
    private const val CIPHER = "AES/GCM/NoPadding"

    fun encrypt(profile: String, value: String): String {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(profile.encodeToByteArray())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.encodeToByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(profile: String, value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size > 12)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(profile.encodeToByteArray())
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build(),
            )
        }.generateKey()
    }
}
