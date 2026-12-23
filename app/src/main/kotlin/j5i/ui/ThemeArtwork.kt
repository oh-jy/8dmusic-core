package j5i.spatial8d.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal class ThemeArtwork {
    private val picture = Picture()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var cachedPalette: ThemeUi.Palette? = null
    private var cachedWidth = 0
    private var cachedHeight = 0
    private var cachedMuted = false
    private var opacity = 255

    fun draw(canvas: Canvas, width: Int, height: Int, palette: ThemeUi.Palette, muted: Boolean = false) {
        if (!palette.themeElementsEnabled || width <= 0 || height <= 0) return
        if (cachedPalette != palette || cachedWidth != width || cachedHeight != height || cachedMuted != muted) {
            cachedPalette = palette
            cachedWidth = width
            cachedHeight = height
            cachedMuted = muted
            val recording = picture.beginRecording(width, height)
            val scale = minOf(width / 360f, height / if (muted) 84f else 150f)
            recording.scale(scale, scale)
            opacity = if (muted) 55 else 230
            drawScene(recording, width / scale, height / scale, palette, muted)
            picture.endRecording()
        }
        canvas.drawPicture(picture)
    }

    private fun color(value: Int, alpha: Int = opacity, stroke: Float = 0f) {
        paint.color = value
        paint.alpha = alpha
        paint.style = if (stroke > 0f) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
    }

    private fun drawScene(canvas: Canvas, width: Float, height: Float, palette: ThemeUi.Palette, muted: Boolean) {
        val top = if (muted) 9f else 18f
        val bottom = height - if (muted) 12f else 30f
        val motifSize = if (muted) 32f else 60f
        canvas.save()
        canvas.translate(width - motifSize - 10f, top)
        canvas.scale(motifSize / 56f, motifSize / 56f)
        drawMotif(canvas, palette)
        canvas.restore()
        when (palette.themeIndex) {
            0 -> {
                color(palette.accentAlt, stroke = 1.5f)
                canvas.drawArc(-38f, bottom - 60f, 120f, bottom + 20f, 210f, 210f, false, paint)
                canvas.drawArc(-18f, bottom - 45f, 100f, bottom + 9f, 210f, 210f, false, paint)
            }
            1 -> {
                color(palette.accentAlt, stroke = 2f)
                canvas.drawArc(-35f, bottom - 36f, 110f, bottom + 30f, 190f, 150f, false, paint)
            }
            2 -> {
                color(palette.accentAlt, stroke = .7f)
                for (index in 0..4) {
                    canvas.drawLine(12f + index * 13f, bottom - 50f, 12f + index * 13f, bottom, paint)
                    canvas.drawLine(12f, bottom - index * 12f, 64f, bottom - index * 12f, paint)
                }
            }
            3, 7 -> {
                canvas.save()
                canvas.translate(12f, bottom - 45f)
                canvas.scale(.7f, .7f)
                drawMotif(canvas, palette)
                canvas.restore()
            }
            4 -> {
                color(palette.accentAlt, stroke = 1.2f)
                canvas.drawLine(16f, bottom, 34f, bottom - 29f, paint)
                canvas.drawLine(34f, bottom - 29f, 64f, bottom - 17f, paint)
                star(canvas, 16f, bottom, 4f, palette.accent)
                star(canvas, 34f, bottom - 29f, 5f, palette.accentAlt)
                star(canvas, 64f, bottom - 17f, 3f, palette.accent)
            }
            5, 8, 11 -> ribbon(canvas, width, bottom - 26f, palette)
            6 -> {
                color(palette.accentAlt, stroke = 1.6f)
                canvas.drawCircle(26f, bottom - 12f, 24f, paint)
                canvas.drawCircle(66f, bottom - 35f, 10f, paint)
            }
            9 -> {
                canvas.save()
                canvas.translate(12f, if (muted) bottom - 52f else top + 17f)
                canvas.scale(.85f, .85f)
                bell(canvas, palette)
                canvas.restore()
                for (index in 0..5) {
                    val snowX = if (index % 2 == 0) 14f + index * 3f else width - 14f - index * 3f
                    snowflake(canvas, snowX, 64f + index * (height - 82f) / 7f, 5f + index % 3, palette.text)
                }
                if (!muted) {
                    snowflake(canvas, width - 83f, top + 17f, 9f, palette.text)
                    color(palette.accentAlt, stroke = 2.5f)
                    canvas.drawArc(12f, -12f, width - 12f, 22f, 0f, 180f, false, paint)
                    for (index in 0..7) {
                        color(if (index % 2 == 0) palette.accent else palette.accentAlt)
                        canvas.drawCircle(22f + (width - 44f) * index / 7f, 12f + (index % 2) * 6f, 3.5f, paint)
                    }
                }
            }
            10 -> {
                canvas.save()
                canvas.translate(2f, bottom - 55f)
                fireworks(canvas, palette)
                canvas.restore()
                star(canvas, width * .55f, top + 12f, 3f, palette.accent)
            }
        }
    }

    private fun drawMotif(canvas: Canvas, palette: ThemeUi.Palette) {
        when (palette.themeIndex) {
            0 -> {
                color(palette.accent, stroke = 2f)
                canvas.drawOval(3f, 16f, 53f, 40f, paint)
                canvas.save()
                canvas.rotate(60f, 28f, 28f)
                canvas.drawOval(3f, 16f, 53f, 40f, paint)
                canvas.restore()
                color(palette.accentAlt)
                canvas.drawCircle(28f, 28f, 4f, paint)
            }
            1 -> {
                color(palette.accent, stroke = 2.5f)
                canvas.drawCircle(28f, 28f, 12f, paint)
                for (index in 0..7) {
                    val angle = index * PI / 4
                    canvas.drawLine(28f + cos(angle).toFloat() * 18f, 28f + sin(angle).toFloat() * 18f,
                        28f + cos(angle).toFloat() * 25f, 28f + sin(angle).toFloat() * 25f, paint)
                }
            }
            2 -> {
                color(palette.accent, stroke = 1.5f)
                path.reset()
                path.moveTo(28f, 3f)
                path.lineTo(51f, 20f)
                path.lineTo(42f, 48f)
                path.lineTo(14f, 48f)
                path.lineTo(5f, 20f)
                path.close()
                canvas.drawPath(path, paint)
                canvas.drawLine(5f, 20f, 51f, 20f, paint)
                canvas.drawLine(28f, 3f, 42f, 48f, paint)
                canvas.drawLine(28f, 3f, 14f, 48f, paint)
            }
            3 -> {
                color(palette.accent, stroke = 2f)
                for (index in 0..5) {
                    canvas.save()
                    canvas.rotate(index * 60f, 28f, 28f)
                    canvas.drawOval(21f, 5f, 35f, 31f, paint)
                    canvas.restore()
                }
                color(palette.accentAlt)
                canvas.drawCircle(28f, 28f, 5f, paint)
            }
            4 -> {
                color(palette.accentAlt)
                path.reset()
                path.moveTo(33f, 6f)
                path.cubicTo(5f, 5f, 0f, 42f, 26f, 48f)
                path.cubicTo(39f, 51f, 47f, 44f, 49f, 35f)
                path.cubicTo(27f, 44f, 15f, 18f, 33f, 6f)
                path.close()
                canvas.drawPath(path, paint)
                star(canvas, 46f, 43f, 5f, palette.accent)
            }
            5 -> {
                star(canvas, 28f, 27f, 23f, palette.accentAlt)
                star(canvas, 28f, 27f, 11f, palette.accent)
            }
            6 -> {
                color(palette.accent, stroke = 2f)
                canvas.drawCircle(23f, 32f, 17f, paint)
                color(palette.accentAlt, stroke = 1.5f)
                canvas.drawArc(11f, 20f, 35f, 44f, 208f, 72f, false, paint)
                canvas.drawCircle(44f, 15f, 9f, paint)
                canvas.drawCircle(46f, 39f, 4f, paint)
            }
            7 -> {
                color(palette.accentAlt, stroke = 2f)
                path.reset()
                path.moveTo(6f, 48f)
                path.cubicTo(3f, 16f, 23f, 3f, 50f, 5f)
                path.cubicTo(52f, 35f, 35f, 51f, 6f, 48f)
                canvas.drawPath(path, paint)
                canvas.drawLine(6f, 48f, 43f, 12f, paint)
                canvas.drawLine(20f, 34f, 19f, 18f, paint)
                canvas.drawLine(31f, 24f, 43f, 25f, paint)
            }
            8 -> ribbon(canvas, 64f, 21f, palette)
            9 -> christmasTree(canvas, palette)
            10 -> fireworks(canvas, palette)
            11 -> {
                ribbon(canvas, 70f, 20f, palette)
                for (index in 0..5) {
                    canvas.save()
                    canvas.rotate(index * 23f, 8f + index * 9f, 37f)
                    color(if (index % 2 == 0) palette.accent else palette.accentAlt)
                    canvas.drawRect(8f + index * 9f, 33f, 11f + index * 9f, 41f, paint)
                    canvas.restore()
                }
            }
        }
    }

    private fun star(canvas: Canvas, centerX: Float, centerY: Float, radius: Float, tint: Int) {
        color(tint)
        path.reset()
        for (index in 0..9) {
            val angle = -PI / 2 + index * PI / 5
            val length = if (index % 2 == 0) radius else radius * .43f
            val pointX = centerX + cos(angle).toFloat() * length
            val pointY = centerY + sin(angle).toFloat() * length
            if (index == 0) path.moveTo(pointX, pointY) else path.lineTo(pointX, pointY)
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun christmasTree(canvas: Canvas, palette: ThemeUi.Palette) {
        color(0xffb48140.toInt())
        canvas.drawRoundRect(24f, 43f, 32f, 55f, 2f, 2f, paint)
        color(palette.accentAlt)
        path.reset()
        path.moveTo(28f, 5f)
        path.lineTo(12f, 24f)
        path.lineTo(19f, 24f)
        path.lineTo(6f, 37f)
        path.lineTo(15f, 37f)
        path.lineTo(1f, 50f)
        path.lineTo(55f, 50f)
        path.lineTo(41f, 37f)
        path.lineTo(50f, 37f)
        path.lineTo(37f, 24f)
        path.lineTo(44f, 24f)
        path.close()
        canvas.drawPath(path, paint)
        color(palette.accent, stroke = 3f)
        canvas.drawLine(20f, 23f, 36f, 27f, paint)
        canvas.drawLine(14f, 36f, 43f, 41f, paint)
        color(palette.accent)
        canvas.drawCircle(22f, 32f, 3f, paint)
        canvas.drawCircle(34f, 44f, 3f, paint)
        star(canvas, 28f, 6f, 6f, 0xffffcf62.toInt())
    }

    private fun bell(canvas: Canvas, palette: ThemeUi.Palette) {
        color(0xffffcf62.toInt(), stroke = 2.5f)
        canvas.drawCircle(28f, 9f, 4f, paint)
        color(0xffffcf62.toInt())
        path.reset()
        path.moveTo(9f, 41f)
        path.cubicTo(19f, 31f, 11f, 14f, 28f, 14f)
        path.cubicTo(45f, 14f, 37f, 31f, 47f, 41f)
        path.close()
        canvas.drawPath(path, paint)
        canvas.drawCircle(28f, 46f, 4f, paint)
        color(palette.accent, stroke = 3f)
        canvas.drawLine(10f, 40f, 46f, 40f, paint)
        path.reset()
        path.moveTo(28f, 15f)
        path.cubicTo(9f, -1f, 8f, 25f, 28f, 15f)
        path.cubicTo(47f, -1f, 49f, 25f, 28f, 15f)
        canvas.drawPath(path, paint)
    }

    private fun snowflake(canvas: Canvas, centerX: Float, centerY: Float, radius: Float, tint: Int) {
        color(tint, stroke = 1.2f)
        for (index in 0..5) {
            canvas.save()
            canvas.rotate(index * 60f, centerX, centerY)
            canvas.drawLine(centerX, centerY, centerX, centerY - radius, paint)
            canvas.drawLine(centerX, centerY - radius * .55f, centerX - radius * .3f, centerY - radius * .8f, paint)
            canvas.drawLine(centerX, centerY - radius * .55f, centerX + radius * .3f, centerY - radius * .8f, paint)
            canvas.restore()
        }
    }

    private fun fireworks(canvas: Canvas, palette: ThemeUi.Palette) {
        for (index in 0..11) {
            val angle = index * PI / 6
            color(if (index % 2 == 0) palette.accent else palette.accentAlt, stroke = 2f)
            canvas.drawLine(28f + cos(angle).toFloat() * 11f, 28f + sin(angle).toFloat() * 11f,
                28f + cos(angle).toFloat() * 23f, 28f + sin(angle).toFloat() * 23f, paint)
        }
        star(canvas, 28f, 28f, 5f, palette.accent)
    }

    private fun ribbon(canvas: Canvas, width: Float, top: Float, palette: ThemeUi.Palette) {
        color(palette.accentAlt, stroke = 3.5f)
        path.reset()
        path.moveTo(2f, top + 14f)
        path.cubicTo(width * .3f, top - 18f, width * .6f, top + 40f, width - 2f, top)
        canvas.drawPath(path, paint)
        color(palette.accent, stroke = 1.5f)
        canvas.save()
        canvas.translate(0f, 6f)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}
