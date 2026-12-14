package si.tianze.dotvoice

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import kotlin.math.roundToInt

/** Temporary content of the assistant window. The ongoing chip belongs to SystemUI. */
internal class IslandLaunchView(context: Context, private val official: Boolean = false) : LinearLayout(context) {
    private val orb = VoiceOrbView(context)
    private val status = TextView(context)
    private val mic = button(0xFF33333E.toInt()) {
        if (official) OfficialCall.toggleMute(context) else CallService.toggleMute(context)
    }
    private val hangUp = button(0xFFE53B54.toInt()) {
        if (official) OfficialCall.hangUp(context) else CallService.hangUp(context)
    }
    private var animation: ValueAnimator? = null
    private var reveal = 0f

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(5), dp(17), dp(5))
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFF1D1C34.toInt(), 0xFF101017.toInt(), 0xFF0B0B10.toInt()))
        elevation = dp(9).toFloat()
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val inset = ((width - dp(100)) * (1f - reveal) / 2f).roundToInt()
                val bottom = (height * contentScale).roundToInt()
                outline.setRoundRect(inset, 0, width - inset, bottom, minOf(bottom / 2f, dp(35).toFloat()))
            }
        }
        val orbSize = dp(if (resources.configuration.screenWidthDp < 360) 68 else 84)
        addView(orb, LayoutParams(orbSize, orbSize))
        val labels = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(5), dp(7), dp(5), dp(7))
            addView(TextView(context).apply {
                text = appText(R.string.app_name)
                setTextColor(Color.WHITE)
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
            })
            addView(status.apply {
                textSize = 14f
                includeFontPadding = false
                setPadding(0, dp(4), 0, 0)
                accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
            })
        }
        addView(labels, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(mic, LayoutParams(dp(48), dp(48)))
        hangUp.setImageResource(R.drawable.ic_island_hang_up)
        hangUp.contentDescription = appText(R.string.assistant_hang_up)
        addView(hangUp, LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) })
    }

    fun open(state: CallUiState) {
        orb.beginAssistantEntrance(state.phase, startingCall = state.phase.isConnecting)
        render(state)
        updateLevels(CallService.levels.value)
        setReveal(0f)
        doOnPreDraw {
            if (isVisible) animateReveal(1f, 400L)
        }
    }

    fun close(onClosed: () -> Unit) = animateReveal(0f, 255L, onClosed)

    fun reset() {
        cancelAnimation()
        orb.endAssistantEntrance()
        visibility = GONE
    }

    fun render(state: CallUiState) {
        orb.updateAppearance(dark = true, phase = state.phase, muted = state.muted)
        val label = when {
            official && state.inConversation && !state.muted -> appText(R.string.on_call)
            state.phase.isConnecting -> appText(R.string.connecting)
            state.phase == CallPhase.SPEAKING -> appText(R.string.replying)
            else -> state.statusTitle
        }
        if (status.text != label) status.text = label
        status.setTextColor(if (state.inConversation && !state.muted) 0xFF8DFADE.toInt() else 0xFFCECDDC.toInt())
        mic.isEnabled = state.inConversation
        mic.imageAlpha = if (mic.isEnabled) 255 else 110
        mic.setImageResource(if (state.muted) R.drawable.ic_island_muted else R.drawable.ic_island_mic)
        mic.contentDescription = appText(if (state.muted) R.string.assistant_unmute else R.string.assistant_mute)
        hangUp.isEnabled = state.active && state.phase != CallPhase.STOPPING
    }

    fun updateLevels(levels: VoiceLevels) = orb.updateLevels(levels)

    private fun button(color: Int, click: () -> Unit) = ImageButton(context).apply {
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), circle, null)
        setPadding(0, 0, 0, 0)
        setOnClickListener { click() }
    }

    private val contentScale get() = 0.08f + 0.92f * reveal

    // Fold around the top centre. The trailing edge stops below SystemUI so the native
    // chip stays readable, and the contents move with the mask instead of being cut off.
    private fun setReveal(value: Float) {
        reveal = value
        alpha = (value * 4f).coerceAtMost(1f)
        translationY = -dp(9) * (1f - value)
        val scale = contentScale
        val anchor = width / 2f
        for (i in 0 until childCount) {
            val fraction = ((value - 0.35f - i * 0.045f) / 0.43f).coerceIn(0f, 1f)
            getChildAt(i).apply {
                alpha = fraction
                scaleX = scale
                scaleY = scale
                translationX = (anchor - (left + right) / 2f) * (1f - scale)
                translationY = -(top + bottom) / 2f * (1f - scale)
            }
        }
        invalidateOutline()
    }

    private fun animateReveal(target: Float, ms: Long, onEnd: () -> Unit = {}) {
        cancelAnimation()
        animation = ValueAnimator.ofFloat(reveal, target).apply {
            duration = ms
            interpolator = if (target == 1f) PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
                else PathInterpolator(0.5f, 0f, 0.5f, 1f)
            addUpdateListener { setReveal(it.animatedValue as Float) }
            doOnEnd { onEnd() }
            start()
        }
    }

    private fun cancelAnimation() {
        animation?.removeAllListeners()
        animation?.cancel()
        animation = null
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
