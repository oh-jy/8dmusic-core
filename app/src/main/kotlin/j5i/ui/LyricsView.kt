package j5i.spatial8d.ui

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.RenderEffect
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import j5i.spatial8d.audio.LyricsResult
import kotlin.math.abs

internal data class LyricEffectTiming(val elapsedMs: Long, val durationMs: Long)

internal fun lyricEffectTiming(startMs: Long, endMs: Long?, positionMs: Long, restartMs: Long): LyricEffectTiming {
    val origin = maxOf(startMs, restartMs)
    val elapsed = (positionMs - origin).coerceAtLeast(0L)
    val duration = if (endMs != null && endMs > origin) (endMs - origin).coerceAtLeast(600L)
        else maxOf(5_000L, elapsed + 1_000L)
    return LyricEffectTiming(elapsed, duration)
}

internal fun lyricRowVisible(index: Int, centerIndex: Int, mode: Int): Boolean =
    mode == 0 || abs(index - centerIndex.coerceAtLeast(0)) <= if (mode == 3) 1 else 0

internal enum class LyricsImageTransition { FADE, SLIDE, ZOOM, SCATTER, GATHER, IRIS, RIPPLE }

internal fun nextLyricsImageTransition(): LyricsImageTransition =
    LyricsImageTransition.entries[kotlin.random.Random.nextInt(LyricsImageTransition.entries.size)]

/**
 * 可嵌入空间曲线同尺寸面板的歌词视图。进度单位是毫秒，主线程周期性调用 setPosition。
 * 用户拖动时预览居中歌词时间，点击时间跳播；停止操作三秒后继续跟随人声。
 */
class LyricsView(context: Context) : FrameLayout(context) {
    var onSearch: ((String) -> Unit)? = null
    var onManual: (() -> Unit)? = null
    var onSeek: ((Long) -> Unit)? = null
    var onExpand: (() -> Unit)? = null

    var dark = true
        set(value) {
            if (field == value) return
            field = value
            applyColors()
            secondary?.dark = value
        }
    var transparentBackground = false
        set(value) {
            if (field == value) return
            field = value
            applyColors()
            secondary?.transparentBackground = value
        }
    var fullScreen = false
        set(value) {
            if (field == value) return
            field = value
            invalidateOutline()
            applyTextSize()
            secondary?.fullScreen = value
            resetPreview()
            applyColors()
        }
    var backgroundAlpha = 100
        set(value) {
            val next = value.coerceIn(0, 100)
            if (field == next) return
            field = next
            applyColors()
            secondary?.backgroundAlpha = next
        }
    var backgroundBlur = 28f
        set(value) {
            val next = value.coerceIn(0f, 28f)
            if (field == next) return
            field = next
            applyColors()
            secondary?.backgroundBlur = next
        }
    var topSafe = 0
        set(value) { field = value; applySafePadding(); secondary?.topSafe = value }
    var bottomSafe = 0
        set(value) { field = value; applySafePadding(); secondary?.bottomSafe = value }
    var safeTop = 0
        set(value) { field = value; applySafePadding(); secondary?.safeTop = value }
    var safeBottom = 0
        set(value) { field = value; applySafePadding(); secondary?.safeBottom = value }
    var enforceSafeArea = false
        set(value) { field = value; applySafePadding(); secondary?.enforceSafeArea = value }
    var seekEnabled = true
        set(value) {
            field = value
            secondary?.seekEnabled = value
            if (!value) resetPreview()
        }

