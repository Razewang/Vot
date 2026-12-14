package si.tianze.dotvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallPresentationTest : LocalizedTest() {
    @Test
    fun firstInvalidFieldMatchesTheSelectedConnectionMode() {
        for (mode in ConnectionMode.entries) {
            val address = if (mode == ConnectionMode.ACCESS) "https://example.test" else "wss://example.test"
            assertEquals(ConnectionField.ADDRESS, CallConfig(mode, "", "").validationIssue()?.field)
            val issue = CallConfig(mode, address, "").validationIssue()
            assertEquals(ConnectionField.CREDENTIAL, issue?.field)
            assertEquals("请输入${mode.credentialLabel}。", issue?.message)
            val secret = if (mode == ConnectionMode.JWT) "e30.e30.test" else "test"
            assertNull(CallConfig(mode, address, secret).validationIssue())
        }
    }

    @Test
    fun listeningAndRepliesShowTheCorrectStatusWhileMuted() {
        val listening = CallUiState(phase = CallPhase.LISTENING)
        assertEquals("可以说话了", listening.statusTitle)
        assertEquals("麦克风已静音", listening.copy(muted = true).statusTitle)
        assertEquals("Dot 正在回复", listening.copy(phase = CallPhase.SPEAKING, muted = true).statusTitle)
    }
}
