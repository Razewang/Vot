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

internal enum class ConnectionMode(val title: String, val defaultEndpoint: String, val credentialLabel: String) {
    ACCESS("LiveKit 口令", "", "连接口令"),
    JWT("LiveKit JWT", "", "短期 LiveKit JWT"),
    WEBSOCKET("WebSocket", "", "Dotdot 访问令牌"),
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
            return ConnectionIssue(ConnectionField.ADDRESS, "请输入以 $scheme:// 开头的服务地址。")
        }
        val message = when {
            secret.isBlank() -> "请输入${mode.credentialLabel}。"
            secret.length > 8192 || secret.any { it.isWhitespace() || it.code !in 33..126 } ->
                "${mode.credentialLabel}包含无效字符。"
            mode == ConnectionMode.ACCESS && ':' in secret ->
                "连接口令包含无效字符。"
            mode == ConnectionMode.JWT && !JWT_FORMAT.matches(secret) ->
                "请输入完整的 LiveKit JWT。"
            mode == ConnectionMode.JWT && expiredJwt(secret) ->
                "LiveKit JWT 已过期。请从服务器签发新的 JWT。"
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

internal enum class CallPhase(val title: String) {
    IDLE("随时开聊"),
    AUTHORIZING("正在连接 Dot"),
    JOINING("正在连接 Dot"),
    WAITING_FOR_BRIDGE("正在连接 Dot"),
    CONNECTING("正在连接 Dot"),
    LISTENING("可以说话了"),
    SPEAKING("Dot 正在回复"),
    STOPPING("正在挂断"),
    ERROR("连接中断");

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
    val statusTitle get() = if (muted && phase == CallPhase.LISTENING) "麦克风已静音" else phase.title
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
    "auth_required" -> "服务器上的 ChatGPT 会话需要重新登录。"
    "microphone_unavailable", "microphone_unsubscribed", "microphone_ended" -> "语音桥未收到麦克风音频。请重新通话。"
    "bridge_timeout" -> "Dot 启动超时。请稍后重试。"
    "dotdot_busy", "busy", "session_busy" -> "Dot 正在处理另一通通话。请稍后重试。"
    "dotdot_incompatible_protocol", "invalid_audio_format", "protocol_mismatch" -> "服务器使用的语音协议不兼容。"
    "dotdot_connection_failed", "bridge_error" -> "语音桥无法连接 Dot 服务。"
    else -> "Dot 服务结束了通话。请重试。"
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
    val url = secureUrl(config.endpoint, "https") ?: throw CallFailure("授权服务地址无效。")
    val request = Request.Builder().url(url).post(ByteArray(0).toRequestBody())
        .header("Authorization", Credentials.basic("dot", config.secret))
        .header("Cache-Control", "no-store")
        .build()
    return suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(CallFailure("无法访问授权服务。请检查地址和网络。"))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        when (it.code) {
                            401, 403 -> throw CallFailure("连接口令无效或无权进入语音房。")
                            404 -> throw CallFailure("这个地址没有提供授权接口。请检查设置，或使用 LiveKit JWT。")
                        }
                        if (!it.isSuccessful) throw CallFailure("授权失败（HTTP ${it.code}）。")
                        val body = it.body
                        val source = body.source()
                        if (source.request(16385)) throw CallFailure("授权服务返回的内容过大。")
                        val data = parseObject(source.readUtf8())
                        val liveUrl = data?.string("url")
                        val token = data?.string("token")
                        if (liveUrl == null || secureUrl(liveUrl, "wss") == null ||
                            token == null || !JWT_FORMAT.matches(token)
                        ) {
                            throw CallFailure("授权服务返回的房间凭据无效。")
                        }
                        LiveKitCredentials(liveUrl, token)
                    }
                }.recoverCatching {
                    if (it is CallFailure) throw it
                    throw CallFailure("读取授权响应失败。请重试。")
                }
                continuation.resumeWith(result)
            }
        })
    }
}
