package j5i.spatial8d.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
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
    private val cometShader = LinearGradient(0f, 0f, -39f, 0f,
        intArrayOf(palette.text, ColorUtils.setAlphaComponent(progressColor, 110), 0),
        floatArrayOf(0f, .32f, 1f), Shader.TileMode.CLAMP)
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
            PlaybackProgressStyle.RUNNER -> drawRunner(canvas, time)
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
        path.moveTo(0f, -1.6f)
        path.cubicTo(-13f, -6f, -29f, -8f, -39f, -6.5f)
        path.lineTo(-39f, 6.5f)
        path.cubicTo(-29f, 8f, -13f, 6f, 0f, 1.6f)
        path.close()
        ink(progressColor)
        paint.shader = cometShader
        canvas.drawPath(path, paint)
        ink(palette.text, alpha = 235)
        canvas.drawRoundRect(-12f, -1.6f, 1.5f, 1.6f, 1.6f, 1.6f, paint)
    }

    private fun drawRunner(canvas: Canvas, time: Float) {
        val gait = time * 9f
        val stride = sin(gait) * 2.8f
        canvas.translate(0f, -(1f - cos(gait * 2f)) * .55f)
        canvas.rotate(sin(gait) * 1.5f)
        ink(palette.accentAlt, 1.7f)
        canvas.drawLine(-5f, 3f, -7f + stride, 9f, paint)
        canvas.drawLine(1f, 3f, 4f - stride, 9f, paint)
        ink(palette.accent)
        canvas.drawOval(-10f, -3f, 4f, 7f, paint)
        canvas.drawCircle(6f, -1f, 4.5f, paint)
        val ears = canvas.save()
        canvas.rotate(sin(gait - .6f) * 5f, 5f, -2f)
        canvas.drawOval(2f, -11f, 5.5f, -2f, paint)
        canvas.drawOval(6f, -10f, 9f, -2f, paint)
        ink(palette.accentAlt)
        canvas.drawOval(3.2f, -9f, 4.5f, -4f, paint)
        canvas.restoreToCount(ears)
        canvas.drawCircle(-10f, 0f, 2.8f, paint)
        ink(palette.darkInk)
        canvas.drawCircle(7.3f, -2f, .9f, paint)
        ink(palette.accentAlt, 1.7f)
        canvas.drawLine(-4f, 4f, -6f - stride, 9f, paint)
        canvas.drawLine(2f, 4f, 5f + stride, 8f, paint)
    }

    private fun drawGourd(canvas: Canvas, time: Float) {
        canvas.translate(0f, sin(time * 2.2f) * .5f)
        canvas.rotate(time * 85f + sin(time * 1.8f) * 7f)
        ink(palette.accent)
        canvas.drawCircle(0f, 3.5f, 6.5f, paint)
        canvas.drawCircle(0f, -5f, 4.2f, paint)
        ink(palette.accentAlt, 1.5f)
        canvas.drawLine(0f, -8.5f, 1f, -11f, paint)
        ink(palette.accentAlt)
        canvas.drawOval(1f, -10f, 6f, -7f, paint)
        ink(palette.darkInk, 1.2f, 150)
        canvas.drawArc(-4.5f, 0f, 4.5f, 7f, 100f, 90f, false, paint)
        canvas.drawLine(-3f, -1f, 3f, -1f, paint)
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
