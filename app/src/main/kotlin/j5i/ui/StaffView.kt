package j5i.spatial8d.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import j5i.spatial8d.audio.LyricLine
import j5i.spatial8d.audio.LyricsResult
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 将离线简谱识别得到的 MusicXML 渲染为跟随播放进度滚动的五线谱，并让当前音符弹跳。 */
class StaffView(context: Context) : AnimatedCanvasView(context) {
    var dark = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 首页卡片内嵌时使用与其它可视化一致的卡片底色渐变。 */
    var embedded = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override var playing: Boolean = false
        set(value) {
            if (field == value) return
            val now = SystemClock.uptimeMillis()
            val current = currentPositionMs(now)
            field = value
            basePositionMs = current
            baseAtMs = now
            updateAnimation()
            invalidate()
        }

    private var trackKey: String? = null
    private var loadedVersion = -1L
    private var score: StaffScore? = null
    private var basePositionMs = 0L
    private var baseAtMs = 0L
    private var lyricLines: List<LyricLine> = emptyList()
    private var mappedLyrics: List<StaffLyricChar> = emptyList()
    private var mappedScore: StaffScore? = null

    var lyricsVisible = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val surfacePaint = Paint()
    private val clefPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val headRect = RectF()
    private val glyphBounds = Rect()
    private val clefPath = Path()
    private var surfaceShader: Shader? = null
    private var surfacePalette: ThemeUi.Palette? = null
    private var surfaceEmbedded = false
    private var surfaceWidth = 0
    private var surfaceHeight = 0

    fun setTrack(key: String?) {
        val version = StaffScoreStore.version
        if (key == trackKey && version == loadedVersion) return
        trackKey = key
        loadedVersion = version
        val next = if (key == null) null else StaffScoreStore.load(key)
        if (next != score) {
            score = next
            Log.i("8DStaff", "track=${key?.take(120)} notes=${next?.notes?.size ?: 0}")
        }
        invalidate()
    }

    fun setPosition(positionMs: Long) {
        basePositionMs = positionMs.coerceAtLeast(0L)
        baseAtMs = SystemClock.uptimeMillis()
        invalidate()
    }

    fun setLyrics(result: LyricsResult?) {
        val next = result?.lines?.filter { it.text.isNotBlank() } ?: emptyList()
        if (next == lyricLines) return
        lyricLines = next
        mappedScore = null
        mappedLyrics = emptyList()
        invalidate()
    }

    private fun lyricCharsFor(score: StaffScore): List<StaffLyricChar> {
        if (mappedScore !== score) {
            mappedLyrics = mapLyricsToNotes(score, lyricLines)
            mappedScore = score
        }
        return mappedLyrics
    }

    private fun currentPositionMs(now: Long = SystemClock.uptimeMillis()): Long =
        if (playing) basePositionMs + (now - baseAtMs).coerceAtLeast(0L) else basePositionMs

    private fun dp(value: Float): Float = value * density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val palette = ThemeUi.palette(dark)
        drawSurface(canvas, palette, w, h)

        val currentScore = score
        val hasNotes = currentScore != null && currentScore.notes.isNotEmpty()
        val hasLyrics = lyricsVisible && lyricLines.isNotEmpty() && hasNotes
        val spacing = min(w * 0.028f, h * 0.062f).coerceIn(dp(5f), dp(12f))
        val midY = h * (if (hasLyrics) 0.54f else 0.47f)
        val bottomLineY = midY + 2f * spacing
        val gLineY = bottomLineY - spacing
        val topLineY = bottomLineY - 4f * spacing
        val jianpuBaseline = topLineY - spacing * 1.55f
        val lyricBaseline = jianpuBaseline - maxOf(dp(16f), spacing * 1.5f)
        val left = dp(10f)
        val right = w - dp(8f)
        val linePaint = paint
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        linePaint.strokeWidth = dp(0.9f)
        linePaint.color = blendVisualColor(palette.text, palette.surface, 0.62f)
        linePaint.alpha = if (hasNotes) 255 else 120
        for (index in 0 until 5) {
            val y = bottomLineY - index * spacing
            canvas.drawLine(left, y, right, y, linePaint)
        }
        if (currentScore == null || currentScore.notes.isEmpty()) {
            drawEmpty(canvas, palette, w, midY)
            return
        }

