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
        if (muted && palette.themeIndex in 9..17) return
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
            5, 8 -> ribbon(canvas, width, bottom - 26f, palette)
            6 -> {
                color(palette.accentAlt, stroke = 1.6f)
                canvas.drawCircle(26f, bottom - 12f, 24f, paint)
                canvas.drawCircle(66f, bottom - 35f, 10f, paint)
            }
            9 -> {
                // 圣诞场景分出远景雪花、中景树和前景角色，避免四个图标平铺。
                for (index in 0..4) {
                    val snowX = 28f + index * (width - 56f) / 4f
                    snowflake(canvas, snowX, top + 18f + (index % 2) * 12f, 4f + index % 2, palette.text)
                }
                stamp(canvas, width * .5f - 28f, top + 20f, 1.05f) { christmasTree(it, palette) }
                stamp(canvas, 10f, bottom - 40f, .7f) { snowman(it, palette) }
                stamp(canvas, width - 54f, bottom - 36f, .62f) { santa(it, palette) }
                star(canvas, width * .5f, top + 18f, 4f, 0xffffcf62.toInt())
                color(palette.accentAlt, alpha = 100, stroke = 1f)
                canvas.drawArc(75f, -12f, width - 78f, 18f, 0f, 180f, false, paint)
            }
            10 -> {
                canvas.save()
                canvas.translate(2f, bottom - 55f)
                fireworks(canvas, palette)
                canvas.restore()
                star(canvas, width * .55f, top + 12f, 3f, palette.accent)
            }
            11 -> {
                // 节庆场景以中央灯笼为中景，礼盒压在底部，星点留白穿插。
                stamp(canvas, width * .5f - 30f, top + 8f, 1.05f) { lantern(it, palette) }
                stamp(canvas, 22f, bottom - 39f, .72f) { gift(it, palette) }
                stamp(canvas, width - 58f, bottom - 32f, .58f) { gift(it, palette) }
                for (index in 0..4) {
                    val x = 26f + index * (width - 52f) / 4f
                    val y = top + 34f + (index % 2) * 18f
                    star(canvas, x, y, 2.5f + index % 2, if (index % 2 == 0) palette.accent else palette.accentAlt)
                }
                color(palette.accentAlt, alpha = 90, stroke = 1f)
                canvas.drawArc(75f, -18f, width - 78f, 30f, 0f, 180f, false, paint)
            }
            12 -> {
                ribbon(canvas, width, bottom - 22f, palette)
                stamp(canvas, width * .58f, bottom - 50f, .58f) { gourd(it, palette) }
            }
            13 -> {
                color(palette.accentAlt, alpha = 150, stroke = 2f)
                canvas.drawArc(-28f, bottom - 62f, width * .7f, bottom + 20f, 205f, 145f, false, paint)
                canvas.drawArc(width * .25f, bottom - 42f, width + 28f, bottom + 26f, 195f, 150f, false, paint)
                star(canvas, width * .72f, top + 28f, 5f, palette.accent)
            }
            14 -> {
                color(palette.accentAlt, alpha = 170, stroke = 2.2f)
                canvas.drawArc(8f, bottom - 58f, 100f, bottom + 16f, 200f, 160f, false, paint)
                canvas.drawArc(36f, bottom - 45f, 128f, bottom + 20f, 205f, 140f, false, paint)
                star(canvas, width * .6f, top + 30f, 4f, palette.accent)
            }
            15 -> {
                color(palette.accentAlt, alpha = 150, stroke = 1.4f)
                for (index in 0..2) {
                    val x = width * (.26f + index * .24f)
                    canvas.drawCircle(x, top + 28f + index * 14f, 2.5f, paint)
                    canvas.drawLine(x, top + 28f + index * 14f, x + 28f, bottom - 24f, paint)
                }
                star(canvas, width * .78f, top + 22f, 5f, palette.accent)
            }
            16 -> {
                color(palette.accentAlt, alpha = 150, stroke = 2f)
                canvas.drawArc(8f, bottom - 68f, 84f, bottom + 10f, 195f, 150f, false, paint)
                canvas.drawArc(width - 92f, bottom - 60f, width - 10f, bottom + 12f, 195f, 150f, false, paint)
                color(palette.accent, alpha = 180, stroke = 1.2f)
                canvas.drawLine(32f, bottom - 24f, 48f, bottom - 58f, paint)
                canvas.drawLine(48f, bottom - 58f, 64f, bottom - 28f, paint)
            }
            17 -> {
                color(palette.accentAlt, alpha = 150, stroke = 2f)
                canvas.drawCircle(width * .3f, bottom - 28f, 24f, paint)
                canvas.drawCircle(width * .3f, bottom - 28f, 13f, paint)
                color(palette.accent, alpha = 170, stroke = 1.5f)
                canvas.drawArc(width * .54f, bottom - 50f, width * .9f, bottom + 12f, 205f, 145f, false, paint)
                star(canvas, width * .76f, top + 26f, 4f, palette.accentAlt)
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
            11 -> lantern(canvas, palette)
            12 -> gourd(canvas, palette)
            13 -> {
                color(palette.accent, stroke = 2f)
                canvas.drawArc(4f, 14f, 52f, 52f, 200f, 140f, false, paint)
                color(palette.accentAlt)
                canvas.drawCircle(44f, 16f, 5f, paint)
            }
            14 -> {
                color(palette.accentAlt, stroke = 2f)
                canvas.drawOval(10f, 8f, 43f, 50f, paint)
                canvas.drawLine(28f, 9f, 28f, 50f, paint)
                color(palette.accent)
                canvas.drawCircle(42f, 16f, 4f, paint)
            }
            15 -> {
                color(palette.accentAlt, stroke = 1.5f)
                canvas.drawLine(7f, 42f, 28f, 16f, paint)
                canvas.drawLine(28f, 16f, 50f, 34f, paint)
                star(canvas, 7f, 42f, 4f, palette.accent)
                star(canvas, 28f, 16f, 5f, palette.accentAlt)
                star(canvas, 50f, 34f, 4f, palette.accent)
            }
            16 -> {
                color(palette.accent, stroke = 2f)
                path.reset()
                path.moveTo(28f, 51f)
                path.cubicTo(9f, 37f, 12f, 10f, 28f, 6f)
                path.cubicTo(44f, 10f, 47f, 37f, 28f, 51f)
                canvas.drawPath(path, paint)
                color(palette.accentAlt, stroke = 1.5f)
                canvas.drawLine(28f, 8f, 28f, 49f, paint)
            }
            17 -> {
                color(palette.accentAlt, stroke = 2f)
                canvas.drawCircle(28f, 28f, 20f, paint)
                canvas.drawCircle(28f, 28f, 9f, paint)
                color(palette.accent)
                canvas.drawCircle(28f, 28f, 3f, paint)
            }
        }
    }

    private fun stamp(canvas: Canvas, left: Float, top: Float, scale: Float, motif: (Canvas) -> Unit) {
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        motif(canvas)
        canvas.restoreToCount(save)
    }

    private fun snowman(canvas: Canvas, palette: ThemeUi.Palette) {
        color(0xfff2f6ed.toInt())
        canvas.drawCircle(28f, 39f, 15f, paint)
        canvas.drawCircle(28f, 20f, 11f, paint)
        color(palette.accentAlt)
        canvas.drawRoundRect(18f, 3f, 38f, 13f, 2f, 2f, paint)
        canvas.drawRoundRect(14f, 11f, 42f, 15f, 2f, 2f, paint)
        color(palette.accent)
        canvas.drawRoundRect(16f, 27f, 40f, 32f, 2f, 2f, paint)
        canvas.drawRoundRect(33f, 30f, 39f, 41f, 2f, 2f, paint)
        color(0xff273c32.toInt())
        canvas.drawCircle(24f, 19f, 1.4f, paint)
        canvas.drawCircle(32f, 19f, 1.4f, paint)
        canvas.drawCircle(27f, 37f, 1.5f, paint)
        canvas.drawCircle(27f, 45f, 1.5f, paint)
        color(0xffd77828.toInt(), stroke = 2.5f)
        canvas.drawLine(28f, 23f, 35f, 24f, paint)
        color(0xffa47850.toInt(), stroke = 2f)
        canvas.drawLine(14f, 36f, 6f, 29f, paint)
        canvas.drawLine(42f, 36f, 50f, 29f, paint)
    }

    private fun santa(canvas: Canvas, palette: ThemeUi.Palette) {
        color(0xfff6ead6.toInt())
        canvas.drawOval(10f, 16f, 46f, 54f, paint)
        color(0xffe8b996.toInt())
        canvas.drawOval(16f, 19f, 40f, 39f, paint)
        color(palette.accent)
        path.reset()
        path.moveTo(12f, 21f)
        path.cubicTo(15f, -2f, 42f, -2f, 48f, 12f)
        path.lineTo(34f, 10f)
        path.lineTo(43f, 23f)
        path.close()
        canvas.drawPath(path, paint)
        color(0xfff6ead6.toInt())
        canvas.drawRoundRect(10f, 18f, 45f, 25f, 3f, 3f, paint)
        canvas.drawCircle(47f, 12f, 5f, paint)
        canvas.drawOval(15f, 33f, 29f, 41f, paint)
        canvas.drawOval(27f, 33f, 41f, 41f, paint)
        color(0xff3b3029.toInt())
        canvas.drawCircle(22f, 29f, 1.4f, paint)
        canvas.drawCircle(34f, 29f, 1.4f, paint)
        color(0xffc67760.toInt())
        canvas.drawCircle(28f, 34f, 3f, paint)
    }

    private fun reindeer(canvas: Canvas, palette: ThemeUi.Palette) {
        color(0xffb88a58.toInt(), stroke = 2.8f)
        canvas.drawLine(19f, 24f, 12f, 7f, paint)
        canvas.drawLine(12f, 7f, 13f, 1f, paint)
        canvas.drawLine(14f, 12f, 6f, 8f, paint)
        canvas.drawLine(37f, 24f, 44f, 7f, paint)
        canvas.drawLine(44f, 7f, 43f, 1f, paint)
        canvas.drawLine(42f, 12f, 50f, 8f, paint)
        color(0xffb88a58.toInt())
        canvas.drawOval(6f, 20f, 24f, 30f, paint)
        canvas.drawOval(32f, 20f, 50f, 30f, paint)
        canvas.drawOval(15f, 19f, 41f, 52f, paint)
        color(0xffe9c99b.toInt())
        canvas.drawOval(19f, 35f, 37f, 49f, paint)
        color(0xff342920.toInt())
        canvas.drawCircle(22f, 32f, 1.6f, paint)
        canvas.drawCircle(34f, 32f, 1.6f, paint)
        color(palette.accent)
        canvas.drawCircle(28f, 39f, 4.2f, paint)
        color(palette.accentAlt, stroke = 3f)
        canvas.drawLine(21f, 52f, 35f, 52f, paint)
    }

    private fun lantern(canvas: Canvas, palette: ThemeUi.Palette) {
        color(palette.accentAlt, stroke = 1.6f)
        canvas.drawLine(28f, 0f, 28f, 8f, paint)
        color(palette.accent)
        canvas.drawOval(9f, 10f, 47f, 44f, paint)
        color(palette.accentAlt, stroke = 1.4f)
        canvas.drawOval(18f, 10f, 38f, 44f, paint)
        canvas.drawLine(28f, 11f, 28f, 43f, paint)
        color(palette.accentAlt)
        canvas.drawRoundRect(18f, 7f, 38f, 12f, 2f, 2f, paint)
        canvas.drawRoundRect(18f, 42f, 38f, 46f, 2f, 2f, paint)
        color(palette.accentAlt, stroke = 2f)
        canvas.drawLine(24f, 47f, 23f, 54f, paint)
        canvas.drawLine(28f, 47f, 28f, 56f, paint)
        canvas.drawLine(32f, 47f, 33f, 54f, paint)
    }

    private fun gift(canvas: Canvas, palette: ThemeUi.Palette) {
        color(palette.accent)
        canvas.drawRoundRect(9f, 25f, 47f, 53f, 3f, 3f, paint)
        canvas.drawRoundRect(6f, 19f, 50f, 28f, 2f, 2f, paint)
        color(palette.accentAlt)
        canvas.drawRect(25f, 20f, 31f, 53f, paint)
        color(palette.accentAlt, stroke = 3f)
        path.reset()
        path.moveTo(28f, 20f)
        path.cubicTo(5f, 19f, 13f, -3f, 28f, 20f)
        path.cubicTo(43f, -3f, 51f, 19f, 28f, 20f)
        canvas.drawPath(path, paint)
    }

    private fun gourd(canvas: Canvas, palette: ThemeUi.Palette) {
        color(palette.accent)
        canvas.drawCircle(28f, 20f, 11f, paint)
        canvas.drawOval(12f, 27f, 44f, 55f, paint)
        color(palette.accentAlt, stroke = 3f)
        canvas.drawLine(28f, 9f, 31f, 2f, paint)
        canvas.drawArc(29f, 0f, 48f, 13f, 0f, 180f, false, paint)
        canvas.drawLine(20f, 29f, 37f, 29f, paint)
        color(palette.accentAlt)
        canvas.drawOval(11f, 2f, 28f, 9f, paint)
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
