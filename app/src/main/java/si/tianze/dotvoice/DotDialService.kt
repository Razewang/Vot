package si.tianze.dotvoice

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow

internal const val CHATGPT = "com.openai.chatgpt"

internal enum class DialStep { WAIT, TAB, CALL, CANCEL, TIMEOUT }

internal enum class DialIssue(val messageId: Int) {
    WINDOW(R.string.dial_window),
    TAB(R.string.dial_tab),
    TAB_AMBIGUOUS(R.string.dial_tab_ambiguous),
    SELECTION(R.string.dial_selection),
    CALL(R.string.button_missing),
    CALL_AMBIGUOUS(R.string.dial_call_ambiguous),
    CALL_NO_ACTION(R.string.dial_call_no_action),
    REJECTED(R.string.dial_rejected),
    INCOMPLETE(R.string.dial_incomplete),
    INSPECTION(R.string.dial_inspection),
}

internal fun dialLabel(label: CharSequence?) = label?.toString()?.trim()?.lowercase()

// Exact allowlist shared by label and ACTION_CLICK caption; never guess an icon by location.
internal fun hasCallLabel(description: CharSequence?, clickLabel: CharSequence?): Boolean =
    isCallLabel(description) || isCallLabel(clickLabel)

private fun isCallLabel(label: CharSequence?) = when (dialLabel(label)) {
    "call", "通话" -> true
    else -> false
}

// Each scan is limited to one window. Compose may expose the same label on the
// clickable node and on one of its child nodes. Only collapse a shared action owner.
internal class DialTargets<T : Any> {
    private val tabs = linkedSetOf<T>()
    private data class CallMatch<T>(val labelNode: T, val owner: T?)
    private val calls = linkedMapOf<T, CallMatch<T>>()
    val tab: T? get() = tabs.singleOrNull()
    val call: T? get() = calls.values.singleOrNull()?.owner
    val callLabelNode: T? get() = calls.values.singleOrNull()?.labelNode
    val hasMultipleCalls: Boolean get() = calls.size > 1

    fun recordTab(node: T) {
        tabs += node
    }

    fun recordCall(labelNode: T, owner: T?, description: CharSequence?, clickLabel: CharSequence?) {
        if (hasCallLabel(description, clickLabel)) {
            calls.putIfAbsent(owner ?: labelNode, CallMatch(labelNode, owner))
        }
    }

    fun issue(selected: Boolean): DialIssue? = when {
        tabs.size > 1 -> DialIssue.TAB_AMBIGUOUS
        tab == null -> DialIssue.TAB
        !selected -> DialIssue.SELECTION
        hasMultipleCalls -> DialIssue.CALL_AMBIGUOUS
        calls.isEmpty() -> DialIssue.CALL
        call == null -> DialIssue.CALL_NO_ACTION
        else -> null
    }

    // Coarse counts only, not app text, account names, view IDs, or tree dumps.
    fun summary(selected: Boolean) = "dot=${tabs.size.coerceAtMost(2)} selected=$selected " +
        "call=${calls.size.coerceAtMost(2)} action=${call != null}"
}

// A request is short-lived. Once ChatGPT has come forward, switching away cancels
// the request. Never retry the Call click, even if ChatGPT is slow to acknowledge it.
internal class DialAttempt {
    private var entered = false
    private var triedTab = false
    private var finished = false
    var issue = DialIssue.WINDOW
    var summary = "window not ready"

    fun step(elapsed: Long, foreground: Boolean, dot: Boolean, call: Boolean,
             alreadySelected: Boolean = false): DialStep {
        if (finished) return DialStep.CANCEL
        val next = when {
            elapsed >= 18_000 -> DialStep.TIMEOUT
            !foreground && entered -> DialStep.CANCEL
            !foreground -> DialStep.WAIT
            dot && alreadySelected && call -> DialStep.CALL
            dot && !alreadySelected && !triedTab && elapsed >= 1_300 -> DialStep.TAB
            else -> DialStep.WAIT
        }
        if (foreground) entered = true
        if (next == DialStep.TAB) triedTab = true
        if (next != DialStep.WAIT && next != DialStep.TAB) finished = true
        return next
    }
}

