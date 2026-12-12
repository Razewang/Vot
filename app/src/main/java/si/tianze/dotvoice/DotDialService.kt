package si.tianze.dotvoice

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow

internal const val CHATGPT = "com.openai.chatgpt"

internal enum class DialStep { WAIT, TAB, CALL, CANCEL, TIMEOUT }

// A request is short-lived. Switching away after seeing ChatGPT cancels the request.
// The call click is never retried, even if ChatGPT takes a long time to acknowledge it.
internal class DialAttempt {
    private var entered = false
    private var selected = false
    private var finished = false

    fun step(elapsed: Long, foreground: Boolean, dot: Boolean, call: Boolean): DialStep {
        if (finished) return DialStep.CANCEL
        val next = when {
            elapsed >= 18_000 -> DialStep.TIMEOUT
            !foreground && entered -> DialStep.CANCEL
            !foreground -> DialStep.WAIT
            dot && call -> DialStep.CALL
            dot && !selected && elapsed >= 1_300 -> DialStep.TAB
            else -> DialStep.WAIT
        }
        if (foreground) entered = true
        if (next == DialStep.TAB) selected = true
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
        val root = rootInActiveWindow ?: return if (elapsed >= 18_000) DialStep.TIMEOUT else DialStep.WAIT
        if (root.packageName?.toString() != CHATGPT) return attempt.step(elapsed, false, false, false)
        var tab: AccessibilityNodeInfo? = null
        var call: AccessibilityNodeInfo? = null
        root.visitControls { node, label ->
            when (label) {
                "dot" -> {
                    if (tab != null) return DialStep.TIMEOUT
                    tab = node
                }
                "通话", "call" -> {
                    if (call != null) return DialStep.TIMEOUT
                    call = node
                }
            }
        }
        // The tab label is present even on the ordinary ChatGPT home page.
        val selected = tab?.let { label ->
            generateSequence(label) { it.parent }.take(5).any { it.isSelected }
        } == true
        val step = attempt.step(elapsed, true, tab != null, call != null && selected)
        when (step) {
            DialStep.TAB -> if (!selected) tab?.clickControl()
            DialStep.CALL -> if (call?.clickControl() != true) return DialStep.TIMEOUT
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
        root.visitControls { node, label ->
            when (label) {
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
    private inline fun AccessibilityNodeInfo.visitControls(visit: (AccessibilityNodeInfo, String) -> Unit) {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(this)
        var count = 0
        while (queue.isNotEmpty() && count++ < 600) {
            val node = queue.removeFirst()
            if (node.packageName?.toString() != CHATGPT) continue
            if (node.isVisibleToUser && node.isEnabled) {
                node.contentDescription?.let { visit(node, it.toString().lowercase()) }
            }
            if (node.isEditable || node.isScrollable) continue
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
    }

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
