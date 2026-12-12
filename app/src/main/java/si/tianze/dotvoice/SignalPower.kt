package si.tianze.dotvoice

import java.io.BufferedReader

// AudioFlinger reports thread-wide power, not per-track PCM. Ignore closed
// threads, shared mixes and stale history left by the previous owner.
internal class SignalPower {
    private val previous = arrayOfNulls<String>(2)
    private val timestamp = Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}: """)
    private val whitespace = Regex("""\s+""")
    private val active = Regex("""^\s*(?:\S+\s+)*?yes\s+(?:\d+\s+)?\d+/\s*(\d+)\s+""")

    fun read(reader: BufferedReader, uid: Int): FloatArray {
        val result = floatArrayOf(Float.NaN, Float.NaN)
        var index = -1
        var running = false
        var history = false
        var priorRow = ""
        var last = ""
        var track = false
        while (true) {
            val line = reader.readLine() ?: break
            if (line.startsWith("- Input thread ") || line.startsWith("- Output thread ")) break
            if (line.startsWith("Input thread ") || line.startsWith("Output thread ")) {
                index = if (line.startsWith("Output")) 1 else 0
                running = false
                history = false
                priorRow = ""
                last = ""
                track = false
                continue
            }
            if (index < 0) continue
            val text = line.trimStart()
            if (text == "Standby: no") running = true
            if (!running) continue
            if (text == "Signal power history (resolution: 50.0 ms):") {
                history = true
                continue
            }
            if (history) {
                if (timestamp.containsMatchIn(text)) {
                    priorRow = if ('[' in text) "" else last
                    last = text.substringBefore(']').trimEnd()
                    continue
                }
                history = false
            }
            if (text.contains(" Tracks of which ")) {
                track = text.endsWith("of which 1 are active")
                continue
            }
            if (!track || last.isEmpty() || !text.contains("yes")) continue
            if (active.find(text)?.groupValues?.get(1)?.toIntOrNull() != uid) continue
            val old = previous[index]
            previous[index] = last
            if (old != null && old != last) {
                // One poll spans about four 50 ms bins. Use the second loudest
                // for input so a single-bin click cannot expand the orb.
                val row = last.substringAfter(": ").removePrefix("[").trim()
                val bins = if (index == 0 && priorRow.isNotEmpty())
                    priorRow.substringAfter(": ") + " " + row else row
                val values = bins.split(whitespace).takeLast(4).mapNotNull { it.toFloatOrNull() }
                    .filter { it.isFinite() && it in -200f..10f }
                result[index] = if (index == 0) values.sortedDescending().getOrNull(1) ?: Float.NaN
                    else values.maxOrNull() ?: Float.NaN
            }
            track = false
        }
        return result
    }
}

internal fun playbackStrength(db: Float) =
    if (db.isFinite()) ((db + 77f) / 42f).coerceIn(0f, 1f) else 0f

// This only gates animation. It never changes the call's input gain or audio.
internal class MicLevelGate {
    private val history = FloatArray(16) { -80f }
    private val sorted = FloatArray(history.size)
    private var cursor = 0
    private var open = false

    fun strength(db: Float): Float {
        if (!db.isFinite()) {
            open = false
            return 0f
        }
        // Estimate the local noise floor from the lower quartile of recent bins.
        history[cursor] = db
        cursor = (cursor + 1) % history.size
        history.copyInto(sorted)
        sorted.sort()
        val floor = sorted[3].coerceAtLeast(-79f)
        val threshold = floor + if (open) 6f else 11f
        open = db > threshold
        if (!open) return 0f
        val base = floor + 5f
        return ((db - base) / (-24f - base).coerceAtLeast(16f)).coerceIn(0f, 1f)
    }
}
