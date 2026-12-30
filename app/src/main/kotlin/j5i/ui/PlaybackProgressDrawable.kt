package j5i.spatial8d.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

enum class PlaybackProgressStyle(val key: String, val titleKey: String) {
    COMET("comet", "progress.style.comet"),
    RUNNER("runner", "progress.style.runner"),
    GOURD("gourd", "progress.style.gourd"),
    FLOWER("flower", "progress.style.flower"),
    SNOWFLAKE("snowflake", "progress.style.snowflake"),
    SNAKE("snake", "progress.style.snake"),
    PAPER_PLANE("paper_plane", "progress.style.paper_plane"),
    JELLYFISH("jellyfish", "progress.style.jellyfish"),
    MUSIC_NOTES("music_notes", "progress.style.music_notes"),
    ORBIT("orbit", "progress.style.orbit");

    companion object {
        fun fromKey(key: String?): PlaybackProgressStyle = entries.firstOrNull { it.key == key } ?: COMET
    }
}

internal class PlaybackProgressDrawable(
    val palette: ThemeUi.Palette,
    val progressColor: Int,
    val style: PlaybackProgressStyle,
    private val density: Float
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val visibleBounds = Rect()
    private val cometShader = LinearGradient(0f, 0f, -25f, 0f,
        intArrayOf(palette.text, ColorUtils.setAlphaComponent(progressColor, 110), 0),
        floatArrayOf(0f, .32f, 1f), Shader.TileMode.CLAMP)
    private val accentShade = ColorUtils.blendARGB(palette.accent, palette.darkInk, .32f)
    private val accentHighlight = ColorUtils.blendARGB(palette.accentAlt, 0xffffffff.toInt(), .24f)
    private val gourdBody by lazy {
        Path().apply {
            moveTo(0f, -9f)
            cubicTo(3.2f, -9f, 5.3f, -6.3f, 3.3f, -2.3f)
            cubicTo(2.2f, -.5f, 4.2f, -.2f, 5.5f, 1.4f)
            cubicTo(9.3f, 5.8f, 5.9f, 10f, 0f, 10f)
            cubicTo(-5.9f, 10f, -9.3f, 5.8f, -5.5f, 1.4f)
            cubicTo(-4.2f, -.2f, -2.2f, -.5f, -3.3f, -2.3f)
            cubicTo(-5.3f, -6.3f, -3.2f, -9f, 0f, -9f)
            close()
        }
    }
    private val gourdShade by lazy {
        LinearGradient(-7f, 0f, 7f, 3f,
            intArrayOf(accentShade, accentHighlight, palette.accent, ColorUtils.blendARGB(palette.accent, palette.darkInk, .58f)),
            floatArrayOf(0f, .32f, .60f, 1f), Shader.TileMode.CLAMP)
    }
    private val gourdGloss by lazy {
        RadialGradient(0f, 0f, 1f, 0x78ffffff, 0x00ffffff, Shader.TileMode.CLAMP)
    }
    private var opacity = 255
    private var elapsed = 0f
    private var startedAt = 0L
    private var previousFrameAt = 0L
    private var displayedFraction = Float.NaN
    var playing = false
        private set

    fun updatePlaying(value: Boolean) {
        if (playing == value) return
        val now = SystemClock.uptimeMillis()
        if (playing) elapsed += (now - startedAt) / 1000f
        playing = value
        startedAt = now
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val now = SystemClock.uptimeMillis()
        val host = callback as? View
        val width = bounds.width() / density
        val target = level.coerceIn(0, 10000) / 10000f
        val fraction = if (!playing || host?.isPressed == true || displayedFraction.isNaN()) target
            else smoothFraction(displayedFraction, target, now - previousFrameAt)
        displayedFraction = fraction
        previousFrameAt = now
        val end = width * fraction
        val time = elapsed + if (playing) (now - startedAt) / 1000f else 0f
        val rhythm = rhythmDrive(now)
        val save = canvas.save()
        canvas.clipRect(bounds.left.toFloat(), bounds.exactCenterY() - 14f * density,
            bounds.right.toFloat(), bounds.exactCenterY() + 14f * density)
        canvas.translate(bounds.left.toFloat(), bounds.exactCenterY())
        canvas.scale(density, density)
        ink(progressColor, alpha = 62)
        canvas.drawRoundRect(0f, -1f, width, 1f, 1f, 1f, paint)
        ink(progressColor)
        canvas.drawRoundRect(0f, -1f, end, 1f, 1f, 1f, paint)
        val center = markerCenter(width, fraction)
        if (style == PlaybackProgressStyle.SNAKE) drawSnakeTrack(canvas, center, width, time)
        if (style == PlaybackProgressStyle.PAPER_PLANE) drawFlightTrail(canvas, center, width)
        canvas.translate(if (style == PlaybackProgressStyle.COMET) end else center, 0f)
        when (style) {
            PlaybackProgressStyle.COMET -> drawComet(canvas)
            PlaybackProgressStyle.RUNNER -> drawRunner(canvas, time, rhythm)
            PlaybackProgressStyle.GOURD -> drawGourd(canvas, time)
            PlaybackProgressStyle.FLOWER -> drawFlower(canvas, time)
            PlaybackProgressStyle.SNOWFLAKE -> drawSnowflake(canvas, time)
            PlaybackProgressStyle.SNAKE -> drawSnakeHead(canvas, time)
            PlaybackProgressStyle.PAPER_PLANE -> drawPlane(canvas, time)
            PlaybackProgressStyle.JELLYFISH -> drawJellyfish(canvas, time)
            PlaybackProgressStyle.MUSIC_NOTES -> drawNotes(canvas, time)
            PlaybackProgressStyle.ORBIT -> drawOrbit(canvas, time)
        }
        canvas.restoreToCount(save)
        if (playing && isVisible && host?.isAttachedToWindow == true &&
            host.isShown && host.windowVisibility == View.VISIBLE && host.getGlobalVisibleRect(visibleBounds)) {
            host.postInvalidateOnAnimation()
        }
    }

    private fun ink(color: Int, stroke: Float = 0f, alpha: Int = 255) {
        paint.shader = null
        paint.color = color
        paint.alpha = (alpha * opacity / 255).coerceIn(0, 255)
        paint.style = if (stroke > 0f) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
    }

    private fun drawComet(canvas: Canvas) {
        path.rewind()
        path.moveTo(0f, -1.4f)
        path.cubicTo(-9f, -4.5f, -18f, -5.5f, -25f, -4.5f)
        path.lineTo(-25f, 4.5f)
        path.cubicTo(-18f, 5.5f, -9f, 4.5f, 0f, 1.4f)
        path.close()
        ink(progressColor)
        paint.shader = cometShader
        canvas.drawPath(path, paint)
        ink(palette.text, alpha = 235)
        canvas.drawRoundRect(-12f, -1.6f, 1.5f, 1.6f, 1.6f, 1.6f, paint)
    }

    private fun drawRunner(canvas: Canvas, time: Float, rhythm: Float) {
        val frame = catFrame(time * (0.72f + rhythm * 0.95f))
        val wasAntialiased = paint.isAntiAlias
        paint.isAntiAlias = false
        for ((row, pixels) in frame.withIndex()) {
            for ((column, pixel) in pixels.withIndex()) {
                val color = when (pixel) {
                    '#' -> palette.accent
                    '+' -> accentHighlight
                    'o' -> accentShade
                    '@' -> palette.darkInk
                    else -> continue
                }
                ink(color)
                val left = column - pixels.length / 2f
                val top = row - frame.size / 2f
                canvas.drawRect(left, top, left + 1f, top + 1f, paint)
            }
        }
        paint.isAntiAlias = wasAntialiased
    }

    private fun drawGourd(canvas: Canvas, time: Float) {
        val rotation = time * 1.8f
        val facing = cos(rotation)
        val side = sin(rotation)
        val leafX = side * 4.5f
        val leafHalfWidth = 1f + 1.8f * abs(facing)
        ink(accentShade, 1.3f)
        canvas.drawLine(0f, -8f, leafX * .42f, -11.5f, paint)
        canvas.drawLine(leafX * .28f, -10.4f, leafX, -11f, paint)
        ink(palette.accentAlt, alpha = (220f + 35f * facing).toInt())
        canvas.drawOval(leafX - leafHalfWidth, -12.5f, leafX + leafHalfWidth, -9.5f, paint)
        ink(palette.accent)
        paint.shader = gourdShade
        canvas.drawPath(gourdBody, paint)
        if (facing > 0f) {
            ink(accentShade, .65f, (facing * 166f).toInt())
            path.rewind()
            path.moveTo(side * 2.4f, .9f)
            path.quadTo(side * 6.6f + 1.5f, 4.5f, side * 3.5f, 8.5f)
            canvas.drawPath(path, paint)
        }
        ink(palette.accent)
        paint.shader = gourdGloss
        for (lobe in 0..1) {
            val gloss = canvas.save()
            canvas.translate(if (lobe == 0) -1.5f else -2.4f, if (lobe == 0) -6.3f else 3.4f)
            canvas.scale(if (lobe == 0) 1.4f else 2.3f, if (lobe == 0) 2f else 2.8f)
            canvas.drawCircle(0f, 0f, 1f, paint)
            canvas.restoreToCount(gloss)
        }
    }

    private fun drawFlower(canvas: Canvas, time: Float) {
        canvas.rotate(time * 60f)
        val bloom = 1f + sin(time * 2.4f) * .025f
        canvas.scale(bloom, bloom)
        for (petal in 0..5) {
            ink(if (petal % 2 == 0) palette.accent else palette.accentAlt)
            canvas.drawOval(-3f, -10f, 3f, -1f, paint)
            canvas.rotate(60f)
        }
        ink(palette.darkInk)
        canvas.drawCircle(0f, 0f, 3f, paint)
        ink(palette.accentAlt)
        canvas.drawCircle(0f, 0f, 1.5f, paint)
    }

    private fun drawSnowflake(canvas: Canvas, time: Float) {
        canvas.rotate(time * 42f)
        ink(palette.accentAlt, 1.6f)
        for (branch in 0..5) {
            canvas.drawLine(0f, 0f, 0f, -10f, paint)
            canvas.drawLine(0f, -5.5f, -2.7f, -8f, paint)
            canvas.drawLine(0f, -5.5f, 2.7f, -8f, paint)
            canvas.rotate(60f)
        }
        ink(palette.accent)
        canvas.drawCircle(0f, 0f, 2f, paint)
    }

    private fun drawSnakeTrack(canvas: Canvas, center: Float, width: Float, time: Float) {
        var pellet = 13f
        while (pellet < width - 2f) {
            val visibility = ((pellet - center - 3f) / 10f).coerceIn(0f, 1f)
            ink(palette.accentAlt, alpha = (visibility * 150).toInt())
            canvas.drawCircle(pellet, 0f, 1.5f * visibility, paint)
            pellet += 13f
        }
        path.rewind()
        for (segment in 0..16) {
            val behind = segment * 2.5f
            val horizontal = (center - behind).coerceAtLeast(0f)
            val vertical = sin(behind * .25f - time * 5f) * (segment / 16f) * 2.5f
            if (segment == 0) path.moveTo(horizontal, vertical) else path.lineTo(horizontal, vertical)
        }
        ink(palette.accentAlt, 4f)
        canvas.drawPath(path, paint)
    }

    private fun drawSnakeHead(canvas: Canvas, time: Float) {
        val mouth = 12f + (sin(time * 6f) + 1f) * 13f
        ink(palette.accent)
        canvas.drawArc(-6f, -6f, 7f, 6f, mouth, 360f - mouth * 2f, true, paint)
        ink(palette.darkInk)
        canvas.drawCircle(1.5f, -3.2f, 1f, paint)
    }

    private fun drawFlightTrail(canvas: Canvas, center: Float, width: Float) {
        ink(palette.accentAlt, 1.3f, 140)
        for (segment in 0..3) {
            val right = center - 16f - segment * 7f
            if (right > 0f) canvas.drawLine((right - 3f).coerceAtLeast(0f), 1f, right, 1f, paint)
        }
        var cloud = 35f
        while (cloud < width - 8f) {
            val visibility = ((cloud - center + 16f) / 28f).coerceIn(0f, 1f)
            ink(palette.sub, alpha = (85 * visibility).toInt())
            canvas.drawCircle(cloud - 4f, -1f, 3f, paint)
            canvas.drawCircle(cloud, -3f, 4f, paint)
            canvas.drawCircle(cloud + 5f, -1f, 3f, paint)
            cloud += 70f
        }
    }

    private fun drawPlane(canvas: Canvas, time: Float) {
        canvas.translate(0f, sin(time * 2.2f) * 1.3f)
        canvas.rotate(sin(time * 2.2f - .45f) * 5f)
        ink(palette.accent)
        path.rewind()
        path.moveTo(-12f, -6f)
        path.lineTo(12f, -2f)
        path.lineTo(-4f, 9f)
        path.lineTo(-3f, 1f)
        path.close()
        canvas.drawPath(path, paint)
        ink(palette.accentAlt)
        path.rewind()
        path.moveTo(-3f, 1f)
        path.lineTo(12f, -2f)
        path.lineTo(-8f, 4f)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawJellyfish(canvas: Canvas, time: Float) {
        val pulse = sin(time * 2.8f)
        canvas.translate(0f, sin(time * 2.8f - .7f) * .7f)
        ink(palette.accentAlt, 1.4f)
        for (tentacle in -1..1) {
            val start = tentacle * 4f
            path.rewind()
            path.moveTo(start, 1f)
            val sway = sin(time * 2.8f - tentacle * .4f - .8f)
            path.cubicTo(start - sway * 2f, 4f, start + sway * 3f, 6f, start - sway * 2f, 10f)
            canvas.drawPath(path, paint)
        }
        ink(palette.accent)
        canvas.drawArc(-8f - pulse, -8f + pulse, 8f + pulse, 8f, 180f, 180f, true, paint)
        ink(palette.darkInk)
        canvas.drawCircle(-2.5f, -2f, .8f, paint)
        canvas.drawCircle(2.5f, -2f, .8f, paint)
        ink(palette.accentAlt, 1f, 150)
        canvas.drawCircle(-11f, -3f + sin(time * 2f) * 2f, 1.8f, paint)
    }

    private fun drawNotes(canvas: Canvas, time: Float) {
        val bounce = (1f - cos(time * 4.5f)) * .5f
        ink(palette.accentAlt, 1f, ((1f - bounce) * 180).toInt())
        canvas.drawOval(-4f - bounce * 5f, 6f, 4f + bounce * 5f, 9f, paint)
        canvas.translate(0f, -bounce * 3f)
        canvas.rotate(sin(time * 4.5f) * 4f)
        canvas.scale(1f - bounce * .035f, 1f + bounce * .035f)
        ink(palette.accent)
        canvas.drawOval(-8f, 2f, -1f, 7f, paint)
        canvas.drawOval(3f, 0f, 10f, 5f, paint)
        ink(palette.accent, 2f)
        canvas.drawLine(-2f, 4f, -2f, -7f, paint)
        canvas.drawLine(9f, 2f, 9f, -9f, paint)
        ink(palette.accentAlt, 3f)
        canvas.drawLine(-2f, -7f, 9f, -9f, paint)
    }

    private fun drawOrbit(canvas: Canvas, time: Float) {
        canvas.rotate(-24f)
        ink(palette.accentAlt, 1.4f, 160)
        canvas.drawOval(-12f, -4.5f, 12f, 4.5f, paint)
        ink(palette.accent)
        canvas.drawCircle(0f, 0f, 6.5f, paint)
        ink(palette.darkInk, 1f, 130)
        canvas.drawArc(-4f, -5f, 6f, 5f, 120f, 60f, false, paint)
        ink(palette.accentAlt, 1.8f)
        canvas.drawArc(-12f, -4.5f, 12f, 4.5f, 0f, 180f, false, paint)
        ink(palette.accentAlt)
        val orbit = time * 2f
        val depth = sin(orbit)
        ink(palette.accentAlt, alpha = (210f + depth * 35f).toInt())
        canvas.drawCircle(cos(orbit) * 11f, depth * 5f, 1.8f + depth * .35f, paint)
    }

    override fun onLevelChange(level: Int): Boolean {
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun getAlpha(): Int = opacity

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    override fun getIntrinsicHeight(): Int = (28f * density).toInt()
    override fun getIntrinsicWidth(): Int = -1

    companion object {
        @Volatile private var rhythmLevel = 0f
        @Volatile private var rhythmAtMs = 0L

        fun setRhythmDrive(level: Float) {
            rhythmLevel = level.coerceIn(0f, 1f)
            rhythmAtMs = SystemClock.uptimeMillis()
        }

        private fun rhythmDrive(now: Long): Float {
            val age = (now - rhythmAtMs).coerceAtLeast(0L)
            return if (rhythmAtMs == 0L || age >= 600L) 0f
            else rhythmLevel * (1f - age / 600f)
        }

        private val catFrames = listOf(
            listOf(
                "...............#.#..",
                "o#.............####.",
                ".o##....++++++##@##.",
                "...o############++##",
                "......o##########oo.",
                "......##o.....o.##..",
                "....o##........o.##.",
                "...o#.............#.",
                "....................",
            ),
            listOf(
                ".o#.................",
                "..##..........#.#...",
                "...o#.........####..",
                "....##..++++++##@#..",
                "......###########++#",
                ".......o#########oo.",
                "........##o...##o...",
                ".........o##..##....",
                "..........o#..o#....",
            ),
            listOf(
                "....................",
                "..............#.#...",
                "o##...........####..",
                "..o##...++++++##@#..",
                "....o###########++##",
                ".......o#########o..",
                ".......o.###.##.##..",
                "........o##.##....o#",
                "..........o#........",
            ),
            listOf(
                "...............#.#..",
                "...............####.",
                "o##......+++++###@##",
                "..o############+++##",
                ".......o##########o.",
                "......o###....o##...",
                ".....o##.......##...",
                "....o#...........o##",
                "....................",
            ),
        )

        internal fun catFrame(seconds: Float): List<String> =
            catFrames[(seconds * 12f).toInt() % catFrames.size]

        internal fun smoothFraction(current: Float, target: Float, elapsedMillis: Long): Float {
            if (abs(target - current) > .05f || elapsedMillis >= 250L) return target
            val blend = 1f - exp(-elapsedMillis.coerceAtLeast(0L) / 65f)
            return current + (target - current) * blend
        }

        internal fun markerCenter(width: Float, fraction: Float): Float {
            val trackWidth = width.coerceAtLeast(0f)
            val inset = minOf(14f, trackWidth / 2f)
            return (trackWidth * fraction.coerceIn(0f, 1f)).coerceIn(inset, trackWidth - inset)
        }
    }
}