    private val palette get() = ThemeUi.palette(dark)
    private val artwork = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
    }
    private val artworkTransitionView = ArtworkTransitionView(context).apply {
        visibility = INVISIBLE
    }
    private var artworkTransitionAnimator: ValueAnimator? = null
    private var pendingArtwork: Bitmap? = null
    private var artworkTransitionRunning = false
    private val glass = object : android.view.View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val p = palette
            val alpha = (255L * backgroundAlpha / 100L).toInt()
            fillPaint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                intArrayOf(ColorUtils.setAlphaComponent(p.surface, (132L * alpha / 255L).toInt()),
                    ColorUtils.setAlphaComponent(p.surface, (60L * alpha / 255L).toInt()),
                    ColorUtils.setAlphaComponent(p.surface, (112L * alpha / 255L).toInt())),
                floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillPaint)
            fillPaint.shader = null
        }
    }
    private var lyricEffect = 0
    private var lyricLines = 3
    private var lyricFontSize = 100
    private var effectRestartMs = 0L
    private var effectRenderer: VisualizerView.LyricOverlay? = null
    internal var visualClock = PcmVisualClock()
        set(value) {
            if (field === value) return
            field = value
            effectRenderer = null
            secondary?.visualClock = value
        }

    fun setArtwork(bitmap: Bitmap?) {
        if (artworkTransitionAnimator != null) cancelArtworkTransition(commit = true)
        val previous = (artwork.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        if (previous?.sameAs(bitmap) == true) {
            applyArtworkEffects()
            secondary?.setArtwork(bitmap)
            return
        }
        artworkTransitionRunning = false
        if (previous != null && bitmap != null && isAttachedToWindow && isShown && width > 0 && height > 0) {
            artworkTransitionRunning = true
            pendingArtwork = bitmap
            transitionArtwork(previous, bitmap, nextLyricsImageTransition())
        } else {
            artwork.setImageBitmap(bitmap)
            artwork.visibility = VISIBLE
            artworkTransitionView.clear()
            artwork.alpha = backgroundAlpha / 100f
        }
        applyArtworkEffects()
        secondary?.setArtwork(bitmap)
    }

    private fun transitionArtwork(
        from: Bitmap, to: Bitmap, transition: LyricsImageTransition
    ) {
        artwork.alpha = 0f
        artworkTransitionView.start(from, to, transition, palette.accent)
        applyArtworkEffects()
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { artworkTransitionView.progress = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (artworkTransitionAnimator !== animation) return
                    artworkTransitionAnimator = null
                    pendingArtwork = null
                    artworkTransitionRunning = false
                    artwork.setImageBitmap(to)
                    artwork.alpha = backgroundAlpha / 100f
                    artworkTransitionView.clear()
                    applyArtworkEffects()
                }
            })
        }
        artworkTransitionAnimator = animator
        animator.start()
    }

    private fun cancelArtworkTransition(commit: Boolean) {
        val animator = artworkTransitionAnimator
        artworkTransitionAnimator = null
        animator?.cancel()
        val pending = pendingArtwork
        pendingArtwork = null
        artworkTransitionRunning = false
        artworkTransitionView.clear()
        if (commit && pending != null) artwork.setImageBitmap(pending)
        artwork.alpha = backgroundAlpha / 100f
        applyArtworkEffects()
    }

    private fun applyArtworkEffects() {
        val alpha = backgroundAlpha / 100f
        if (!artworkTransitionRunning) artwork.alpha = alpha
        artworkTransitionView.alpha = alpha
        artworkTransitionView.accent = palette.accent
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val effect = if (backgroundBlur > 0f)
                RenderEffect.createBlurEffect(backgroundBlur, backgroundBlur, Shader.TileMode.CLAMP)
            else null
            artwork.setRenderEffect(effect)
            artworkTransitionView.setRenderEffect(effect)
        }
        glass.invalidate()
    }

    fun applyVisualStyle(lines: Int, effect: Int, fontSize: Int) {
        if (lyricLines == lines && lyricEffect == effect && lyricFontSize == fontSize) return
        lyricLines = lines
        lyricEffect = effect.coerceIn(0, 16)
        lyricFontSize = fontSize.coerceIn(50, 200)
        effectRestartMs = focusPositionMs
        applyTextSize()
        applyColors()
        updateFocus()
        secondary?.applyVisualStyle(lines, effect, fontSize)
    }
    private val fontPreferences = context.getSharedPreferences("spatial8d", Context.MODE_PRIVATE)
    private var fontScale = fontPreferences.getFloat("lyrics_font_scale", 0.82f).coerceIn(0.65f, 1.35f)
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
    }
    private fun t(key: String) = AppLanguage.text(context, key)
    private val rows = mutableListOf<TextView>()
    private var secondary: LyricsView? = null
    private var lyrics: LyricsResult? = null
    private var positionMs = 0L
    private var focusPositionMs = 0L
    private var focusAnimator: ValueAnimator? = null
    private var activeIndex = -2
    private var touching = false
    private var liveCaption = ""
    private var previewIndex = -1
    private var browsing = false
    private var touchStartY = 0f
    private var doubleTapped = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val scaleGesture = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            fontScale = (fontScale * detector.scaleFactor).coerceIn(0.65f, 1.35f)
            fontPreferences.edit().putFloat("lyrics_font_scale", fontScale).apply()
            applyTextSize()
            return true
        }
    })
    private val resumeFollowing = Runnable {
        resetPreview()
        if (!touching) scrollToLine(activeIndex)
    }
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onDoubleTap(e: MotionEvent): Boolean {
            doubleTapped = true
            post { onExpand?.invoke() }
            return true
        }
    })
    private val scroller = object : ScrollView(context) {
        override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
            super.onScrollChanged(left, top, oldLeft, oldTop)
            if (browsing) {
                updatePreview()
                if (!touching) scheduleFollowing()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            scaleGesture.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true
                    doubleTapped = false
                    touchStartY = event.y
                    this@LyricsView.removeCallbacks(resumeFollowing)
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (seekEnabled && liveCaption.isEmpty() && rows.isNotEmpty() &&
                        abs(event.y - touchStartY) > touchSlop) {
                        browsing = true
                        updatePreview()
                    }
                }
            }
            gestures.onTouchEvent(event)
            val handled = if (doubleTapped) {
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
                true
            } else super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL || doubleTapped) {
                touching = false
                parent?.requestDisallowInterceptTouchEvent(false)
                scheduleFollowing()
            }
            return handled
        }
    }.apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        clipToPadding = false
        addView(content, ViewGroup.LayoutParams(-1, -2))
    }
    private val timeLabel = TextView(context).apply {
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(16f), 0, dp(16f), 0)
        minWidth = dp(80f)
        visibility = GONE
        setOnClickListener {
            lyrics?.lines?.getOrNull(previewIndex)?.timeMs?.let { target ->
                if (seekEnabled) {
                    resetPreview()
                    onSeek?.invoke(target)
                }
            }
        }
    }

    init {
        contentDescription = t("lyrics.gestures")
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val maxRadius = minOf(view.width, view.height) / 2f
                val radius = if (fullScreen) 0f else
                    minOf(ThemeUi.dp(view.context, ThemeUi.CARD_RADIUS).toFloat(), maxRadius)
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroller) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (!enforceSafeArea) {
                if (topSafe == 0) topSafe = bars.top
                if (bottomSafe == 0) bottomSafe = bars.bottom
            }
            insets
        }
        addView(artwork, LayoutParams(-1, -1))
        addView(artworkTransitionView, LayoutParams(-1, -1))
        addView(glass, LayoutParams(-1, -1))
        addView(scroller, LayoutParams(-1, -1))
        addView(timeLabel, LayoutParams(-2, dp(48f), Gravity.CENTER_VERTICAL or Gravity.END).apply {
            rightMargin = dp(8f)
        })
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePadding()
            if (!browsing && !touching) scrollToLine(activeIndex, false)
        }
        setLyrics(null)
        applyColors()
    }

    /** null 表示暂无歌词；instrumental 和无时间轴文本不会伪造逐行高亮。 */
    fun setLyrics(value: LyricsResult?) {
        liveCaption = ""
        lyrics = value
        if (positionMs < 0) positionMs = 0
        focusAnimator?.cancel()
        focusPositionMs = positionMs
        activeIndex = -2
        effectRestartMs = 0L
        resetPreview()
        content.removeAllViews()
        rows.clear()
        when {
            value == null -> message(t("no.lyrics"))
            value.instrumental -> message(t("instrumental"), allowCorrection = true)
            value.synchronized -> value.lines.forEachIndexed { index, line ->
                val row = EffectLyricText(context).apply {
                    text = line.text
                    textSize = baseTextSize()
                    gravity = Gravity.CENTER
                    maxLines = 3
                    setPadding(dp(20f), dp(4f), dp(20f), dp(4f))
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                    setOnLongClickListener {
                        onManual?.invoke()
                        true
                    }
                    drawEffect = { canvas -> drawLineEffect(this, canvas, index) }
                }
                rows += row
                content.addView(row)
            }
            value.plainLyrics.isNotBlank() -> message(value.plainLyrics, allowCorrection = true)
            else -> message(t("song.no.lyrics"))
        }
        updatePadding()
        setPosition(positionMs, true)
        content.post {
            updatePadding()
            scrollToLine(activeIndex, false)
        }
    }

    private fun baseTextSize() = 15f * fontScale * lyricFontSize / 100f

    private fun applyTextSize() {
        rows.forEach { it.textSize = baseTextSize() }
        secondary?.applyTextSize()
        content.requestLayout()
    }

    fun setDualLyrics(left: LyricsResult?, right: LyricsResult?, leftEdit: () -> Unit, rightEdit: () -> Unit) {
        onManual = leftEdit
        setLyrics(left)
        val other = secondary ?: LyricsView(context).also {
            it.clipToOutline = false
            secondary = it
            addView(it, LayoutParams(0, -1, Gravity.END))
        }
        other.dark = dark
        other.visualClock = visualClock
        other.transparentBackground = transparentBackground
        other.fullScreen = fullScreen
        other.safeTop = safeTop
        other.safeBottom = safeBottom
        other.enforceSafeArea = enforceSafeArea
        other.backgroundAlpha = backgroundAlpha
        other.backgroundBlur = backgroundBlur
        other.topSafe = topSafe
        other.bottomSafe = bottomSafe
        other.seekEnabled = seekEnabled
        other.applyVisualStyle(lyricLines, lyricEffect, lyricFontSize)
        other.setArtwork(artwork.drawable?.let { (it as? android.graphics.drawable.BitmapDrawable)?.bitmap })
        other.onManual = rightEdit
        other.onSeek = { onSeek?.invoke(it) }
        other.onExpand = { onExpand?.invoke() }
        other.setLyrics(right)
        other.setPosition(positionMs, true)
        updateColumns(width)
    }

    fun clearDualLyrics() {
        secondary?.let { removeView(it) }
        secondary = null
        scroller.layoutParams = (scroller.layoutParams as LayoutParams).apply { width = -1 }
        timeLabel.layoutParams = (timeLabel.layoutParams as LayoutParams).apply { rightMargin = dp(8f) }
    }

    private fun updateColumns(width: Int) {
        if (secondary == null || width <= 0) return
        scroller.layoutParams = (scroller.layoutParams as LayoutParams).apply { this.width = width / 2 }
        secondary?.layoutParams = (secondary?.layoutParams as LayoutParams).apply { this.width = width - width / 2 }
        timeLabel.layoutParams = (timeLabel.layoutParams as LayoutParams).apply { rightMargin = width - width / 2 + dp(8f) }
    }

    /** Shows the current FM transcript using the same centered, highlighted lyric row. */
    fun setLiveCaption(text: String) {
        if (liveCaption == text) return
        if (text.isBlank()) {
            setLyrics(null)
        } else {
            setLyrics(LyricsResult("FM", "", listOf(j5i.spatial8d.audio.LyricLine(0, text))))
        }
        liveCaption = text
    }

    /** 外部播放器仍是唯一进度来源；force 仅用于切歌或用户返回当前行。 */
    fun setPosition(positionMs: Long, force: Boolean = false) {
        secondary?.setPosition(positionMs, force)
        val previous = this.positionMs
        this.positionMs = positionMs.coerceAtLeast(0)
        val lines = lyrics?.lines ?: return
        val index = lines.indexOfLast { it.timeMs <= this.positionMs }
        val lineChanged = index != activeIndex
        if (lineChanged) {
            activeIndex = index
            effectRestartMs = 0L
            applyColors()
        }
        focusAnimator?.cancel()
        if (!force && !lineChanged && this.positionMs > previous && this.positionMs - previous <= 500) {
            focusAnimator = ValueAnimator.ofFloat(focusPositionMs.toFloat(), this.positionMs.toFloat()).apply {
                duration = 200
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    focusPositionMs = (it.animatedValue as Float).toLong()
                    updateFocus()
                }
                start()
            }
        } else {
            focusPositionMs = this.positionMs
            updateFocus()
        }
        if (force || (!touching && !browsing)) {
            if (force) resetPreview()
            scrollToLine(index)
        }
    }

    private fun updatePreview() {
        val center = scroller.scrollY + viewportHeight() / 2
        previewIndex = rows.indices.minByOrNull { index ->
            abs(rows[index].top + rows[index].height / 2 - center)
        } ?: -1
        val target = lyrics?.lines?.getOrNull(previewIndex)?.timeMs ?: return
        val label = formatTime(target)
        val wasHidden = timeLabel.visibility != VISIBLE
        timeLabel.text = "▶ $label"
        timeLabel.contentDescription = t("lyrics.seek.time").format(label)
        timeLabel.visibility = VISIBLE
        if (wasHidden) {
            removeCallbacks(resumeFollowing)
            postDelayed(resumeFollowing, 3_000L)
        }
        applyColors()
    }

    private fun resetPreview() {
        removeCallbacks(resumeFollowing)
        browsing = false
        previewIndex = -1
        timeLabel.visibility = GONE
        applyColors()
    }

    private fun scheduleFollowing() {
        removeCallbacks(resumeFollowing)
        postDelayed(resumeFollowing, 3_000)
    }

    /** 清除旧曲目的歌词和进度，避免异步加载返回前显示上一首歌。 */
    fun clear() {
        positionMs = -1
        setLyrics(null)
        content.removeAllViews()
        message(t("lyrics.matching"))
    }

    fun showError(fileName: String, timedOut: Boolean = false) {
        setLyrics(null)
        content.removeAllViews()
        val p = palette
        // 与"长按歌词 → 修正"走同一套候选/预览流程，避免另一套单输入框的简陋 UI。
        message(if (timedOut) t("lyrics.timeout") else t("lyrics.not.found") + fileName)
        content.addView(ThemeUi.button(context, p, t("lyrics.edit")) {
            onManual?.invoke()
        }, LinearLayout.LayoutParams(-2, dp(36f)))
        ThemeUi.applyTheme(content, p)
        updatePadding()
        content.setPadding(0, dp(8f), 0, dp(8f))
    }

    fun showProgress(stage: String) {
        if (rows.isNotEmpty()) return
        lyrics = null
        content.removeAllViews()
        message(stage)
        content.addView(ThemeUi.button(context, palette, t("lyrics.edit")) {
            onManual?.invoke()
        }, LinearLayout.LayoutParams(-2, dp(48f)))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateColumns(w)
        updatePadding()
        post {
            updatePadding()
            scrollToLine(activeIndex, false)
        }
    }

    override fun onDetachedFromWindow() {
        focusAnimator?.cancel()
        if (artworkTransitionAnimator != null) cancelArtworkTransition(commit = true)
        touching = false
        resetPreview()
        super.onDetachedFromWindow()
    }

    private fun formatTime(timeMs: Long): String {
        val seconds = (timeMs / 1000).coerceAtLeast(0)
        return String.format(java.util.Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
    }

    private fun message(text: String, allowCorrection: Boolean = false) {
        content.addView(TextView(context).apply {
            this.text = text
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(palette.sub)
            setPadding(dp(24f), dp(12f), dp(24f), dp(12f))
            if (allowCorrection) setOnLongClickListener {
                onManual?.invoke()
                true
            }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun applyColors() {
        val p = palette
        setBackgroundColor(if (transparentBackground) Color.TRANSPARENT else p.surface)
        applyArtworkEffects()
        glass.invalidate()
        timeLabel.background = null
        timeLabel.setPadding(dp(16f), 0, dp(16f), 0)
        timeLabel.setTextColor(p.accent)
        timeLabel.setShadowLayer(dp(3f).toFloat(), 0f, 0f, p.surface)
        val lyricShadow = if (dark) Color.argb(210, 0, 0, 0) else Color.argb(220, 255, 255, 255)
        rows.forEachIndexed { index, row ->
            val current = index == activeIndex
            val selected = browsing && index == previewIndex
            val played = index < activeIndex
            row.setTextColor(when {
                current || selected -> p.accent
                    played -> if (dark) p.text else ColorUtils.blendARGB(p.text, p.sub, .15f)
                    else -> ColorUtils.blendARGB(p.text, p.sub, .35f)
            })
            row.typeface = if (current || selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            row.alpha = if (current || selected) 1f else if (played) 0.95f else 0.88f
            row.visibility = if (lyricRowVisible(index, if (browsing) previewIndex else activeIndex,
                lyricLines)) VISIBLE else INVISIBLE
            row.translationY = 0f
            row.scaleX = 1f
            row.scaleY = 1f
            row.rotationX = 0f
            row.setShadowLayer(dp(3f).toFloat(), 0f, dp(1f).toFloat(), lyricShadow)
            row.invalidate()
        }
        if (rows.isEmpty()) {
            (content.getChildAt(0) as? TextView)?.setTextColor(p.sub)
        }
    }

    private fun updateFocus() {
        rows.getOrNull(activeIndex)?.invalidate()
    }

    private fun drawLineEffect(row: TextView, canvas: Canvas, index: Int): Boolean {
        if (index != activeIndex || browsing || liveCaption.isNotEmpty()) return false
        val lines = lyrics?.lines ?: return false
        val line = lines.getOrNull(index) ?: return false
        val textLayout = row.layout ?: return false
        if (line.text.isBlank()) return false
        val renderer = effectRenderer ?: VisualizerView.LyricOverlay(context, visualClock).also {
            effectRenderer = it
        }
        renderer.layout(0, 0, row.width, row.height)
        val timing = lyricEffectTiming(line.timeMs, lines.getOrNull(index + 1)?.timeMs,
            focusPositionMs, effectRestartMs)
        visualClock.consume()
        val save = canvas.save()
        canvas.translate(row.compoundPaddingLeft.toFloat(), row.extendedPaddingTop.toFloat())
        repeat(minOf(textLayout.lineCount, row.maxLines)) { wrappedIndex ->
            val text = line.text.substring(textLayout.getLineStart(wrappedIndex),
                textLayout.getLineEnd(wrappedIndex)).trimEnd()
            val center = (textLayout.getLineLeft(wrappedIndex) + textLayout.getLineRight(wrappedIndex)) / 2f
            renderer.drawLineEffect(canvas, text, center, textLayout.getLineBaseline(wrappedIndex).toFloat(),
                row.textSize, palette, timing.elapsedMs, timing.durationMs, index, line, lyricEffect, focusPositionMs)
        }
        canvas.restoreToCount(save)
        return true
    }

    private fun updatePadding() {
        val topInset = topSafe + safeTop
        val bottomInset = bottomSafe + safeBottom
        val horizontal = dp(16f)
        if (enforceSafeArea) {
            if (scroller.paddingLeft != horizontal || scroller.paddingTop != topInset ||
                scroller.paddingRight != horizontal || scroller.paddingBottom != bottomInset) {
                scroller.setPadding(horizontal, topInset, horizontal, bottomInset)
            }
            if (!scroller.clipToPadding) scroller.clipToPadding = true
        } else {
            if (scroller.paddingLeft != horizontal || scroller.paddingTop != 0 ||
                scroller.paddingRight != horizontal || scroller.paddingBottom != 0) {
                scroller.setPadding(horizontal, 0, horizontal, 0)
            }
            if (scroller.clipToPadding) scroller.clipToPadding = false
        }
        val half = (viewportHeight() / 2).coerceAtLeast(dp(8f))
        if (content.paddingTop != half || content.paddingBottom != half) {
            content.setPadding(0, half, 0, half)
        }
    }

    private fun applySafePadding() {
        updatePadding()
        secondary?.applySafePadding()
    }

    private fun viewportHeight(): Int =
        (scroller.height - scroller.paddingTop - scroller.paddingBottom).coerceAtLeast(1)

    private fun scrollToLine(index: Int, animated: Boolean = true) {
        val viewport = viewportHeight()
        val row = rows.getOrNull(index.coerceAtLeast(0))
        val target = when {
            row != null -> row.top + row.height / 2 - viewport / 2
            content.childCount > 0 -> {
                val child = content.getChildAt(0)
                child.top + child.height / 2 - viewport / 2
            }
            else -> 0
        }.coerceIn(0, (content.height - viewport).coerceAtLeast(0))
        if (abs(scroller.scrollY - target) < 2) return
        if (animated) scroller.smoothScrollTo(0, target) else scroller.scrollTo(0, target)
    }

    private fun dp(value: Float) = ThemeUi.dp(context, value)
}

private class ArtworkTransitionView(context: Context) : View(context) {
    private var from: Bitmap? = null
    private var to: Bitmap? = null
    private var transition = LyricsImageTransition.FADE
    private var currentProgress = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clipPath = Path()
    private val srcRect = Rect()
    private val tileDst = RectF()
    private val fullDst = RectF()
    var accent: Int = Color.WHITE

    var progress: Float
        get() = currentProgress
        set(value) {
            currentProgress = value.coerceIn(0f, 1f)
            invalidate()
        }

    fun start(from: Bitmap, to: Bitmap, transition: LyricsImageTransition, accent: Int) {
        this.from = from
        this.to = to
        this.transition = transition
        this.accent = accent
        currentProgress = 0f
        visibility = VISIBLE
        invalidate()
    }

    fun clear() {
        from = null
        to = null
        currentProgress = 0f
        visibility = INVISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val old = from ?: return
        val new = to ?: return
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val t = currentProgress
        when (transition) {
            LyricsImageTransition.FADE -> {
                drawFull(canvas, old, 1f)
                drawFull(canvas, new, t)
            }
            LyricsImageTransition.SLIDE -> {
                val shift = w * 0.22f
                drawFull(canvas, old, 1f)
                drawFull(canvas, new, t, tx = shift * (1f - t))
            }
            LyricsImageTransition.ZOOM -> {
                drawFull(canvas, old, 1f, scale = 1f + 0.04f * t)
                drawFull(canvas, new, t, scale = 1.12f - 0.12f * t)
            }
            LyricsImageTransition.SCATTER -> drawScatter(canvas, old, new, t)
            LyricsImageTransition.GATHER -> drawGather(canvas, old, new, t)
            LyricsImageTransition.IRIS -> drawIris(canvas, old, new, t)
            LyricsImageTransition.RIPPLE -> drawRipple(canvas, old, new, t)
        }
    }

    private fun drawScatter(canvas: Canvas, old: Bitmap, new: Bitmap, t: Float) {
        val cols = 8
        val rows = 11
        drawFull(canvas, new, 1f)
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val jitter = jitter(col, row, 7)
                val local = ((t - 0.10f * jitter) / (1f - 0.10f * jitter)).coerceIn(0f, 1f)
                val cx = (col + 0.5f) / cols - 0.5f
                val cy = (row + 0.5f) / rows - 0.5f
                val distance = width * 0.28f * local * (0.65f + 0.7f * jitter(col, row, 13))
                val dx = cx * 2f * distance + (jitter(col, row, 19) - 0.5f) * width * 0.05f * local
                val dy = cy * 2f * distance + (jitter(col, row, 23) - 0.5f) * height * 0.05f * local
                drawTile(canvas, old, col, row, cols, rows, dx, dy, 1f - smooth(local))
            }
        }
    }

    private fun drawGather(canvas: Canvas, old: Bitmap, new: Bitmap, t: Float) {
        val cols = 8
        val rows = 11
        drawFull(canvas, old, 1f)
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val jitter = jitter(col, row, 31)
                val delay = 0.18f * jitter
                val local = ((t - delay) / (1f - delay)).coerceIn(0f, 1f)
                val eased = smooth(local)
                val cx = (col + 0.5f) / cols - 0.5f
                val cy = (row + 0.5f) / rows - 0.5f
                val distance = width * 0.30f * (1f - eased) * (0.65f + 0.7f * jitter(col, row, 37))
                val dx = cx * 2f * distance + (jitter(col, row, 41) - 0.5f) * width * 0.05f * (1f - eased)
                val dy = cy * 2f * distance + (jitter(col, row, 43) - 0.5f) * height * 0.05f * (1f - eased)
                drawTile(canvas, new, col, row, cols, rows, dx, dy, eased)
            }
        }
    }

    private fun drawIris(canvas: Canvas, old: Bitmap, new: Bitmap, t: Float) {
        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = kotlin.math.hypot(width / 2.0, height / 2.0).toFloat() + 2f
        val eased = easeOutCubic(t)
        drawFull(canvas, old, 1f)
        clipPath.reset()
        clipPath.addCircle(cx, cy, maxRadius * eased, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clipPath)
        drawFull(canvas, new, 1f)
        canvas.restoreToCount(save)
        if (eased < 0.999f) {
            ringPaint.strokeWidth = 2.5f * resources.displayMetrics.density
            ringPaint.color = ColorUtils.setAlphaComponent(accent, ((1f - eased) * 120f).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, maxRadius * eased, ringPaint)
        }
    }

    private fun drawRipple(canvas: Canvas, old: Bitmap, new: Bitmap, t: Float) {
        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = kotlin.math.hypot(width / 2.0, height / 2.0).toFloat() + 2f
        val eased = easeOutCubic(t)
        drawFull(canvas, old, 1f)
        clipPath.reset()
        clipPath.addCircle(cx, cy, maxRadius * eased, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clipPath)
        drawFull(canvas, new, 1f)
        canvas.restoreToCount(save)
        val density = resources.displayMetrics.density
        for (index in 0 until 3) {
            val phase = t * 1.22f - index * 0.17f
            if (phase <= 0f || phase >= 1f) continue
            val radius = maxRadius * easeOutCubic(phase)
            ringPaint.strokeWidth = (1.2f + 1.8f * (1f - phase)) * density
            ringPaint.color = ColorUtils.setAlphaComponent(accent, ((1f - phase) * 110f).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, radius, ringPaint)
        }
    }

    private fun drawFull(
        canvas: Canvas,
        bitmap: Bitmap,
        alpha: Float,
        tx: Float = 0f,
        ty: Float = 0f,
        scale: Float = 1f
    ) {
        if (alpha <= 0.001f) return
        val dst = cropRect(bitmap, fullDst)
        val save = canvas.save()
        if (tx != 0f || ty != 0f || scale != 1f) {
            canvas.translate(width / 2f + tx, height / 2f + ty)
            canvas.scale(scale, scale)
            canvas.translate(-width / 2f, -height / 2f)
        }
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        canvas.drawBitmap(bitmap, null, dst, paint)
        canvas.restoreToCount(save)
    }

    private fun drawTile(
        canvas: Canvas,
        bitmap: Bitmap,
        col: Int,
        row: Int,
        cols: Int,
        rows: Int,
        dx: Float,
        dy: Float,
        alpha: Float
    ) {
        if (alpha <= 0.001f) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(vw / bw, vh / bh)
        val dw = bw * scale
        val dh = bh * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        val overlap = 0.75f
        val dstLeft = vw * col / cols - overlap
        val dstTop = vh * row / rows - overlap
        val dstRight = vw * (col + 1) / cols + overlap
        val dstBottom = vh * (row + 1) / rows + overlap
        val sx0 = ((dstLeft - left) / scale).coerceIn(0f, bw)
        val sy0 = ((dstTop - top) / scale).coerceIn(0f, bh)
        val sx1 = ((dstRight - left) / scale).coerceIn(0f, bw)
        val sy1 = ((dstBottom - top) / scale).coerceIn(0f, bh)
        if (sx1 <= sx0 || sy1 <= sy0) return
        srcRect.set(
            sx0.toInt(),
            sy0.toInt(),
            kotlin.math.ceil(sx1.toDouble()).toInt().coerceAtMost(bitmap.width),
            kotlin.math.ceil(sy1.toDouble()).toInt().coerceAtMost(bitmap.height)
        )
        tileDst.set(dstLeft + dx, dstTop + dy, dstRight + dx, dstBottom + dy)
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        canvas.drawBitmap(bitmap, srcRect, tileDst, paint)
    }

    private fun cropRect(bitmap: Bitmap, out: RectF): RectF {
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(vw / bw, vh / bh)
        val dw = bw * scale
        val dh = bh * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        out.set(left, top, left + dw, top + dh)
        return out
    }

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun easeOutCubic(value: Float): Float {
        val t = 1f - value.coerceIn(0f, 1f)
        return 1f - t * t * t
    }

    private fun jitter(col: Int, row: Int, salt: Int): Float {
        var n = (col * 73856093) xor (row * 19349663) xor (salt * 83492791)
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return (n and 0x7fffffff) / 2147483647f
    }
}

private class EffectLyricText(context: Context) : TextView(context) {
    var drawEffect: ((Canvas) -> Boolean)? = null
    override fun onDraw(canvas: Canvas) {
        if (drawEffect?.invoke(canvas) != true) super.onDraw(canvas)
    }
}
