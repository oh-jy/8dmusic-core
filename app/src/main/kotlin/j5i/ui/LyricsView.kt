package j5i.spatial8d.ui

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.RenderEffect
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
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

internal enum class LyricsImageTransition { FADE, SLIDE, ZOOM }

internal fun nextLyricsImageTransition(): LyricsImageTransition = when (kotlin.random.Random.nextInt(3)) {
    0 -> LyricsImageTransition.FADE
    1 -> LyricsImageTransition.SLIDE
    else -> LyricsImageTransition.ZOOM
}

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
        set(value) { field = value; applyColors(); secondary?.dark = value }
    var transparentBackground = false
        set(value) {
            if (field == value) return
            field = value
            applyColors()
            secondary?.transparentBackground = value
        }
    var fullScreen = false
        set(value) {
            field = value
            applyTextSize()
            secondary?.fullScreen = value
            resetPreview()
            applyColors()
        }
    var backgroundAlpha = 100
        set(value) { field = value.coerceIn(0, 100); applyColors(); secondary?.backgroundAlpha = value }
    var backgroundBlur = 28f
        set(value) { field = value.coerceIn(0f, 28f); applyColors(); secondary?.backgroundBlur = value }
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
    private val artworkNext = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        alpha = 0f
        visibility = INVISIBLE
    }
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
        val previous = (artwork.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        if (previous?.sameAs(bitmap) == true) {
            secondary?.artworkAlpha = backgroundAlpha / 100f
            return
        }
        artworkNext.animate().cancel()
        artwork.animate().cancel()
        artworkTransitionRunning = false
        if (previous != null && bitmap != null && isAttachedToWindow && isShown) {
            artworkNext.setImageBitmap(bitmap)
            artworkTransitionRunning = true
            transitionArtwork(artwork, artworkNext, nextLyricsImageTransition()) {
                artwork.setImageBitmap(bitmap)
                artwork.visibility = VISIBLE
                artworkNext.setImageDrawable(null)
                artworkNext.visibility = INVISIBLE
                artworkTransitionRunning = false
            }
        } else {
            artwork.setImageBitmap(bitmap)
            artwork.alpha = backgroundAlpha / 100f
            artwork.visibility = VISIBLE
            artworkNext.setImageDrawable(null)
            artworkNext.alpha = 0f
            artworkNext.visibility = INVISIBLE
        }
        applyArtworkEffects()
        secondary?.setArtwork(bitmap)
    }

    internal var artworkAlpha: Float
        get() = artwork.alpha
        set(value) { artwork.alpha = value }

    private fun transitionArtwork(
        outgoing: ImageView, incoming: ImageView, transition: LyricsImageTransition, onEnd: () -> Unit
    ) {
        incoming.alpha = 0f
        incoming.scaleX = 1f
        incoming.scaleY = 1f
        incoming.translationX = 0f
        incoming.visibility = VISIBLE
        val duration = 420L
        val interpolator = AccelerateDecelerateInterpolator()
        val incomingAnimators = mutableListOf<Animator>(
            ObjectAnimator.ofFloat(incoming, "alpha", 0f, backgroundAlpha / 100f)
        )
        val outgoingAnimators = mutableListOf<Animator>(
            ObjectAnimator.ofFloat(outgoing, "alpha", backgroundAlpha / 100f, 0f)
        )
        when (transition) {
            LyricsImageTransition.FADE -> Unit
            LyricsImageTransition.SLIDE -> {
                val distance = width.toFloat().coerceAtLeast(1f) * .18f
                incomingAnimators += ObjectAnimator.ofFloat(incoming, "translationX", distance, 0f)
                outgoingAnimators += ObjectAnimator.ofFloat(outgoing, "translationX", 0f, -distance)
            }
            LyricsImageTransition.ZOOM -> {
                incomingAnimators += ObjectAnimator.ofFloat(incoming, "scaleX", 1.12f, 1f)
                incomingAnimators += ObjectAnimator.ofFloat(incoming, "scaleY", 1.12f, 1f)
                outgoingAnimators += ObjectAnimator.ofFloat(outgoing, "scaleX", 1f, 1.06f)
                outgoingAnimators += ObjectAnimator.ofFloat(outgoing, "scaleY", 1f, 1.06f)
            }
        }
        (incomingAnimators + outgoingAnimators).forEach {
            it.duration = duration
            it.interpolator = interpolator
        }
        AnimatorSet().apply {
            playTogether(incomingAnimators + outgoingAnimators)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    outgoing.alpha = backgroundAlpha / 100f
                    outgoing.translationX = 0f
                    outgoing.scaleX = 1f
                    outgoing.scaleY = 1f
                    onEnd()
                }
                override fun onAnimationCancel(animation: Animator) = onEnd()
            })
            start()
        }
    }

    private fun applyArtworkEffects() {
        artwork.alpha = backgroundAlpha / 100f
        if (artworkNext.visibility == VISIBLE && !artworkTransitionRunning) {
            artworkNext.alpha = backgroundAlpha / 100f
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            artwork.setRenderEffect(if (backgroundBlur > 0f)
                RenderEffect.createBlurEffect(backgroundBlur, backgroundBlur, Shader.TileMode.CLAMP)
            else null)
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
        ViewCompat.setOnApplyWindowInsetsListener(scroller) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (!enforceSafeArea) {
                if (topSafe == 0) topSafe = bars.top
                if (bottomSafe == 0) bottomSafe = bars.bottom
            }
            insets
        }
        addView(artwork, LayoutParams(-1, -1))
        addView(artworkNext, LayoutParams(-1, -1))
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
        val center = scroller.scrollY + scroller.height / 2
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
        if (enforceSafeArea) {
            scroller.setPadding(dp(16f), topInset, dp(16f), bottomInset)
            scroller.clipToPadding = true
            content.setPadding(0, 0, 0, 0)
            return
        }
        content.setPadding(0, dp(8f), 0, dp(8f))
        scroller.setPadding(dp(16f), 0, dp(16f), 0)
        scroller.clipToPadding = false
    }

    private fun applySafePadding() {
        updatePadding()
        secondary?.applySafePadding()
    }

    private fun scrollToLine(index: Int, animated: Boolean = true) {
        val target = if (index < 0) 0 else rows.getOrNull(index)?.let {
            (it.top + it.height / 2 - scroller.height / 2).coerceAtLeast(0)
        } ?: 0
        if (abs(scroller.scrollY - target) < 2) return
        if (animated) scroller.smoothScrollTo(0, target) else scroller.scrollTo(0, target)
    }

    private fun dp(value: Float) = ThemeUi.dp(context, value)
}

private class EffectLyricText(context: Context) : TextView(context) {
    var drawEffect: ((Canvas) -> Boolean)? = null
    override fun onDraw(canvas: Canvas) {
        if (drawEffect?.invoke(canvas) != true) super.onDraw(canvas)
    }
}
