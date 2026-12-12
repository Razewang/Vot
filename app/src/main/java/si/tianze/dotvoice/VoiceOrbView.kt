package si.tianze.dotvoice

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import androidx.core.graphics.createBitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Adapted from the SiriORB port. See assets/licenses/siri-orb.txt for attribution.
internal class VoiceOrbView(context: Context) : View(context) {
    private val motion = OrbMotion()
    private var levels = VoiceLevels()
    private var phase = CallPhase.IDLE
    private var muted = false
    private var dark = false
    private var visibleToUser = false
    private var durationScale = 1f
    private var entrance: AssistantOrbEntrance? = null
    private val yaw = RibbonYaw()
    private var lastFrameMs = 0L

    // Coordinates are relative to a sphere of radius 100. Keep the wall clear;
    // the two ribbons supply their own local dark backing for contrast.
    private val glass = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val glassTexture = createBitmap(2, 256).apply {
        val tint = Paint(Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, 0.5f, 0f, 255.5f,
                intArrayOf(0x19313350, 0x12486879, 0x0F426680,
                    0x2146627F, 0x4C526989, 0x2194BCC9),
                floatArrayOf(0f, 0.43f, 0.74f, 0.90f, 0.97f, 1f), Shader.TileMode.CLAMP)
        }
        Canvas(this).drawPaint(tint)
    }
    private val halo = radial(intArrayOf(0x006E93EF, 0x006E93EF, 0x326E93EF, 0x006E93EF),
        floatArrayOf(0f, 0.67f, 0.82f, 1f))
    private val reflection = glow(0xF1FCFF)
    private val ribbonShade = radial(intArrayOf(0xD109091B.toInt(), 0xAF10112C.toInt(),
        0x63181C37, 0x1C26304B, 0x0026304B), floatArrayOf(0f, 0.34f, 0.63f, 0.84f, 1f))
    private val errorTint = Paint().apply { color = 0xFFCA7399.toInt() }
    private val readyRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = 0xFF97F6F3.toInt()
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f
        alpha = 132
        shader = SweepGradient(0f, 0f, intArrayOf(0x837483CA.toInt(), 0xDFD2F6FF.toInt(),
            0x728A9DC1, 0x924A6596.toInt(), 0xFFF5FFFF.toInt(), 0x7FB6D5F4, 0x837483CA.toInt()),
            floatArrayOf(0f, 0.14f, 0.32f, 0.48f, 0.64f, 0.83f, 1f))
    }
    private val shell = Path()
    private val shellMesh = FloatArray(4 * (SEGMENTS + 1))
    private val bevelMesh = FloatArray(shellMesh.size)
    private val bevelColors = IntArray(2 * (SEGMENTS + 1))
    private val bevelTexture = createBitmap(2, 64).apply {
        val paint = Paint(Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, 0.5f, 0f, 63.5f, intArrayOf(0x00FFFFFF, 0x30FFFFFF,
                0xEEFFFFFF.toInt(), 0x68FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.28f, 0.72f, 0.9f, 1f),
                Shader.TileMode.CLAMP)
        }
        Canvas(this).drawPaint(paint)
    }
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
        xfermode = additive
    }
    private val cyan = Ribbon(0x2526AF, 0x008AFF, 0x1BF2FF)
    private val rose = Ribbon(0x55219E, 0xEC206F, 0xFF4682)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun updateAppearance(dark: Boolean, phase: CallPhase, muted: Boolean) {
        entrance?.updatePhase(phase)
        if (this.dark == dark && this.phase == phase && this.muted == muted) return
        this.dark = dark
        this.phase = phase
        this.muted = muted
        invalidate()
    }

    fun updateLevels(levels: VoiceLevels) {
        // The display clock samples both channels. PCM callbacks never restart an animation.
        this.levels = levels
    }

    fun beginAssistantEntrance(phase: CallPhase, startingCall: Boolean) {
        durationScale = animationScale()
        entrance = if (durationScale > 0f) AssistantOrbEntrance(phase, startingCall) else null
        lastFrameMs = 0L
        invalidate()
    }

    fun endAssistantEntrance() {
        entrance = null
        invalidate()
    }

    private fun animationScale(): Float {
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return 0f
        return Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleToUser = isVisible
        lastFrameMs = 0L
        if (isVisible) {
            durationScale = animationScale()
            if (durationScale <= 0f) entrance = null
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height)
        if (size == 0) return
        val now = SystemClock.elapsedRealtime()
        val dt = if (lastFrameMs == 0L) 0f else (now - lastFrameMs).coerceIn(0L, 64L).toFloat()
        lastFrameMs = now
        val motionEnabled = durationScale > 0f
        val entry = entrance
        if (motionEnabled) entry?.advance(dt / durationScale)
        motion.advance(dt, now, levels, phase, muted, motionEnabled)
        val reply = motion.replyEnergy
        val time = motion.ribbonPhase
        val radius = size * 0.388f * motion.orbScale
        val y = entry?.offsetY ?: 0f
        val sx = entry?.scaleX ?: 1f
        val sy = entry?.scaleY ?: 1f
        val scale = radius / 100f
        val opacity = entry?.opacity ?: 1f
        if (opacity < 1f) {
            canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * opacity).toInt())
        } else {
            canvas.save()
        }
        canvas.translate(width * 0.5f, height * 0.5f + size * y)
        updateShell(entry)
        // Preserve room for the entrance ripple at the bottom of the view.
        val fit = if (entry == null) scale else {
            val envelope = 101f + 6.5f * (abs(entry.rippleX) + abs(entry.rippleY))
            minOf(scale, (0.5f - abs(y)) * size / (envelope * maxOf(sx, sy)))
        }
        canvas.scale(fit * sx, fit * sy)
        halo.alpha = (110 + 42f * reply + 520f * (motion.breathScale - 1f)).toInt()
        val haloRadius = minOf(120f, 128f / motion.orbScale)
        drawGlow(canvas, halo, 0f, 0f, haloRadius, haloRadius)

        canvas.save()
        canvas.clipPath(shell)
        glass.alpha = if (dark) 242 else 255
        canvas.drawBitmapMesh(glassTexture, SEGMENTS, 1, shellMesh, 0, null, 0, glass)
        if (motion.error > 0.002f) {
            errorTint.alpha = (32 * motion.error).toInt()
            canvas.drawPath(shell, errorTint)
        }

        val light = (1f - motion.quiet * (1f - reply) * 0.36f) * (1f + 0.12f * (entry?.readyLight ?: 0f))
        canvas.save()
        if (entry != null) canvas.translate(0f, entry.ribbonLag)
        yaw.setDegrees(entry?.ribbonYawDegrees ?: 0f)
        // Both folds move to the same voice with opposing travelling waves.
        cyan.shape(time, motion.flutterPhase, reply, 74f, -0.25f, -3f, yaw)
        rose.shape(1.9f - time, 1.27f - motion.flutterPhase, reply, 65f, 0.31f, 4f, yaw)
        cyan.drawShade(canvas, ribbonShade)
        rose.drawShade(canvas, ribbonShade)
        // Accumulate only emitted light. Adding the window or the shell itself
        // would turn a light backdrop white even where the ribbons don't cross.
        canvas.saveLayer(-114f, -114f, 114f, 114f, null)
        cyan.drawBloom(canvas, light, reply, rearColumn = HALF / 3)
        rose.drawBloom(canvas, light, reply, rearColumn = HALF * 2 / 3)
        ribbonPaint.alpha = ((182 + 45 * reply) * light).toInt()
        rose.draw(canvas, ribbonPaint)
        cyan.draw(canvas, ribbonPaint)
        canvas.restore()
        canvas.restore()

        // A soft overhead reflection and a smaller lower-edge caustic describe
        // the shell even when the surface behind it is very light or very dark.
        canvas.save()
        canvas.rotate(-29f)
        reflection.alpha = 76
        drawGlow(canvas, reflection, -10f, -73f, 49f, 12f)
        reflection.alpha = 46
        drawGlow(canvas, reflection, 16f, 84f, 34f, 6f)
        canvas.restore()
        canvas.restore()
        drawBevel(canvas)
        canvas.drawPath(shell, rim)
        if (entry != null && entry.readyLight > 0f) {
            readyRim.alpha = (210f * entry.readyLight).toInt()
            canvas.scale(entry.readyRingScale, entry.readyRingScale)
            canvas.drawPath(shell, readyRim)
        }
        canvas.restore()
        if (visibleToUser && motionEnabled) postInvalidateOnAnimation()
    }

    private fun updateShell(entry: AssistantOrbEntrance?) {
        shell.rewind()
        val edge = 2 * (SEGMENTS + 1)
        val wakeX = 6.5f * (entry?.rippleX ?: 0f)
        val wakeY = 6.5f * (entry?.rippleY ?: 0f)
        for (i in 0..SEGMENTS) {
            val r = 100f + sin3[i] * wakeX - cos3[i] * wakeY
            val x = r * unitX[i]
            val y = r * unitY[i]
            shellMesh[edge + 2 * i] = x
            shellMesh[edge + 2 * i + 1] = y
            if (i == 0) shell.moveTo(x, y) else shell.lineTo(x, y)
        }
        shell.close()
    }

    // Adapted from Kyant's Backdrop AmbientHighlightShaderString (Apache-2.0).
    // Use normals of the animated silhouette in place of a rounded rectangle SDF.
    private fun drawBevel(canvas: Canvas) {
        val stride = SEGMENTS + 1
        val edge = 2 * stride
        for (i in 0..SEGMENTS) {
            val previous = edge + 2 * ((i + SEGMENTS - 1) % SEGMENTS)
            val next = edge + 2 * ((i + 1) % SEGMENTS)
            val dx = shellMesh[next] - shellMesh[previous]
            val dy = shellMesh[next + 1] - shellMesh[previous + 1]
            val invLength = 1f / sqrt(dx * dx + dy * dy)
            val nx = dy * invLength
            val ny = -dx * invLength
            val incidence = -0.70710677f * (nx + ny)
            val intensity = (incidence * incidence).coerceAtMost(1f)
            val thickness = 1.1f + 2.5f * intensity
            val j = 2 * i
            val x = shellMesh[edge + j]
            val y = shellMesh[edge + j + 1]
            bevelMesh[j] = x - nx * thickness
            bevelMesh[j + 1] = y - ny * thickness
            bevelMesh[edge + j] = x
            bevelMesh[edge + j + 1] = y
            val color = if (incidence >= 0f) 0xF3FFFF else 0x546F98
            val alpha = (218f * intensity).toInt()
            bevelColors[i] = color or (alpha shl 24)
            bevelColors[stride + i] = bevelColors[i]
        }
        canvas.drawBitmapMesh(bevelTexture, SEGMENTS, 1, bevelMesh, 0, bevelColors, 0, glass)
    }

    private fun drawGlow(canvas: Canvas, paint: Paint, x: Float, y: Float, rx: Float, ry: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(rx / 100f, ry / 100f)
        canvas.drawCircle(0f, 0f, 100f, paint)
        canvas.restore()
    }

    private fun glow(rgb: Int) = radial(intArrayOf(rgb or (228 shl 24), rgb or (78 shl 24), rgb),
        floatArrayOf(0f, 0.48f, 1f))

    private fun radial(colors: IntArray, stops: FloatArray) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        shader = RadialGradient(0f, 0f, 100f, colors, stops, Shader.TileMode.CLAMP)
    }

    private class Ribbon(shadow: Int, body: Int, sheen: Int) {
        private val bloom = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = RadialGradient(0f, 0f, 100f, intArrayOf(sheen or (243 shl 24),
                body or (185 shl 24), shadow or (54 shl 24), shadow or (8 shl 24), shadow),
                floatArrayOf(0f, 0.26f, 0.57f, 0.81f, 1f), Shader.TileMode.CLAMP)
            xfermode = additive
        }
        private val texture = createBitmap(256, 128).apply {
            val paint = Paint(Paint.DITHER_FLAG).apply {
                shader = LinearGradient(0f, 0.5f, 0f, 127.5f, intArrayOf(shadow, shadow or (94 shl 24),
                    body or (203 shl 24), sheen or (214 shl 24), body or (77 shl 24), body),
                    floatArrayOf(0f, 0.19f, 0.47f, 0.66f, 0.84f, 1f), Shader.TileMode.CLAMP)
            }
            val target = Canvas(this)
            target.drawPaint(paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            // Both halves of the loop taper at the material's turning points.
            paint.shader = LinearGradient(0f, 0f, 128f, 0f, intArrayOf(0, -1, -1, 0),
                floatArrayOf(0f, 0.22f, 0.78f, 1f), Shader.TileMode.REPEAT)
            target.drawPaint(paint)
        }
        private val mesh = FloatArray(2 * (SEGMENTS + 1) * (RIBBON_ROWS + 1))
        private val vertexLight = IntArray(mesh.size / 2)
        private val crease = FloatArray(2 * (SEGMENTS + 1))
        private val creaseFacing = FloatArray(SEGMENTS + 1)
        private var yawCos = 1f
        private var yawSin = 0f

        fun drawShade(canvas: Canvas, shade: Paint) {
            val nearWeight = (1f + yawCos) * 0.5f
            shade.alpha = (255 * nearWeight).toInt()
            if (shade.alpha > 0) drawLobe(canvas, HALF / 2, 0.79f, 0.40f, shade)
            shade.alpha = (255 * (1f - nearWeight)).toInt()
            if (shade.alpha > 0) drawLobe(canvas, HALF + HALF / 2, 0.79f, 0.40f, shade)
        }

        fun drawBloom(canvas: Canvas, light: Float, energy: Float, rearColumn: Int) {
            // The rear fold scatters a broad field of color. A smaller, brighter
            // lobe follows the front crease. Both use positions on the moving mesh.
            val back = 135f + 22f * energy
            val lift = (212f + 36f * energy) - back
            bloom.alpha = ((back + lift * creaseFacing[HALF + rearColumn]) * light).toInt().coerceAtMost(255)
            drawLobe(canvas, HALF + rearColumn, 0.94f, 0.65f, bloom)
            bloom.alpha = ((back + lift * creaseFacing[HALF / 2]) * light).toInt().coerceAtMost(255)
            drawLobe(canvas, HALF / 2, 0.90f + 0.07f * energy, 0.55f + 0.08f * energy, bloom)
        }

        private fun drawLobe(canvas: Canvas, column: Int, rx: Float, ry: Float, paint: Paint) {
            val center = 2 * (CREASE_ROW * (SEGMENTS + 1) + column)
            val first = 2 * (column - HALF / 6)
            val last = 2 * (column + HALF / 6)
            val dx = crease[first] - crease[last]
            val dy = crease[first + 1] - crease[last + 1]
            val invLength = 1f / sqrt(dx * dx + dy * dy + 0.0001f)
            val tx = dx * invLength
            val ty = dy * invLength
            // Project a soft ellipsoid with some thickness into the screen.
            // The glow narrows with its ribbon but still has volume edge-on.
            val xx = yawCos * yawCos * (rx * rx * tx * tx + ry * ry * ty * ty) +
                yawSin * yawSin * ry * ry * 0.64f
            val yy = rx * rx * ty * ty + ry * ry * tx * tx
            val xy = yawCos * tx * ty * (rx * rx - ry * ry)
            // Factor the projected ellipse into the scale and shear of a unit disc.
            val a = sqrt(xx)
            val b = xy / a
            val d = sqrt((yy - b * b).coerceAtLeast(0.0001f))
            canvas.save()
            canvas.translate(mesh[center], mesh[center + 1])
            canvas.scale(a, d)
            canvas.skew(0f, b / d)
            canvas.drawCircle(0f, 0f, 100f, paint)
            canvas.restore()
        }

        fun shape(phase: Float, flutter: Float, energy: Float, span: Float, slant: Float, lift: Float, yaw: RibbonYaw) {
            yawCos = yaw.cosine
            yawSin = yaw.sine
            val sp = sin(phase)
            val cp = cos(phase)
            // Continuous phase modulation keeps the fabric fluid between meter
            // samples. Integer harmonics match exactly when the clock wraps.
            val drift = sin(7f * flutter + phase)
            val low = 11f * flutter + 0.72f * sin(3f * flutter)
            val high = 19f * flutter - 0.83f * drift
            val slowSin = sin(low)
            val slowCos = cos(low)
            val fastSin = sin(high)
            val fastCos = cos(high)
            val tilt = slant + 0.23f * sp + 0.14f * energy * drift
            val ct = cos(tilt)
            val st = sin(tilt)
            val bend = 8f + (17f + 4f * drift) * energy
            val curl = 2f + 9f * energy
            val farBrightness = (97f + 37f * energy) / (182f + 45f * energy)

            for (i in 0..SEGMENTS) {
                val c = unitX[i]
                val s = unitY[i]
                val wave = sin2[i] * cp - cos2[i] * sp
                val x = span * c + curl * (1f - c * c) * cp
                val fold = sin3[i] * slowCos - cos3[i] * slowSin
                val tremor = sin5[i] * fastCos + cos5[i] * fastSin
                val pulse = energy * (0.35f + 0.65f * s * s)
                val y = 13f * s + bend * wave + 0.48f * curl * (sin3[i] * cp + cos3[i] * sp) +
                    pulse * (12f * fold + 6.5f * tremor)
                // Each half sweeps monotonically across the glass. Twist changes
                // the sheet's apparent width without inverting adjacent mesh cells.
                val width = (21f + 8f * energy + 4f * pulse * fold) * (0.95f + 0.16f * s)
                val twist = 0.57f * c + (0.72f + 1.25f * energy) * wave +
                    pulse * (0.77f * fold - 0.46f * tremor)
                val facing = cos(twist)
                val wy = width * sqrt(0.035f + 0.965f * facing * facing)
                val cx = x * ct - y * st
                val cy = x * st + y * ct + lift + 2f * cp
                val ox = -wy * st
                val oy = wy * ct
                val depth = 0.46f * span * s
                val acrossDepth = 0.72f * width * sin(twist)
                val restFacing = if (i < HALF) 1f else 0f
                for (row in 0..RIBBON_ROWS) {
                    val offset = 2f * row / RIBBON_ROWS - 1f
                    val vertex = row * (SEGMENTS + 1) + i
                    val x0 = cx + offset * ox
                    val y0 = cy + offset * oy
                    val z0 = depth + offset * acrossDepth
                    val z = yaw.project(x0, y0, z0, mesh, 2 * vertex)
                    val face = (restFacing + (z - z0) / (0.72f * span)).coerceIn(0f, 1f)
                    val brightness = farBrightness + (1f - farBrightness) * face
                    vertexLight[vertex] = ((255 * brightness).toInt() shl 24) or 0x00FFFFFF
                    if (row == CREASE_ROW) {
                        crease[2 * i] = x0
                        crease[2 * i + 1] = y0
                        creaseFacing[i] = face
                    }
                }
            }
        }

        fun draw(canvas: Canvas, paint: Paint) {
            canvas.drawBitmapMesh(texture, SEGMENTS, RIBBON_ROWS, mesh, 0, vertexLight, 0, paint)
        }
    }

    private companion object {
        val additive = PorterDuffXfermode(PorterDuff.Mode.ADD)
        const val SEGMENTS = 80
        const val HALF = SEGMENTS / 2
        const val RIBBON_ROWS = 8
        const val CREASE_ROW = RIBBON_ROWS * 5 / 8
        val angles = FloatArray(SEGMENTS + 1) { (2 * PI * (it % SEGMENTS) / SEGMENTS).toFloat() }
        val unitX = FloatArray(angles.size) { cos(angles[it]) }
        val unitY = FloatArray(angles.size) { sin(angles[it]) }
        val sin2 = FloatArray(angles.size) { sin(2f * angles[it]) }
        val cos2 = FloatArray(angles.size) { cos(2f * angles[it]) }
        val sin3 = FloatArray(angles.size) { sin(3f * angles[it]) }
        val cos3 = FloatArray(angles.size) { cos(3f * angles[it]) }
        val sin5 = FloatArray(angles.size) { sin(5f * angles[it]) }
        val cos5 = FloatArray(angles.size) { cos(5f * angles[it]) }
    }
}
