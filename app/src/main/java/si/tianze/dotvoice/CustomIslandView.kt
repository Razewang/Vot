package si.tianze.dotvoice

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.TetheringInterface
import android.net.TetheringManager
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class IslandBounds(
    val left: Int, val top: Int, val width: Int, val height: Int,
    val iconCenter: Int, val textCenter: Int?,
)

// All dimensions are in window pixels. Keep both foreground elements clear of the
// cutout, including ROMs reporting a rectangular exclusion all the way to y=0.
internal fun placeIsland(
    windowWidth: Int, density: Float, barHeight: Int, safeTop: Int,
    holeLeft: Int, holeRight: Int, large: Boolean, belowBar: Boolean, hotspot: Boolean = false,
): IslandBounds {
    fun dp(value: Int) = (value * density).roundToInt()
    val center = windowWidth / 2
    val holeWidth = (holeRight - holeLeft).coerceAtLeast(0)
    val holeCenter = if (holeWidth == 0) center else (holeRight + holeLeft) / 2
    val centered = abs(holeCenter - center) <= dp(12) && holeWidth <= dp(38)
    val gap = if (holeWidth == 0) 0 else holeWidth + dp(8)
    val barWidth = if (large) dp(104) + gap else dp(38) + gap
    // Voice windows on HyperOS can report no status bar even though the top cutout
    // still describes the full status strip. Never infer that height from a tall notch.
    val strip = if (barHeight == 0 && holeWidth > 0 && safeTop <= dp(56)) safeTop else barHeight
    val fits = centered && strip >= dp(28) && safeTop <= strip &&
        barWidth + dp(196) <= windowWidth && !(holeWidth == 0 && safeTop > 0)
    // On HyperOS a hotspot occupies the centre. Leave the status icons on the right
    // alone and use the space to the left of the system capsule if there is room.
    val sideLeft = center - dp(92)
    if (hotspot && !belowBar && !large && fits && sideLeft >= dp(104) && strip >= dp(34)) {
        return IslandBounds(sideLeft, (strip - dp(32)) * 3 / 5, dp(32), dp(32), dp(16), null)
    }
    val inBar = !belowBar && fits && !hotspot
    val height = if (inBar) minOf(dp(34), strip - dp(2)) else dp(34)
    val top = if (inBar) (strip - height) / 2 else maxOf(barHeight, safeTop) + dp(4)
    if (!inBar || holeWidth == 0) {
        val width = if (large) dp(96) else dp(38)
        return IslandBounds(center - width / 2, top, width, height,
            if (large) dp(23) else width / 2, if (large) dp(62) else null)
    }
    return if (large) {
        IslandBounds(holeCenter - barWidth / 2, top, barWidth, height, dp(26), barWidth - dp(26))
    } else {
        // Only the icon remains, just to the right of the camera.
        IslandBounds(holeLeft - dp(6), top, barWidth, height, barWidth - dp(20), null)
    }
}

