package si.tianze.dotvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DotDialTest {
    @Test fun coldStartWaitsForChatGptAndAllowsOneCall() {
        val attempt = DialAttempt()
        assertEquals(DialStep.WAIT, attempt.step(1200, false, true, true))
        assertEquals(DialStep.WAIT, attempt.step(3600, true, false, false))
        assertEquals(DialStep.TAB, attempt.step(4000, true, true, false))
        assertEquals(DialStep.WAIT, attempt.step(4500, true, true, false))
        assertEquals(DialStep.CALL, attempt.step(6600, true, true, true))
        assertEquals(DialStep.CANCEL, attempt.step(6800, true, true, true))
    }

    @Test fun warmStartRequiresDotContext() {
        val attempt = DialAttempt()
        assertEquals(DialStep.WAIT, attempt.step(100, true, false, true))
        assertEquals(DialStep.CALL, attempt.step(300, true, true, true))
    }

    @Test fun neverDialAfterLeavingOrTimeout() {
        val attempt = DialAttempt()
        assertEquals(DialStep.WAIT, attempt.step(500, true, true, false))
        assertEquals(DialStep.CANCEL, attempt.step(600, false, false, false))
        assertEquals(DialStep.CANCEL, attempt.step(700, true, true, true))
        assertEquals(DialStep.TIMEOUT, DialAttempt().step(18_000, true, true, true))
    }

    @Test fun controlsUseExactLabelsRatherThanOrder() {
        assertEquals(DotAction.MUTE, dotAction("静音"))
        assertEquals(DotAction.UNMUTE, dotAction("取消静音"))
        assertEquals(DotAction.END, dotAction("挂断"))
        assertEquals(DotAction.UNMUTE, dotAction("Unmute"))
        assertNull(dotAction("发起通话"))
    }
}
