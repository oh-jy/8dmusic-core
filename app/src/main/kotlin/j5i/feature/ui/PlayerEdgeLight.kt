package j5i.spatial8d.feature.ui

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.SweepGradient
import android.os.Build
import android.view.RoundedCorner
import android.view.WindowInsets
import j5i.spatial8d.MainActivity
import j5i.spatial8d.ui.ThemeUi

internal const val EDGE_LIGHT_ENABLED = "playerEdgeLightEnabled"
internal const val EDGE_LIGHT_WIDTH = "playerEdgeLightWidth"
internal const val EDGE_LIGHT_SPEED = "playerEdgeLightSpeed"
internal const val EDGE_LIGHT_DEFAULT_WIDTH = 3
internal const val EDGE_LIGHT_MAX_WIDTH = 12

internal class PlayerEdgeLight(private val activity: MainActivity) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        alpha = 210
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xffffffff.toInt()
    }
    private val borderPath = Path()
    private val highlightPath = Path()
    private val borderMeasure = PathMeasure()
    private var geometryChanged = true
    private val shaderMatrix = Matrix()
    var cornerRadius = ThemeUi.dp(activity, 32f).toFloat()
        private set
    private var shaderWidth = 0
    private var shaderHeight = 0
    private var lastFrame = 0L
    private var angle = 0f
    private var enabled = false
    private var speed = 0

    fun updateCornerRadius(insets: WindowInsets?) {
        val deviceRadius = if (Build.VERSION.SDK_INT >= 31) {
            listOf(RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT,
                RoundedCorner.POSITION_BOTTOM_RIGHT, RoundedCorner.POSITION_BOTTOM_LEFT)
                .mapNotNull { insets?.getRoundedCorner(it)?.radius }.maxOrNull()
        } else null
        cornerRadius = deviceRadius?.takeIf { it > 0 }?.toFloat() ?: ThemeUi.dp(activity, 32f).toFloat()
        geometryChanged = true
    }

    fun loadSettings() {
        enabled = activity.preferences.getBoolean(EDGE_LIGHT_ENABLED, false)
        val width = activity.preferences.getInt(EDGE_LIGHT_WIDTH, EDGE_LIGHT_DEFAULT_WIDTH)
        paint.strokeWidth = ThemeUi.dp(activity, width.coerceIn(1, EDGE_LIGHT_MAX_WIDTH).toFloat()).toFloat()
        highlightPaint.strokeWidth = paint.strokeWidth
        geometryChanged = true
        speed = activity.preferences.getInt(EDGE_LIGHT_SPEED, 0).coerceIn(0, 3)
    }

    fun draw(canvas: Canvas, width: Int, height: Int, playing: Boolean): Boolean {
        if (!enabled || width <= 0 || height <= 0) {
            lastFrame = 0L
            return false
        }
        val centerX = width / 2f
        val centerY = height / 2f
        if (geometryChanged || shaderWidth != width || shaderHeight != height) {
            geometryChanged = false
            shaderWidth = width
            shaderHeight = height
            paint.shader = SweepGradient(centerX, centerY, intArrayOf(
                0xffff6487.toInt(), 0xffffb058.toInt(), 0xffffe375.toInt(), 0xff60d995.toInt(),
                0xff51cdda.toInt(), 0xff7593ef.toInt(), 0xffc185e8.toInt(), 0xffff6487.toInt()
            ), null)
            val halfStroke = paint.strokeWidth / 2f
            val radius = (cornerRadius - halfStroke).coerceAtLeast(0f)
            borderPath.reset()
            borderPath.addRoundRect(halfStroke, halfStroke, width - halfStroke, height - halfStroke,
                radius, radius, Path.Direction.CW)
            borderMeasure.setPath(borderPath, true)
        }
        if (playing) {
            val now = System.nanoTime()
            val elapsed = ((now - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            val degreesPerSecond = when (speed) {
                1 -> 36f
                2 -> 72f
                3 -> 144f
                else -> {
                    val clock = activity.visualizerView.pcmClock
                    clock.consume()
                    val beatAge = ((now - clock.beatAtNs) / 400_000_000f).coerceIn(0f, 1f)
                    60f + 120f * (1f - beatAge)
                }
            }
            if (lastFrame != 0L) angle = (angle + elapsed * degreesPerSecond) % 360f
            lastFrame = now
        } else lastFrame = 0L
        shaderMatrix.setRotate(angle, centerX, centerY)
        paint.shader?.setLocalMatrix(shaderMatrix)
        canvas.drawPath(borderPath, paint)
        val perimeter = borderMeasure.length
        for (head in 0 until 2) {
            for (step in 0 until 8) {
                val start = ((angle / 360f + head * 0.5f - 0.1f + step * 0.0125f + 1f) % 1f) * perimeter
                val end = start + perimeter * 0.0125f
                highlightPath.reset()
                borderMeasure.getSegment(start, minOf(end, perimeter), highlightPath, true)
                if (end > perimeter) borderMeasure.getSegment(0f, end - perimeter, highlightPath, true)
                highlightPaint.alpha = (step + 1) * 16
                canvas.drawPath(highlightPath, highlightPaint)
            }
        }
        return playing
    }
}
