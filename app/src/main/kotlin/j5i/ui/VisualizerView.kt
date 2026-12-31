package j5i.spatial8d.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.graphics.drawable.ColorDrawable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import j5i.spatial8d.audio.LyricsResult
import j5i.spatial8d.audio.LyricLine
import j5i.spatial8d.visual.PerfTrace
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** 本地 PCM 可视化，不增加原生依赖；组合图表与独占动效共用同一份输出样本。 */
class VisualizerView(context: Context) : LinearLayout(context) {
    internal data class SandImage(val bitmap: Bitmap, val background: Int)
    private val exportWatermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var exportWatermarkSeed = 0L
    private var exportWatermarkPhase = -1L
    private val exportWatermarkOffsets = FloatArray(WATERMARK_COUNTS.last * 2)
    val pcmClock = PcmVisualClock()
    private fun t(key: String) = AppLanguage.text(context, key)
    var onExpand: (() -> Unit)? = null
    var onChooseEffect: (() -> Unit)? = null
    var onChooseSandImages: (() -> Unit)? = null
    var onRhythmFlashPulse: ((Float) -> Unit)? = null
    var onVisualStateChanged: ((Pair<Boolean, Int>) -> Unit)? = null
    internal val spatialCurve = CurveView(context)
    private val spatialLegend = ThemeUi.row(context).apply {
        listOf("left.ear" to 0xff4ea1ff.toInt(), "right.ear" to 0xffff7a59.toInt(),
            "elevation" to 0xff4fd396.toInt(), "distance" to 0xffa98ce8.toInt()).forEach { (key, color) ->
            addView(ThemeUi.text(context, "", 9f, ThemeUi.palette(true), role = ThemeUi.ROLE_SUB).apply {
                text = android.text.SpannableString("● ${t(key)}").apply {
                    setSpan(android.text.style.ForegroundColorSpan(color), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                includeFontPadding = false
                setPadding(0, 0, ThemeUi.dp(context, 5f), 0)
            })
        }
    }
    private val spatialName = ThemeUi.text(context, "", 10f, ThemeUi.palette(true), role = ThemeUi.ROLE_SUB).apply {
        setSingleLine()
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        includeFontPadding = false
        setPadding(0, ThemeUi.dp(context, 1f), 0, ThemeUi.dp(context, 1f))
        isFocusable = true
        setOnClickListener { showSpatialCurveInfo() }
    }
    private val spatialHeader = ThemeUi.row(context).apply {
        setPadding(ThemeUi.dp(context, 6f), 0, ThemeUi.dp(context, 6f), 0)
        addView(spatialLegend)
        addView(spatialName, LayoutParams(0, -2, 1f))
    }
    private val spatialInfo = ThemeUi.text(context, "", 10f, ThemeUi.palette(true), role = ThemeUi.ROLE_SUB).apply {
        setSingleLine()
        ellipsize = android.text.TextUtils.TruncateAt.END
        includeFontPadding = false
        setPadding(ThemeUi.dp(context, 6f), ThemeUi.dp(context, 1f), ThemeUi.dp(context, 6f), ThemeUi.dp(context, 1f))
        isFocusable = true
        setOnClickListener { showSpatialCurveInfo() }
    }
    internal var spatialPalette: ThemeUi.Palette? = null
        set(value) {
            field = value
            val color = (value ?: ThemeUi.palette(dark)).sub
            spatialInfo.setTextColor(color)
            spatialName.setTextColor(color)
        }

    internal fun setSpatialPreset(preset: j5i.spatial8d.core.SpacePreset?) {
        spatialCurve.preset = preset
        if (preset == null) { spatialInfo.text = ""; spatialName.text = ""; return }
        val index = j5i.spatial8d.core.SPACE_PRESETS.indexOfFirst { it.name == preset.name }
        val name = if (index >= 0) AppLanguage.preset(context, index) else preset.name
        val trajectory = listOf("orbit", "figure8", "vertical", "spiral", "wander")[preset.trajectory.coerceIn(0, 4)]
        spatialName.text = "$name · ${t("curve.help")}"
        spatialLegend.visibility = if (preset.raw) View.GONE else View.VISIBLE
        spatialInfo.text = if (preset.raw) t("curve.raw") else
            "${t("trajectory.$trajectory")} · ${t("curve.summary").format(preset.period, preset.elev, preset.depth)}"
        spatialInfo.contentDescription = spatialInfo.text
    }

    private fun showSpatialCurveInfo() {
        val preset = spatialCurve.preset ?: return
        val index = j5i.spatial8d.core.SPACE_PRESETS.indexOfFirst { it.name == preset.name }
        val name = if (index >= 0) AppLanguage.preset(context, index) else preset.name
        val note = if (index >= 0) AppLanguage.preset(context, index, note = true) else preset.note
        val trajectory = listOf("orbit", "figure8", "vertical", "spiral", "wander")[preset.trajectory.coerceIn(0, 4)]
        val palette = spatialPalette ?: ThemeUi.palette(dark)
        ThemeUi.showSheet(context, palette, t("curve.help"), name) {
            addView(ThemeUi.text(context, note, 12f, palette))
            if (preset.raw) {
                addView(ThemeUi.text(context, t("curve.raw.explain"), 12f, palette, role = ThemeUi.ROLE_SUB))
            } else {
                addView(ThemeUi.text(context, t("curve.parameters").format(preset.period, preset.phase, preset.elev, preset.depth), 12f, palette))
                val direction = when (preset.direction) { 0.0 -> "random"; -1.0 -> "ccw"; else -> "cw" }
                addView(ThemeUi.text(context, "${t("trajectory.$trajectory")} · ${t("direction.$direction")}\n${t("curve.trajectory.$trajectory")}", 12f, palette))
                addView(ThemeUi.text(context, t("curve.legend.explain"), 12f, palette, role = ThemeUi.ROLE_SUB))
                addView(ThemeUi.text(context, t("curve.effects.explain"), 12f, palette, role = ThemeUi.ROLE_SUB))
                addView(ThemeUi.text(context, t("curve.window.explain"), 12f, palette, role = ThemeUi.ROLE_SUB))
            }
        }.show()
    }
    private var sandGeneration = 0
    private var sandLive = false
    private var sandControlsVisible = false
    private val sandButton = button(t("visual.sand.choose")) { onChooseSandImages?.invoke() }
    private val sandLiveLabel = android.widget.TextView(context).apply { gravity = Gravity.CENTER }

    fun setSandImages(uris: List<android.net.Uri>) {
        val generation = ++sandGeneration
        Thread {
            val images = uris.mapNotNull { uri ->
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    var sample = 1
                    while (max(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
                    val bitmap = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                    }
                    bitmap?.let { decoded ->
                        val scale = min(1f, 1024f / max(decoded.width, decoded.height))
                        val image = if (scale < 1f) Bitmap.createScaledBitmap(decoded,
                            (decoded.width * scale).toInt().coerceAtLeast(1),
                            (decoded.height * scale).toInt().coerceAtLeast(1), true) else decoded
                        if (image !== decoded) decoded.recycle()
                        val pixels = IntArray(image.width * image.height)
                        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                        val density = sandDensity(pixels, image.width, image.height)
                        for (index in pixels.indices) {
                            var hash = index * 0x45d9f3b
                            hash = (hash xor (hash ushr 16)) * 0x45d9f3b
                            val grain = (hash xor (hash ushr 16)).ushr(1) % 1000 / 1000f
                            val opacity = (density[index] * (.8f + grain * .4f) * 255).toInt().coerceIn(0, 255)
                            pixels[index] = (opacity shl 24) or 0x00180f0b
                        }
                        val sand = Bitmap.createBitmap(pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
                        image.recycle()
                        val backgrounds = intArrayOf(
                            Color.rgb(247, 218, 145), Color.rgb(199, 228, 235), Color.rgb(210, 232, 203),
                            Color.rgb(224, 210, 236), Color.rgb(244, 209, 209), Color.rgb(244, 222, 200),
                            Color.rgb(205, 232, 225), Color.rgb(217, 224, 242)
                        )
                        SandImage(sand, backgrounds.random())
                    }
                }.getOrNull()
            }
            post {
                if (generation == sandGeneration) {
                    canvas.sandImages = images
                    sandControlsVisible = false
                    canvas.updateSand()
                    updateMode()
                    if (images.size != uris.size) android.widget.Toast.makeText(context, t("visual.sand.error"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    fun setSandPlayback(durationMs: Long, live: Boolean) {
        if (canvas.sandDuration == durationMs && sandLive == live) return
        canvas.sandDuration = durationMs
        sandLive = live
        canvas.sandLive = live
        canvas.updateSand()
        updateMode()
    }
    var dark = true
        set(value) { field = value; canvas.dark = value; staffView.dark = value; danmakuOverlay.dark = value; updateMode() }
    private val canvas = AudioCanvas(context, pcmClock).apply {
        onRhythmFlashPulse = { level -> this@VisualizerView.onRhythmFlashPulse?.invoke(level) }
    }
    private val stage = object : FrameLayout(context) {
    }
    private var stageBackgroundPalette: ThemeUi.Palette? = null
    val spatialAvatar = SpatialVisualization(context).apply { drawStarfield = true }
    /** 首页合并卡片只保留动效画布，隐藏图例、说明和悬浮按钮。 */
    var compact = false
        set(value) { field = value; canvas.compact = value; staffView.embedded = value; updateMode() }
    private val creativePreferences = context.getSharedPreferences("visual_creative", Context.MODE_PRIVATE)
    var overlaySpatialAvatar = creativePreferences.getBoolean("spatial_overlay", false)
        set(value) {
            if (field == value) return
            field = value
            creativePreferences.edit().putBoolean("spatial_overlay", value).apply()
            updateMode()
        }
    private var creativeBackground = creativePreferences.getString("background", null)
    internal var creative = runCatching { VisualCreative.decode(creativePreferences.getString("settings", "") ?: "") }.getOrDefault(VisualCreative())
        private set
    internal fun setCreative(value: VisualCreative) {
        if (value.lyricLines == 0) {
            setCreative(value.copy(lyricLines = 3))
            return
        }
        val previous = creative
        creative = value
        creativePreferences.edit().putString("settings", value.encode()).apply()
        canvas.creative = value
        danmakuOverlay.configure(value.danmaku)
        lyricOverlay.applyStyle(value.lyricLines, value.lyricOffset, value.lyricEffect, value.lyricFontSize)
        staffView.lyricsVisible = value.lyricVisible
        if (previous.lyricVisible != value.lyricVisible) updateMode() else canvas.invalidate()
    }
    internal fun setCreativeBackground(uri: String?) {
        creativeBackground = uri
        creativePreferences.edit().putString("background", uri).apply()
        if (uri == null) { canvas.creativeBackground = null; canvas.creativeBackgroundBlurred = null; canvas.invalidate(); return }
        Thread {
            val image = loadCreativeBackground(context, uri)
            canvas.post {
                if (creativeBackground == uri) {
                    canvas.creativeBackground = image
                    canvas.creativeBackgroundBlurred = image?.let(::softBlur)
                    canvas.invalidate()
                }
            }
        }.start()
    }

    private fun loadCreativeBackground(context: Context, uri: String): Bitmap? = runCatching {
        val parsed = android.net.Uri.parse(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
        context.contentResolver.openInputStream(parsed)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }.getOrNull()
    private fun softBlur(bitmap: Bitmap): Bitmap {
        val reduced = Bitmap.createScaledBitmap(bitmap, (bitmap.width / 7).coerceAtLeast(1),
            (bitmap.height / 7).coerceAtLeast(1), true)
        val blurred = Bitmap.createScaledBitmap(reduced, bitmap.width, bitmap.height, true)
        if (reduced !== bitmap && reduced !== blurred) reduced.recycle()
        return blurred
    }
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onDoubleTap(e: MotionEvent): Boolean {
            onExpand?.invoke()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (spatialAvatar.visibility == View.VISIBLE) onChooseEffect?.invoke()
            return true
        }

    })
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var swipeHandled = false
    private var gestureTouchStart = 0
    private var lastTouchAt = 0L
    private var dragRecorded = false
    private val touches = ArrayList<VisualTouch>()
    private var visualPositionMs = 0L
    private var visualTrackKey: String? = null
    fun setVisualTrack(key: String?) {
        if (visualTrackKey != key) {
            visualTrackKey = key
            touches.clear()
            canvas.visualTouches = emptyList()
        }
        staffView.setTrack(key)
    }
    fun refreshStaff() {
        staffView.setTrack(visualTrackKey)
        staffView.invalidate()
    }
    fun staffVisibleOnScreen(): Boolean {
        val state = visualState
        if (!state.first || state.second != STAFF_MODE) return false
        if (visibility != View.VISIBLE || !isShown || !isAttachedToWindow) return false
        val rect = Rect()
        return getGlobalVisibleRect(rect) && !rect.isEmpty
    }
    private fun handleCanvasTouch(event: MotionEvent): Boolean {
        gestures.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = event.x
                touchStartY = event.y
                swipeHandled = false
                dragRecorded = false
                gestureTouchStart = touches.size
                lastTouchAt = 0L
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - touchStartX
                val dy = event.y - touchStartY
                if (!swipeHandled && isHorizontalVisualSwipe(dx, dy, dp(48f).toFloat())) {
                    val next = if (drivingLyrics) true to nextVisualMode(visualMode, dx < 0f)
                    else nextVisualizerState(exclusive, visualMode, dx < 0f)
                    exclusive = next.first
                    visualMode = next.second
                    singleModes.fill(false)
                    if (!exclusive) layers.fill(true)
                    updateMode()
                    onVisualStateChanged?.invoke(visualState)
                    swipeHandled = true
                    while (touches.size > gestureTouchStart) touches.removeAt(touches.lastIndex)
                    canvas.visualTouches = touches.toList()
                } else if (!swipeHandled && exclusive && visualMode == 4 &&
                    isVerticalGraphSwipe(dx, dy, dp(48f).toFloat())) {
                    graphStyle.setSelection(nextGraphStyle(graphView.style, dy < 0f))
                    showGraphStyle()
                    swipeHandled = true
                    while (touches.size > gestureTouchStart) touches.removeAt(touches.lastIndex)
                    canvas.visualTouches = touches.toList()
                } else if (!swipeHandled && exclusive && visualMode == NATURE_MERGED_MODE &&
                    isVerticalGraphSwipe(dx, dy, dp(48f).toFloat())) {
                    val next = nextNatureVisual(natureVisual, dy < 0f)
                    natureVisualStyle.setSelection(next)
                    applyNatureVisual(next)
                    showNatureVisualStyle()
                    swipeHandled = true
                    while (touches.size > gestureTouchStart) touches.removeAt(touches.lastIndex)
                    canvas.visualTouches = touches.toList()
                } else if (!swipeHandled && !(exclusive && (visualMode == 4 || visualMode == NATURE_MERGED_MODE)) &&
                    abs(dy) > dp(12f) && abs(dy) > abs(dx) * 1.25f) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                if (!swipeHandled && (abs(dx) > dp(10f) || abs(dy) > dp(10f)) &&
                    (lastTouchAt == 0L || event.eventTime - lastTouchAt >= 45L) && canvas.width > 0 && canvas.height > 0) {
                    if (touches.size >= 500) touches.removeAt(0)
                    touches.add(VisualTouch((event.x / canvas.width).coerceIn(0f, 1f),
                        (event.y / canvas.height).coerceIn(0f, 1f), visualPositionMs, drag = true))
                    canvas.visualTouches = touches.toList()
                    dragRecorded = true
                    lastTouchAt = event.eventTime
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!swipeHandled && !dragRecorded && abs(event.x - touchStartX) < dp(12f) && abs(event.y - touchStartY) < dp(12f) && canvas.width > 0 && canvas.height > 0) {
                    if (exclusive && visualMode == 39 && canvas.sandImages.isNotEmpty() && !sandLive) {
                        sandControlsVisible = !sandControlsVisible
                        updateMode()
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    if (exclusive && visualMode == 4 && !canvas.exporting) showGraphStyle()
                    if (exclusive && visualMode == NATURE_MERGED_MODE && !canvas.exporting) showNatureVisualStyle()
                    if (touches.size >= 500) touches.removeAt(0)
                    touches.add(VisualTouch((event.x / canvas.width).coerceIn(0f, 1f), (event.y / canvas.height).coerceIn(0f, 1f), visualPositionMs))
                    canvas.visualTouches = touches.toList()
                    canvas.invalidate()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
    private val graphView = WaveformView(context)
    private val staffView = StaffView(context)
    private var natureVisual = creativePreferences.getInt("nature_visual", 0).coerceIn(natureVisualKeys.indices)
    private val graphStyle: Spinner = Spinner(context).apply {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, graphStyleKeys.map { t(it) }).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        setSelection(creativePreferences.getInt("graph_style", 0).coerceIn(graphStyleKeys.indices))
        graphView.style = selectedItemPosition
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                this@VisualizerView.removeCallbacks(hideGraphStyle)
                this@VisualizerView.postDelayed(hideGraphStyle, 10000L)
            }
            false
        }
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                graphView.style = position
                creativePreferences.edit().putInt("graph_style", position).apply()
            }
        }
    }
    private val hideGraphStyle = Runnable { graphStyle.visibility = View.GONE }
    private fun showGraphStyle() {
        graphStyle.visibility = View.VISIBLE
        removeCallbacks(hideGraphStyle)
        postDelayed(hideGraphStyle, 5000L)
    }
    private val natureVisualStyle: Spinner = Spinner(context).apply {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, natureVisualKeys.map { t(it) }).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        setSelection(natureVisual)
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                this@VisualizerView.removeCallbacks(hideNatureVisualStyle)
                this@VisualizerView.postDelayed(hideNatureVisualStyle, 10000L)
            }
            false
        }
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                applyNatureVisual(position)
            }
        }
    }
    private val hideNatureVisualStyle = Runnable { natureVisualStyle.visibility = View.GONE }
    private fun applyNatureVisual(index: Int) {
        val next = index.coerceIn(natureVisualKeys.indices)
        if (natureVisual == next && canvas.natureVisual == next) return
        natureVisual = next
        canvas.natureVisual = next
        creativePreferences.edit().putInt("nature_visual", next).apply()
        canvas.invalidate()
    }
    private fun showNatureVisualStyle() {
        if (compact || canvas.exporting) return
        natureVisualStyle.visibility = View.VISIBLE
        removeCallbacks(hideNatureVisualStyle)
        postDelayed(hideNatureVisualStyle, 5000L)
    }
    private val lyricOverlay = LyricOverlay(context, pcmClock)
    private val danmakuOverlay = CommentDanmakuView(context)
    internal fun setCommentDanmaku(comments: List<String>) = danmakuOverlay.setComments(comments)
    internal fun appendCommentDanmaku(comments: List<String>) = danmakuOverlay.appendComments(comments)
    internal var onCommentDanmakuBatchFinished: (() -> Unit)?
        get() = danmakuOverlay.onBatchFinished
        set(value) { danmakuOverlay.onBatchFinished = value }
    internal fun setCommentDanmakuPlaying(playing: Boolean) { danmakuOverlay.playing = playing }
    private var exclusive = false
    private var visualMode = 0
    private val layers = booleanArrayOf(true, true, true, true)
    private val singleModes = booleanArrayOf(false, false, false, false)
    private val effectButton = button(t("visual.choose")) { onChooseEffect?.invoke() }.apply {
        textSize = 9f
        setPadding(dp(9f), 0, dp(9f), 0)
        setShadowLayer(dp(5f).toFloat(), 0f, 0f, 0x66000000)
    }
    private val hideControls = Runnable {
        effectButton.animate().alpha(0f).setDuration(600).withEndAction {
            effectButton.visibility = View.INVISIBLE
        }.start()
    }
    private fun showVisualControls(delayMs: Long = 3_600L) {
        removeCallbacks(hideControls)
        effectButton.animate().cancel()
        effectButton.alpha = 1f
        effectButton.visibility = View.VISIBLE
    }

    private fun layoutEmbeddedControls() {
        effectButton.layoutParams = FrameLayout.LayoutParams(-2, dp(30f), Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(8f)
            bottomMargin = dp(8f)
        }
    }

    private fun layoutFullscreenControls() {
        effectButton.layoutParams = FrameLayout.LayoutParams(-2, dp(34f), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(2f)
            rightMargin = dp(4f)
        }
    }

    var fullScreen = false
        set(value) {
            field = value
            canvas.immersive = value
            canvas.invalidate()
            stage.invalidate()
            if (value) layoutFullscreenControls() else layoutEmbeddedControls()
            showVisualControls(if (value) 3_500L else 3_600L)
        }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            showVisualControls(if (fullScreen) 3_500L else 3_600L)
        }
        return super.dispatchTouchEvent(event)
    }
    var drivingLyrics = false
        set(value) { field = value; updateMode() }
    val showsLyrics: Boolean get() = exclusive && visualMode != SPATIAL_CURVE_MODE &&
        visualMode != STAFF_MODE && visualMode != 1 && visualMode != 39 && creative.lyricVisible && lyricOverlay.hasLines

    init {
        orientation = VERTICAL
        addView(spatialHeader, LayoutParams(-1, -2))
        addView(spatialInfo, LayoutParams(-1, -2))
        addView(stage, LayoutParams(-1, 0, 1f))
        stage.addView(canvas, FrameLayout.LayoutParams(-1, -1))
        stage.addView(spatialCurve, FrameLayout.LayoutParams(-1, -1))
        stage.addView(spatialAvatar, FrameLayout.LayoutParams(-1, -1))
        spatialCurve.setOnTouchListener { _, event -> handleCanvasTouch(event) }
        spatialAvatar.setOnTouchListener { _, event -> handleCanvasTouch(event) }
        canvas.setOnTouchListener { _, event -> handleCanvasTouch(event) }
        graphView.setOnTouchListener { _, event -> handleCanvasTouch(event) }
        stage.addView(graphView, FrameLayout.LayoutParams(-1, -1))
        staffView.setOnTouchListener { _, event -> handleCanvasTouch(event) }
        stage.addView(staffView, FrameLayout.LayoutParams(-1, -1))
        stage.addView(lyricOverlay, FrameLayout.LayoutParams(-1, -1))
        stage.addView(danmakuOverlay, FrameLayout.LayoutParams(-1, -1))
        stage.addView(sandButton, FrameLayout.LayoutParams(-2, dp(44f), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        stage.addView(sandLiveLabel, FrameLayout.LayoutParams(-1, -1))
        stage.addView(graphStyle, FrameLayout.LayoutParams(dp(140f), dp(32f), Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(4f); topMargin = dp(4f)
        })
        stage.addView(natureVisualStyle, FrameLayout.LayoutParams(dp(140f), dp(32f), Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(4f); topMargin = dp(4f)
        })
        layoutEmbeddedControls()
        stage.addView(effectButton)
        updateMode()
        canvas.creative = creative
        danmakuOverlay.configure(creative.danmaku)
        lyricOverlay.applyStyle(creative.lyricLines, creative.lyricOffset, creative.lyricEffect, creative.lyricFontSize)
        staffView.lyricsVisible = creative.lyricVisible
        lyricOverlay.onOffsetChanged = { offset ->
            creative = creative.copy(lyricOffset = offset)
            creativePreferences.edit().putString("settings", creative.encode()).apply()
        }
        creativeBackground?.let { setCreativeBackground(it) }
        effectButton.visibility = View.VISIBLE
        showVisualControls(4_200L)
    }

    fun accept(data: ByteArray, bytes: Int, sampleRate: Int = 0) {
        // 输出线程只生成不可变 PCM 快照；主线程按到达顺序排空，声谱不能丢包。
        val limit = minOf(bytes, data.size).coerceAtLeast(0)
        if (limit <= 0) return
        val entry = TimedPcm(System.nanoTime(), data.copyOf(limit), sampleRate)
        synchronized(pcmInboxLock) {
            pcmInbox.addLast(entry)
            pcmInboxBytes += entry.data.size
            while (pcmInbox.size > 1 && pcmInboxBytes > maxPcmInboxBytes) {
                pcmInboxBytes -= pcmInbox.removeFirst().data.size
                droppedPcm++
            }
        }
        receivedPcm++
        schedulePcm()
    }
    private data class TimedPcm(val atNs: Long, val data: ByteArray, val sampleRate: Int)
    private val pcmInbox = ArrayDeque<TimedPcm>()
    private val pcmInboxLock = Any()
    private var pcmInboxBytes = 0
    private var droppedPcm = 0L
    private val maxPcmInboxBytes = 2 * 1024 * 1024
    private val renderPosted = java.util.concurrent.atomic.AtomicBoolean(false)
    private var receivedPcm = 0L
    private var consumedPcm = 0L
    private var lastDiagnosticAt = 0L
    val visualState: Pair<Boolean, Int> get() = exclusive to visualMode
    val analysisLayers: BooleanArray get() = layers.copyOf()
    fun toggleAnalysisLayer(index: Int) {
        if (index !in layers.indices) return
        layers[index] = !layers[index]
        exclusive = false
        singleModes.fill(false)
        updateMode()
        onVisualStateChanged?.invoke(visualState)
    }
    val singleVisualLayer: Int get() = singleModes.indexOfFirst { it }
    internal val hasSandImages: Boolean get() = canvas.sandImages.isNotEmpty()
    private var exportRandomTimeline: RandomVisualTimeline? = null
    internal data class ExportState(
        val exclusive: Boolean, val mode: Int, val layers: BooleanArray,
        val single: Int, val dark: Boolean, val palette: ThemeUi.Palette, val creative: VisualCreative, val touches: List<VisualTouch>, val background: String?, val graphStyle: Int,
        val sandImages: List<SandImage>, val sandDuration: Long, val randomSeed: Long,
        val natureVisual: Int = 0,
        val dualLyrics: Pair<LyricsResult?, LyricsResult?>? = null,
        val dualSwap: ((Double) -> Boolean)? = null,
        val dualDurations: Pair<Double, Double>? = null,
        val spatialPreset: j5i.spatial8d.core.SpacePreset? = null
    )
    internal fun exportState() = ExportState(exclusive, visualMode, layers.copyOf(), singleVisualLayer,
        dark, ThemeUi.palette(dark), creative, touches.toList(), creativeBackground, graphView.style, canvas.sandImages, canvas.sandDuration, kotlin.random.Random.nextLong(), natureVisual = natureVisual, spatialPreset = spatialCurve.preset)

    internal fun prepareExport(state: ExportState, lyrics: LyricsResult?, width: Int, height: Int, sampleRate: Int) {
        creative = state.creative
        exportWatermarkSeed = state.randomSeed
        exportWatermarkPhase = -1L
        exportDualLyrics = state.dualLyrics
        exportDualSwap = state.dualSwap
        exportDualDurations = state.dualDurations
        dark = state.dark
        spatialPalette = state.palette
        setSpatialPreset(state.spatialPreset)
        state.layers.copyInto(layers)
        natureVisual = state.natureVisual.coerceIn(natureVisualKeys.indices)
        canvas.natureVisual = natureVisual
        restoreVisualState(state.exclusive to state.mode, state.single)
        canvas.exportPalette = state.palette
        canvas.creative = state.creative
        canvas.visualTouches = state.touches
        creativeBackground = state.background
        canvas.creativeBackground = state.background?.let { loadCreativeBackground(context, it) }
        canvas.creativeBackgroundBlurred = canvas.creativeBackground?.let(::softBlur)
        canvas.exporting = true
        canvas.sandImages = state.sandImages
        canvas.sandDuration = state.sandDuration
        val modes = state.creative.randomModes.filter { normalizeVisualMode(it).first != 39 || state.sandImages.isNotEmpty() }
        exportRandomTimeline = if (state.creative.randomVisual && modes.isNotEmpty())
            RandomVisualTimeline(modes, state.creative.randomMinSeconds, state.creative.randomMaxSeconds, state.randomSeed) else null
        sandButton.visibility = View.GONE
        canvas.immersive = true
        canvas.applySampleRate(sampleRate)
        canvas.resetSpectrogramState()
        graphView.style = state.graphStyle
        graphStyle.visibility = View.GONE
        natureVisualStyle.visibility = View.GONE
        effectButton.visibility = View.GONE
        setLyrics(lyrics)
        Log.i("8DExport", "watermark prepare enabled=${state.creative.watermark} random=${state.creative.watermarkRandom}")
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        layout(0, 0, width, height)
    }

    internal fun drawExportFrame(target: Canvas, data: ByteArray, bytes: Int, timeUs: Long, lyricPositionMs: Long) {
        spatialCurve.position = timeUs / 1_000_000.0
        exportRandomTimeline?.modeAt(timeUs)?.let { rawMode ->
            val normalized = normalizeVisualMode(rawMode)
            val mode = normalized.first
            val scene = normalized.second
            val sceneChanged = scene != null && natureVisual != scene
            if (scene != null) {
                natureVisual = scene
                canvas.natureVisual = scene
            }
            if ((mode == 0 && exclusive) || (mode != 0 && (!exclusive || visualMode != mode || sceneChanged))) {
                restoreVisualState((mode != 0) to mode)
                measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                layout(0, 0, width, height)
            }
        }
        pcmClock.acceptOffline(data, bytes, timeUs)
        canvas.acceptOffline(data, bytes)
        if (graphView.visibility == View.VISIBLE) {
            graphView.accept(data, bytes)
            graphView.setSpectrum(canvas.spectrumSnapshot())
        }
        exportDualLyrics?.let { lyrics ->
            val swapped = exportDualSwap?.invoke(lyricPositionMs / 1000.0) == true
            val durations = exportDualDurations
            val seconds = lyricPositionMs / 1000.0
            val leftEnded = durations != null && durations.first > 0 && durations.first < durations.second && seconds >= durations.first
            val rightEnded = durations != null && durations.second > 0 && durations.second < durations.first && seconds >= durations.second
            val left = when { leftEnded -> lyrics.second; rightEnded -> lyrics.first; swapped -> lyrics.second; else -> lyrics.first }
            val right = when { leftEnded -> lyrics.second; rightEnded -> lyrics.first; swapped -> lyrics.first; else -> lyrics.second }
            lyricOverlay.setDualLyrics(left, right)
            staffView.setLyrics(left)
        }
        lyricOverlay.setPosition(lyricPositionMs)
        canvas.visualPositionMs = lyricPositionMs
        staffView.playing = false
        staffView.setPosition(lyricPositionMs)
        if (canvas.mode == 39) canvas.updateSand()
        target.drawColor((canvas.exportPalette ?: ThemeUi.palette(dark)).surface)
        draw(target)
        drawExportWatermark(target, timeUs)
    }

    private fun drawExportWatermark(target: Canvas, timeUs: Long) {
        val current = creative
        if (!current.watermark) return
        val paint = exportWatermarkPaint
        paint.color = Color.WHITE
        paint.textSize = min(width, height) * .027f
        paint.setShadowLayer(paint.textSize * .10f, 0f, 1f, Color.BLACK)
        paint.style = Paint.Style.FILL
        if (current.watermarkRandom) {
            paint.alpha = 112
            paint.textAlign = Paint.Align.CENTER
            val count = current.watermarkCount.coerceIn(WATERMARK_COUNTS)
            val columns = kotlin.math.ceil(sqrt(count * width.toDouble() / height.coerceAtLeast(1))).toInt().coerceIn(1, count)
            val rows = (count + columns - 1) / columns
            val cellHeight = height.toFloat() / rows
            val maxTextWidth = width.toFloat() / columns * .85f
            val initialTextWidth = paint.measureText(current.watermarkText)
            if (initialTextWidth > maxTextWidth && maxTextWidth > 0f) paint.textSize *= maxTextWidth / initialTextWidth
            val textWidth = paint.measureText(current.watermarkText)
            val phase = timeUs / 2_000_000L
            if (phase != exportWatermarkPhase) {
                exportWatermarkPhase = phase
                val random = kotlin.random.Random(exportWatermarkSeed + phase)
                for (index in 0 until count * 2) exportWatermarkOffsets[index] = random.nextFloat() * .8f + .1f
            }
            for (index in 0 until count) {
                val rowStart = index / columns * columns
                val cellWidth = width.toFloat() / minOf(columns, count - rowStart)
                val x = (index - rowStart) * cellWidth + textWidth / 2f +
                    (cellWidth - textWidth) * exportWatermarkOffsets[index * 2]
                val baseline = (index / columns) * cellHeight + paint.textSize +
                    (cellHeight - paint.textSize * 1.4f).coerceAtLeast(0f) * exportWatermarkOffsets[index * 2 + 1]
                target.drawText(current.watermarkText, x, baseline, paint)
            }
        } else {
            paint.alpha = 220
            val right = current.watermarkPosition % 2 == 1
            val bottom = current.watermarkPosition >= 2
            paint.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
            target.drawText(current.watermarkText, if (right) width - ThemeUi.dp(context, 10f).toFloat() else ThemeUi.dp(context, 10f).toFloat(),
                if (bottom) height - ThemeUi.dp(context, 10f).toFloat() else ThemeUi.dp(context, 36f).toFloat(), paint)
        }
    }
    fun restoreVisualState(state: Pair<Boolean, Int>, single: Int = -1) {
        val normalized = normalizeVisualMode(state.second)
        normalized.second?.let { scene ->
            natureVisual = scene
            canvas.natureVisual = scene
        }
        exclusive = state.first
        visualMode = when {
            !state.first -> 0
            state.second == SPATIAL_CURVE_MODE || state.second == STAFF_MODE ||
                exclusiveVisualModes.any { it.second == normalized.first } -> normalized.first
            else -> SPATIAL_AVATAR_MODE
        }
        if (single in singleModes.indices) {
            singleModes.fill(false)
            singleModes[single] = true
        }
        updateMode()
        onVisualStateChanged?.invoke(visualState)
    }
    private val consumePcm = object : Runnable {
        override fun run() {
            renderPosted.set(false)
            if (!isAttachedToWindow) return
            val drained = synchronized(pcmInboxLock) {
                if (pcmInbox.isEmpty()) emptyList() else {
                    val list = ArrayList<TimedPcm>(pcmInbox.size)
                    while (pcmInbox.isNotEmpty()) list += pcmInbox.removeFirst()
                    pcmInboxBytes = 0
                    list
                }
            }
            if (drained.isNotEmpty()) {
                for (index in drained.indices) {
                    val entry = drained[index]
                    if (entry.sampleRate > 0) canvas.applySampleRate(entry.sampleRate)
                    canvas.accept(entry.data, entry.data.size, entry.atNs, index == drained.lastIndex)
                }
                if (graphView.visibility == View.VISIBLE) {
                    val latest = drained.last().data
                    graphView.accept(latest, latest.size)
                    graphView.setSpectrum(canvas.spectrumSnapshot())
                }
                consumedPcm += drained.size
            }
            diagnoseRender()
            // 消费期间到达的新包必须重新排队，不能因旧标记而永久滞留。
            if (hasPendingPcm()) schedulePcm()
        }
    }

    private fun hasPendingPcm(): Boolean = synchronized(pcmInboxLock) { pcmInbox.isNotEmpty() }

    private fun schedulePcm() {
        if (!isAttachedToWindow || renderPosted.getAndSet(true)) return
        post(consumePcm)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        schedulePcm()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideControls)
        removeCallbacks(hideGraphStyle)
        removeCallbacks(hideNatureVisualStyle)
        graphStyle.visibility = View.GONE
        natureVisualStyle.visibility = View.GONE
        removeCallbacks(consumePcm)
        renderPosted.set(false)
        synchronized(pcmInboxLock) {
            pcmInbox.clear()
            pcmInboxBytes = 0
        }
        super.onDetachedFromWindow()
    }

    private fun diagnoseRender() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDiagnosticAt < 3_000) return
        lastDiagnosticAt = now
        Log.i("8DVisual", "view=$width x $height shown=$isShown attached=$isAttachedToWindow " +
            "canvas=${canvas.visibility}/${canvas.width}x${canvas.height} draws=${canvas.drawCount} " +
            "graph=${graphView.visibility}/${graphView.width}x${graphView.height} pcm=$receivedPcm/$consumedPcm")
    }

    /** 当前歌曲歌词与播放位置，用于在穿梭模式中叠加逐行歌词字幕。 */
    fun setLyrics(result: LyricsResult?) {
        lyricOverlay.setLyrics(result)
        staffView.setLyrics(result)
        updateMode()
    }
    private var exportDualLyrics: Pair<LyricsResult?, LyricsResult?>? = null
    private var exportDualSwap: ((Double) -> Boolean)? = null
    private var exportDualDurations: Pair<Double, Double>? = null
    fun setDualLyrics(left: LyricsResult?, right: LyricsResult?) {
        lyricOverlay.setDualLyrics(left, right)
        staffView.setLyrics(left)
        updateMode()
    }
    fun setPosition(positionMs: Long) {
        visualPositionMs = positionMs
        canvas.visualPositionMs = positionMs
        if (exclusive && visualMode == 39) canvas.updateSand()
        lyricOverlay.setPosition(positionMs)
        staffView.playing = spatialCurve.playing
        staffView.setPosition(positionMs)
    }

    private fun updateMode() {
        canvas.mode = if (!exclusive) 0 else visualMode
        canvas.natureVisual = natureVisual
        if (natureVisualStyle.selectedItemPosition != natureVisual) natureVisualStyle.setSelection(natureVisual)
        if (canvas.mode == 39) canvas.updateSand()
        canvas.layers = layers.copyOf()
        canvas.singleLayer = singleVisualLayer
        graphView.dark = dark
        staffView.dark = dark
        spatialCurve.dark = dark
        spatialCurve.visibility = if (exclusive && visualMode == SPATIAL_CURVE_MODE) View.VISIBLE else View.GONE
        spatialInfo.visibility = spatialCurve.visibility
        spatialHeader.visibility = spatialCurve.visibility
        spatialInfo.setTextColor((spatialPalette ?: ThemeUi.palette(dark)).sub)
        spatialName.setTextColor((spatialPalette ?: ThemeUi.palette(dark)).sub)
        graphView.visibility = if (exclusive && visualMode == 4) View.VISIBLE else View.GONE
        staffView.visibility = if (exclusive && visualMode == STAFF_MODE) View.VISIBLE else View.GONE
        if (graphView.visibility != View.VISIBLE || canvas.exporting) {
            removeCallbacks(hideGraphStyle)
            graphStyle.visibility = View.GONE
        }
        val natureActive = exclusive && visualMode == NATURE_MERGED_MODE
        if (!natureActive || canvas.exporting) {
            removeCallbacks(hideNatureVisualStyle)
            natureVisualStyle.visibility = View.GONE
        }
        val avatarOnly = exclusive && visualMode == SPATIAL_AVATAR_MODE
        val avatar = avatarOnly || overlaySpatialAvatar
        spatialAvatar.dark = dark
        spatialAvatar.visibility = if (avatar) View.VISIBLE else View.GONE
        canvas.visibility = if (graphView.visibility == View.VISIBLE ||
            spatialCurve.visibility == View.VISIBLE || staffView.visibility == View.VISIBLE ||
            avatarOnly) View.GONE else View.VISIBLE
        val stagePalette = if (!canvas.exporting && canvas.visibility == View.GONE && staffView.visibility != View.VISIBLE) {
            spatialPalette ?: ThemeUi.palette(dark)
        } else null
        if (stageBackgroundPalette != stagePalette) {
            stageBackgroundPalette = stagePalette
            stage.background = stagePalette?.let { ThemeUi.backgroundDrawable(context, it) }
        }
        lyricOverlay.dark = dark
        lyricOverlay.visibility = if (showsLyrics && !drivingLyrics) View.VISIBLE else View.GONE
        val sand = exclusive && visualMode == 39
        sandButton.visibility = if (sand && !sandLive && !canvas.exporting &&
            (canvas.sandImages.isEmpty() || sandControlsVisible)) View.VISIBLE else View.GONE
        sandButton.text = t(if (canvas.sandImages.isEmpty()) "visual.sand.choose" else "visual.sand.change")
        sandLiveLabel.visibility = if (sand && sandLive) View.VISIBLE else View.GONE
        sandLiveLabel.text = t("visual.sand.live")
        sandLiveLabel.setTextColor(ThemeUi.palette(dark).text)
        if (avatar) spatialAvatar.bringToFront()
        if (showsLyrics) lyricOverlay.bringToFront()
        danmakuOverlay.bringToFront()
        canvas.invalidate()
        stage.invalidate()
        effectButton.bringToFront()
        if (compact) {
            spatialHeader.visibility = View.GONE
            spatialInfo.visibility = View.GONE
            graphStyle.visibility = View.GONE
            natureVisualStyle.visibility = View.GONE
            sandButton.visibility = View.GONE
            sandLiveLabel.visibility = View.GONE
        }
        effectButton.text = t(visualLabelKey())
        restyle()
    }

    private fun button(label: String, action: () -> Unit) = Button(context).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        maxLines = 1
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        includeFontPadding = false
        setPadding(dp(8f), 0, dp(8f), 0)
        background = ColorDrawable(Color.TRANSPARENT)
        stateListAnimator = null
        setOnClickListener { action() }
        gravity = Gravity.CENTER
        layoutParams = LayoutParams(-2, dp(44f))
    }

    private fun restyle() {
        val palette = ThemeUi.palette(dark)
        val selectedGraphStyle = graphView.style
        val selectedNatureVisual = natureVisual
        graphStyle.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, graphStyleKeys.map { t(it) }).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        ThemeUi.configureSpinner(graphStyle, palette, compact = true)
        graphStyle.setSelection(selectedGraphStyle)
        natureVisualStyle.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, natureVisualKeys.map { t(it) }).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        ThemeUi.configureSpinner(natureVisualStyle, palette, compact = true)
        natureVisualStyle.setSelection(selectedNatureVisual)
        effectButton.setTextColor(palette.accent)
        effectButton.background = ColorDrawable(Color.TRANSPARENT)
        sandButton.setTextColor(palette.text)
        ThemeUi.bg(sandButton, palette.surfaceAlt, 8f)
    }

    private fun visualLabelKey(): String = when {
        !exclusive -> "analysis"
        visualMode == SPATIAL_CURVE_MODE -> "curve"
        visualMode == STAFF_MODE -> "visual.staff"
        visualMode == SPATIAL_AVATAR_MODE -> "visual.spatial_avatar"
        else -> visualTitleKey(visualMode)
    }

    private fun dp(value: Float) = ThemeUi.dp(context, value)

    private class AudioCanvas(context: Context, private val pcmClock: PcmVisualClock) : View(context) {
        var onRhythmFlashPulse: ((Float) -> Unit)? = null
        private var lastRhythmFlashBeat = 0L
        var dark = true
        var mode = 0
        var compact = false
        var sampleRate = 44100
        var immersive = false
        var exportPalette: ThemeUi.Palette? = null
        var creative = VisualCreative()
        var visualTouches: List<VisualTouch> = emptyList()
        var visualPositionMs = 0L
        var sandImages: List<SandImage> = emptyList()
        var sandDuration = 0L
        var sandLive = false
        private var sandFrame: SandImage? = null
        private var sandFrameProgress = 0f
        private var sandInkColor = 0
        private var sandInkFilter: PorterDuffColorFilter? = null
        private val sandHand by lazy { BitmapFactory.decodeResource(resources, j5i.spatial8d.R.drawable.sand_hand) }

        fun updateSand() {
            val progress = if (sandLive) null else sandProgress(visualPositionMs, sandDuration, sandImages.size)
            if (progress == null) {
                sandFrame = null
                invalidate()
                return
            }
            sandFrame = sandImages[progress.first]
            sandFrameProgress = progress.second
            invalidate()
        }
        var creativeBackground: Bitmap? = null
        var creativeBackgroundBlurred: Bitmap? = null
        var exporting = false
        private val creativePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val themeArtwork = ThemeArtwork()
        private var surfaceShader: Shader? = null
        private var surfaceShaderPalette: ThemeUi.Palette? = null
        private var surfaceShaderEmbedded = false
        private var surfaceShaderWidth = 0
        private var surfaceShaderHeight = 0
        var layers = BooleanArray(4) { true }
        var singleLayer = -1
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val history = ShortArray(2048 * 2)
        private var total = 0L
        private var rms = .0
        private var peak = .0
        private var correlation = .0
        private var phase = 0f
        var natureVisual = 0
        private val spectrum = DoubleArray(SPECTRUM_BIN_COUNT)
        fun spectrumSnapshot(): DoubleArray = synchronized(analysisLock) { spectrum.copyOf() }
        private val spectrogramRows = ArrayDeque<ByteArray>()
        private val spectrogramPixels = IntArray(SPECTROGRAM_COLUMNS * SPECTROGRAM_ROWS)
        private var spectrogramBitmap: Bitmap? = null
        private var spectrogramDirty = true
        private var spectrogramPhaseAtNs = 0L
        private var spectrogramBlend = false
        private var spectrogramGeneration = pcmClock.generation
        private val spectrogramAnalyzer = SpectrogramAnalyzer()
        private var spectrogramResetPending = false
        private val particlePaths = Array(4) { Path() }
        private val travelPaths = Array(4) { Path() }
        private val dreamPaths = Array(6) { Path() }
        private val proceduralVisuals = ProceduralVisuals()
        private val dreamStreaks = Path()
        private val dreamRandom = java.util.Random(970813L)

        /** 全部动效共用主题渐变背景，与图谱、立体空间保持一致。 */
        private fun drawThemedSurface(c: Canvas, palette: ThemeUi.Palette, embedded: Boolean) {
            if (surfaceShader == null || surfaceShaderPalette != palette ||
                surfaceShaderEmbedded != embedded ||
                surfaceShaderWidth != width || surfaceShaderHeight != height) {
                surfaceShader = if (embedded) {
                    // 卡片内只做上下对称的主题着色，四边回收到底色，不画出矩形边界。
                    LinearGradient(0f, 0f, 0f, height.toFloat().coerceAtLeast(1f),
                        ThemeUi.embeddedVisualColors(palette), null, Shader.TileMode.CLAMP)
                } else {
                    LinearGradient(0f, 0f,
                        width.toFloat().coerceAtLeast(1f), height.toFloat().coerceAtLeast(1f),
                        ThemeUi.backgroundColors(palette), null, Shader.TileMode.CLAMP)
                }
                surfaceShaderPalette = palette
                surfaceShaderEmbedded = embedded
                surfaceShaderWidth = width
                surfaceShaderHeight = height
            }
            surfacePaint.reset()
            surfacePaint.isAntiAlias = true
            surfacePaint.style = Paint.Style.FILL
            surfacePaint.shader = surfaceShader
            surfacePaint.alpha = 255
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), surfacePaint)
        }

        private val dreamAngle = FloatArray(1200) { dreamRandom.nextFloat() * 2f * PI.toFloat() }
        private val dreamDepth = FloatArray(1200) { dreamRandom.nextFloat() }
        private val dreamOffset = FloatArray(1200) { dreamRandom.nextFloat() * 2f - 1f }
        private val dreamPointA = FloatArray(2)
        private val dreamPointB = FloatArray(2)
        private val terrainPaths = Array(15) { Path() }
        private val terrainCrossPath = Path()
        private val terrainHistory = SpectrumTerrainHistory()
        private val waterPaths = Array(4) { Path() }
        private var waterShader: Shader? = null
        private var waterShaderWidth = 0
        private val stringPaths = Array(18) { Path() }
        private val referencePath = Path()
        private val additionalVisuals = AdditionalVisuals(context)
        private val ambientRandom = java.util.Random(8108L)
        private val galaxyX = FloatArray(900) { ambientRandom.nextFloat() }
        private val galaxySpread = FloatArray(900) { (ambientRandom.nextGaussian() * .085).toFloat() }
        private val galaxyPhase = FloatArray(900) { ambientRandom.nextFloat() * 6.28f }
        private val starX = FloatArray(140) { ambientRandom.nextFloat() }
        private val starY = FloatArray(140) { ambientRandom.nextFloat() }
        private val starPhase = FloatArray(140) { ambientRandom.nextFloat() * 6.28f }
        private val constellationX = FloatArray(36)
        private val constellationY = FloatArray(36)
        private val rainX = FloatArray(150) { (it % 50 + .5f) / 50f }
        private val rainOffset = FloatArray(150) { ambientRandom.nextFloat() }
        private val rainSpeed = FloatArray(150) { .12f + ambientRandom.nextFloat() * .16f }
        private val splashAge = FloatArray(150) { 1f }
        private val effectBounds = RectF()
        private val visibleBounds = Rect()
        private val effectHsv = FloatArray(3)
        private var effectTime = 0.0
        private var mobiusTravel = 0.0
        private var mobiusSpeed = .18f
        private var seasonEnergy = 0f
        private val seasonGrid = Array(64) { FloatArray(97) }
        private var frameSeconds = 0f
        private data class TravelBurst(val x: Float, val y: Float, val radius: Float, val group: Int, val startedAt: Long)
        private val travelBursts = mutableListOf<TravelBurst>()
        private val travelRandom = java.util.Random()
        private val travelPrevious = FloatArray(180) { -1f }
        private val travelExploded = BooleanArray(180)
        private val travelThreshold = FloatArray(180) { .35f + travelRandom.nextFloat() * .45f }
        private var lastTravelBeat = 0L
        private var lastBeatBurstMs = 0L
        private var clockGeneration = pcmClock.generation
        private val sphereBounds = RectF()
        // PCM 写出比实际听感提前约 80ms；每帧只消费已到时间的样本，不能反复读取队首。
        private val visualQueue = ArrayDeque<Pair<Long, ByteArray>>()
        private var visualQueuedFrames = 0
        private val delayedSpectrum = DoubleArray(SPECTRUM_BIN_COUNT)
        private val delayedHistory = ShortArray(2048 * 2)
        private var delayedTotal = 0L
        private var lastDelayedAnalysisNs = 0L
        private var delayedRms = 0f
        private var delayedPeak = 0f
        // 平滑响度（RMS 滑动平均）和基于真实时间的帧推进，避免动画被解码 buffer 节奏拉扯。
        private var smoothRms = 0f
        private var smoothPeak = 0f
        private var lastDrawNs = 0L
        private val analysisLock = Any()
        var drawCount = 0L
            private set

        fun applySampleRate(rate: Int) {
            val clamped = rate.coerceIn(8000, 192000)
            synchronized(analysisLock) {
                if (sampleRate == clamped) return
                sampleRate = clamped
                spectrogramAnalyzer.setSampleRate(clamped)
            }
        }

        fun resetSpectrogramState() {
            synchronized(analysisLock) {
                visualQueue.clear()
                visualQueuedFrames = 0
                spectrogramResetPending = false
                resetSpectrogram()
            }
        }

        fun accept(data: ByteArray, bytes: Int, atNs: Long, immediate: Boolean = true) {
            synchronized(analysisLock) {
                enqueueDelayed(data, bytes, atNs)
                if (immediate) analyzeImmediate(data, bytes)
            }
        }

        private fun enqueueDelayed(data: ByteArray, bytes: Int, atNs: Long) {
            val totalFrames = minOf(bytes, data.size).coerceAtLeast(0) / 4
            if (totalFrames <= 0) return
            val rate = sampleRate.coerceAtLeast(8000)
            var frameOffset = 0
            while (frameOffset < totalFrames) {
                val frames = min(1024, totalFrames - frameOffset)
                val slice = ByteArray(frames * 4)
                System.arraycopy(data, frameOffset * 4, slice, 0, frames * 4)
                val due = atNs + VISUAL_DELAY_NS + frameOffset.toLong() * 1_000_000_000L / rate
                visualQueue.addLast(due to slice)
                visualQueuedFrames += frames
                frameOffset += frames
            }
            val maxFrames = rate * 3
            while (visualQueue.size > 1 && visualQueuedFrames > maxFrames) {
                visualQueuedFrames -= visualQueue.removeFirst().second.size / 4
                spectrogramResetPending = true
            }
        }

        fun acceptOffline(data: ByteArray, bytes: Int) {
            synchronized(analysisLock) {
                if (spectrogramGeneration != pcmClock.generation) {
                    spectrogramGeneration = pcmClock.generation
                    resetSpectrogram()
                }
                val startedAt = System.nanoTime()
                analyzeImmediate(data, bytes)
                appendDelayed(data, bytes)
                analyzeDelayedSpectrum(startedAt)
                spectrogramAnalyzer.addPcm(data, bytes) { row ->
                    spectrogramRows.addFirst(row)
                    while (spectrogramRows.size > SPECTROGRAM_ROWS) spectrogramRows.removeLast()
                    spectrogramDirty = true
                    spectrogramPhaseAtNs = System.nanoTime()
                }
            }
        }

        private fun consumeDelayedSamples() {
            pcmClock.consume()
            if (clockGeneration != pcmClock.generation) {
                clockGeneration = pcmClock.generation
                visualQueue.clear()
                visualQueuedFrames = 0
                delayedSpectrum.fill(0.0)
                delayedTotal = 0L
                lastDelayedAnalysisNs = 0L
                terrainHistory.clear()
                effectTime = 0.0
                additionalVisuals.reset()
                mobiusTravel = 0.0
                mobiusSpeed = .18f
                seasonEnergy = 0f
                splashAge.fill(1f)
                travelBursts.clear()
                travelPrevious.fill(-1f)
                travelExploded.fill(false)
                lastTravelBeat = 0L
                lastBeatBurstMs = 0L
            }
            if (spectrogramResetPending) {
                spectrogramResetPending = false
                resetSpectrogram()
            }
            val now = System.nanoTime()
            val analysisStartedAt = now
            var consumed = false
            while (visualQueue.firstOrNull()?.first?.let { it <= now } == true) {
                val chunk = visualQueue.removeFirst().second
                visualQueuedFrames = (visualQueuedFrames - chunk.size / 4).coerceAtLeast(0)
                appendDelayed(chunk, chunk.size)
                consumed = true
                spectrogramAnalyzer.addPcm(chunk, chunk.size) { row ->
                    spectrogramRows.addFirst(row)
                    while (spectrogramRows.size > SPECTROGRAM_ROWS) spectrogramRows.removeLast()
                    spectrogramDirty = true
                    spectrogramPhaseAtNs = System.nanoTime()
                }
            }
            if (consumed && (lastDelayedAnalysisNs == 0L ||
                analysisStartedAt - lastDelayedAnalysisNs >= DELAYED_ANALYSIS_INTERVAL_NS)) {
                lastDelayedAnalysisNs = analysisStartedAt
                analyzeDelayedSpectrum(analysisStartedAt)
            }
            delayedRms = pcmClock.rms.toFloat() * creative.intensity / 100f
            delayedPeak = pcmClock.peak.toFloat()
        }

        private fun analyzeImmediate(data: ByteArray, bytes: Int) {
            val startedAt = System.nanoTime()
            val input = ByteBuffer.wrap(data, 0, bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            var energy = .0
            var loudest = .0
            var lr = .0
            var ll = .0
            var rr = .0
            var count = 0
            while (input.remaining() >= 2) {
                val left = input.get().toInt()
                val right = input.get().toInt()
                history[(total % history.size).toInt()] = left.toShort()
                history[((total + 1) % history.size).toInt()] = right.toShort()
                total += 2
                val l = left / 32768.0
                val r = right / 32768.0
                energy += (l * l + r * r) * .5
                loudest = max(loudest, max(abs(l), abs(r)))
                lr += l * r
                ll += l * l
                rr += r * r
                count++
            }
            if (count > 0) {
                rms = sqrt(energy / count)
                peak = loudest
                correlation = (lr / sqrt(max(1e-12, ll * rr))).coerceIn(-1.0, 1.0)
                // 单次 PCM 包约几十毫秒，用一次一阶低通平滑，保留节奏但去掉爆点。
                val alpha = 0.18f
                smoothRms = smoothRms * (1 - alpha) + rms.toFloat() * alpha
                smoothPeak = maxOf(smoothPeak * 0.90f, peak.toFloat())
            }
            analyze()
            postInvalidateOnAnimation()
            PerfTrace.sample("visual.analyzeImmediateNs", System.nanoTime() - startedAt)
        }

        private fun appendDelayed(data: ByteArray, bytes: Int) {
            val limit = minOf(bytes, data.size).coerceAtLeast(0)
            if (limit <= 0) return
            val input = ByteBuffer.wrap(data, 0, limit).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            while (input.remaining() >= 2) {
                delayedHistory[(delayedTotal % delayedHistory.size).toInt()] = input.get()
                delayedHistory[((delayedTotal + 1) % delayedHistory.size).toInt()] = input.get()
                delayedTotal += 2
            }
        }

        private fun analyzeDelayedSpectrum(startedAt: Long) {
            val frames = min(delayedTotal / 2, 1024).toInt()
            if (frames == 0) return
            val start = (((delayedTotal - frames * 2) % delayedHistory.size + delayedHistory.size) %
                delayedHistory.size).toInt()
            for (band in delayedSpectrum.indices) {
                val hz = spectrumBinHz(band, delayedSpectrum.size, sampleRate)
                val coefficient = 2 * cos(2 * PI * hz / sampleRate)
                var s1 = .0
                var s2 = .0
                for (i in 0 until frames) {
                    val s0 = delayedHistory[(start + i * 2) % delayedHistory.size] / 32768.0 + coefficient * s1 - s2
                    s2 = s1
                    s1 = s0
                }
                val power = max(1e-18, (s1 * s1 + s2 * s2 - coefficient * s1 * s2) /
                    (frames.toDouble() * frames))
                val db = (10 * ln(power) / ln(10.0)).coerceIn(-100.0, 0.0)
                delayedSpectrum[band] = sqrt(((db + 70) / 70).coerceIn(0.0, 1.0))
            }
            terrainHistory.accept(delayedSpectrum, pcmClock.nowNs())
            PerfTrace.sample("visual.analyzeDelayedNs", System.nanoTime() - startedAt)
        }

        /** 计算自上次绘制以来的真实秒数（首次或长时间挂起时给一帧保守值）。 */
        private fun frameDeltaSeconds(): Float {
            val now = pcmClock.nowNs()
            val dt = if (lastDrawNs == 0L) 1f / 60f else ((now - lastDrawNs) / 1_000_000_000.0).toFloat()
            lastDrawNs = now
            return dt.coerceIn(1f / 240f, 1f / 15f)
        }

        /** Goertzel 对数频点足够驱动图表，避免为显示引入整套 FFT 库。 */
        private fun analyze() {
            val available = min(total / 2, 1024).toInt()
            if (available == 0) return
            val start = ((total - available * 2) % history.size + history.size).toInt() % history.size
            for (band in spectrum.indices) {
                val hz = spectrumBinHz(band, spectrum.size, sampleRate)
                val omega = 2 * PI * hz / sampleRate
                val coefficient = 2 * cos(omega)
                var s1 = .0
                var s2 = .0
                for (i in 0 until available) {
                    val sample = history[(start + i * 2) % history.size] / 32768.0
                    val s0 = sample + coefficient * s1 - s2
                    s2 = s1
                    s1 = s0
                }
                // 除以窗长平方做能量归一，否则低频/高频在固定采样数下量级差距悬殊。
                val norm = available.toDouble() * available
                val power = max(1e-18, (s1 * s1 + s2 * s2 - coefficient * s1 * s2) / norm)
                val db = (10 * ln(power) / ln(10.0)).coerceIn(-100.0, 0.0)
                // 用更窄动态范围 + sqrt 拉伸，把低频细节抬起来，避免左侧柱子"看起来没变化"。
                val normalized = ((db + 70) / 70).coerceIn(0.0, 1.0)
                spectrum[band] = sqrt(normalized)
            }
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            drawCount++
            synchronized(analysisLock) {
                consumeDelayedSamples()
                frameSeconds = frameDeltaSeconds()
                if (pcmClock.active) effectTime += frameSeconds
                val palette = exportPalette ?: ThemeUi.palette(dark)
                val effectiveMode = if (mode == NATURE_MERGED_MODE) when (natureVisual.coerceIn(natureVisualKeys.indices)) {
                    1 -> 21
                    2 -> 23
                    3 -> 25
                    else -> 20
                } else mode
                val embedded = compact && !immersive && !exporting
                val blendBackground = embedded && creativeBackground == null
                val surface = if (embedded) palette.background else palette.surface
                drawThemedSurface(c, palette, embedded)
                if (!exporting && creativeBackground == null) themeArtwork.draw(c, width, height, palette)
                if (mode == 39) {
                    if (!sandLive) sandFrame?.let { sand ->
                        if (!embedded) c.drawColor(sand.background)
                        val image = sand.bitmap
                        val scale = min(width.toFloat() / image.width, height.toFloat() / image.height)
                        val imageWidth = image.width * scale
                        val imageHeight = image.height * scale
                        effectBounds.set((width - imageWidth) / 2f, (height - imageHeight) / 2f,
                            (width + imageWidth) / 2f, (height + imageHeight) / 2f)
                        paint.alpha = 255
                        paint.shader = null
                        paint.isFilterBitmap = true
                        if (embedded && sandInkColor != palette.text) {
                            sandInkColor = palette.text
                            sandInkFilter = PorterDuffColorFilter(sandInkColor, PorterDuff.Mode.SRC_IN)
                        }
                        paint.colorFilter = if (embedded) sandInkFilter else null
                        val rowHeight = imageHeight / 8f
                        for (row in 0 until 8) {
                            val fraction = sandRowProgress(sandFrameProgress, row)
                            if (fraction <= 0f) continue
                            val visibleWidth = imageWidth * fraction
                            val feather = if (fraction < 1f) min(imageWidth * .06f, visibleWidth) else 0f
                            fun drawPart(start: Float, end: Float, alpha: Int) {
                                if (end <= start) return
                                val save = c.save()
                                val left = if (row % 2 == 0) effectBounds.left + start else effectBounds.right - end
                                val right = if (row % 2 == 0) effectBounds.left + end else effectBounds.right - start
                                c.clipRect(left, effectBounds.top + row * rowHeight, right, effectBounds.top + (row + 1) * rowHeight)
                                paint.alpha = alpha
                                c.drawBitmap(image, null, effectBounds, paint)
                                c.restoreToCount(save)
                            }
                            drawPart(0f, visibleWidth - feather, 255)
                            for (strip in 0 until 8) {
                                drawPart(visibleWidth - feather + feather * strip / 8f,
                                    visibleWidth - feather + feather * (strip + 1) / 8f, 255 * (8 - strip) / 9)
                            }
                        }
                        paint.colorFilter = null
                        paint.alpha = 255
                        if (sandFrameProgress > 0f && sandFrameProgress < 1f) {
                            val row = (sandFrameProgress * 8f).toInt().coerceIn(0, 7)
                            val fraction = sandRowProgress(sandFrameProgress, row)
                            val tipX = if (row % 2 == 0) effectBounds.left + imageWidth * fraction
                                else effectBounds.right - imageWidth * fraction
                            val tipY = effectBounds.top + (row + .5f) * rowHeight
                            val handWidth = min(width, height) * .24f
                            val handHeight = handWidth * sandHand.height / sandHand.width
                            val sway = sin(visualPositionMs / 260.0).toFloat() * handWidth * .035f
                            paint.color = if (embedded) palette.text else Color.rgb(45, 27, 17)
                            for (grain in 0 until 24) {
                                val hash = (grain * 73 + (visualPositionMs / 80).toInt() * 19).mod(101)
                                val offsetX = (hash / 100f - .5f) * handWidth * .23f
                                val offsetY = ((grain * 37).mod(100) / 100f) * rowHeight * .5f
                                paint.alpha = 90 + grain % 4 * 35
                                c.drawCircle(tipX + offsetX, tipY + offsetY, max(0.6f, handWidth * .006f), paint)
                            }
                            paint.alpha = 225
                            val handBounds = RectF(tipX - handWidth * .43f + sway, tipY - handHeight * .06f,
                                tipX + handWidth * .57f + sway, tipY + handHeight * .94f)
                            c.drawBitmap(sandHand, null, handBounds, paint)
                            paint.alpha = 255
                        }
                    }
                    return
                }
                creativeBackground?.let { bitmap ->
                    val scale = max(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                    val imageWidth = bitmap.width * scale
                    val imageHeight = bitmap.height * scale
                    effectBounds.set((width - imageWidth) / 2f, (height - imageHeight) / 2f,
                        (width + imageWidth) / 2f, (height + imageHeight) / 2f)
                    paint.isFilterBitmap = true
                    val blurAlpha = creative.backgroundBlur * 255 / 24
                    paint.alpha = creative.backgroundAlpha * (255 - blurAlpha) / 100
                    c.drawBitmap(bitmap, null, effectBounds, paint)
                    if (blurAlpha > 0) {
                        creativeBackgroundBlurred?.let { blurred ->
                            paint.alpha = creative.backgroundAlpha * blurAlpha / 100
                            c.drawBitmap(blurred, null, effectBounds, paint)
                        }
                    }
                    if (creative.backgroundMask) {
                        paint.alpha = 255
                        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                            intArrayOf(0x70000000, 0x00000000, 0x00000000, 0x70000000),
                            floatArrayOf(0f, .22f, .78f, 1f), Shader.TileMode.CLAMP)
                        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                        paint.shader = null
                    }
                }
                paint.style = Paint.Style.FILL
                paint.shader = null
                paint.alpha = 255
                paint.textSize = dp(9f)
                paint.color = (exportPalette ?: ThemeUi.palette(dark)).sub
                val layer = if (creative.hue != 0 || (blendBackground && creative.brightness != 100)) {
                    val matrix = ColorMatrix().apply {
                        if (creative.hue != 0) {
                            setRotate(0, creative.hue.toFloat())
                            postConcat(ColorMatrix().apply { setRotate(1, creative.hue.toFloat()) })
                            postConcat(ColorMatrix().apply { setRotate(2, creative.hue.toFloat()) })
                        }
                        if (blendBackground) {
                            val brightness = creative.brightness / 100f
                            postConcat(ColorMatrix().apply { setScale(brightness, brightness, brightness, 1f) })
                        }
                    }
                    creativePaint.colorFilter = ColorMatrixColorFilter(matrix)
                    c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), creativePaint)
                } else -1
                when (mode) {
                    1 -> drawSpectrogram(c, blendBackground)
                    2 -> drawParticles(c)
                    3 -> drawTravel(c)
                    34 -> drawDream(c)
                    in 35..38, 40 -> proceduralVisuals.draw(c, width.toFloat(), height.toFloat(), mode, effectTime,
                        delayedSpectrum, beatPulse(), resources.displayMetrics.density, dark, creative.density / 100f, creative.intensity / 100f,
                        AppLanguage.resolved(context))
                    5 -> drawSpectrumTerrain(c)
                    6 -> drawWater(c)
                    7 -> drawStrings(c)
                    8 -> drawStarfield(c)
                    10 -> drawConstellation(c)
                    11 -> drawRadial(c)
                    12 -> drawRibbon(c)
                    13 -> drawRain(c)
                    14 -> drawStarburst(c)
                    15 -> drawFilaments(c)
                    16 -> drawOrbits(c)
                    17 -> drawSeasons(c)
                    in 18..33 -> additionalVisuals.draw(c, width.toFloat(), height.toFloat(), effectiveMode, effectTime, delayedSpectrum,
                        delayedRms, beatPulse(), pcmClock.beatAtNs, resources.displayMetrics.density, dark, surface, creative.density / 100f,
                        blendBackground)
                    else -> drawCombined(c)
                }
                if (creative.overlay != 0 && creative.overlay != mode) {
                    additionalVisuals.draw(c, width.toFloat(), height.toFloat(), creative.overlay, effectTime, delayedSpectrum,
                        delayedRms, beatPulse(), pcmClock.beatAtNs, resources.displayMetrics.density, dark, surface, creative.density / 100f,
                        blendBackground)
                }
                if (layer >= 0) c.restoreToCount(layer)
                if (!blendBackground) {
                    if (creative.brightness < 100) c.drawColor(Color.argb((100 - creative.brightness) * 255 / 100, 0, 0, 0))
                    if (creative.brightness > 100) c.drawColor(Color.argb((creative.brightness - 100) * 128 / 100, 255, 255, 255))
                }
                if (creative.rhythmFlash) {
                    val beat = pcmClock.beatAtNs
                    if (beat != 0L && beat != lastRhythmFlashBeat) {
                        lastRhythmFlashBeat = beat
                        onRhythmFlashPulse?.invoke((delayedRms * 8f + delayedPeak * 1.5f).coerceIn(0f, 1f))
                    }
                }
                paint.shader = null
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.2f)
                for (touch in visualTouches) {
                    val age = (visualPositionMs - touch.positionMs) / 1200f
                    if (age !in 0f..1f) continue
                    paint.color = effectColor(190f + age * 80f, .5f)
                    paint.alpha = ((1f - age) * 200).toInt()
                    c.drawCircle(touch.x * width, touch.y * height, dp(4f) + age * min(width, height) * .13f, paint)
                }
                visualTouches.filter { it.drag }.takeLast(48).forEach { touch ->
                    val age = (visualPositionMs - touch.positionMs) / 1000f
                    if (age in 0f..1f) {
                        paint.style = Paint.Style.FILL
                        paint.color = effectColor(205f + age * 45f, .5f)
                        paint.alpha = ((1f - age) * 165).toInt()
                        val radius = dp(1.2f + (1f - age) * 1.2f)
                        c.drawCircle(touch.x * width, touch.y * height, radius, paint)
                    }
                }
                paint.style = Paint.Style.FILL
                paint.alpha = 255
                drawEffectTitle(c, visualTitleKey(mode))
                if (mode >= 2 && mode != 4 && pcmClock.active && isShown &&
                    getGlobalVisibleRect(visibleBounds)) postInvalidateDelayed(33L)
            }
        }

        private fun drawCombined(c: Canvas) {
            if (compact) {
                drawCompactVisualizer(c)
                return
            }
            val drawOrder = listOf(3, 0, 1, 2)
            val enabled = if (singleLayer >= 0) listOf(singleLayer) else drawOrder.filter { layers[it] }
            if (enabled.isEmpty()) {
                c.drawText(AppLanguage.text(context, "visual.empty"), dp(14f), height / 2f, paint)
                return
            }
            val chartTop = 0f
            val chartHeight = height - chartTop
            enabled.forEachIndexed { index, layer ->
                val top = chartTop + chartHeight * index / enabled.size
                val bottom = chartTop + chartHeight * (index + 1) / enabled.size
                when (layer) {
                    0 -> drawWave(c, top, bottom)
                    1 -> drawSpectrum(c, top, bottom)
                    2 -> drawLoudness(c, top, bottom)
                    3 -> drawPhase(c, top, bottom)
                }
            }
        }

        /** 首页合并态把四类分析等分成四条横带：波形、频谱、响度、相位。 */
        private fun drawCompactVisualizer(c: Canvas) {
            val available = min(total / 2, 1024).toInt()
            val palette = exportPalette ?: ThemeUi.palette(dark)
            val band = height / 4f
            val labelSize = dp(8f).coerceAtMost(band * .22f).coerceAtLeast(dp(6f))
            val labelColor = palette.sub
            fun drawBandLabel(index: Int, key: String) {
                val oldColor = paint.color
                val oldAlpha = paint.alpha
                val oldSize = paint.textSize
                val oldAlign = paint.textAlign
                val oldStyle = paint.style
                paint.style = Paint.Style.FILL
                paint.color = labelColor
                paint.alpha = 230
                paint.textSize = labelSize
                paint.textAlign = Paint.Align.LEFT
                c.drawText(AppLanguage.text(context, key), dp(5f), band * index + labelSize, paint)
                paint.color = oldColor
                paint.alpha = oldAlpha
                paint.textSize = oldSize
                paint.textAlign = oldAlign
                paint.style = oldStyle
            }

            // 波形
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1.1f)
            if (available > 0) {
                val center = band / 2f
                val amplitude = band * .44f
                val gain = 1f / max(.15f, smoothPeak * 1.05f)
                for (channel in 0..1) {
                    val path = Path()
                    paint.color = if (channel == 0) 0xff54a8ff.toInt() else 0xffff916d.toInt()
                    paint.alpha = 175
                    for (x in 0 until width) {
                        val frame = (total - available * 2 + x.toLong() * available * 2 / width + channel).toInt()
                        val value = history[(frame % history.size + history.size) % history.size] / 32768f
                        val y = center - (value * gain).coerceIn(-1f, 1f) * amplitude
                        if (x == 0) path.moveTo(x.toFloat(), y) else path.lineTo(x.toFloat(), y)
                    }
                    c.drawPath(path, paint)
                }
            } else {
                paint.color = 0xff54a8ff.toInt()
                paint.alpha = 90
                c.drawLine(0f, band / 2f, width.toFloat(), band / 2f, paint)
            }
            drawBandLabel(0, "visual.wave")
            compactDivider(c, palette, band)

            // 频谱
            val spectrumTop = band
            val spectrumBottom = band * 2
            val spectrumPad = dp(8f)
            val baseline = spectrumBottom - spectrumPad
            val maxBar = (spectrumBottom - spectrumTop) - spectrumPad * 2
            val bar = width / 64f
            paint.style = Paint.Style.FILL
            paint.color = palette.divider
            paint.alpha = 140
            c.drawRect(0f, baseline - dp(.5f), width.toFloat(), baseline + dp(.5f), paint)
            for (i in 0 until 64) {
                val level = spectrumColumnLevel(spectrum, i, 64).coerceAtLeast(.015f)
                paint.color = Color.HSVToColor(floatArrayOf(215f - level * 150f, .75f, .95f))
                paint.alpha = 195
                val barHeight = maxOf(level * maxBar, dp(2f))
                c.drawRect(i * bar + 1, baseline - barHeight, (i + 1) * bar - 1, baseline, paint)
            }
            drawBandLabel(1, "visual.spectrum")
            compactDivider(c, palette, spectrumBottom)

            // 响度
            val loudnessTop = band * 2
            val loudnessHeight = min(band * .32f, dp(12f)).coerceAtLeast(dp(8f))
            val loudnessY = loudnessTop + (band - loudnessHeight) / 2f
            paint.style = Paint.Style.FILL
            paint.color = 0xff54a8ff.toInt()
            paint.alpha = 45
            c.drawRoundRect(0f, loudnessY, width.toFloat(), loudnessY + loudnessHeight,
                loudnessHeight / 2f, loudnessHeight / 2f, paint)
            paint.alpha = 225
            c.drawRoundRect(0f, loudnessY, width * smoothRms.coerceIn(0f, 1f), loudnessY + loudnessHeight,
                loudnessHeight / 2f, loudnessHeight / 2f, paint)
            drawBandLabel(2, "visual.loudness.short")
            compactDivider(c, palette, band * 3)

            // 相位：全宽相关线 + 端点刻度，指示点随相位移动。
            val phaseY = band * 3 + band / 2f
            val phaseCenter = width / 2f
            val half = width * .46f
            val tick = min(band * .2f, dp(8f))
            val dotRadius = min(band * .34f, dp(10f)).coerceAtLeast(dp(6f))
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(dp(1.1f), band * .03f)
            paint.color = palette.divider
            paint.alpha = 180
            c.drawLine(phaseCenter - half, phaseY, phaseCenter + half, phaseY, paint)
            c.drawLine(phaseCenter - half, phaseY - tick, phaseCenter - half, phaseY + tick, paint)
            c.drawLine(phaseCenter + half, phaseY - tick, phaseCenter + half, phaseY + tick, paint)
            paint.style = Paint.Style.FILL
            paint.color = if (correlation < 0) 0xffff775f.toInt() else 0xff68c7ff.toInt()
            paint.alpha = 235
            c.drawCircle(phaseCenter + correlation.toFloat().coerceIn(-1f, 1f) * half, phaseY, dotRadius, paint)
            paint.alpha = 255
            drawBandLabel(3, "visual.phase.short")
        }

        private fun compactDivider(c: Canvas, palette: ThemeUi.Palette, y: Float) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(.7f)
            paint.color = palette.divider
            paint.alpha = 105
            c.drawLine(0f, y, width.toFloat(), y, paint)
        }

        private fun label(c: Canvas, text: String, bottom: Float) {
            if (compact) return
            val oldAlign = paint.textAlign
            paint.textAlign = Paint.Align.LEFT
            c.drawText(text, dp(6f), bottom - dp(4f), paint)
            paint.textAlign = oldAlign
        }

        private fun drawWave(c: Canvas, top: Float, bottom: Float) {
            label(c, AppLanguage.text(context, "visual.wave"), bottom)
            val available = min(total / 2, 1024).toInt()
            if (available == 0) return
            // 底部保留说明文字行，波形振幅不侵入标签区域。
            val center = top + (bottom - top - dp(14f)) / 2
            val amplitude = (bottom - top - dp(18f)) * .48f
            // 用近期 peak 做归一化，让弱信号也能撑满波形区；用最小值兜底避免静音时除零。
            val gain = 1f / max(0.15f, smoothPeak * 1.05f)
            for (channel in 0..1) {
                val path = Path()
                paint.color = if (channel == 0) 0xff54a8ff.toInt() else 0xffff916d.toInt()
                paint.strokeWidth = dp(1f)
                paint.style = Paint.Style.STROKE
                for (x in 0 until width) {
                    val frame = (total - available * 2 + x.toLong() * available * 2 / width + channel).toInt()
                    val value = history[(frame % history.size + history.size) % history.size] / 32768f
                    val boosted = (value * gain).coerceIn(-1f, 1f)
                    val y = center - boosted * amplitude
                    if (x == 0) path.moveTo(x.toFloat(), y) else path.lineTo(x.toFloat(), y)
                }
                c.drawPath(path, paint)
            }
            paint.style = Paint.Style.FILL
        }

        private fun drawSpectrum(c: Canvas, top: Float, bottom: Float) {
            label(c, AppLanguage.text(context, "visual.spectrum"), bottom)
            val baseline = bottom - dp(15f)
            val bar = width / 128f
            val inset = maxOf(.5f, bar * .12f)
            for (i in 0 until 128) {
                val level = spectrumColumnLevel(spectrum, i, 128)
                paint.color = Color.HSVToColor(floatArrayOf(215f - level * 150f, .75f, .95f))
                c.drawRect(i * bar + inset, baseline - level * (bottom - top - dp(28f)), (i + 1) * bar - inset, baseline, paint)
            }
        }

        private fun drawLoudness(c: Canvas, top: Float, bottom: Float) {
            val db = if (rms > 0) 20 * ln(rms) / ln(10.0) else -80.0
            label(c, String.format(AppLanguage.text(context, "visual.loudness"), db, if (peak > 0) 20 * ln(peak) / ln(10.0) else -80.0), bottom)
            val left = 0f
            val right = width.toFloat()
            val y = top + (bottom - top - dp(18f)) / 2
            paint.color = if (dark) 0xff334455.toInt() else 0xffdbe3eb.toInt()
            c.drawRoundRect(RectF(left, y, right, y + dp(10f)), dp(5f), dp(5f), paint)
            paint.color = if (db > -3) 0xffff665c.toInt() else 0xff50cf91.toInt()
            c.drawRoundRect(RectF(left, y, left + (right - left) * ((db + 60) / 60).coerceIn(0.0, 1.0).toFloat(), y + dp(10f)), dp(5f), dp(5f), paint)
        }

        private fun drawPhase(c: Canvas, top: Float, bottom: Float) {
            label(c, String.format(AppLanguage.text(context, "visual.phase"), correlation), bottom)
            val center = width / 2f
            val y = top + (bottom - top - dp(8f)) / 2
            paint.strokeWidth = dp(2f)
            paint.color = if (dark) 0xff435468.toInt() else 0xffcbd5df.toInt()
            c.drawLine(0f, y, width.toFloat(), y, paint)
            paint.color = if (correlation < 0) 0xffff775f.toInt() else 0xff68c7ff.toInt()
            val x = center + correlation.toFloat() * width / 2f
            c.drawCircle(x, y, dp(6f), paint)
        }

        private fun resetSpectrogram() {
            spectrogramRows.clear()
            spectrogramAnalyzer.reset()
            spectrogramGeneration = pcmClock.generation
            spectrogramPhaseAtNs = 0L
            spectrogramDirty = true
        }

        private fun rebuildSpectrogramBitmap(blendBackground: Boolean) {
            val colors = spectrogramPalette
            spectrogramPixels.fill(if (blendBackground) 0 else colors[0])
            if (spectrogramRows.isNotEmpty()) {
                val available = spectrogramRows.size
                for (y in 0 until SPECTROGRAM_ROWS) {
                    val phase = if (spectrogramPhaseAtNs == 0L) 0f else
                    ((System.nanoTime() - spectrogramPhaseAtNs).coerceIn(0L, SPECTROGRAM_INTERVAL_NS).toFloat() /
                            SPECTROGRAM_INTERVAL_NS)
                    val scrolled = y + phase
                    val sourcePosition = scrolled * (available - 1f) / (SPECTROGRAM_ROWS - 1f)
                    val left = sourcePosition.toInt().coerceAtMost(available - 1)
                    val right = min(left + 1, available - 1)
                    val fraction = sourcePosition - left
                    val offset = y * SPECTROGRAM_COLUMNS
                    for (x in 0 until SPECTROGRAM_COLUMNS) {
                        val first = spectrogramRows[left][x].toInt() and 0xff
                        val second = spectrogramRows[right][x].toInt() and 0xff
                        val level = (first + (second - first) * fraction) / 255f
                        val color = colors[(level * 255f + 0.5f).toInt().coerceIn(0, 255)]
                        spectrogramPixels[offset + x] = if (blendBackground) {
                            Color.argb((level * 255f + 0.5f).toInt().coerceIn(0, 255),
                                Color.red(color), Color.green(color), Color.blue(color))
                        } else color
                    }
                }
            }
            val bitmap = spectrogramBitmap ?: Bitmap.createBitmap(
                SPECTROGRAM_COLUMNS, SPECTROGRAM_ROWS, Bitmap.Config.ARGB_8888).also {
                spectrogramBitmap = it
            }
            bitmap.setPixels(spectrogramPixels, 0, SPECTROGRAM_COLUMNS, 0, 0, SPECTROGRAM_COLUMNS, SPECTROGRAM_ROWS)
            spectrogramDirty = false
            spectrogramBlend = blendBackground
        }

        private fun drawSpectrogram(c: Canvas, blendBackground: Boolean) {
            if (spectrogramDirty || spectrogramBlend != blendBackground) {
                rebuildSpectrogramBitmap(blendBackground)
            } else if (spectrogramPhaseAtNs != 0L &&
                System.nanoTime() - spectrogramPhaseAtNs < SPECTROGRAM_INTERVAL_NS) {
                rebuildSpectrogramBitmap(blendBackground)
            }
            val bitmap = spectrogramBitmap ?: return
            val oldFilter = paint.isFilterBitmap
            val oldDither = paint.isDither
            val oldAlpha = paint.alpha
            val oldShader = paint.shader
            effectBounds.set(0f, 0f, width.toFloat(), height.toFloat())
            paint.isFilterBitmap = true
            paint.isDither = true
            paint.alpha = 255
            paint.shader = null
            c.drawBitmap(bitmap, null, effectBounds, paint)
            paint.isFilterBitmap = oldFilter
            paint.isDither = oldDither
            paint.alpha = oldAlpha
            paint.shader = oldShader
        }

        private fun drawEffectTitle(c: Canvas, key: String) {
            if (compact) return
            val palette = exportPalette ?: ThemeUi.palette(dark)
            val title = if (mode == NATURE_MERGED_MODE) {
                "${AppLanguage.text(context, "visual.nature")} · ${AppLanguage.text(context, natureVisualKeys[natureVisual.coerceIn(natureVisualKeys.indices)])}"
            } else AppLanguage.text(context, key)
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.alpha = 255
            paint.textSize = dp(9f)
            paint.color = palette.sub
            paint.textAlign = Paint.Align.LEFT
            paint.setShadowLayer(dp(2f), 0f, 0f, if (dark) Color.BLACK else Color.WHITE)
            c.drawText(title, dp(6f), dp(14f), paint)
            paint.clearShadowLayer()
        }

        private fun contentTop(normalDp: Float): Float = 0f

        private fun effectColor(hue: Float, saturation: Float = .65f): Int {
            effectHsv[0] = hue.mod(360f)
            effectHsv[1] = if (dark) saturation else (saturation + .2f).coerceAtMost(1f)
            effectHsv[2] = if (dark) .96f else .66f
            return Color.HSVToColor(effectHsv)
        }

        private fun terrainX(column: Int, age: Int): Float {
            return width / 2f + (column / (terrainHistory.columns - 1f) - .5f) * width
        }

        private fun terrainY(column: Int, age: Int): Float {
            val depth = age / (terrainHistory.rows - 1f)
            val usable = (height - contentTop(60f) - dp(26f)).coerceAtLeast(1f)
            return height - dp(26f) - depth * usable * .72f -
                terrainHistory[age, column] * usable * .24f
        }

        private fun drawSpectrumTerrain(c: Canvas) {
            for (row in terrainHistory.size - 1 downTo 0) {
                val path = terrainPaths[row].apply { rewind() }
                for (column in 0 until terrainHistory.columns) {
                    val x = terrainX(column, row)
                    val y = terrainY(column, row)
                    if (column == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.3f - row * .04f)
                paint.color = effectColor(175f + row * 7f)
                paint.alpha = 255 - row * 9
                c.drawPath(path, paint)
            }
            terrainCrossPath.rewind()
            for (column in 0 until terrainHistory.columns step 3) {
                for (row in 0 until terrainHistory.size) {
                    val x = terrainX(column, row)
                    val y = terrainY(column, row)
                    if (row == 0) terrainCrossPath.moveTo(x, y) else terrainCrossPath.lineTo(x, y)
                }
            }
            paint.color = effectColor(198f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(.65f)
            paint.alpha = 95
            c.drawPath(terrainCrossPath, paint)
            paint.style = Paint.Style.FILL
            paint.alpha = 255
        }

        private fun drawStarburst(c: Canvas) {
            val centerX = width * .5f
            val top = contentTop(60f)
            val usable = (height - top).coerceAtLeast(1f)
            val centerY = top + usable * .5f
            val pulse = beatPulse()
            paint.style = Paint.Style.STROKE
            for (index in 0 until 120) {
                val angle = index * 2.0 * PI / 120.0
                val level = delayedSpectrum[index * 255 / 119].toFloat()
                val start = .04f + level * .08f
                val end = (.32f + level * .56f + pulse * .12f).coerceAtMost(1f)
                val dx = cos(angle).toFloat() * width * .53f
                val dy = sin(angle).toFloat() * usable * .53f
                paint.color = effectColor(185f + index % 45 * 2f, .7f)
                paint.alpha = (65 + level * 150 + pulse * 40).toInt().coerceIn(0, 255)
                paint.strokeWidth = dp(.5f + level * 1.4f)
                c.drawLine(centerX + dx * start, centerY + dy * start, centerX + dx * end, centerY + dy * end, paint)
                val particle = ((effectTime * (.13 + index % 5 * .018) + index * .137) % 1.0).toFloat()
                paint.style = Paint.Style.FILL
                c.drawCircle(centerX + dx * particle, centerY + dy * particle, dp(.7f + level * 1.5f), paint)
                paint.style = Paint.Style.STROKE
            }
            paint.style = Paint.Style.FILL
            paint.color = effectColor(195f, .25f)
            paint.alpha = 220
            c.drawCircle(centerX, centerY, dp(3f + pulse * 5f), paint)
            paint.alpha = 255
        }

        private fun drawFilaments(c: Canvas) {
            val top = contentTop(60f)
            val usable = (height - top).coerceAtLeast(1f)
            val pulse = beatPulse()
            for (line in 0 until 24) {
                val level = delayedSpectrum[line * 255 / 23].toFloat()
                val path = referencePath.apply { rewind() }
                val phase = effectTime * (.30 + line % 5 * .07) + line * .7
                val convergence = .15f + .7f * (.5f + .5f * sin(effectTime * .16 + line * .41).toFloat())
                val node = ((effectTime * (.12 + line % 3 * .02) + line * .17) % 1.0).toFloat()
                var nodeX = 0f
                var nodeY = 0f
                for (step in 0..80) {
                    val u = step / 80f
                    val envelope = .35f + abs(u - convergence) * (.7f + line % 3 * .16f)
                    val drift = sin(u * 4.0 - effectTime * .21 + line * .31) * .09
                    val offset = (line - 11.5f) * .012f + sin(effectTime * .17 + line) * .035
                    val wave = sin(u * (6.0 + line % 4) + phase) +
                        .34 * sin(u * (13.0 + line % 3) - phase * .67 + line)
                    val y = (top + usable * (.48 + offset + drift) +
                        wave * usable * envelope * (.08f + line % 6 * .026f + level * .08f)).toFloat()
                    val x = u * width
                    if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    if (step == (node * 80).toInt()) { nodeX = x; nodeY = y }
                }
                paint.color = effectColor(175f + line * 5f, .7f)
                paint.alpha = (45 + level * 110 + pulse * 30).toInt().coerceIn(0, 210)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(.6f + level)
                c.drawPath(path, paint)
                paint.style = Paint.Style.FILL
                paint.alpha = (130 + level * 125).toInt().coerceAtMost(255)
                c.drawCircle(nodeX, nodeY, dp(1f + level * 1.8f), paint)
            }
            paint.alpha = 255
        }

        private fun drawOrbits(c: Canvas) {
            val top = contentTop(60f)
            val usable = (height - top).coerceAtLeast(1f)
            val centerX = width * .5f
            val centerY = top + usable * .5f
            val radius = min(width * .43f, usable * .43f)
            for (orbit in 0 until 16) {
                val level = delayedSpectrum[orbit * 255 / 15].toFloat()
                val tilt = orbit * PI / 16.0 + effectTime * .08
                val path = referencePath.apply { rewind() }
                val node = ((effectTime * (.12 + orbit % 4 * .02) + orbit * .13) % 1.0).toFloat()
                var nodeX = centerX
                var nodeY = centerY
                for (step in 0..96) {
                    val angle = step * 2.0 * PI / 96.0
                    val horizontal = cos(angle) * radius
                    val vertical = sin(angle) * radius * (.18 + orbit % 4 * .07)
                    val x = (centerX + horizontal * cos(tilt) - vertical * sin(tilt)).toFloat()
                    val y = (centerY + horizontal * sin(tilt) + vertical * cos(tilt)).toFloat()
                    if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    if (step == (node * 96).toInt()) { nodeX = x; nodeY = y }
                }
                paint.color = effectColor(180f + orbit * 7f, .65f)
                paint.alpha = (55 + level * 110).toInt().coerceAtMost(200)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(.7f + level)
                c.drawPath(path, paint)
                paint.style = Paint.Style.FILL
                paint.alpha = 220
                c.drawCircle(nodeX, nodeY, dp(1.3f + level * 2f), paint)
            }
            paint.alpha = 255
        }

        private fun drawSeasons(c: Canvas) {
            val top = contentTop(60f)
            val usable = (height - top).coerceAtLeast(1f)
            val targetEnergy = (delayedRms * 5f).coerceIn(0f, 1f)
            seasonEnergy += (targetEnergy - seasonEnergy) * (1f - kotlin.math.exp(-frameSeconds * 2f))
            val season = (effectTime / 20.0) % 4.0
            val hue = when {
                season < 1 -> 150f + season.toFloat() * 50f
                season < 2 -> 200f - (season - 1).toFloat() * 160f
                season < 3 -> 40f + (season - 2).toFloat() * 170f
                else -> 210f - (season - 3).toFloat() * 60f
            }
            fun terrainY(u: Float, depth: Float): Float = top + usable *
                (.98f - depth * .61f - seasonHeight(u, depth, effectTime, seasonEnergy) * .72f)
            for (row in seasonGrid.indices) {
                val depth = row / 63f
                for (column in seasonGrid[row].indices) {
                    seasonGrid[row][column] = terrainY(column / 96f, depth)
                }
            }
            val silhouette = referencePath.apply { rewind() }
            silhouette.moveTo(0f, height.toFloat())
            for (step in 0..96) {
                val u = step / 96f
                silhouette.lineTo(u * width, seasonGrid[63][step])
            }
            silhouette.lineTo(width.toFloat(), height.toFloat())
            silhouette.close()
            paint.style = Paint.Style.FILL
            paint.color = effectColor(hue + 20f, .62f)
            paint.alpha = if (dark) 35 else 22
            c.drawPath(silhouette, paint)
            paint.style = Paint.Style.STROKE
            for (line in seasonGrid.indices) {
                val depth = line / 63f
                val path = referencePath.apply { rewind() }
                for (step in 0..96) {
                    val u = step / 96f
                    val y = seasonGrid[line][step]
                    if (step == 0) path.moveTo(u * width, y) else path.lineTo(u * width, y)
                }
                paint.color = effectColor(hue + depth * 55f + 18f * sin(effectTime * .12 + depth * 4).toFloat(), .67f)
                paint.alpha = (45 + depth * 90).toInt()
                paint.strokeWidth = dp(.5f + (1f - depth) * .3f)
                c.drawPath(path, paint)
            }
            for (line in 0 until 48) {
                val column = line * 96 / 47
                val u = column / 96f
                val path = referencePath.apply { rewind() }
                for (step in seasonGrid.indices) {
                    val y = seasonGrid[step][column]
                    if (step == 0) path.moveTo(u * width, y) else path.lineTo(u * width, y)
                }
                paint.color = effectColor(hue + 20f + line * .6f, .6f)
                paint.alpha = 38
                paint.strokeWidth = dp(.45f)
                c.drawPath(path, paint)
            }
            paint.style = Paint.Style.FILL
            paint.alpha = 255
        }

        private fun drawWater(c: Canvas) {
            if (waterShader == null || waterShaderWidth != width) {
                waterShaderWidth = width
                waterShader = LinearGradient(0f, 0f, width.toFloat().coerceAtLeast(1f), 0f,
                    intArrayOf(0xff8654e8.toInt(), 0xff388fff.toInt(), 0xff34e9dc.toInt(),
                        0xffff86c8.toInt(), 0xffffc45c.toInt()), null, Shader.TileMode.CLAMP)
            }
            val base = height * .50f
            val time = effectTime
            val pulse = beatPulse()
            val energy = (delayedRms * 6f + delayedPeak * .45f + pulse * .3f).coerceIn(0f, 1f)
            val amplitude = height * (.025f + energy * .24f)
            for (layer in 0 until 4) {
                val path = waterPaths[layer].apply { rewind() }
                val phase = time * (.8 + layer * .13) + layer * 1.5
                for (step in 0..192) {
                    val returning = step > 96
                    val u = (if (returning) 192 - step else step) / 96f
                    val shifted = u - time * (.10 + layer * .015)
                    val envelope = (.52 + .30 * sin(shifted * 5.0 + layer * .7) +
                        .18 * sin(shifted * 9.0 - layer)).toFloat().coerceIn(.08f, 1f)
                    val shape = (.55 + .27 * sin(shifted * (9.0 + layer) + phase * .22) +
                        .18 * sin(shifted * 17.0 + layer)).toFloat().coerceAtLeast(.05f)
                    val direction = if (returning) 1f else -1f
                    val y = base + direction * amplitude * envelope * shape * (1f + layer * .12f)
                    if (step == 0) path.moveTo(u * width, y) else path.lineTo(u * width, y)
                }
                path.close()
                paint.style = Paint.Style.FILL
                paint.shader = waterShader
                paint.alpha = if (dark) 38 + layer * 9 else 46 + layer * 8
                c.drawPath(path, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(.65f + layer * .2f)
                paint.strokeCap = Paint.Cap.ROUND
                paint.alpha = (80 + layer * 15 + pulse * 45).toInt().coerceAtMost(220)
                c.drawPath(path, paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f + pulse)
            paint.alpha = (120 + energy * 100).toInt().coerceAtMost(240)
            c.drawLine(0f, base, width.toFloat(), base, paint)
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.strokeCap = Paint.Cap.BUTT
            paint.alpha = 255
        }

        private fun drawStrings(c: Canvas) {
            val count = 18
            val left = 0f
            val right = width.toFloat()
            val top = contentTop(70f)
            val bottom = height.toFloat()
            val time = effectTime
            val pulse = beatPulse()
            for (string in 0 until count) {
                val x = left + (right - left) * string / (count - 1f)
                val band = string * 255 / (count - 1)
                val energy = delayedSpectrum[band].toFloat()
                val strength = (energy * .9f + delayedRms * 2f + pulse * .55f).coerceIn(0f, 1f)
                val recentTouch = visualTouches.lastOrNull { it.drag && visualPositionMs - it.positionMs in 0L..650L }
                val touchInfluence = recentTouch?.let {
                    val distance = abs(it.x * width - x)
                    (1f - distance / (width / 7f)).coerceIn(0f, 1f) *
                        (1f - (visualPositionMs - it.positionMs) / 650f)
                } ?: 0f
                val path = stringPaths[string].apply { rewind() }
                for (step in 0..36) {
                    val fraction = step / 36f
                    val baseDisplacement = stringDisplacement(fraction, time, strength, 1 + string % 4) *
                        min(dp(3f), (right - left) / (count - 1f) * .22f)
                    val localPull = recentTouch?.let { touch ->
                        val verticalFalloff = (1f - abs(fraction - touch.y) * 5f).coerceIn(0f, 1f)
                        val direction = if (touch.x * width >= x) 1f else -1f
                        direction * touchInfluence * verticalFalloff * dp(5f)
                    } ?: 0f
                    val displacement = baseDisplacement + localPull
                    val y = top + fraction * (bottom - top)
                    if (step == 0) path.moveTo(x + displacement, y) else path.lineTo(x + displacement, y)
                }
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(.7f + energy * .8f + pulse * .3f)
                paint.color = effectColor(197f + string * 7f)
                paint.alpha = (100 + strength * 155).toInt().coerceIn(0, 255)
                c.drawPath(path, paint)
                if (strength > .08f) {
                    paint.style = Paint.Style.FILL
                    paint.alpha = (55 + strength * 145).toInt().coerceIn(0, 255)
                    c.drawCircle(x, top + (bottom - top) * (.18f + energy * .6f), dp(1.2f + strength * 2f), paint)
                }
            }
            paint.style = Paint.Style.FILL
            paint.alpha = 255
        }

        private fun drawStarfield(c: Canvas) {
            val time = effectTime
            val drive = (delayedRms * 8f + beatPulse() * .35f).coerceIn(0f, 1f)
            for (index in galaxyX.indices) {
                val x = ((galaxyX[index] + time * .025) % 1.0).toFloat()
                val band = (.72f - x * .43f + galaxySpread[index] + 1f) % 1f
                val twinkle = (.5 + .5 * sin(time * .35 + galaxyPhase[index])).toFloat()
                paint.color = effectColor(if (index % 7 == 0) 36f else 205f + index % 4 * 13f, .28f)
                paint.alpha = (50 + twinkle * 105 + drive * 75).toInt().coerceIn(0, 225)
                c.drawCircle(x * width, band * height, dp(.35f + twinkle * .8f), paint)
            }
            for (i in starX.indices) {
                val twinkle = (.5 + .5 * sin(time * (.55f + i % 5 * .12f) + starPhase[i])).toFloat()
                val depth = .35f + (i % 7) / 9f
                val x = (((starX[i] + time * .012 * depth) % 1.0) * width).toFloat()
                val y = contentTop(68f) + ((starY[i] + sin(time * .06 + starPhase[i]) * .008) *
                    height.coerceAtLeast(1)).toFloat()
                paint.color = effectColor(if (i % 8 == 0) 38f else 200f + i % 4 * 12f, .20f)
                paint.alpha = (35 + twinkle * 85f + drive * 100f).toInt().coerceIn(0, 255)
                val radius = dp(.35f + depth * (.65f + twinkle * .65f + drive * .5f))
                c.drawCircle(x, y, radius, paint)
                if (i % 23 == 0) {
                    paint.alpha /= 3
                    c.drawCircle(x, y, radius * 2.8f, paint)
                    paint.alpha = (100 + drive * 120).toInt().coerceAtMost(255)
                    paint.strokeWidth = dp(.7f)
                    c.drawLine(x - radius * 2f, y, x + radius * 2f, y, paint)
                    c.drawLine(x, y - radius * 2f, x, y + radius * 2f, paint)
                }
            }
            paint.alpha = 255
        }

        private fun drawConstellation(c: Canvas) {
            for (index in constellationX.indices) {
                val source = index * 3 % starX.size
                constellationX[index] = (starX[source] +
                    sin(effectTime * .15 + starPhase[source]).toFloat() * .018f) * width
                constellationY[index] = (starY[source] +
                    sin(effectTime * .13 + starPhase[source]).toFloat() * .018f) * height
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(.65f)
            for (index in constellationX.indices) {
                val level = delayedSpectrum[(index * 7) % delayedSpectrum.size].toFloat()
                for (other in index + 1 until constellationX.size) {
                    val dx = (constellationX[index] - constellationX[other]) / width.coerceAtLeast(1)
                    val dy = (constellationY[index] - constellationY[other]) / height.coerceAtLeast(1)
                    val distance = dx * dx + dy * dy
                    val cycle = effectTime * .22 + index * 1.73 + other * 2.19
                    val visibility = ((sin(cycle) + .1) / 1.1).toFloat().coerceIn(0f, 1f)
                    if (distance < .045f && visibility > .02f) {
                        paint.color = effectColor(205f + index * 3f, .42f)
                        paint.alpha = ((45 + level * 150 + beatPulse() * 30) * visibility).toInt().coerceIn(0, 220)
                        c.drawLine(constellationX[index], constellationY[index], constellationX[other], constellationY[other], paint)
                        if ((index * 37 + other) % 9 == 0) {
                            val pulseProgress = ((effectTime * .45 + index * .17 + other * .11) % 1.0).toFloat()
                            val x = constellationX[index] + (constellationX[other] - constellationX[index]) * pulseProgress
                            val y = constellationY[index] + (constellationY[other] - constellationY[index]) * pulseProgress
                            paint.strokeWidth = dp(1.8f)
                            paint.alpha = (240 * visibility).toInt()
                            c.drawLine(constellationX[index], constellationY[index], x, y, paint)
                            paint.style = Paint.Style.FILL
                            c.drawCircle(x, y, dp(2.4f), paint)
                            paint.style = Paint.Style.STROKE
                            paint.strokeWidth = dp(.65f)
                        }
                    }
                }
            }
            paint.style = Paint.Style.FILL
            for (index in constellationX.indices) {
                val level = delayedSpectrum[(index * 7) % delayedSpectrum.size].toFloat()
                paint.color = effectColor(190f + index * 4f, .32f)
                paint.alpha = (80 + level * 175).toInt().coerceIn(0, 255)
                c.drawCircle(constellationX[index], constellationY[index], dp(1f + level * 2.4f), paint)
                paint.alpha /= 4
                c.drawCircle(constellationX[index], constellationY[index], dp(3f + level * 3f), paint)
            }
            paint.alpha = 255
        }

        private fun drawRadial(c: Canvas) {
            val centerX = width / 2f
            val usable = (height - contentTop(66f) - dp(24f)).coerceAtLeast(1f)
            val centerY = contentTop(66f) + usable * .5f
            val pulse = beatPulse()
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            for (index in 0 until 96) {
                val angle = index * 2f * PI.toFloat() / 96f - PI.toFloat() / 2f
                val level = delayedSpectrum[index * 255 / 95].toFloat()
                val inner = .12f + pulse * .02f
                val outer = .58f + level * .42f
                val radiusX = width * .47f
                val radiusY = usable * .47f
                paint.strokeWidth = dp(1f + level * 2f)
                paint.color = effectColor(185f + index * 1.7f, .7f)
                paint.alpha = (80 + level * 175).toInt().coerceIn(0, 255)
                c.drawLine(centerX + cos(angle) * radiusX * inner, centerY + sin(angle) * radiusY * inner,
                    centerX + cos(angle) * radiusX * outer, centerY + sin(angle) * radiusY * outer, paint)
            }
            paint.strokeCap = Paint.Cap.BUTT
            paint.style = Paint.Style.FILL
            paint.alpha = 255
        }

        private fun drawRibbon(c: Canvas) {
            val usable = (height - contentTop(66f) - dp(24f)).coerceAtLeast(1f)
            val radius = min(width * .40f, usable * .49f)
            val rotation = effectTime * .22
            val drive = (delayedRms * 5f + beatPulse() * .3f).coerceIn(0f, 1f)
            for (stripe in 0..12) {
                val offset = (stripe / 12f - .5f) * (.62f + drive * .12f)
                val path = referencePath.apply { rewind() }
                for (step in 0..160) {
                    val angle = step * 2.0 * PI / 160.0
                    val radial = 1.0 + offset * cos(angle / 2.0)
                    val px = radial * cos(angle)
                    val py = radial * sin(angle)
                    val pz = offset * sin(angle / 2.0)
                    val rotatedX = px * cos(rotation) + pz * sin(rotation)
                    val rotatedZ = -px * sin(rotation) + pz * cos(rotation)
                    val x = (width * .5 + radius * rotatedX).toFloat()
                    val y = (contentTop(66f) + usable * .5 + radius * (py * .55 + rotatedZ * .55)).toFloat()
                    if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(if (stripe == 0 || stripe == 12) 1.8f else .8f)
                paint.color = effectColor(175f + stripe * 10f + drive * 25f)
                paint.alpha = (100 + drive * 100).toInt().coerceIn(0, 255)
                c.drawPath(path, paint)
            }
            paint.style = Paint.Style.FILL
            val targetSpeed = .14f + (delayedRms * 3.5f).coerceIn(0f, .45f) + beatPulse() * .45f
            mobiusSpeed += (targetSpeed - mobiusSpeed) * (1f - kotlin.math.exp(-frameSeconds * 4f))
            if (pcmClock.active) mobiusTravel += frameSeconds * mobiusSpeed
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = dp(11f + drive * 4f)
            for (note in 0 until 3) {
                val angle = (mobiusTravel + note / 3.0) * 2.0 * PI
                val px = cos(angle)
                val py = sin(angle)
                val rotatedX = px * cos(rotation)
                val rotatedZ = -px * sin(rotation)
                val x = (width * .5 + radius * rotatedX).toFloat()
                val y = (contentTop(66f) + usable * .5 + radius * (py * .55 + rotatedZ * .55)).toFloat()
                paint.color = effectColor(175f + note * 18f, .35f)
                paint.alpha = (170 + drive * 85).toInt().coerceIn(0, 255)
                c.drawText(if (note % 2 == 0) "♪" else "♫", x, y, paint)
            }
            paint.textAlign = Paint.Align.LEFT
            paint.alpha = 255
        }

        private fun drawRain(c: Canvas) {
            val drive = (delayedRms * 9f + beatPulse() * .5f).coerceIn(0f, 1f)
            val top = contentTop(76f)
            val floor = height.toFloat()
            val fallHeight = (floor - top).coerceAtLeast(1f)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = ThemeUi.palette(dark).sub
            paint.alpha = 120
            paint.strokeWidth = dp(1f)
            c.drawLine(0f, top, width.toFloat(), top, paint)
            for (drop in rainX.indices) {
                val energy = delayedSpectrum[(rainX[drop] * 255).toInt()].toFloat()
                if (pcmClock.active) {
                    splashAge[drop] += frameSeconds
                    rainOffset[drop] += frameSeconds * rainSpeed[drop] * (.55f + delayedRms * 1.4f)
                    if (rainOffset[drop] >= 1f) {
                        rainOffset[drop] %= 1f
                        splashAge[drop] = 0f
                    }
                }
                val phase = rainOffset[drop]
                val y = top + phase * phase * fallHeight
                val length = min(y - top, dp(3f + phase * (8f + energy * 4f)))
                val x = rainX[drop] * width
                paint.strokeWidth = dp(.55f + rainSpeed[drop] * .7f)
                paint.color = effectColor(198f + (drop % 4) * 12f, .42f)
                paint.alpha = (45 + energy * 100 + drive * 95).toInt().coerceIn(0, 230)
                c.drawLine(x, y - length, x, y, paint)
                paint.style = Paint.Style.FILL
                c.drawCircle(x, y, dp(.65f + phase * .55f), paint)
                paint.style = Paint.Style.STROKE
                val progress = splashAge[drop] / .65f
                if (progress < 1f) {
                    val radius = dp(2f + progress * (10f + drive * 10f))
                    paint.alpha = ((1f - progress) * (100 + energy * 130)).toInt().coerceIn(0, 230)
                    effectBounds.set(x - radius, floor - radius * .22f, x + radius, floor + radius * .22f)
                    c.drawOval(effectBounds, paint)
                }
            }
            paint.strokeCap = Paint.Cap.BUTT
            paint.style = Paint.Style.FILL
            paint.alpha = 255
        }

        private fun beatPulse(): Float {
            val beat = pcmClock.beatAtNs
            if (beat == 0L) return 0f
            val age = (pcmClock.nowNs() - beat) / 1_000_000_000f
            return if (age in 0f..0.3f) (1f - age / .3f) else 0f
        }

        private fun drawParticles(c: Canvas) {
            // 整体强度由响度驱动：安静时几乎静止，起伏时粒子立刻反应。
            val drive = (delayedRms * 9f + delayedPeak * 1.5f + beatPulse() * .18f).coerceIn(0f, 1f)
            phase += frameSeconds * (.12f + drive * .9f)
            val cx = width / 2f
            val cy = height / 2f
            val radiusUnit = min(width, height) / 220f
            particlePaths.forEach(Path::rewind)
            for (i in 0 until 320) {
                val angle = i * 2.399963f + phase
                val band = sqrt(delayedSpectrum[i % delayedSpectrum.size].toFloat())
                val baseRadius = (12 + i % 100) * radiusUnit
                // 半径随频带能量扩张，叠加整体响度驱动；静默时收缩到内核。
                val radius = baseRadius * (.35f + drive * .45f + band * (0.6f + drive * 1.3f))
                val x = cx + cos(angle) * radius
                val jump = sin(phase * (2.2f + i % 5 * .12f) + i * .71f) * radiusUnit * (1f + band * (8f + drive * 36f))
                val y = cy + sin(angle) * radius * .65f + jump
                val group = i % particlePaths.size
                val size = dp(.2f + band * (1f + drive * 2.5f))
                particlePaths[group].addCircle(x, y, size, Path.Direction.CW)
            }
            particlePaths.indices.forEach { group ->
                paint.color = Color.HSVToColor(floatArrayOf((group * 70f + phase * 25f) % 360, .72f, .95f))
                paint.alpha = (60 + (drive * 195).toInt()).coerceIn(60, 255)
                paint.style = Paint.Style.FILL
                c.drawPath(particlePaths[group], paint)
            }
        }

        private fun drawDream(c: Canvas) {
            val time = effectTime
            val epoch = (time / DREAM_SCENE_SECONDS).toInt()
            val blend = dreamBlend(time)
            val first = dreamScene(epoch)
            val next = dreamScene(epoch + 1)
            val drive = (delayedRms * 7f + beatPulse() * .3f).coerceIn(0f, 1f)
            val unit = min(width, height).toFloat()
            val centerX = width * (.5f + .08f * sin(time * .11).toFloat())
            val centerY = height * (.5f + .07f * cos(time * .09).toFloat())
            dreamStreaks.rewind()
            for (index in 0 until 300) {
                val progress = ((dreamDepth[index] + time * (.12 + index % 5 * .007)) % 1.0).toFloat()
                val depth = .15f + .85f * progress * progress
                val tail = (progress - .025f - depth * .10f).coerceAtLeast(0f)
                val rayX = cos(dreamAngle[index]) * width * .75f
                val rayY = sin(dreamAngle[index]) * height * .75f
                val tailDepth = .15f + .85f * tail * tail
                dreamStreaks.moveTo(centerX + rayX * tailDepth, centerY + rayY * tailDepth)
                dreamStreaks.lineTo(centerX + rayX * depth, centerY + rayY * depth)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(.7f + drive * .5f)
            paint.color = effectColor((205f + (time * 5).toFloat()).mod(360f), .45f)
            paint.alpha = (100 + drive * 80).toInt()
            c.drawPath(dreamStreaks, paint)
            for (line in 0 until 16) {
                val strand = referencePath.apply { rewind() }
                val strandDepth = line / 15f
                for (step in 0..96) {
                    val progress = step / 96f
                    dreamLinePosition(first, line, progress, time, drive, dreamPointA)
                    dreamLinePosition(next, line, progress, time, drive, dreamPointB)
                    val x = centerX + unit * (dreamPointA[0] + (dreamPointB[0] - dreamPointA[0]) * blend)
                    val y = centerY + unit * (dreamPointA[1] + (dreamPointB[1] - dreamPointA[1]) * blend)
                    if (step == 0) strand.moveTo(x, y) else strand.lineTo(x, y)
                }
                paint.color = effectColor((35f + line * 15f + (time * 7).toFloat()).mod(360f), .75f)
                paint.alpha = (35 + strandDepth * 85 + drive * 45).toInt().coerceAtMost(190)
                paint.strokeWidth = dp(.45f + drive * .55f)
                c.drawPath(strand, paint)
            }
            dreamPaths.forEach(Path::rewind)
            for (index in dreamAngle.indices) {
                val angle = dreamAngle[index] + time * (.12 + dreamDepth[index] * .12)
                val depth = ((dreamDepth[index] + time * (.035 + index % 5 * .002)) % 1.0).toFloat()
                val offset = dreamOffset[index]
                dreamPosition(first, angle, depth, offset, time, dreamPointA)
                dreamPosition(next, angle, depth, offset, time, dreamPointB)
                val x = centerX + unit * (dreamPointA[0] + (dreamPointB[0] - dreamPointA[0]) * blend)
                val y = centerY + unit * (dreamPointA[1] + (dreamPointB[1] - dreamPointA[1]) * blend)
                val band = delayedSpectrum[index * 255 / dreamAngle.size].toFloat()
                val radius = dp(.35f + depth * .9f + band * .65f + drive * .3f)
                dreamPaths[index % dreamPaths.size].addCircle(x, y, radius, Path.Direction.CW)
            }
            paint.style = Paint.Style.FILL
            for (group in dreamPaths.indices) {
                val hue = (38f + group * 48f + (time * 4.0).toFloat()).mod(360f)
                paint.color = effectColor(hue, .72f)
                paint.alpha = (85 + group * 13 + drive * 55).toInt().coerceAtMost(230)
                c.drawPath(dreamPaths[group], paint)
            }
            paint.alpha = 255
        }

        private fun dreamLinePosition(scene: Int, line: Int, progress: Float, time: Double, drive: Float, point: FloatArray) {
            val depth = line / 15f
            val angle = progress * 2.0 * PI + time * .18 + line * .08
            val ripple = sin(angle * (3 + line % 4) + time * .8 + line) * (.012 + drive * .025)
            when (scene) {
                0 -> {
                    val direction = line * 2.0 * PI / 16.0 + time * .12
                    val radius = .18 + progress * .65 + ripple
                    point[0] = (cos(direction + sin(progress * 8 + time + line) * .06) * radius).toFloat()
                    point[1] = (sin(direction + sin(progress * 8 + time + line) * .06) * radius * .8).toFloat()
                }
                1 -> {
                    val radius = .20 + depth * .32 + ripple
                    point[0] = (cos(angle) * radius).toFloat()
                    point[1] = (sin(angle) * radius * (.4 + .18 * sin(time * .22 + line * .15)) +
                        sin(angle * 2 + time * .4 + line * .3) * .06).toFloat()
                }
                2 -> {
                    val spiral = angle * 2.5 + line * .16
                    val radius = .18 + progress * .38 + depth * .12 + ripple
                    point[0] = (cos(spiral) * radius).toFloat()
                    point[1] = (sin(spiral) * radius * .72).toFloat()
                }
                else -> {
                    point[0] = (progress - .5f) * 1.4f
                    point[1] = ((depth - .5f) * .8 + sin(progress * 8 + time * .55 + line * .24) * .12 + ripple).toFloat()
                }
            }
        }

        private fun dreamPosition(scene: Int, angle: Double, depth: Float, offset: Float, time: Double, point: FloatArray) {
            val radius = when (scene) {
                0 -> .05f + depth * .82f
                1 -> .17f + depth * .30f + offset * .025f
                2 -> .09f + depth * .58f
                else -> .13f + depth * .55f
            }
            val twist = when (scene) {
                0 -> angle + depth * 4.0
                1 -> angle
                2 -> angle + depth * 8.0 + sin(time * .16) * .6
                else -> angle + sin(depth * 9.0 + time * .45) * .5
            }
            point[0] = (cos(twist) * radius).toFloat()
            point[1] = when (scene) {
                0 -> sin(twist) * radius * .65
                1 -> sin(twist) * radius * .5 + sin(twist * 2 + time * .25) * .08 * depth
                2 -> sin(twist) * radius * .55 + offset * .08
                else -> sin(twist) * radius * .8 + sin(angle * 3 + time * .6) * .08
            }.toFloat()
        }

        /** 始终由远及近穿梭，亮度沿尾迹渐变，不再随相位相关突然反向。 */
        private fun drawTravel(c: Canvas) {
            // 前进速度由响度驱动：高潮时飞驰，平缓时近乎悬停。
            val pulse = beatPulse()
            val drive = (delayedRms * 9f + delayedPeak * 1.5f).coerceIn(0f, 1f)
            phase += frameSeconds * (.10f + drive * .65f + pulse * .30f)
            val cx = width / 2f
            val cy = height * .46f
            travelPaths.forEach(Path::rewind)
            val nowMs = pcmClock.nowNs() / 1_000_000L
            travelBursts.removeAll { it.startedAt + 650L <= nowMs }
            val beatAt = pcmClock.beatAtNs
            val newBeat = beatAt != 0L && beatAt != lastTravelBeat && pulse > 0f
            if (newBeat) lastTravelBeat = beatAt
            var beatBurstPending = newBeat && nowMs - lastBeatBurstMs >= 600L && travelBursts.size < 12
            val offset = if (beatBurstPending) travelRandom.nextInt(180) else 0
            for (step in 0 until 180) {
                val i = (step + offset) % 180
                val progress = (i * .6180339f + phase * .24f) % 1f
                val previous = travelPrevious[i]
                if (previous >= 0f && progress < previous) {
                    travelExploded[i] = false
                    travelThreshold[i] = .35f + travelRandom.nextFloat() * .45f
                }
                travelPrevious[i] = progress
                val z = progress
                val depth = .04f + z * z * .96f
                val energy = delayedSpectrum[i % delayedSpectrum.size].toFloat()
                // 保留原始透视穿梭射线：小球从远处迎面飞来，不做环形旋转。
                val rayX = sin(i * 12.37f) * width * .58f
                val rayY = cos(i * 8.73f) * height * .55f
                val x = cx + rayX * depth
                val y = cy + rayY * depth
                // 频带能量越大尾迹越长、粒子越大，直接反映音频起伏。
                val tailStretch = .015f + depth * (.045f + energy * .28f + drive * .10f + pulse * .08f)
                val tailDepth = (depth - tailStretch).coerceAtLeast(.015f)
                val tailX = cx + rayX * tailDepth
                val tailY = cy + rayY * tailDepth
                val size = dp(.9f * (.2f + depth * (.5f + energy * (1.5f + drive * 4f))))
                val dx = x - tailX
                val dy = y - tailY
                val length = max(dp(.01f), sqrt(dx * dx + dy * dy))
                val nx = -dy / length * size
                val ny = dx / length * size
                val group = (depth * 3.99f).toInt().coerceIn(0, 3)
                // 非单调包络：宽头后先收成细腰、再小幅鼓起、再收细，避免看起来只是一个锥形。
                val tail = Path()
                val widthProfile = floatArrayOf(0.92f, 0.42f, 0.70f, 0.28f, 0.34f, 0f)
                tail.moveTo(x + nx, y + ny)
                for (segment in 1..widthProfile.lastIndex) {
                    val fraction = segment.toFloat() / widthProfile.lastIndex
                    val segmentDepth = depth + (tailDepth - depth) * fraction
                    val segmentX = cx + rayX * segmentDepth
                    val segmentY = cy + rayY * segmentDepth
                    val half = size * widthProfile[segment]
                    tail.lineTo(segmentX - dy / length * half, segmentY + dx / length * half)
                }
                tail.lineTo(tailX, tailY)
                for (segment in widthProfile.lastIndex - 1 downTo 0) {
                    val fraction = segment.toFloat() / widthProfile.lastIndex
                    val segmentDepth = depth + (tailDepth - depth) * fraction
                    val segmentX = cx + rayX * segmentDepth
                    val segmentY = cy + rayY * segmentDepth
                    val half = size * widthProfile[segment]
                    tail.lineTo(segmentX + dy / length * half, segmentY - dx / length * half)
                }
                tail.close()
                val beatBurst = beatBurstPending && previous >= 0f && progress in .35f..0.8f && !travelExploded[i]
                val randomBurst = previous >= 0f && previous < travelThreshold[i] && progress >= travelThreshold[i] &&
                    !travelExploded[i] && travelRandom.nextFloat() < .25f
                if ((beatBurst || randomBurst) && travelBursts.size < 12) {
                    // The explosion is anchored ahead of the moving head, not at the end of its path.
                    travelBursts += TravelBurst(x + dx / length * size * 2f,
                        y + dy / length * size * 2f, max(size, dp(1f)), group, nowMs)
                    travelExploded[i] = true
                    if (beatBurst) {
                        beatBurstPending = false
                        lastBeatBurstMs = nowMs
                    }
                }
                if (!travelExploded[i]) {
                    travelPaths[group].addPath(tail)
                    drawSphere(c, x, y, size, group, drive)
                }
            }
            travelPaths.indices.forEach { group ->
                // 在原有蓝绿黄基础上补充橙、淡紫、淡红和淡青，保持柔和不发白。
                val colors = listOf(205f to .68f, 145f to .58f, 48f to .62f,
                    27f to .68f, 270f to .38f, 350f to .42f, 178f to .48f)
                val colorIndex = (group + (phase * .35f).toInt() % colors.size + colors.size) % colors.size
                val (hue, saturation) = colors[colorIndex]
                paint.alpha = (10 + group * 8 + (drive * 40 + pulse * 65).toInt()).coerceIn(0, 255)
                paint.color = Color.HSVToColor(floatArrayOf(hue, saturation, .95f))
                c.drawPath(travelPaths[group], paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(.7f)
            paint.strokeCap = Paint.Cap.ROUND
            travelBursts.forEach { burst ->
                val progress = ((nowMs - burst.startedAt) / 650f).coerceIn(0f, 1f)
                paint.color = Color.HSVToColor(floatArrayOf((205f + burst.group * 55f) % 360f, .65f, 1f))
                paint.alpha = ((1f - progress) * 230).toInt()
                for (ray in 0 until 8) {
                    val angle = ray * PI.toFloat() / 4f + burst.group * .37f
                    val inner = burst.radius * (1f + progress * 2f)
                    val outer = burst.radius * (2f + progress * 9f)
                    c.drawLine(burst.x + cos(angle) * inner, burst.y + sin(angle) * inner,
                        burst.x + cos(angle) * outer, burst.y + sin(angle) * outer, paint)
                }
            }
            paint.strokeCap = Paint.Cap.BUTT
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.alpha = 255
        }

        private fun drawSphere(c: Canvas, x: Float, y: Float, radius: Float, group: Int, drive: Float) {
            if (radius < dp(.25f)) return
            val hue = (205f + group * 35f + phase * 10f) % 360f
            val color = Color.HSVToColor(floatArrayOf(hue, .48f, .98f))
            // 左上方高光、右下方暗部形成球面明暗，不使用资源贴图或逐帧对象集合。
            paint.shader = RadialGradient(x - radius * .35f, y - radius * .4f, radius * 1.45f,
                intArrayOf(Color.WHITE, color, Color.rgb(24, 43, 68)), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP)
            paint.alpha = (65 + group * 25 + drive * 145f).toInt().coerceIn(0, 255)
            paint.style = Paint.Style.FILL
            sphereBounds.set(x - radius, y - radius, x + radius, y + radius)
            c.drawOval(sphereBounds, paint)
            paint.shader = null
            if (radius > dp(1f)) {
                paint.color = Color.WHITE
                paint.alpha = (90 + drive * 100f).toInt().coerceIn(0, 255)
                c.drawCircle(x - radius * .33f, y - radius * .36f, radius * .14f, paint)
            }
        }

        private fun dp(value: Float) = value * resources.displayMetrics.density

        private companion object {
            const val VISUAL_DELAY_NS = 80_000_000L
        }
    }

    /**
     * 首页与全屏可视化共用的歌词层：支持单行/三行、上中下位置和多达 12 种动效。
     * 三行模式固定把当前播放行放在第二行。
     */
    internal class LyricOverlay(context: Context, private val pcmClock: PcmVisualClock) : View(context) {
        var dark = true
        var onOffsetChanged: ((Int) -> Unit)? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val camera = android.graphics.Camera()
        private val cameraMatrix = android.graphics.Matrix()
        private var lines: List<LyricLine> = emptyList()
        private var rightLines: List<LyricLine>? = null
        private var positionMs = 0L
        private var activeIndex = -1
        private var lineStartedAtNs = 0L
        private var lineMode = 1
        private var offsetDp = 0
        private var effect = EFFECT_TYPEWRITER
        private var fontScale = 100
        private var dragStartY = 0f
        private var dragStartOffset = 0
        private var dragging = false
        private val lyricHitRect = RectF()
        private val density get() = resources.displayMetrics.density

        private fun dp(value: Float) = value * density
        private fun offsetLimitDp(): Int =
            if (height > 0) (height / density).toInt().coerceAtLeast(80) else 2000

        fun applyStyle(lines: Int, offset: Int, effect: Int, fontScale: Int) {
            val nextLines = if (lines in listOf(0, 1, 3)) lines else 1
            val nextOffset = offset.coerceIn(-offsetLimitDp(), offsetLimitDp())
            val nextEffect = effect.coerceIn(0, EFFECT_COUNT - 1)
            val nextFontScale = fontScale.coerceIn(50, 200)
            val styleChanged = lineMode != nextLines || this.effect != nextEffect || this.fontScale != nextFontScale
            val offsetChanged = offsetDp != nextOffset
            if (!styleChanged && !offsetChanged) return
            lineMode = nextLines
            offsetDp = nextOffset
            this.effect = nextEffect
            this.fontScale = nextFontScale
            if (styleChanged) {
                activeIndex = -1
                lineStartedAtNs = 0L
            }
            invalidate()
        }

        fun setLyrics(result: LyricsResult?) {
            lines = result?.lines ?: emptyList()
            rightLines = null
            activeIndex = -1
            lineStartedAtNs = 0L
            invalidate()
        }

        val hasLines: Boolean get() = lines.isNotEmpty()

        fun setDualLyrics(left: LyricsResult?, right: LyricsResult?) {
            val nextLeft = left?.lines ?: emptyList()
            val nextRight = right?.lines ?: emptyList()
            if (lines == nextLeft && rightLines == nextRight) return
            lines = nextLeft
            rightLines = nextRight
            activeIndex = -1
            invalidate()
        }

        fun setPosition(value: Long) {
            positionMs = value.coerceAtLeast(0)
            postInvalidateOnAnimation()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!lyricHitRect.contains(event.x, event.y)) return false
                    dragStartY = event.y
                    dragStartOffset = offsetDp
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.y - dragStartY
                    if (!dragging && abs(dy) > dp(4f)) dragging = true
                    if (dragging) {
                        val limit = offsetLimitDp()
                        val next = (dragStartOffset + dy / density).toInt().coerceIn(-limit, limit)
                        if (next != offsetDp) {
                            offsetDp = next
                            invalidate()
                            onOffsetChanged?.invoke(next)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            rightLines?.let { right ->
                val palette = ThemeUi.palette(dark)
                val size = 14f * density
                val left = lines.lastOrNull { it.timeMs <= positionMs }?.text.orEmpty()
                val rightText = right.lastOrNull { it.timeMs <= positionMs }?.text.orEmpty()
                drawStatic(c, left, width * .25f, height - dp(10f), size, palette.text, 235, width / 2f - dp(12f))
                drawStatic(c, rightText, width * .75f, height - dp(10f), size, palette.text, 235, width / 2f - dp(12f))
                return
            }
            if (lines.isEmpty()) {
                lyricHitRect.setEmpty()
                return
            }
            val index = lines.indexOfLast { it.timeMs <= positionMs }
            if (index < 0) {
                lyricHitRect.setEmpty()
                return
            }
            if (index != activeIndex) {
                activeIndex = index
                lineStartedAtNs = pcmClock.nowNs()
            }
            val palette = ThemeUi.palette(dark)
            val line = lines[index]
            val next = lines.getOrNull(index + 1)
            val elapsed = ((pcmClock.nowNs() - lineStartedAtNs) / 1_000_000L).coerceAtLeast(0L)
            val lineDuration = ((next?.timeMs ?: (line.timeMs + 5000L)) - line.timeMs).coerceAtLeast(600L)
            val rows = if (lineMode == 1) 1 else 3
            val heightDp = height / density
            val baseSize = (if (rows == 3) min(15f, heightDp * .095f)
                else min(18f, heightDp * .13f)).coerceAtLeast(10f) * density * fontScale / 100f
            val lineHeight = baseSize * 1.62f
            if (lineMode == 0) {
                val baseline = height / 2f + offsetDp * density + baseSize * .35f
                lines.forEachIndexed { neighborIndex, neighbor ->
                    val neighborBaseline = baseline + (neighborIndex - index) * lineHeight
                    if (neighborIndex != index && neighborBaseline >= 0f && neighborBaseline <= height + baseSize) {
                        drawStatic(c, neighbor.text, width / 2f, neighborBaseline, baseSize * .72f,
                            palette.sub, 140)
                    }
                }
                lyricHitRect.set(0f, 0f, width.toFloat(), height.toFloat())
                drawLineEffect(c, fitText(line.text, baseSize, width - dp(24f)), width / 2f,
                    baseline, baseSize, palette, elapsed, lineDuration, index, line, effect, positionMs)
                postInvalidateDelayed(40L)
                return
            }
            val blockHeight = lineHeight * rows
            val baseTop = height - dp(12f) - blockHeight
            val maxTop = (height - blockHeight - dp(2f)).coerceAtLeast(dp(2f))
            val top = (baseTop + offsetDp * density).coerceIn(dp(2f), maxTop)
            lyricHitRect.set(
                width / 2f - (paint.measureText(fitText(line.text, baseSize, width - dp(24f))) / 2f) - dp(12f),
                top - dp(6f),
                width / 2f + (paint.measureText(fitText(line.text, baseSize, width - dp(24f))) / 2f) + dp(12f),
                top + blockHeight + dp(6f)
            )
            if (rows == 3) {
                val neighborSize = baseSize * .72f
                lines.getOrNull(index - 1)?.let {
                    drawStatic(c, it.text, width / 2f, top + lineHeight * .5f + neighborSize * .35f,
                        neighborSize, palette.sub, 120)
                }
                next?.let {
                    drawStatic(c, it.text, width / 2f, top + lineHeight * 2.5f + neighborSize * .35f,
                        neighborSize, palette.sub, 120)
                }
            }
            val baseline = top + lineHeight * (if (rows == 3) 1.5f else .5f) + baseSize * .35f
            val text = fitText(line.text, baseSize, width - dp(24f))
            drawLineEffect(c, text, width / 2f, baseline, baseSize, palette, elapsed,
                lineDuration, index, line, effect, positionMs)
            postInvalidateDelayed(40L)
        }

        fun drawLineEffect(c: Canvas, text: String, cx: Float, baseline: Float, baseSize: Float,
                           palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long,
                           index: Int, line: LyricLine, effect: Int, positionMs: Long) {
            this.positionMs = positionMs
            if (text.isNotEmpty()) {
                drawAtmosphere(c, palette, cx, baseline, baseSize, text, elapsed)
                when (effect) {
                    EFFECT_TYPEWRITER -> drawTypewriter(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_FADE -> drawFade(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_FLY -> drawFly(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_ROTATE3D -> drawRotate3d(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration, index)
                    EFFECT_NEON -> drawNeon(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_SHOCKWAVE -> drawShockwave(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_BOUNCE -> drawBounce(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_SHINE -> drawShine(c, text, cx, baseline, baseSize, palette, line, lineDuration)
                    EFFECT_GLITCH -> drawGlitch(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_CONVERGE -> drawConverge(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_ELASTIC -> drawElastic(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_SNAKE -> drawSnake(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_RAIN -> drawRain(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_BURST -> drawBurst(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_FLIP -> drawFlip(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    EFFECT_RIPPLE -> drawRipple(c, text, cx, baseline, baseSize, palette, elapsed, lineDuration)
                    else -> drawKaraoke(c, text, cx, baseline, baseSize, palette, line, lineDuration)
                }
            }
            paint.alpha = 255
            paint.clearShadowLayer()
        }

        private fun drawStatic(c: Canvas, raw: String, cx: Float, baseline: Float, size: Float, color: Int,
                               alpha: Int, maxWidth: Float = width - dp(24f), shadow: Int? = null) {
            if (raw.isBlank()) return
            paint.textSize = size
            paint.typeface = android.graphics.Typeface.DEFAULT
            paint.textAlign = Paint.Align.CENTER
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = color
            paint.alpha = alpha.coerceIn(0, 255)
            paint.clearShadowLayer()
            if (shadow != null) paint.setShadowLayer(dp(8f), 0f, 0f, shadow)
            c.drawText(fitText(raw, size, maxWidth), cx, baseline, paint)
            paint.clearShadowLayer()
        }

        private fun withAlpha(color: Int, alpha: Float): Int =
            (color and 0x00FFFFFF) or (alpha.toInt().coerceIn(0, 255) shl 24)

        private fun beatPulse(): Float {
            val beat = pcmClock.beatAtNs
            if (beat == 0L) return 0f
            val age = (pcmClock.nowNs() - beat).coerceAtLeast(0L) / 1_000_000_000f
            return exp(-age * 5.2f).coerceIn(0f, 1f)
        }

        private fun audioEnergy(): Float =
            (pcmClock.rms * 7.0 + pcmClock.peak * .38).coerceIn(0.0, 1.0).toFloat()

        /** 随节拍呼吸的柔光底，让所有歌词动效都有一致的“舞台感”。 */
        private fun drawAtmosphere(c: Canvas, palette: ThemeUi.Palette, cx: Float, baseline: Float,
                                   size: Float, text: String, elapsed: Long) {
            val appear = (elapsed / 220f).coerceIn(0f, 1f)
            if (appear <= 0f) return
            val pulse = beatPulse()
            val energy = audioEnergy()
            paint.textSize = size
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            val total = paint.measureText(text)
            val centerY = baseline - size * .34f
            val radius = max(total * .62f, size * 4.4f) * (1f + pulse * .1f + energy * .05f)
            val glowRect = RectF(cx - radius, centerY - radius * .48f,
                cx + radius, centerY + radius * .48f)
            paint.style = Paint.Style.FILL
            paint.alpha = 255
            paint.color = Color.TRANSPARENT
            paint.clearShadowLayer()
            paint.shader = RadialGradient(cx, centerY, radius,
                withAlpha(palette.accent, (26f + energy * 34f + pulse * 30f) * appear),
                Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawOval(glowRect, paint)
            paint.shader = null

            val half = max(total * .75f, size * 5f) * (.82f + pulse * .13f)
            paint.shader = LinearGradient(cx - half, 0f, cx + half, 0f,
                intArrayOf(Color.TRANSPARENT,
                    withAlpha(palette.accent, (48f + energy * 62f + pulse * 58f) * appear),
                    Color.TRANSPARENT),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            val lineY = baseline + size * .5f
            c.drawRect(cx - half, lineY, cx + half, lineY + dp(1.1f), paint)
            paint.shader = null
        }

        private fun fitText(raw: String, size: Float, maxWidth: Float): String {
            paint.textSize = size
            if (paint.measureText(raw) <= maxWidth) return raw
            return android.text.TextUtils.ellipsize(raw, android.text.TextPaint(paint), maxWidth,
                android.text.TextUtils.TruncateAt.END).toString()
        }

        private inline fun forEachChar(text: String, cx: Float, size: Float,
                                       action: (index: Int, ch: String, left: Float, width: Float) -> Unit) {
            paint.textSize = size
            paint.textAlign = Paint.Align.LEFT
            val total = paint.measureText(text)
            var left = cx - total / 2f
            for (i in text.indices) {
                val ch = text.substring(i, i + 1)
                val width = paint.measureText(ch)
                action(i, ch, left, width)
                left += width
            }
        }

        private fun prepareCharPaint(color: Int, alpha: Int) {
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = color
            paint.alpha = alpha.coerceIn(0, 255)
            paint.clearShadowLayer()
        }

        private fun charTiming(lineDuration: Long, count: Int, share: Float = .62f): Pair<Long, Long> {
            val safeCount = count.coerceAtLeast(1)
            val window = (lineDuration * share).toLong().coerceIn(360L, 1_600L)
            val stagger = (window / (safeCount + 3)).coerceAtLeast(18L)
            val duration = (stagger * 2.4f).toLong().coerceIn(220L, 650L)
            return stagger to duration
        }

        private fun drawCharSpark(c: Canvas, palette: ThemeUi.Palette, x: Float, y: Float, phase: Float, alpha: Float) {
            val oldStyle = paint.style
            val oldWidth = paint.strokeWidth
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.clearShadowLayer()
            for (spark in 0 until 3) {
                val angle = phase + spark * TWO_PI / 3f
                val radius = dp(4f + spark * 2.5f)
                paint.color = withAlpha(palette.accent, (alpha * (70 - spark * 14)).toInt().toFloat())
                c.drawCircle(x + cos(angle) * radius, y + sin(angle) * radius * .65f,
                    dp(1.15f - spark * .18f), paint)
            }
            paint.style = oldStyle
            paint.strokeWidth = oldWidth
        }

        private fun drawTypewriter(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                                   palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val (stagger, duration) = charTiming(lineDuration, text.length, .58f)
            val progress = ((elapsed - duration) / (stagger * text.length).toFloat()).coerceIn(0f, 1f)
            val shown = text.take((text.length * progress).toInt().coerceAtMost(text.length))
            val exit = exitProgress(elapsed, lineDuration)
            val save = c.save()
            c.translate(exit * dp(34f), 0f)
            drawStatic(c, shown, cx, baseline, size, palette.text, 255, shadow = palette.accent)
            paint.textSize = size
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            val width = paint.measureText(shown)
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.clearShadowLayer()
            paint.color = withAlpha(palette.accent, 90f)
            val left = cx + width / 2f + dp(2f)
            c.drawCircle(left + dp(1f), baseline - size * .32f, dp(4f + beatPulse() * 1.6f), paint)
            paint.color = palette.accent
            paint.alpha = if ((pcmClock.nowNs() / 180_000_000) % 2 == 0L) 235 else 80
            c.drawRect(left, baseline - size * .82f, left + dp(1.8f), baseline + size * .18f, paint)
            c.restoreToCount(save)
        }

        private fun drawFade(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                             palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val progress = easeOut((elapsed / (lineDuration * .18f).coerceIn(280f, 900f)).coerceIn(0f, 1f))
            val exit = exitProgress(elapsed, lineDuration)
            val scale = (.82f + .18f * progress) * (1f + beatPulse() * .025f) * (1f - .18f * exit)
            val save = c.save()
            c.scale(scale, scale, cx, baseline)
            drawStatic(c, text, cx, baseline + (1f - progress) * dp(14f), size, palette.text,
                (255 * progress * (1f - exit)).toInt(), shadow = palette.accent)
            if (progress < 1f) drawCharSpark(c, palette, cx, baseline - size * .5f, progress * TWO_PI, 1f - progress)
            c.restoreToCount(save)
        }

        private fun drawFly(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                            palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val (stagger, duration) = charTiming(lineDuration, text.length)
            val exit = exitProgress(elapsed, lineDuration)
            forEachChar(text, cx, size) { index, ch, left, width ->
                val progress = easeOut(((elapsed - index * stagger).toFloat() / duration).coerceIn(0f, 1f))
                if (progress <= 0f) return@forEachChar
                val direction = if (index % 2 == 0) -1f else 1f
                val travel = direction * (1f - progress) * dp(68f) - exit * direction * dp(34f)
                val rotate = direction * (1f - progress) * 34f + exit * direction * 18f
                for (trail in 2 downTo 1) {
                    prepareCharPaint(palette.accent, (58 * progress * (1f - exit) / trail).toInt())
                    paint.setShadowLayer(dp(5f), 0f, 0f, palette.accent)
                    val ghost = c.save()
                    c.translate(left + width / 2f + travel * (1f + trail * .32f), baseline)
                    c.rotate(rotate)
                    c.drawText(ch, -width / 2f, 0f, paint)
                    c.restoreToCount(ghost)
                }
                prepareCharPaint(palette.text, (255 * progress * (1f - exit)).toInt())
                paint.setShadowLayer(dp(7f), 0f, 0f, palette.accent)
                val save = c.save()
                c.translate(left + width / 2f + travel, baseline)
                c.rotate(rotate)
                c.drawText(ch, -width / 2f, 0f, paint)
                c.restoreToCount(save)
                if (progress < .96f && index % 2 == 0) {
                    drawCharSpark(c, palette, left + width / 2f, baseline - size * .48f,
                        index * 1.7f + elapsed * .006f, 1f - progress)
                }
            }
        }

        private fun drawRotate3d(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                                 palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long, index: Int) {
            val centerY = baseline - size * .35f
            val direction = if (index % 2 == 0) 1f else -1f
            val (stagger, duration) = charTiming(lineDuration, text.length, .72f)
            val exit = exitProgress(elapsed, lineDuration)
            forEachChar(text, cx, size) { charIndex, ch, left, width ->
                val progress = easeOut(((elapsed - charIndex * stagger).toFloat() / duration).coerceIn(0f, 1f))
                if (progress <= 0f) return@forEachChar
                val charCx = left + width / 2f
                val angle = (1f - progress) * 118f * direction + exit * 76f * -direction
                camera.save()
                camera.rotateY(angle)
                camera.rotateX((1f - progress) * -18f + exit * 14f)
                camera.getMatrix(cameraMatrix)
                camera.restore()
                cameraMatrix.preTranslate(-charCx, -centerY)
                cameraMatrix.postTranslate(charCx, centerY)
                prepareCharPaint(palette.text, (255 * progress * (1f - exit)).toInt())
                paint.textAlign = Paint.Align.CENTER
                paint.setShadowLayer(dp(8f), 0f, 0f, palette.accent)
                val save = c.save()
                c.concat(cameraMatrix)
                c.drawText(ch, charCx, baseline, paint)
                c.restoreToCount(save)
                if (progress < .98f) {
                    drawCharSpark(c, palette, charCx, centerY, charIndex * 1.3f, (1f - progress) * .75f)
                }
            }
        }

        private fun drawNeon(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                             palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val fade = (elapsed / (lineDuration * .16f).coerceIn(240f, 720f)).coerceIn(0f, 1f)
            val exit = exitProgress(elapsed, lineDuration)
            val beat = beatPulse()
            val pulse = 1f + .018f * sin((pcmClock.nowNs() / 1_000_000_000.0 * 4.2)).toFloat() +
                beat * .052f + audioEnergy() * .018f
            val scaled = size * pulse
            paint.textSize = scaled
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = palette.text
            paint.alpha = (255 * fade * (1f - exit)).toInt()
            paint.setShadowLayer(dp(14f + beat * 6f), 0f, 0f, palette.accent)
            c.drawText(text, cx, baseline, paint)
            paint.setShadowLayer(dp(6f + beat * 3f), 0f, 0f, palette.accent)
            c.drawText(text, cx, baseline, paint)
            paint.clearShadowLayer()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(.9f)
            paint.color = withAlpha(palette.accent, (120 * fade * (1f - exit)).toInt().toFloat())
            c.drawText(text, cx, baseline, paint)
            paint.style = Paint.Style.FILL
            paint.color = palette.accent
            paint.alpha = ((86 + 42 * beat) * fade * (1f - exit)).toInt().coerceIn(0, 255)
            c.drawText(text, cx, baseline, paint)
            paint.style = Paint.Style.FILL
            paint.shader = null
            if (fade < 1f || exit > 0f) {
                drawCharSpark(c, palette, cx, baseline - size * .62f,
                    elapsed * .008f, max(fade * (1f - fade), exit) * .9f)
            }
        }

        private fun drawShockwave(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                                  palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val introMs = (lineDuration * .22f).toLong().coerceIn(420L, 900L)
            val progress = (elapsed / introMs.toFloat()).coerceIn(0f, 1f)
            val exit = exitProgress(elapsed, lineDuration)
            val eased = easeOut(progress)
            paint.textSize = size * (1.42f - .42f * eased)
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = palette.text
            paint.alpha = (255 * eased * (1f - exit)).toInt()
            paint.setShadowLayer(dp(9f), 0f, 0f, palette.accent)
            if (progress < .62f) {
                paint.color = Color.rgb(255, 72, 104)
                paint.alpha = ((1f - progress / .62f) * 80 * (1f - exit)).toInt()
                c.drawText(text, cx - dp(3f), baseline, paint)
                paint.color = Color.rgb(68, 220, 255)
                c.drawText(text, cx + dp(3f) + exit * dp(5f), baseline, paint)
            }
            paint.color = palette.text
            paint.alpha = (255 * eased * (1f - exit)).toInt()
            c.drawText(text, cx, baseline, paint)
            paint.clearShadowLayer()
            if (progress < 1f) {
                paint.textSize = size
                paint.style = Paint.Style.STROKE
                val base = paint.measureText(text) * .5f
                for (ring in 0 until 3) {
                    val ringProgress = ((progress - ring * .12f) / (1f - ring * .12f)).coerceIn(0f, 1f)
                    if (ringProgress <= 0f) continue
                    val radius = base + ringProgress * dp(110f + ring * 42f)
                    paint.strokeWidth = dp(1.8f - ring * .42f)
                    paint.color = palette.accent
                    paint.alpha = ((1f - ringProgress) * (110 - ring * 22) * (1f - exit)).toInt().coerceAtLeast(0)
                    c.drawCircle(cx, baseline - size * .35f, radius, paint)
                }
                val burstCount = 10
                paint.strokeWidth = dp(1.1f)
                paint.color = palette.accent
                paint.alpha = ((1f - progress) * 90 * (1f - exit)).toInt()
                for (spark in 0 until burstCount) {
                    val angle = (spark / burstCount.toFloat()) * TWO_PI + progress * .5f
                    val inner = base + progress * dp(24f)
                    val outer = inner + progress * dp(28f + (spark % 3) * 12f)
                    c.drawLine(cx + cos(angle) * inner, baseline - size * .35f + sin(angle) * inner * .5f,
                        cx + cos(angle) * outer, baseline - size * .35f + sin(angle) * outer * .5f, paint)
                }
                if (exit > 0f) {
                    paint.color = palette.accent
                    paint.alpha = (exit * 120).toInt()
                    c.drawCircle(cx, baseline - size * .35f, base + exit * dp(180f), paint)
                }
                paint.style = Paint.Style.FILL
            }
        }

        private fun drawBounce(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                               palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val (stagger, duration) = charTiming(lineDuration, text.length, .68f)
            val exit = exitProgress(elapsed, lineDuration)
            forEachChar(text, cx, size) { index, ch, left, width ->
                val progress = ((elapsed - index * stagger).toFloat() / duration).coerceIn(0f, 1f)
                if (progress <= 0f) return@forEachChar
                val lift = -abs(sin(progress * PI.toFloat() * 1.2f)) * (1f - progress) * dp(28f) +
                    exit * sin(index * 1.47f) * dp(18f)
                val squash = 1f + .14f * sin(progress * PI.toFloat()) * (1f - progress)
                prepareCharPaint(palette.text, (255 * min(1f, progress * 3f) * (1f - exit)).toInt())
                paint.setShadowLayer(dp(7f), 0f, 0f, palette.accent)
                val save = c.save()
                c.scale((1f / squash) * (1f - .25f * exit), squash * (1f - .25f * exit),
                    left + width / 2f, baseline)
                c.drawText(ch, left, baseline + lift, paint)
                c.restoreToCount(save)
                if (progress < .9f) drawCharSpark(c, palette, left + width / 2f,
                    baseline + size * .22f, index * 1.9f, (1f - progress) * .65f)
            }
        }

        private fun drawShine(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                              palette: ThemeUi.Palette, line: LyricLine, lineDuration: Long) {
            drawStatic(c, text, cx, baseline, size, palette.text, 235, shadow = palette.accent)
            paint.textSize = size
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            val total = paint.measureText(text)
            val cycleMs = lineDuration.coerceIn(1_200L, 4_200L)
            val cycle = (positionMs - line.timeMs).mod(cycleMs)
            val band = cx - total / 2f - dp(46f) + (cycle.toFloat() / cycleMs) * (total + dp(92f))
            val save = c.save()
            c.clipRect(band - dp(26f), baseline - size * 1.25f, band + dp(26f), baseline + size * .35f)
            paint.style = Paint.Style.FILL
            paint.alpha = 255
            paint.clearShadowLayer()
            paint.shader = LinearGradient(band - dp(28f), 0f, band + dp(28f), 0f,
                intArrayOf(Color.TRANSPARENT, withAlpha(palette.accent, 120f),
                    0xF2FFFFFF.toInt(), withAlpha(palette.accent, 120f), Color.TRANSPARENT),
                floatArrayOf(0f, .22f, .5f, .78f, 1f), Shader.TileMode.CLAMP)
            c.drawText(text, cx, baseline, paint)
            paint.shader = null
            paint.color = withAlpha(palette.accent, 150f)
            c.drawCircle(band - dp(16f), baseline - size * .55f, dp(1.6f), paint)
            c.drawCircle(band + dp(20f), baseline - size * .08f, dp(1.1f), paint)
            drawCharSpark(c, palette, band, baseline - size * .46f, cycle * .01f, .55f)
            c.restoreToCount(save)
            paint.alpha = 255
        }

        private fun drawGlitch(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                               palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val enter = (elapsed / (lineDuration * .18f).coerceIn(260f, 720f)).coerceIn(0f, 1f)
            val exit = exitProgress(elapsed, lineDuration)
            val frame = pcmClock.nowNs() / (55_000_000L - (audioEnergy() * 18_000L).toLong())
            val jitter = ((frame * 37) % 7).toFloat() * .5f
            val save0 = c.save()
            c.translate((1f - enter) * jitter * dp(4f) + exit * jitter * dp(3f), 0f)
            drawStatic(c, text, cx, baseline, size, palette.text,
                (245 * enter * (1f - exit)).toInt(), shadow = palette.accent)
            paint.textSize = size
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.clearShadowLayer()
            paint.color = Color.rgb(255, 64, 96)
            paint.alpha = ((72 + (frame % 5) * 8) * enter * (1f - exit)).toInt().coerceIn(0, 120)
            c.drawText(text, cx - dp(1.5f) - dp(jitter), baseline + dp(.8f), paint)
            paint.color = Color.rgb(64, 210, 255)
            paint.alpha = ((68 + (frame % 4) * 9) * enter * (1f - exit)).toInt().coerceIn(0, 120)
            c.drawText(text, cx + dp(1.5f) + dp(jitter), baseline - dp(.8f), paint)
            for (slice in 0 until 3) {
                if ((frame + slice) % 7L != 0L) continue
                val sliceTop = baseline - size * (.22f + slice * .18f)
                val sliceOffset = ((frame * 13 + slice * 17) % 9 - 4) * dp(.8f)
                val save = c.save()
                c.clipRect(cx - width / 2f, sliceTop, cx + width / 2f, sliceTop + size * .32f)
                paint.color = if (slice % 2 == 0) Color.WHITE else palette.accent
                paint.alpha = (205 * (1f - exit)).toInt()
                c.drawText(text, cx + sliceOffset, baseline, paint)
                c.restoreToCount(save)
            }
            c.restoreToCount(save0)
            if (frame % 4L == 0L) {
                paint.color = withAlpha(palette.accent, 55f * (1f - exit))
                val scanY = baseline - size * (((frame * 11) % 17) / 17f)
                c.drawRect(cx - width / 2f, scanY, cx + width / 2f, scanY + dp(1f), paint)
            }
        }

        private fun drawConverge(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                                 palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val (stagger, duration) = charTiming(lineDuration, text.length, .7f)
            val exit = exitProgress(elapsed, lineDuration)
            forEachChar(text, cx, size) { index, ch, left, width ->
                val progress = easeOut(((elapsed - index * stagger).toFloat() / duration).coerceIn(0f, 1f))
                if (progress <= 0f) return@forEachChar
                val angle = index * 2.399f
                val distance = (1f - progress) * dp(72f) + exit * dp(96f)
                for (trail in 3 downTo 1) {
                    prepareCharPaint(palette.accent, (48 * progress * (1f - exit) / trail).toInt())
                    c.drawText(ch, left + cos(angle) * distance * (1f + trail * .25f),
                        baseline + sin(angle) * distance * .6f * (1f + trail * .25f), paint)
                }
                prepareCharPaint(palette.text, (255 * progress * (1f - exit)).toInt())
                paint.setShadowLayer(dp(8f), 0f, 0f, palette.accent)
                c.drawText(ch, left + cos(angle) * distance, baseline + sin(angle) * distance * .6f, paint)
                drawCharSpark(c, palette, left + width / 2f, baseline - size * .45f,
                    angle + progress * TWO_PI, (1f - progress) * .8f)
            }
        }

        private fun drawElastic(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                                palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val introMs = (lineDuration * .24f).coerceIn(420f, 900f)
            val progress = (elapsed / introMs).coerceIn(0f, 1f)
            val exit = exitProgress(elapsed, lineDuration)
            val scale = if (progress >= 1f) 1f else elasticOut(progress)
            if (progress < .85f) {
                paint.style = Paint.Style.STROKE
                paint.shader = null
                paint.strokeWidth = dp(1.4f)
                paint.color = palette.accent
                paint.alpha = ((1f - progress / .85f) * 110).toInt()
                paint.clearShadowLayer()
                c.drawCircle(cx, baseline - size * .35f, size * (1.4f + progress * 2.6f), paint)
                paint.style = Paint.Style.FILL
            }
            paint.textSize = size * scale
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            paint.style = Paint.Style.FILL
            paint.color = palette.text
            paint.alpha = (255 * (1f - exit)).toInt()
            paint.setShadowLayer(dp(10f), 0f, 0f, palette.accent)
            val save = c.save()
            c.scale(scale * (1f - .35f * exit), scale * (1f - .35f * exit), cx, baseline - size * .35f)
            c.translate(exit * dp(42f), 0f)
            c.drawText(text, cx, baseline, paint)
            c.restoreToCount(save)
            if (exit > 0f) drawCharSpark(c, palette, cx, baseline - size * .45f, exit * TWO_PI, exit)
        }

        private fun drawKaraoke(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                                palette: ThemeUi.Palette, line: LyricLine, lineDuration: Long) {
            drawStatic(c, text, cx, baseline, size, palette.sub, 230)
            val progress = ((positionMs - line.timeMs).toFloat() / lineDuration).coerceIn(0f, 1f)
            if (progress <= 0f) return
            paint.textSize = size
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.CENTER
            val total = paint.measureText(text)
            val left = cx - total / 2f
            val save = c.save()
            c.clipRect(left, baseline - size * 1.15f, left + total * progress, baseline + size * .35f)
            paint.style = Paint.Style.FILL
            paint.alpha = 255
            paint.clearShadowLayer()
            paint.shader = LinearGradient(left, 0f, left + total, 0f,
                intArrayOf(palette.accent, withAlpha(palette.text, 235f), palette.accent),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            c.drawText(text, cx, baseline, paint)
            paint.shader = null
            c.restoreToCount(save)
            val edge = left + total * progress
            paint.color = withAlpha(palette.accent, 150f)
            paint.alpha = 255
            paint.setShadowLayer(dp(8f), 0f, 0f, palette.accent)
            c.drawRect(edge - dp(1f), baseline - size * .9f, edge + dp(1f), baseline + size * .25f, paint)
            paint.clearShadowLayer()
            paint.color = withAlpha(palette.accent, 72f)
            c.drawRect(left, baseline + size * .5f, edge, baseline + size * .58f, paint)
        }

        private fun exitProgress(elapsed: Long, lineDuration: Long): Float {
            val tail = min(420L, (lineDuration / 3).coerceAtLeast(180L))
            return ((elapsed - (lineDuration - tail)).toFloat() / tail).coerceIn(0f, 1f)
        }

        private fun drawSnake(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                              palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val (stagger, charDuration) = charTiming(lineDuration, text.length, .74f)
            val headIndex = text.indices.lastOrNull {
                ((elapsed - it * stagger).toFloat() / charDuration).coerceIn(0f, 1f) > 0f
            } ?: return
            forEachChar(text, cx, size) { index, ch, left, width ->
                val appear = easeOut(((elapsed - index * stagger).toFloat() / charDuration).coerceIn(0f, 1f))
                if (appear <= 0f) return@forEachChar
                val exit = exitProgress(elapsed, lineDuration)
                val wave = sin(index * .78f + elapsed * .006f) * size * .42f
                val x = left - (1f - appear) * dp(46f) + exit * dp(78f)
                val y = baseline + (1f - appear) * wave + exit * sin(index * 1.31f) * dp(18f)
                val alpha = (255f * appear * (1f - exit)).toInt().coerceIn(0, 255)
                if (alpha <= 0) return@forEachChar
                val scale = (.72f + .28f * appear) * (1f - .34f * exit)
                prepareCharPaint(palette.text, alpha)
                paint.setShadowLayer(dp(7f), 0f, 0f, palette.accent)
                val save = c.save()
                c.scale(scale, scale, x + width / 2f, y)
                c.drawText(ch, x, y, paint)
                c.restoreToCount(save)
                if (index == headIndex) {
                    val headX = x + width + dp(2f)
                    val headY = y - size * .3f
                    paint.style = Paint.Style.FILL
                    paint.shader = null
                    paint.clearShadowLayer()
                    paint.color = withAlpha(palette.accent, (190f * (1f - exit)).toInt().toFloat())
                    c.drawCircle(headX, headY, dp(2.8f), paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = dp(1.1f)
                    paint.color = withAlpha(palette.accent, (90f * (1f - exit)).toInt().toFloat())
                    c.drawCircle(headX, headY, dp(5.4f), paint)
                    paint.style = Paint.Style.FILL
                }
            }
        }

        private fun drawRain(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                             palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            forEachChar(text, cx, size) { index, ch, left, width ->
                val appear = easeOut(((elapsed - index * 26L) / 380f).coerceIn(0f, 1f))
                if (appear <= 0f) return@forEachChar
                val exit = exitProgress(elapsed, lineDuration)
                val y = baseline - (1f - appear) * size * 2.2f + exit * size * 2.4f
                val alpha = (255f * appear * (1f - exit)).toInt().coerceIn(0, 255)
                if (alpha <= 0) return@forEachChar
                prepareCharPaint(palette.text, alpha)
                paint.setShadowLayer(dp(7f), 0f, 0f, palette.accent)
                if (appear < .96f) {
                    paint.style = Paint.Style.STROKE
                    paint.shader = null
                    paint.strokeWidth = dp(1f)
                    paint.color = withAlpha(palette.accent, (70f * appear * (1f - exit)).toInt().toFloat())
                    c.drawLine(left + width / 2f, y - size * 1.1f, left + width / 2f, y - size * .1f, paint)
                    paint.style = Paint.Style.FILL
                    prepareCharPaint(palette.text, alpha)
                }
                c.drawText(ch, left, y, paint)
                if (appear > .82f && exit <= 0f) {
                    val splash = (appear - .82f) / .18f
                    paint.style = Paint.Style.STROKE
                    paint.shader = null
                    paint.clearShadowLayer()
                    paint.strokeWidth = dp(1f)
                    paint.color = withAlpha(palette.accent, ((1f - splash) * 80f).toInt().toFloat())
                    val centerX = left + width / 2f
                    c.drawOval(centerX - size * (.25f + splash * .5f), baseline + size * .28f,
                        centerX + size * (.25f + splash * .5f), baseline + size * .44f, paint)
                    paint.style = Paint.Style.FILL
                }
            }
        }

        private fun drawBurst(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                              palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            forEachChar(text, cx, size) { index, ch, left, width ->
                val appear = easeOut(((elapsed - index * 24L) / 420f).coerceIn(0f, 1f))
                if (appear <= 0f) return@forEachChar
                val exit = exitProgress(elapsed, lineDuration)
                val angle = index * 2.399f
                val distance = (1f - appear) * dp(54f) + exit * dp(92f)
                val x = left + cos(angle) * distance
                val y = baseline + sin(angle) * distance * .56f
                val alpha = (255f * appear * (1f - exit)).toInt().coerceIn(0, 255)
                if (alpha <= 0) return@forEachChar
                prepareCharPaint(palette.text, alpha)
                paint.setShadowLayer(dp(8f), 0f, 0f, palette.accent)
                paint.textAlign = Paint.Align.LEFT
                val rotate = (1f - appear) * -34f + exit * 46f
                val save = c.save()
                c.translate(x + width / 2f, y)
                c.rotate(rotate)
                c.drawText(ch, -width / 2f, 0f, paint)
                c.restoreToCount(save)
                paint.style = Paint.Style.FILL
                paint.shader = null
                paint.clearShadowLayer()
                for (spark in 1..2) {
                    paint.color = withAlpha(palette.accent, (68f * appear * (1f - exit) / spark).toInt().toFloat())
                    c.drawCircle(x + width / 2f - cos(angle) * dp(5f + spark * 4f),
                        y - sin(angle) * dp(3f + spark * 2f), dp(1.2f), paint)
                }
            }
        }

        private fun drawFlip(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                             palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            val centerY = baseline - size * .35f
            forEachChar(text, cx, size) { index, ch, left, width ->
                val appear = easeOut(((elapsed - index * 30L) / 460f).coerceIn(0f, 1f))
                if (appear <= 0f) return@forEachChar
                val exit = exitProgress(elapsed, lineDuration)
                val alpha = (255f * appear * (1f - exit)).toInt().coerceIn(0, 255)
                if (alpha <= 0) return@forEachChar
                val charCx = left + width / 2f
                val angle = (1f - appear) * -90f + exit * 90f
                camera.save()
                camera.rotateX(angle)
                camera.rotateY((if (index % 2 == 0) 1f else -1f) * (1f - appear) * 10f)
                camera.getMatrix(cameraMatrix)
                camera.restore()
                cameraMatrix.preTranslate(-charCx, -centerY)
                cameraMatrix.postTranslate(charCx, centerY)
                prepareCharPaint(palette.text, alpha)
                paint.textAlign = Paint.Align.CENTER
                paint.setShadowLayer(dp(8f), 0f, 0f, palette.accent)
                val save = c.save()
                c.concat(cameraMatrix)
                c.drawText(ch, charCx, baseline, paint)
                c.restoreToCount(save)
            }
        }

        private fun drawRipple(c: Canvas, text: String, cx: Float, baseline: Float, size: Float,
                               palette: ThemeUi.Palette, elapsed: Long, lineDuration: Long) {
            forEachChar(text, cx, size) { index, ch, left, width ->
                val appear = easeOut(((elapsed - index * 24L) / 420f).coerceIn(0f, 1f))
                if (appear <= 0f) return@forEachChar
                val exit = exitProgress(elapsed, lineDuration)
                val alpha = (255f * appear * (1f - exit)).toInt().coerceIn(0, 255)
                if (alpha <= 0) return@forEachChar
                val charCx = left + width / 2f
                val charCy = baseline - size * .32f
                paint.style = Paint.Style.STROKE
                paint.shader = null
                paint.clearShadowLayer()
                paint.strokeWidth = dp(1f)
                paint.color = withAlpha(palette.accent, ((1f - appear) * 95f).toInt().toFloat())
                c.drawCircle(charCx, charCy, size * (.25f + appear * 1.15f), paint)
                paint.color = withAlpha(palette.accent, ((1f - exit) * 72f).toInt().toFloat())
                c.drawCircle(charCx, charCy, size * (.4f + exit * 1.5f), paint)
                paint.style = Paint.Style.FILL
                val scale = (.2f + .8f * appear) * (1f - .55f * exit)
                prepareCharPaint(palette.text, alpha)
                paint.textAlign = Paint.Align.LEFT
                paint.setShadowLayer(dp(7f), 0f, 0f, palette.accent)
                val save = c.save()
                c.scale(scale, scale, charCx, charCy)
                c.drawText(ch, left, baseline, paint)
                c.restoreToCount(save)
            }
        }

        private fun easeOut(value: Float): Float = 1f - (1f - value) * (1f - value)

        private fun elasticOut(value: Float): Float {
            if (value <= 0f) return 0f
            if (value >= 1f) return 1f
            val c = (2f * PI.toFloat()) / 3f
            return (2f.pow(-10f * value) * sin((value * 10f - .75f) * c) + 1f)
        }

        private companion object {
            const val EFFECT_TYPEWRITER = 0
            const val EFFECT_FADE = 1
            const val EFFECT_FLY = 2
            const val EFFECT_ROTATE3D = 3
            const val EFFECT_NEON = 4
            const val EFFECT_SHOCKWAVE = 5
            const val EFFECT_BOUNCE = 6
            const val EFFECT_SHINE = 7
            const val EFFECT_GLITCH = 8
            const val EFFECT_CONVERGE = 9
            const val EFFECT_ELASTIC = 10
            const val EFFECT_KARAOKE = 11
            const val EFFECT_SNAKE = 12
            const val EFFECT_RAIN = 13
            const val EFFECT_BURST = 14
            const val EFFECT_FLIP = 15
            const val EFFECT_RIPPLE = 16
            const val EFFECT_COUNT = 17
            const val TWO_PI = 6.2831855f
        }
    }
}
