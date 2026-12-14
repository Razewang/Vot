package si.tianze.dotvoice

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.ByteString.Companion.decodeBase64
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class ConnectionMode(private val titleId: Int, val defaultEndpoint: String, private val credentialLabelId: Int) {
    ACCESS(R.string.livekit_passcode, "", R.string.passcode),
    JWT(R.string.livekit_jwt, "", R.string.short_jwt),
    WEBSOCKET(R.string.websocket, "", R.string.dotdot_token);

    val title get() = appText(titleId)
    val credentialLabel get() = appText(credentialLabelId)
}

internal enum class ConnectionField { ADDRESS, CREDENTIAL }
internal data class ConnectionIssue(val field: ConnectionField, val message: String)

internal class CallConfig(
    val mode: ConnectionMode,
    val endpoint: String,
    val secret: String,
    val microphone: MicrophonePreference = MicrophonePreference.PHONE,
    val playback: PlaybackMode = PlaybackMode.CALL,
) {
    fun validate() {
        validationIssue()?.let { throw CallFailure(it.message) }
    }

    fun validationIssue(): ConnectionIssue? {
        val scheme = if (mode == ConnectionMode.ACCESS) "https" else "wss"
        if (secureUrl(endpoint, scheme) == null) {
            return ConnectionIssue(ConnectionField.ADDRESS, appText(R.string.address_required, scheme))
        }
        val message = when {
            secret.isBlank() -> appText(R.string.credential_required, mode.credentialLabel)
            secret.length > 8192 || secret.any { it.isWhitespace() || it.code !in 33..126 } ->
                appText(R.string.credential_invalid, mode.credentialLabel)
            mode == ConnectionMode.ACCESS && ':' in secret ->
                appText(R.string.passcode_invalid)
            mode == ConnectionMode.JWT && !JWT_FORMAT.matches(secret) ->
                appText(R.string.jwt_required)
            mode == ConnectionMode.JWT && expiredJwt(secret) ->
                appText(R.string.jwt_expired)
            else -> return null
        }
        return ConnectionIssue(ConnectionField.CREDENTIAL, message)
    }
}

internal fun secureUrl(endpoint: String, scheme: String): HttpUrl? {
    if (!endpoint.startsWith("$scheme://") || endpoint.any { it.isWhitespace() || it == '\\' }) return null
    val parsed = runCatching { URI(endpoint) }.getOrNull() ?: return null
    if (parsed.rawAuthority.isNullOrEmpty() || parsed.rawUserInfo != null || parsed.rawFragment != null) return null
    val url = ("https" + endpoint.substring(scheme.length)).toHttpUrlOrNull() ?: return null
    return url.takeIf { it.username.isEmpty() && it.password.isEmpty() }
}

private val JWT_FORMAT = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")

private fun expiredJwt(token: String): Boolean {
    val claims = token.substringAfter('.').substringBefore('.').decodeBase64()?.utf8() ?: return false
    val expiry = parseObject(claims)?.get("exp")?.toString()?.toLongOrNull() ?: return false
    return expiry < System.currentTimeMillis() / 1000 - 60
}

internal class CallFailure(message: String) : Exception(message)

internal enum class CallPhase(private val titleId: Int) {
    IDLE(R.string.ready_chat),
    AUTHORIZING(R.string.connecting_dot),
    JOINING(R.string.connecting_dot),
    WAITING_FOR_BRIDGE(R.string.connecting_dot),
    CONNECTING(R.string.connecting_dot),
    LISTENING(R.string.listening),
    SPEAKING(R.string.speaking),
    STOPPING(R.string.stopping),
    ERROR(R.string.disconnected);

    val title get() = appText(titleId)

    val inConversation get() = this == LISTENING || this == SPEAKING
    val isConnecting get() = when (this) {
        AUTHORIZING, JOINING, WAITING_FOR_BRIDGE, CONNECTING -> true
        else -> false
    }
}

internal data class CallUiState(
    val phase: CallPhase = CallPhase.IDLE,
    val mode: ConnectionMode? = null,
    val muted: Boolean = false,
    val message: String? = null,
    val inputName: String? = null,
    val island: IslandStatus = IslandStatus.OFF,
    val playback: PlaybackMode = PlaybackMode.CALL,
) {
    val active get() = phase != CallPhase.IDLE && phase != CallPhase.ERROR
    val inConversation get() = phase.inConversation
    val statusTitle get() = if (muted && phase == CallPhase.LISTENING) appText(R.string.assistant_muted) else phase.title
}

internal interface CallTransport {
    suspend fun run(update: (CallPhase) -> Unit)
    suspend fun setMuted(muted: Boolean)
}

internal fun parseObject(text: String): JsonObject? =
    runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()

internal fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

internal fun bridgeError(code: String?): CallFailure = CallFailure(when (code) {
    "auth_required" -> appText(R.string.auth_required)
    "microphone_unavailable", "microphone_unsubscribed", "microphone_ended" -> appText(R.string.bridge_no_mic)
    "bridge_timeout" -> appText(R.string.dot_timeout)
    "dotdot_busy", "busy", "session_busy" -> appText(R.string.dot_busy)
    "dotdot_incompatible_protocol", "invalid_audio_format", "protocol_mismatch" -> appText(R.string.protocol_error)
    "dotdot_connection_failed", "bridge_error" -> appText(R.string.bridge_connection_failed)
    else -> appText(R.string.dot_ended)
})

internal val secureHttp = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build()

internal class LiveKitCredentials(val url: String, val token: String)

internal suspend fun liveKitCredentials(
    config: CallConfig,
    client: OkHttpClient = secureHttp,
): LiveKitCredentials {
    if (config.mode == ConnectionMode.JWT) return LiveKitCredentials(config.endpoint, config.secret)
    val url = secureUrl(config.endpoint, "https") ?: throw CallFailure(appText(R.string.auth_url_invalid))
    val request = Request.Builder().url(url).post(ByteArray(0).toRequestBody())
        .header("Authorization", Credentials.basic("dot", config.secret))
        .header("Cache-Control", "no-store")
        .build()
    return suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(CallFailure(appText(R.string.auth_unreachable)))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        when (it.code) {
                            401, 403 -> throw CallFailure(appText(R.string.auth_denied))
                            404 -> throw CallFailure(appText(R.string.auth_missing))
                        }
                        if (!it.isSuccessful) throw CallFailure(appText(R.string.auth_http, it.code))
                        val body = it.body
                        val source = body.source()
                        if (source.request(16385)) throw CallFailure(appText(R.string.auth_too_large))
                        val data = parseObject(source.readUtf8())
                        val liveUrl = data?.string("url")
                        val token = data?.string("token")
                        if (liveUrl == null || secureUrl(liveUrl, "wss") == null ||
                            token == null || !JWT_FORMAT.matches(token)
                        ) {
                            throw CallFailure(appText(R.string.room_invalid))
                        }
                        LiveKitCredentials(liveUrl, token)
                    }
                }.recoverCatching {
                    if (it is CallFailure) throw it
                    throw CallFailure(appText(R.string.auth_read_failed))
                }
                continuation.resumeWith(result)
            }
        })
    }
}
