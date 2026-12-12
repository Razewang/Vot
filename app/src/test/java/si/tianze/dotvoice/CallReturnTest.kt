package si.tianze.dotvoice

import org.junit.Assert.*
import org.junit.Test

class CallReturnTest {
    private fun parse(task: String) = ReturnPoint.parse(sequenceOf(
        "ACTIVITY MANAGER TOP-RESUMED (dumpsys activity top-resumed)",
        "packageName=example.app processName=example.app",
        "rootOfTask=false task=Task{abcd #123 $task}",
    ))

    @Test fun desktopIsNotAnOrdinaryApp() {
        assertEquals(ReturnPoint("example.app", 123, true), parse("type=home I=example.app/.Launcher"))
        assertEquals(ReturnPoint("example.app", 123), parse("type=standard A=10001:example.app"))
    }

    @Test fun neverRestoreFromAnIncompleteOrUnsupportedReport() {
        assertNull(ReturnPoint.parse(emptySequence()))
        assertNull(ReturnPoint.parse(sequenceOf("rootOfTask=true task=Task{abcd #2 type=home}")))
        assertNull(parse("type=assistant"))
        assertNull(parse("type=recents"))
        assertNull(parse("other"))
    }
}