        // 固定的谱号、调号与拍号。
        drawClef(canvas, left + dp(12f), gLineY, spacing, palette.sub)
        var cursorX = left + dp(24f)
        val fifths = currentScore.keyFifths
        if (fifths != 0) {
            val offsets = if (fifths > 0) sharpOffsets else flatOffsets
            val count = abs(fifths).coerceAtMost(offsets.size)
            for (index in 0 until count) {
                drawAccidental(canvas, cursorX + index * spacing * 0.62f,
                    gLineY + offsets[index] * spacing, if (fifths > 0) 1 else -1, spacing * 0.95f, palette.sub, 235)
            }
            cursorX += count * spacing * 0.62f + spacing * 0.25f
        }
        if (currentScore.beats > 0 && currentScore.beatType > 0) {
            drawTimeSignature(canvas, cursorX + spacing * 0.55f, gLineY, spacing,
                currentScore.beats, currentScore.beatType, palette.sub)
            cursorX += spacing * 1.25f
        }
        val clipLeft = cursorX + dp(4f)
        val playheadX = max(w * 0.34f, clipLeft + dp(22f)).coerceAtMost(w - dp(16f))

        // 顶部调性与速度提示。
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(10f)
        textPaint.color = palette.sub
        textPaint.alpha = 225
        val metaText = "1=${currentScore.keyName} · ${currentScore.bpm} BPM"
        canvas.drawText(metaText, left, dp(15f), textPaint)
        val metaWidth = textPaint.measureText(metaText)
        val previewLabel = previewStatus(currentScore)
        if (previewLabel != null) {
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.textSize = dp(9f)
            textPaint.color = palette.accent
            textPaint.alpha = 215
            if (left + metaWidth + dp(8f) + textPaint.measureText(previewLabel) <= right) {
                canvas.drawText(previewLabel, right, dp(15f), textPaint)
            }
        }

        val pos = currentPositionMs().toDouble()
        val beatMs = 60_000.0 / currentScore.bpm.coerceIn(20, 400)
        val beatWidth = (w * 0.145f).coerceIn(dp(40f), dp(84f))
        val pxPerMs = (beatWidth / beatMs).toFloat()
        val scoreStartMs = currentScore.startOffsetMs.toDouble()
        val measureMs = currentScore.measureMs
        val totalMeasures = ((currentScore.totalSteps + currentScore.stepsPerMeasure - 1) / currentScore.stepsPerMeasure)
            .coerceAtLeast(1)

        // 播放指针。
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.4f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = palette.accent
        paint.alpha = 120
        canvas.drawLine(playheadX, topLineY - spacing * 0.9f, playheadX, bottomLineY + spacing * 0.9f, paint)
        paint.style = Paint.Style.FILL
        paint.alpha = 215
        canvas.drawCircle(playheadX, topLineY - spacing * 0.9f, dp(2.1f), paint)

        val save = canvas.save()
        canvas.clipRect(clipLeft, 0f, right, h)

        // 小节线。
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = dp(1f)
        paint.color = blendVisualColor(palette.text, palette.surface, 0.48f)
        paint.alpha = 220
        val firstMeasure = floor((pos - scoreStartMs - (playheadX - clipLeft) / pxPerMs) / measureMs)
            .toInt().coerceAtLeast(0)
        val lastMeasure = (floor((pos - scoreStartMs + (right - playheadX) / pxPerMs) / measureMs)
            .toInt() + 1).coerceAtMost(totalMeasures)
        for (measure in firstMeasure..lastMeasure) {
            val x = playheadX + ((scoreStartMs + measure * measureMs - pos) * pxPerMs).toFloat()
            if (x < clipLeft - dp(2f) || x > right + dp(2f)) continue
            val barTop = topLineY - spacing * 1.05f
            val barBottom = bottomLineY + spacing * 1.05f
            canvas.drawLine(x, barTop, x, barBottom, paint)
            if (measure == totalMeasures && currentScore.complete) {
                canvas.drawLine(x - dp(3f), barTop, x - dp(3f), barBottom, paint)
            }
        }

