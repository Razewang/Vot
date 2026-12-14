package si.tianze.dotvoice

import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest : LocalizedTest() {
    @Test
    fun connectionProfilesRejectUnsafeUrlsAndInvalidCredentials() {
        for (url in listOf(
            "ws://example.test", "wss://user:secret@example.test", "wss://example.test/#secret",
            "wss://@example.test", "wss:///example.test",
        )) {
            assertNull(secureUrl(url, "wss"))
        }
        assertNotNull(secureUrl("wss://example.test/dot-livekit", "wss"))
        assertNotNull(secureUrl("https://example.test:8443/dot-voice/token", "https"))
        assertThrows(CallFailure::class.java) {
            CallConfig(ConnectionMode.JWT, "wss://example.test", "fake").validate()
        }
        assertThrows(CallFailure::class.java) {
            CallConfig(ConnectionMode.WEBSOCKET, "wss://example.test", "test\r\nheader").validate()
        }
        val expired = assertThrows(CallFailure::class.java) {
            CallConfig(ConnectionMode.JWT, "wss://example.test", "e30.eyJleHAiOjF9.test").validate()
        }
        assertTrue(expired.message.orEmpty().contains("过期"))
    }

    @Test
    fun dotdotHandshakeMatchesTheBridgeProtocol() {
        val hello = checkNotNull(parseObject(DotWire.hello()))
        val welcome = checkNotNull(parseObject(
            """{"type":"welcome","protocol_version":1,"session_state":"idle","audio_format":${hello["audio_format"]}}""",
        ))
        DotWire.validateWelcome(welcome)
        welcome.addProperty("session_state", "listening")
        val busy = assertThrows(CallFailure::class.java) { DotWire.validateWelcome(welcome) }
        assertTrue(busy.message.orEmpty().contains("另一通"))
        welcome.addProperty("session_state", "idle")
        welcome.getAsJsonObject("audio_format").addProperty("sample_rate", 48000)
        assertThrows(CallFailure::class.java) { DotWire.validateWelcome(welcome) }
    }

    @Test
    fun pcmFrameUsesBigEndianSequenceAndPreservesPcmBytes() {
        val pcm = ByteArray(640) { it.toByte() }
        val frame = DotWire.microphone(0x10203040, pcm)
        assertArrayEquals(byteArrayOf(1, 0x10, 0x20, 0x30, 0x40), frame.copyOf(5))
        assertNull(DotWire.playback(frame))
        frame[0] = 2
        assertArrayEquals(pcm, DotWire.playback(frame))
        assertNull(DotWire.playback(frame.copyOf(644)))
    }

    @Test
    fun authorizationPostsBasicCredentialsAndRejectsRedirectsAndInsecureResponses() {
        MockWebServer().use { server ->
            val client = secureHttp.newBuilder().addInterceptor { chain ->
                // Keep URL validation active while routing the test request to a loopback HTTP server.
                chain.proceed(chain.request().newBuilder().url(server.url("/dot-voice/token")).build())
            }.build()
            val config = CallConfig(ConnectionMode.ACCESS, "https://example.test/dot-voice/token", "test-code")
            server.enqueue(MockResponse().setBody("""{"url":"wss://example.test","token":"aaa.bbb.ccc"}"""))
            val credentials = runBlocking { liveKitCredentials(config, client) }
            assertEquals("wss://example.test", credentials.url)
            assertEquals("aaa.bbb.ccc", credentials.token)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals(Credentials.basic("dot", "test-code"), request.getHeader("Authorization"))
            assertEquals("no-store", request.getHeader("Cache-Control"))

            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/other")))
            val redirect = assertThrows(CallFailure::class.java) { runBlocking { liveKitCredentials(config, client) } }
            assertTrue(redirect.message.orEmpty().contains("307"))
            assertEquals(2, server.requestCount)

            server.enqueue(MockResponse().setBody("""{"url":"ws://example.test","token":"aaa.bbb.ccc"}"""))
            assertThrows(CallFailure::class.java) { runBlocking { liveKitCredentials(config, client) } }
        }
    }
}
