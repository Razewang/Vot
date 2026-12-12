package si.tianze.dotvoice

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/** An opaque replacement for the three controls at the foot of the Dot call screen. */
internal class OfficialOrbControls(context: Context, private val collapse: () -> Unit) : LinearLayout(context) {
    private val status = label(14f)
    private val audio = Action("音频", R.drawable.ic_orb_audio) {
        if (OfficialCall.changeOutput()) {
            postDelayed({ refreshAudio() }, 500)
        } else {
            collapse()
            Toast.makeText(context, "请在 ChatGPT 通话界面切换音频。", Toast.LENGTH_SHORT).show()
        }
    }
    private val end = Action("挂断", R.drawable.ic_island_hang_up, 0xFFE13955.toInt()) {
        OfficialCall.hangUp(context)
    }
    private val mute = Action("静音", R.drawable.ic_island_mic) { OfficialCall.toggleMute(context) }

    init {
        orientation = VERTICAL
        elevation = dp(9).toFloat()
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF25263F.toInt(), 0xFF131523.toInt(), 0xFF12121C.toInt())).apply {
            cornerRadius = dp(36).toFloat()
            setStroke(dp(1), 0xFF404153.toInt())
        }
        val header = FrameLayout(context)
        status.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        header.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        header.addView(ImageButton(context).apply {
            setImageResource(R.drawable.ic_orb_collapse)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "收起光带球，保留通话"
            setOnClickListener { collapse() }
        }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(8)
        })
        addView(header, LayoutParams(-1, dp(48)))
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            orientation = HORIZONTAL
            setPadding(dp(8), 0, dp(8), dp(15))
        }
        for (action in listOf(audio, end, mute)) row.addView(action, LayoutParams(0, -2, 1f))
        addView(row, LayoutParams(-1, -2))
    }

    fun render(state: CallUiState) {
        status.text = when {
            state.phase.isConnecting -> "正在连接 Dot…"
            state.muted -> "麦克风已静音"
            else -> "Dot 通话中"
        }
        status.setTextColor(if (state.muted) 0xFFFFB5C3.toInt() else 0xFF99EFD9.toInt())
        end.caption.text = if (state.phase.isConnecting) "取消" else "挂断"
        mute.caption.text = if (state.muted) "取消静音" else "静音"
        mute.icon.setImageResource(if (state.muted) R.drawable.ic_island_muted else R.drawable.ic_island_mic)
        mute.highlight(state.muted)
        for (action in listOf(mute, audio)) {
            action.isEnabled = state.inConversation
            action.alpha = if (action.isEnabled) 1f else 0.45f
        }
        refreshAudio()
        removeCallbacks(syncRoute)
        if (state.inConversation) postDelayed(syncRoute, 900)
    }

    private val syncRoute = Runnable { refreshAudio() }

    override fun onDetachedFromWindow() {
        removeCallbacks(syncRoute)
        super.onDetachedFromWindow()
    }

    private fun refreshAudio() {
        if (Build.VERSION.SDK_INT < 31) return
        val type = runCatching { context.getSystemService(AudioManager::class.java).communicationDevice?.type }.getOrNull()
        val speaker = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        audio.highlight(speaker)
        audio.caption.text = if (speaker) "扬声器" else "音频"
    }

    private inner class Action(title: String, drawable: Int, val tint: Int = 0xFF37394F.toInt(), handler: () -> Unit) :
        LinearLayout(this@OfficialOrbControls.context) {
        val caption = label(14f)
        val icon = android.widget.ImageView(context)
        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            icon.setImageResource(drawable)
            icon.setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(icon, LayoutParams(dp(66), dp(66)))
            caption.text = title
            addView(caption, LayoutParams(-1, dp(30)))
            highlight(false)
            isFocusable = true
            setOnClickListener { handler() }
        }
        override fun getAccessibilityClassName() = android.widget.Button::class.java.name
        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            icon.isPressed = pressed
        }
        fun highlight(selected: Boolean) {
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) Color.WHITE else tint)
            }
            icon.background = RippleDrawable(ColorStateList.valueOf(0x36FFFFFF), circle, null)
            icon.setColorFilter(if (selected) 0xFF25263F.toInt() else Color.WHITE)
        }
    }

    private fun label(size: Float) = TextView(context).apply {
        textSize = size
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(Color.WHITE)
        maxLines = 1
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
