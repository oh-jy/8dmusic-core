package j5i.spatial8d.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import org.json.JSONObject
import kotlin.math.min
import kotlin.random.Random

internal data class DanmakuSettings(
    val enabled: Boolean = false,
    val preferredSource: String = "platform.netease",
    val position: Int = 0,
    val fontSize: Int = 75,
    val density: Int = 100,
    val minRows: Int = 3,
    val maxRows: Int = 10
) {
    fun encode(): JSONObject = JSONObject().put("version", 1).put("enabled", enabled).put("preferredSource", preferredSource)
        .put("position", position).put("fontSize", fontSize).put("density", density)
        .put("minRows", minRows).put("maxRows", maxRows)

    companion object {
        fun decode(json: JSONObject?): DanmakuSettings {
            if (json == null) return DanmakuSettings()
            val minRows = json.optInt("minRows", 3).coerceIn(1, 20)
            val storedFontSize = json.optInt("fontSize", 75)
            val fontSize = if (!json.has("version") && storedFontSize == 100) 75 else storedFontSize
            return DanmakuSettings(
                json.optBoolean("enabled", false),
                json.optString("preferredSource").takeIf { it in listOf("platform.netease", "platform.qq") } ?: "platform.netease",
                json.optInt("position", 0).coerceIn(0, 2),
                fontSize.coerceIn(50, 200),
                json.optInt("density", 100).coerceIn(25, 200),
                minRows, json.optInt("maxRows", 10).coerceIn(minRows, 20)
            )
        }
    }
}

internal fun danmakuLaneAvailable(x: Float, textWidth: Float, speed: Float,
    nextSpeed: Float, viewportWidth: Float, gap: Float): Boolean {
    val clearance = viewportWidth - x - textWidth
    val closingDistance = (nextSpeed - speed).coerceAtLeast(0f) * (x + textWidth).coerceAtLeast(0f) / speed
    return clearance >= gap + closingDistance
}

internal fun danmakuRowCount(settings: DanmakuSettings, availableHeight: Float, lineHeight: Float, random: Random): Int {
    val fitting = (availableHeight / lineHeight).toInt().coerceIn(1, settings.maxRows)
    return random.nextInt(min(settings.minRows, fitting), fitting + 1)
}

internal class CommentDanmakuView(context: Context) : View(context) {
    private data class Comment(val text: String, var x: Float, val width: Float, val speed: Float, val lane: Int, val hue: Float)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val active = mutableListOf<Comment>()
    private var texts = emptyList<String>()
    private var submittedTexts = emptyList<String>()
    private var settings = DanmakuSettings()
    private var lastFrame = 0L
    private var elapsed = 0f
    private var nextEmission = 0f
    private var nextRowChange = 0f
    private var rows = 1
    private var commentIndex = 0
    private var batchRequested = false
    private var batchGeneration = 0
    private var visibleToUser = false
    var onBatchFinished: (() -> Unit)? = null
    var dark = true
        set(value) { field = value; invalidate() }
    var playing = false
        set(value) {
            if (field == value) return
            field = value
            lastFrame = 0L
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    fun configure(value: DanmakuSettings) {
        if (settings == value) return
        settings = value
        clearMotion()
    }

    fun setComments(comments: List<String>) {
        if (submittedTexts == comments) return
        appendComments(comments)
        clearMotion()
    }

    fun appendComments(comments: List<String>) {
        submittedTexts = comments.toList()
        texts = comments.shuffled()
        commentIndex = 0
        batchRequested = false
        batchGeneration++
        invalidate()
    }

    private fun clearMotion() {
        active.clear()
        lastFrame = 0L
        elapsed = 0f
        nextEmission = 0f
        nextRowChange = 0f
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        clearMotion()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleToUser = isVisible
        lastFrame = 0L
        if (isVisible) invalidate()
    }

    override fun onDetachedFromWindow() {
        lastFrame = 0L
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!settings.enabled || texts.isEmpty() || width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        val delta = if (playing && lastFrame > 0L) ((now - lastFrame) / 1000f).coerceIn(0f, .05f) else 0f
        lastFrame = now
        elapsed += delta
        val scale = resources.displayMetrics.density
        paint.textSize = 16f * resources.displayMetrics.scaledDensity * settings.fontSize / 100f
        val lineHeight = paint.fontSpacing * 1.3f
        val padding = 8f * scale
        val availableHeight = (height - padding * 2f).coerceAtLeast(lineHeight)
        if (elapsed >= nextRowChange) {
            rows = danmakuRowCount(settings, availableHeight, lineHeight, Random.Default)
            nextRowChange = elapsed + 12f
        }
        active.forEach { it.x -= it.speed * delta }
        active.removeAll { it.x + it.width < 0f }
        if (playing && commentIndex < texts.size && elapsed >= nextEmission) {
            val speed = (35f + Random.nextFloat() * 45f) * scale
            val lane = (0 until rows).shuffled().firstOrNull { lane ->
                val previous = active.lastOrNull { it.lane == lane }
                previous == null || danmakuLaneAvailable(previous.x, previous.width, previous.speed, speed, width.toFloat(), 24f * scale)
            }
            if (lane != null) {
                val text = texts[commentIndex++]
                active += Comment(text, width.toFloat(), paint.measureText(text), speed, lane, Random.nextFloat() * 360f)
            }
            nextEmission = elapsed + (0.6f + Random.nextFloat() * .6f) * 100f / settings.density
        }
        if (commentIndex == texts.size && !batchRequested) {
            batchRequested = true
            val generation = batchGeneration
            post { if (generation == batchGeneration) onBatchFinished?.invoke() }
        }
        val occupiedRows = maxOf(rows, (active.maxOfOrNull { it.lane } ?: 0) + 1)
        val blockHeight = min(occupiedRows * lineHeight, availableHeight)
        val top = padding + (availableHeight - blockHeight) * settings.position / 2f
        active.forEach { comment ->
            val baseline = top + comment.lane * lineHeight - paint.fontMetrics.ascent
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * scale
            paint.color = if (dark) 0x99000000.toInt() else 0xccffffff.toInt()
            canvas.drawText(comment.text, comment.x, baseline, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.HSVToColor(220, floatArrayOf(comment.hue, .16f, if (dark) .85f else .45f))
            canvas.drawText(comment.text, comment.x, baseline, paint)
        }
        if (playing && isAttachedToWindow && visibleToUser) postInvalidateOnAnimation()
    }
}
