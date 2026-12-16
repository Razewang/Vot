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
        assertEquals(DialStep.CALL, attempt.step(6600, true, true, true, true))
        assertEquals(DialStep.CANCEL, attempt.step(6800, true, true, true, true))
    }

    @Test fun warmStartRequiresDotContext() {
        val attempt = DialAttempt()
        assertEquals(DialStep.WAIT, attempt.step(100, true, false, true))
        assertEquals(DialStep.CALL, attempt.step(300, true, true, true, true))
    }

    @Test fun neverDialAfterLeavingOrTimeout() {
        val attempt = DialAttempt()
        assertEquals(DialStep.WAIT, attempt.step(500, true, true, false))
        assertEquals(DialStep.CANCEL, attempt.step(600, false, false, false))
        assertEquals(DialStep.CANCEL, attempt.step(700, true, true, true))
        assertEquals(DialStep.TIMEOUT, DialAttempt().step(18_000, true, true, true, true))
    }

    @Test fun noDialWhenCallIsFoundButDotSelectionIsNotConfirmed() {
        val attempt = DialAttempt()
        assertEquals(DialStep.TAB, attempt.step(1400, true, true, true, false))
        assertEquals(DialStep.WAIT, attempt.step(1800, true, true, true, false))
        assertEquals(DialStep.CALL, attempt.step(2200, true, true, true, true))
        assertEquals(DialStep.CANCEL, attempt.step(2400, true, true, true, true))
    }

    @Test fun callMayUseExactClickActionCaptionInsteadOfDescription() {
        val targets = DialTargets<Int>()
        targets.recordTab(1)
        targets.recordCall(2, 2, null, "  CALL ")
        assertNull(targets.issue(true))
        assertEquals(2, targets.call)
        assertEquals(DialIssue.SELECTION, targets.issue(false))
    }

    @Test fun phoneIconOrUnrecognizedLabelAloneDoNotAuthorizeCall() {
        val targets = DialTargets<Int>()
        targets.recordTab(1)
        for (label in listOf(null, "Button", "Phone", "Start call", "Hang up", "Call history")) {
            targets.recordCall(2, 2, label, label)
        }
        assertEquals(DialIssue.CALL, targets.issue(true))
        assertNull(targets.call)
    }

    @Test fun duplicateLabelsForSameClickOwnerAreNotAmbiguous() {
        val targets = DialTargets<Int>()
        targets.recordTab(1)
        targets.recordCall(2, 2, null, "call")
        targets.recordCall(3, 2, "通话", null)
        assertEquals(2, targets.call)
        assertNull(targets.issue(true))
        targets.recordCall(4, 4, "call", null)
        assertEquals(DialIssue.CALL_AMBIGUOUS, targets.issue(true))
        assertNull(targets.call)
    }

    @Test fun distinguishMissingActionFromMissingLabelAndAmbiguousTab() {
        val targets = DialTargets<Int>()
        targets.recordTab(1)
        assertEquals(DialIssue.CALL, targets.issue(true))
        targets.recordCall(3, null, "Call", null)
        assertEquals(DialIssue.CALL_NO_ACTION, targets.issue(true))
        targets.recordTab(2)
        assertEquals(DialIssue.TAB_AMBIGUOUS, targets.issue(true))
    }

    @Test fun selectedLoadingTabDoesNotConsumeOneAllowedTabClick() {
        val attempt = DialAttempt()
        assertEquals(DialStep.WAIT, attempt.step(1400, true, true, false, true))
        assertEquals(DialStep.TAB, attempt.step(1600, true, true, false, false))
        assertEquals(DialStep.WAIT, attempt.step(1800, true, true, false, false))
        assertEquals(DialStep.CALL, attempt.step(2000, true, true, true, true))
    }

    @Test fun controlsUseExactLabelsRatherThanOrder() {
        assertEquals(DotAction.MUTE, dotAction("静音"))
        assertEquals(DotAction.UNMUTE, dotAction("取消静音"))
        assertEquals(DotAction.END, dotAction("挂断"))
        assertEquals(DotAction.UNMUTE, dotAction("Unmute"))
        assertNull(dotAction("发起通话"))
    }
}