internal class CustomIslandView(context: Context) : View(context) {
    private val prefs = CallSettings.preferences(context)
    private val density = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
            .coerceAtMost(14f * density)
    }
    private var chip: IslandChip? = null
    private var icon: Drawable? = null
    private var settled = false
    private var placement: IslandBounds? = null
    private var hotspot = false
    private var stopWatchingHotspot: (() -> Unit)? = null
    private val settle = Runnable {
        settled = true
        position()
    }
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "island_size" || key == "island_below") position()
    }

    init {
        isClickable = true
        isFocusable = true
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        layoutParams = FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.START)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs.registerOnSharedPreferenceChangeListener(changes)
        if (Build.VERSION.SDK_INT >= 36 && Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
            stopWatchingHotspot = watchHotspot()
        }
        position()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(settle)
        stopWatchingHotspot?.invoke()
        stopWatchingHotspot = null
        prefs.unregisterOnSharedPreferenceChangeListener(changes)
        super.onDetachedFromWindow()
    }

    @RequiresApi(36)
    private fun watchHotspot(): (() -> Unit)? {
        // Only read the active transport type. Do not inspect clients or modify tethering.
        return try {
            if (Settings.System.getInt(context.contentResolver, "notification_focus_protocol", 0) < 3) return null
            val manager = context.getSystemService(TetheringManager::class.java) ?: return null
            val listener = object : TetheringManager.TetheringEventCallback {
                override fun onTetheredInterfacesChanged(interfaces: Set<TetheringInterface>) {
                    if (!isAttachedToWindow) return
                    hotspot = interfaces.any { it.type == TetheringManager.TETHERING_WIFI }
                    position()
                }
            }
            manager.registerTetheringEventCallback(context.mainExecutor, listener)
            val stop: () -> Unit = { runCatching { manager.unregisterTetheringEventCallback(listener) } }
            stop
        } catch (_: RuntimeException) {
            null
        }
    }

    fun render(state: CallUiState) {
        val notice = state.notice()
        val next = notice.chip ?: return
        contentDescription = appText(R.string.toggle_card, notice.text)
        if (chip == next) return
        chip = next
        icon = ContextCompat.getDrawable(context, next.icon)?.mutate()?.apply {
            setTint(when (next) {
                IslandChip.LISTENING -> 0xFF8DFADE.toInt()
                IslandChip.SPEAKING -> 0xFFC4B5FF.toInt()
                IslandChip.MUTED, IslandChip.STOPPING -> 0xFFFF97AD.toInt()
                IslandChip.CONNECTING -> Color.WHITE
            })
        }
        removeCallbacks(settle)
        settled = false
        if (next == IslandChip.LISTENING) postDelayed(settle, 2_600L)
        position()
        invalidate()
    }

    fun position() {
        val root = parent as? View ?: return
        val state = chip ?: return
        if (root.width == 0) return
        val insets = ViewCompat.getRootWindowInsets(root) ?: return
        val bar = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
        val cutout = insets.displayCutout
        val safe = cutout?.safeInsetTop ?: 0
        val hole = cutout?.boundingRects?.firstOrNull { it.top < safe && it.bottom > 0 }
        val offset = IntArray(2)
        root.getLocationInWindow(offset)
        val size = CallSettings.islandSizePreference(context)
        val below = CallSettings.belowStatusBarPreference(context) || offset[1] > 0
        val wide = size.showLabel(state, settled) && (size != IslandSize.AUTO || !hotspot || below)
        val box = placeIsland(
            root.width, density, (bar - offset[1]).coerceAtLeast(0), (safe - offset[1]).coerceAtLeast(0),
            hole?.left ?: 0, hole?.right ?: 0, wide, below, hotspot,
        )
        if (placement == box) return
        placement = box
        layoutParams = (layoutParams as FrameLayout.LayoutParams).apply {
            width = box.width
            height = box.height
            topMargin = box.top
            marginStart = if (root.layoutDirection == LAYOUT_DIRECTION_RTL) root.width - box.left - box.width else box.left
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val box = placement ?: return
        val middle = height / 2f
        ink.color = if (isPressed) 0xFF252630.toInt() else Color.BLACK
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), middle, middle, ink)
        val radius = minOf((12 * density).roundToInt(), height / 2)
        icon?.apply {
            setBounds(box.iconCenter - radius, height / 2 - radius, box.iconCenter + radius, height / 2 + radius)
            draw(canvas)
        }
        box.textCenter?.let {
            ink.color = Color.WHITE
            val label = chip?.label.orEmpty()
            ink.textScaleX = 1f
            val available = 46f * resources.displayMetrics.density
            val width = ink.measureText(label)
            if (width > available) ink.textScaleX = available / width
            canvas.drawText(label, it.toFloat(), middle - (ink.ascent() + ink.descent()) / 2, ink)
        }
    }
}