        // 音符：按结束时间二分定位可见窗口，避免长曲目每帧扫描全部音符。
        val notes = currentScore.notes
        var noteLow = 0
        var noteHigh = notes.size
        val noteWindowStart = pos - 400.0
        while (noteLow < noteHigh) {
            val middle = (noteLow + noteHigh) ushr 1
            if (currentScore.endMs(notes[middle]) < noteWindowStart) noteLow = middle + 1 else noteHigh = middle
        }
        for (noteIndex in noteLow until notes.size) {
            val note = notes[noteIndex]
            val startMs = currentScore.startMs(note)
            val endMs = currentScore.endMs(note)
            val x = playheadX + ((startMs - pos) * pxPerMs).toFloat()
            if (x < clipLeft - spacing * 3.5f) continue
            if (x > right + spacing * 3.5f) break
            val active = pos >= startMs && pos < endMs
            val past = endMs <= pos
            drawNote(canvas, note, x, spacing, gLineY, jianpuBaseline, palette, active, past, pos - startMs, fifths)
        }
        if (hasLyrics) {
            drawLyrics(canvas, currentScore, pos, playheadX, pxPerMs, clipLeft, right, lyricBaseline, palette)
        }
        canvas.restoreToCount(save)
    }

    private fun drawLyrics(
        canvas: Canvas,
        currentScore: StaffScore,
        pos: Double,
        playheadX: Float,
        pxPerMs: Float,
        clipLeft: Float,
        right: Float,
        baseline: Float,
        palette: ThemeUi.Palette,
    ) {
        val chars = lyricCharsFor(currentScore)
        if (chars.isEmpty()) return
        val save = canvas.save()
        canvas.clipRect(clipLeft, dp(20f), right, height.toFloat())
        val gap = dp(10f)
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(9f)
        var lyricLow = 0
        var lyricHigh = chars.size
        val lyricWindowStart = pos - 1200.0
        while (lyricLow < lyricHigh) {
            val middle = (lyricLow + lyricHigh) ushr 1
            if (chars[middle].endMs < lyricWindowStart) lyricLow = middle + 1 else lyricHigh = middle
        }
        for (entryIndex in lyricLow until chars.size) {
            val entry = chars[entryIndex]
            val x = playheadX + ((entry.noteStartMs - pos) * pxPerMs).toFloat() +
                (entry.slot - (entry.slots - 1) * 0.5f) * gap
            if (x < clipLeft - gap || x > right + gap) continue
            val active = pos >= entry.startMs && pos < entry.endMs
            val past = entry.endMs <= pos
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
            textPaint.color = when {
                active -> palette.accent
                past -> blendVisualColor(palette.text, palette.surface, 0.5f)
                else -> palette.text
            }
            textPaint.alpha = when {
                active -> 255
                past -> 115
                else -> 225
            }
            textPaint.setShadowLayer(dp(2.4f), 0f, 0f, palette.surface)
            canvas.drawText(entry.text, x, baseline, textPaint)
        }
        textPaint.clearShadowLayer()
        canvas.restoreToCount(save)
    }

    private fun previewStatus(score: StaffScore): String? {
        if (score.complete) return null
        val state = StaffAutoRecognizer.state
        return when {
            state.trackKey == trackKey && state.phase == StaffAutoRecognizer.Phase.RUNNING && state.preview ->
                AppLanguage.text(context, "staff.auto.preview_progress").format(state.progress)
            state.trackKey == trackKey && state.phase == StaffAutoRecognizer.Phase.FAILED ->
                AppLanguage.text(context, "staff.auto.preview_partial")
            else -> AppLanguage.text(context, "staff.auto.preview")
        }
    }

    private fun drawSurface(canvas: Canvas, palette: ThemeUi.Palette, w: Float, h: Float) {
        if (surfaceShader == null || surfacePalette != palette || surfaceEmbedded != embedded ||
            surfaceWidth != width || surfaceHeight != height) {
            surfaceShader = if (embedded) {
                LinearGradient(0f, 0f, 0f, h, ThemeUi.embeddedVisualColors(palette), null, Shader.TileMode.CLAMP)
            } else {
                LinearGradient(0f, 0f, w, h, ThemeUi.backgroundColors(palette), null, Shader.TileMode.CLAMP)
            }
            surfacePalette = palette
            surfaceEmbedded = embedded
            surfaceWidth = width
            surfaceHeight = height
        }
        surfacePaint.shader = surfaceShader
        surfacePaint.style = Paint.Style.FILL
        surfacePaint.alpha = 255
        canvas.drawRect(0f, 0f, w, h, surfacePaint)
    }

    private fun drawEmpty(canvas: Canvas, palette: ThemeUi.Palette, w: Float, midY: Float) {
        val key = trackKey
        val state = StaffAutoRecognizer.state
        var title = AppLanguage.text(context, "staff.empty.title")
        var hint = AppLanguage.text(context, "staff.empty.hint")
        var progress: Int? = null
        if (key == null) {
            title = AppLanguage.text(context, "staff.no_track.title")
            hint = AppLanguage.text(context, "staff.no_track.hint")
        } else if (state.trackKey == key) {
            when (state.phase) {
                StaffAutoRecognizer.Phase.RUNNING -> {
                    progress = state.progress
                    title = AppLanguage.text(context, "staff.auto.running") +
                        if (state.progress > 0) " ${state.progress}%" else ""
                    hint = AppLanguage.text(context, "staff.auto.running.hint")
                }
                StaffAutoRecognizer.Phase.UNAVAILABLE -> {
                    if (state.message == "runtime") {
                        title = AppLanguage.text(context, "staff.auto.no_runtime")
                        hint = AppLanguage.text(context, "staff.auto.no_runtime.hint")
                    } else {
                        title = AppLanguage.text(context, "staff.auto.no_plugin")
                        hint = AppLanguage.text(context, "staff.auto.no_plugin.hint")
                    }
                }
                StaffAutoRecognizer.Phase.FAILED -> {
                    title = AppLanguage.text(context, "staff.auto.failed")
                    val detail = if (state.message == "empty") AppLanguage.text(context, "jianpu.empty") else state.message
                    hint = if (detail.isBlank()) AppLanguage.text(context, "staff.auto.failed.hint")
                        else detail + "\n" + AppLanguage.text(context, "staff.auto.failed.hint")
                }
                else -> Unit
            }
        }
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(12f)
        textPaint.color = palette.text
        textPaint.alpha = 235
        canvas.drawText(title, w / 2f, midY - dp(6f), textPaint)
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = dp(10f)
        textPaint.color = palette.sub
        textPaint.alpha = 225
        val available = (w - dp(40f)).toInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(hint, 0, hint.length, textPaint, available)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.12f)
            .setIncludePad(false)
            .build()
        val save = canvas.save()
        canvas.translate(dp(20f), midY + dp(8f))
        layout.draw(canvas)
        canvas.restoreToCount(save)
        if (progress != null) {
            val barWidth = (w * 0.42f).coerceIn(dp(80f), dp(180f))
            val left = (w - barWidth) / 2f
            val top = midY + dp(8f) + layout.height + dp(10f)
            val barHeight = dp(3f)
            paint.style = Paint.Style.FILL
            paint.color = palette.control
            paint.alpha = 255
            canvas.drawRoundRect(RectF(left, top, left + barWidth, top + barHeight), barHeight, barHeight, paint)
            paint.color = palette.accent
            val filled = (barWidth * progress.coerceIn(0, 100) / 100f).coerceAtLeast(dp(2f))
            canvas.drawRoundRect(RectF(left, top, left + filled, top + barHeight), barHeight, barHeight, paint)
        }
    }

    private fun drawNote(
        canvas: Canvas,
        note: StaffNote,
        x: Float,
        spacing: Float,
        gLineY: Float,
        jianpuBaseline: Float,
        palette: ThemeUi.Palette,
        active: Boolean,
        past: Boolean,
        elapsedMs: Double,
        keyFifths: Int,
    ) {
        val diatonic = note.diatonic
        var scale = 1f
        var bounce = 0f
        if (active) {
            bounce = (-sin(elapsedMs / 44.0) * exp(-elapsedMs / 280.0) * spacing * 0.85).toFloat()
            scale = (1f + 0.16f * exp(-elapsedMs / 130.0)).toFloat()
        }
        val y = gLineY - (diatonic - 32) * spacing / 2f + bounce
        val noteColor = if (active || past) palette.accent else palette.text
        val noteAlpha = when {
            active -> 255
            past -> 110
            else -> 225
        }

        if (active) {
            val pulse = exp(-elapsedMs / 210.0).toFloat()
            paint.style = Paint.Style.FILL
            paint.color = palette.accent
            paint.alpha = (20 * pulse).toInt().coerceIn(6, 20)
            canvas.drawCircle(x, y, spacing * 1.7f, paint)
            paint.alpha = (30 * pulse).toInt().coerceIn(8, 30)
            canvas.drawCircle(x, y, spacing * 1.2f, paint)
        }

        // 加线。
        val ledgers = staffLedgerLines(diatonic)
        if (ledgers.isNotEmpty()) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(0.9f)
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = blendVisualColor(palette.text, palette.surface, 0.55f)
            paint.alpha = 255
            for (ledger in ledgers) {
                val ly = gLineY - (ledger - 32) * spacing / 2f
                canvas.drawLine(x - spacing * 0.95f, ly, x + spacing * 0.95f, ly, paint)
            }
        }

        // 临时升降号。
        if (note.alter != keySignatureAlter(note.step, keyFifths)) {
            val kind = when {
                note.alter > 0 -> 1
                note.alter < 0 -> -1
                else -> 0
            }
            drawAccidental(canvas, x - spacing * 1.2f * scale, y, kind, spacing * 0.82f, noteColor, noteAlpha)
        }

        // 符头。
        val halfWidth = spacing * 0.60f * scale
        val halfHeight = spacing * 0.42f * scale
        headRect.set(-halfWidth, -halfHeight, halfWidth, halfHeight)
        val hollow = note.durationSteps >= 8 || note.type == "half" || note.type == "whole"
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.rotate(-20f)
        if (hollow) {
            paint.style = Paint.Style.FILL
            paint.color = if (embedded) palette.surface else palette.background
            paint.alpha = 255
            canvas.drawOval(headRect, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (spacing * 0.17f).coerceAtLeast(dp(1.1f))
            paint.color = noteColor
            paint.alpha = noteAlpha
            canvas.drawOval(headRect, paint)
        } else {
            paint.style = Paint.Style.FILL
            paint.color = noteColor
            paint.alpha = noteAlpha
            canvas.drawOval(headRect, paint)
        }
        canvas.restoreToCount(save)

        // 符干与符尾。
        val stemUp = diatonic < 34
        val hasStem = note.durationSteps < 16 && note.type != "whole"
        if (hasStem) {
            val stemLength = spacing * 2.8f * scale
            val stemX = if (stemUp) x + spacing * 0.52f * scale else x - spacing * 0.52f * scale
            val stemEndY = if (stemUp) y - stemLength else y + stemLength
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (spacing * 0.14f).coerceAtLeast(dp(1f))
            paint.strokeCap = Paint.Cap.BUTT
            paint.color = noteColor
            paint.alpha = noteAlpha
            canvas.drawLine(stemX, y, stemX, stemEndY, paint)
            val flags = when (note.type) {
                "eighth" -> 1
                "16th" -> 2
                else -> 0
            }
            if (flags > 0) {
                paint.style = Paint.Style.FILL
                paint.color = noteColor
                paint.alpha = noteAlpha
                val direction = if (stemUp) 1f else -1f
                for (index in 0 until flags) {
                    val fy = stemEndY + direction * index * spacing * 0.52f
                    val flag = Path()
                    flag.moveTo(stemX, fy)
                    flag.cubicTo(stemX + spacing * 0.72f, fy + direction * spacing * 0.14f,
                        stemX + spacing * 0.86f, fy + direction * spacing * 0.52f,
                        stemX + spacing * 0.54f, fy + direction * spacing * 0.86f)
                    flag.cubicTo(stemX + spacing * 0.70f, fy + direction * spacing * 0.52f,
                        stemX + spacing * 0.48f, fy + direction * spacing * 0.26f,
                        stemX, fy + direction * spacing * 0.28f)
                    flag.close()
                    canvas.drawPath(flag, paint)
                }
            }
        }

        // 附点。
        if (note.dotted) {
            paint.style = Paint.Style.FILL
            paint.color = noteColor
            paint.alpha = noteAlpha
            val onLine = diatonic % 2 == 0
            val dotY = y + if (onLine) -spacing * 0.5f else 0f
            canvas.drawCircle(x + spacing * 0.92f * scale, dotY, spacing * 0.14f, paint)
        }

        // 简谱数字标记（升降号 + 音级 + 八度点）。
        val jianpu = jianpuNumberFor(note.midi, keyFifths)
        val digit = jianpu.accidental + jianpu.degree
        val digitY = jianpuBaseline + bounce
        val digitColor = if (active || past) palette.accent else blendVisualColor(palette.text, palette.surface, 0.28f)
        val digitAlpha = when {
            active -> 255
            past -> 110
            else -> 220
        }
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(9f)
        textPaint.color = digitColor
        textPaint.alpha = digitAlpha
        canvas.drawText(digit, x, digitY, textPaint)
        val dotRadius = dp(1.05f)
        paint.style = Paint.Style.FILL
        paint.color = digitColor
        paint.alpha = digitAlpha
        if (jianpu.octave > 0) {
            val top = digitY - dp(9.2f)
            for (index in 0 until min(jianpu.octave, 3)) {
                canvas.drawCircle(x, top - index * dp(3.1f), dotRadius, paint)
            }
        } else if (jianpu.octave < 0) {
            val bottom = digitY + dp(2.8f)
            for (index in 0 until min(-jianpu.octave, 3)) {
                canvas.drawCircle(x, bottom + index * dp(3.1f), dotRadius, paint)
            }
        }
    }

    private fun drawAccidental(canvas: Canvas, cx: Float, cy: Float, kind: Int, spacing: Float, color: Int, alpha: Int) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (spacing * 0.16f).coerceAtLeast(dp(1.1f))
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = color
        paint.alpha = alpha
        when (kind) {
            1 -> {
                val halfWidth = spacing * 0.24f
                val halfHeight = spacing * 0.82f
                canvas.drawLine(cx - halfWidth, cy - halfHeight, cx - halfWidth, cy + halfHeight, paint)
                canvas.drawLine(cx + halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight, paint)
                canvas.drawLine(cx - spacing * 0.44f, cy - spacing * 0.2f, cx + spacing * 0.44f, cy - spacing * 0.42f, paint)
                canvas.drawLine(cx - spacing * 0.44f, cy + spacing * 0.42f, cx + spacing * 0.44f, cy + spacing * 0.2f, paint)
            }
            -1 -> {
                val stemX = cx - spacing * 0.12f
                canvas.drawLine(stemX, cy - spacing * 1.05f, stemX, cy + spacing * 0.62f, paint)
                val loop = Path()
                loop.moveTo(stemX, cy - spacing * 0.05f)
                loop.cubicTo(stemX + spacing * 0.78f, cy - spacing * 0.18f,
                    stemX + spacing * 0.78f, cy + spacing * 0.55f,
                    stemX, cy + spacing * 0.7f)
                canvas.drawPath(loop, paint)
            }
            else -> {
                val halfWidth = spacing * 0.26f
                val halfHeight = spacing * 0.86f
                canvas.drawLine(cx - halfWidth, cy - halfHeight, cx - halfWidth, cy + spacing * 0.5f, paint)
                canvas.drawLine(cx + halfWidth, cy - spacing * 0.5f, cx + halfWidth, cy + halfHeight, paint)
                canvas.drawLine(cx - halfWidth, cy - spacing * 0.18f, cx + halfWidth, cy - spacing * 0.4f, paint)
                canvas.drawLine(cx - halfWidth, cy + spacing * 0.4f, cx + halfWidth, cy + spacing * 0.18f, paint)
            }
        }
    }

    private fun drawTimeSignature(canvas: Canvas, cx: Float, gLineY: Float, spacing: Float, beats: Int, beatType: Int, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.alpha = 235
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        paint.textSize = spacing * 2.2f
        val metrics = paint.fontMetrics
        val baselineOffset = -(metrics.ascent + metrics.descent) / 2f
        canvas.drawText(beats.toString(), cx, gLineY - spacing * 1.5f + baselineOffset, paint)
        canvas.drawText(beatType.toString(), cx, gLineY + spacing * 0.5f + baselineOffset, paint)
        paint.typeface = Typeface.DEFAULT
    }

    private fun drawClef(canvas: Canvas, cx: Float, gLineY: Float, spacing: Float, color: Int) {
        val desiredHeight = spacing * 7.0f
        clefPaint.color = color
        clefPaint.alpha = 240
        clefPaint.textAlign = Paint.Align.CENTER
        clefPaint.textSize = 100f
        if (clefPaint.hasGlyph(clefGlyph)) {
            clefPaint.getTextBounds(clefGlyph, 0, clefGlyph.length, glyphBounds)
            val heightAt100 = glyphBounds.height().coerceAtLeast(1)
            clefPaint.textSize = 100f * desiredHeight / heightAt100
            clefPaint.getTextBounds(clefGlyph, 0, clefGlyph.length, glyphBounds)
            val top = gLineY - desiredHeight * 0.63f
            canvas.drawText(clefGlyph, cx, top - glyphBounds.top, clefPaint)
            return
        }
        clefPath.reset()
        fun px(value: Float) = cx + value * spacing
        fun py(value: Float) = gLineY + value * spacing
        clefPath.moveTo(px(-0.85f), py(1.55f))
        clefPath.cubicTo(px(-1.15f), py(2.15f), px(-0.45f), py(2.75f), px(0.1f), py(2.35f))
        clefPath.cubicTo(px(0.55f), py(2.0f), px(0.5f), py(1.1f), px(0.25f), py(0.35f))
        clefPath.cubicTo(px(0.02f), py(-0.35f), px(0.0f), py(-1.4f), px(0.18f), py(-2.6f))
        clefPath.cubicTo(px(0.28f), py(-3.45f), px(0.35f), py(-4.1f), px(0.62f), py(-4.25f))
        clefPath.cubicTo(px(1.05f), py(-4.45f), px(1.38f), py(-3.95f), px(1.28f), py(-3.35f))
        clefPath.cubicTo(px(1.15f), py(-2.6f), px(0.55f), py(-2.05f), px(-0.1f), py(-1.75f))
        clefPath.cubicTo(px(1.15f), py(-1.45f), px(1.85f), py(-0.6f), px(1.55f), py(0.2f))
        clefPath.cubicTo(px(1.3f), py(0.95f), px(0.4f), py(1.25f), px(-0.25f), py(0.8f))
        clefPath.cubicTo(px(-0.9f), py(0.35f), px(-0.95f), py(-0.55f), px(-0.3f), py(-0.95f))
        clefPath.cubicTo(px(0.2f), py(-1.25f), px(0.8f), py(-0.95f), px(0.82f), py(-0.35f))
        clefPath.cubicTo(px(0.84f), py(0.2f), px(0.4f), py(0.5f), px(0.05f), py(0.35f))
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = spacing * 0.24f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = color
        paint.alpha = 240
        canvas.drawPath(clefPath, paint)
    }

    private companion object {
        const val clefGlyph = "\uD834\uDD1E"
        val sharpOffsets = floatArrayOf(-3f, -1.5f, -3.5f, -2f, -0.5f, -2.5f, -1f)
        val flatOffsets = floatArrayOf(-1f, -2.5f, -0.5f, -2f, 0f, -1.5f, 0.5f)
    }
}