class DotDialService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        connected.value = true
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            connected.value = false
        }
        super.onDestroy()
    }

    override fun onInterrupt() = Unit
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    // Auto-return uses only the active package name, never the contents of the originating app.
    internal fun foregroundPackage() = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()

    // Only invoked during an explicit dial request. Use semantic actions on the
    // owning control so window scale and offsets never affect which button is hit.
    internal fun advance(attempt: DialAttempt, elapsed: Long): DialStep {
        // A splash screen switching to the main activity can briefly have no root.
        val root = rootInActiveWindow ?: run {
            if (elapsed < 18_000) {
                attempt.issue = DialIssue.WINDOW
                attempt.summary = "window not ready"
            }
            return if (elapsed >= 18_000) DialStep.TIMEOUT else DialStep.WAIT
        }
        if (root.packageName?.toString() != CHATGPT) return attempt.step(elapsed, false, false, false)
        if (elapsed >= 18_000) return DialStep.TIMEOUT
        val targets = DialTargets<AccessibilityNodeInfo>()
        val complete = root.visitControls { node ->
            val description = node.contentDescription
            val action = node.clickAction()
            if (dialLabel(description) == "dot") targets.recordTab(node)
            if (hasCallLabel(description, action?.label)) {
                val owner = node.clickOwner()
                targets.recordCall(node, owner, description, action?.label)
            }
        }
        // Keep the existing affirmative Dot-tab selection requirement. A Call
        // caption by itself is not proof that we are in the Dot conversation.
        val selected = targets.tab?.isSelectedDotTab() == true
        attempt.summary = targets.summary(selected)
        val issue = if (complete) targets.issue(selected) else DialIssue.INCOMPLETE
        if (issue != null) attempt.issue = issue
        val canSelectTab = complete && targets.tab != null && !targets.hasMultipleCalls
        val step = attempt.step(elapsed, true, canSelectTab, issue == null, selected)
        when (step) {
            DialStep.TAB -> targets.tab?.clickOwner()?.clickCurrentWindow()
            DialStep.CALL -> {
                val owner = targets.call
                val labelNode = targets.callLabelNode
                val tab = targets.tab
                val clicked = owner?.clickCurrentWindow {
                    // A recomposed control may have changed without changing the window ID.
                    tab != null && tab.windowId == owner.windowId && tab.refresh() && tab.isSelectedDotTab() &&
                        labelNode != null && labelNode.windowId == owner.windowId &&
                        (labelNode == owner || labelNode.refresh()) && labelNode.safeControl() &&
                        hasCallLabel(labelNode.contentDescription, labelNode.clickAction()?.label) &&
                        labelNode.clickOwner() == owner
                } == true
                if (!clicked) {
                    attempt.issue = DialIssue.REJECTED
                    return DialStep.TIMEOUT
                }
            }
            else -> Unit
        }
        return step
    }

    // Called from the audio button or the opt-in, once-per-call speaker preference.
    internal fun changeOutput(allowClick: () -> Boolean = { true }): Boolean {
        if (!OfficialCall.state.value.inConversation) return false
        val root = rootInActiveWindow ?: return false
        var audio: AccessibilityNodeInfo? = null
        var hasEnd = false
        root.visitControls { node ->
            when (dialLabel(node.contentDescription)) {
                "更改音频输出", "change audio output" -> {
                    if (audio != null) return false
                    audio = node
                }
                "结束", "end", "end call" -> hasEnd = true
            }
        }
        return hasEnd && audio != null && allowClick() && audio?.clickControl() == true
    }

    // Compose virtual nodes are not necessarily indexed by findByText.
    private inline fun AccessibilityNodeInfo.visitControls(visit: (AccessibilityNodeInfo) -> Unit): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(this)
        var count = 0
        while (queue.isNotEmpty() && count++ < 600) {
            val node = queue.removeFirst()
            if (node.packageName?.toString() != CHATGPT || node.isEditable || node.isScrollable) continue
            if (node.isVisibleToUser && node.isEnabled) visit(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return queue.isEmpty()
    }

    private fun AccessibilityNodeInfo.safeControl() =
        packageName?.toString() == CHATGPT && isEnabled && isVisibleToUser && !isEditable && !isScrollable

    private fun AccessibilityNodeInfo.clickAction() =
        actionList.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }

    private fun AccessibilityNodeInfo.clickOwner() =
        generateSequence(this) { it.parent }.take(7).takeWhile { it.safeControl() }
            .firstOrNull { it.isClickable && it.clickAction() != null }

    private fun AccessibilityNodeInfo.isSelectedDotTab() =
        dialLabel(contentDescription) == "dot" &&
            generateSequence(this) { it.parent }.take(5).takeWhile { it.safeControl() }.any { it.isSelected }

    private fun AccessibilityNodeInfo.clickCurrentWindow(revalidate: () -> Boolean = { true }): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != CHATGPT || root.windowId != windowId) return false
        return refresh() && safeControl() && isClickable && clickAction() != null && revalidate() &&
            performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    // The optional output change retains the pre-existing click semantics.
    private fun AccessibilityNodeInfo.clickControl(): Boolean {
        var node = this
        repeat(7) {
            if (node.packageName?.toString() != CHATGPT || !node.isEnabled || !node.isVisibleToUser) return false
            if (node.isClickable) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            node = node.parent ?: return false
        }
        return false
    }

    companion object {
        internal val connected = MutableStateFlow(false)
        internal var instance: DotDialService? = null
            private set
    }
}
