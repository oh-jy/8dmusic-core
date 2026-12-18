package j5i.spatial8d.ui

import android.app.Activity
import android.content.Context
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.SeekBar
import android.widget.SpinnerAdapter
import android.content.res.ColorStateList
import android.graphics.Color
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils

object ThemeUi {
    const val TEXT_TITLE = 14f
    const val TEXT_SECTION = 12f
    const val TEXT_BODY = 11f
    const val TEXT_META = 10f
    const val TEXT_CAPTION = 9f
    const val PAGE_INSET = 12f
    const val SECTION_GAP = 12f
    const val ITEM_GAP = 6f
    const val CARD_RADIUS = 14f
    const val SHEET_RADIUS = 18f
    var metrics = UiMetrics()
    const val ROLE_TEXT = "role_text"
    const val ROLE_SUB = "role_sub"
    const val ROLE_FAINT = "role_faint"
    const val ROLE_ACCENT = "role_accent"
    const val ROLE_DARK_INK = "role_dark_ink"
    const val ROLE_CONTROL = "role_control"
    const val ROLE_HOME_CONTROL = "role_home_control"
    const val ROLE_ACCENT_FILL = "role_accent_fill"
    const val ROLE_SURFACE_ALT = "role_surface_alt"
    const val ROLE_SURFACE = "role_surface"

    enum class Finish { FLAT, SOFT, VIBRANT, GLASS, FROSTED, AURORA }

    data class Palette(
        val background: Int,
        val surface: Int,
        val surfaceAlt: Int,
        val divider: Int,
        val text: Int,
        val sub: Int,
        val faint: Int,
        val control: Int,
        val controlText: Int,
        val accent: Int,
        val darkInk: Int,
        val accentAlt: Int = accent,
        val finish: Finish = Finish.FLAT
    )

    var colorTheme: Int = 0

    var playbackAccent: Int = 0xff5b8def.toInt()

    /** 内置配色数量；设置页与新主题接入都以此为准。 */
    fun themeCount(): Int = 9

    /**
     * 旧版本配色索引迁移到当前列表。
     * 旧列表：0 蓝 / 1 绿 / 2 橙 / 3 灰 / 4 玫瑰 / 5 紫 / 6 雾霭蓝 / 7 焕彩 / 8 玻璃 / 9 磨砂 / 10 极光。
     * 已移除的清新绿与雾霭蓝按相近色相回落到极光与玻璃，其余顺移。
     */
    fun migrateLegacyTheme(index: Int): Int = when (index) {
        0 -> 0
        1 -> 8
        2 -> 1
        3 -> 2
        4 -> 3
        5 -> 4
        6 -> 6
        7 -> 5
        8 -> 6
        9 -> 7
        10 -> 8
        else -> 0
    }

    fun palette(dark: Boolean): Palette {
        val key = (colorTheme shl 1) or (if (dark) 1 else 0)
        paletteCache[key]?.let { return it }
        return buildPalette(dark).also { paletteCache[key] = it }
    }

    private val paletteCache = HashMap<Int, Palette>()

    private fun buildPalette(dark: Boolean): Palette {
        val base = if (dark) Palette(
        background = 0xff101319.toInt(),
        surface = 0xff171b23.toInt(),
        surfaceAlt = 0xff202634.toInt(),
        divider = 0xff303b50.toInt(),
        text = 0xffeef3fb.toInt(),
        sub = 0xffa8b6cc.toInt(),
        faint = 0xff98a7bf.toInt(),
        control = 0xff273144.toInt(),
        controlText = 0xffdfe7f4.toInt(),
        accent = 0xff6aa8ff.toInt(),
        accentAlt = 0xff7cc4ff.toInt(),
        darkInk = 0xff04101f.toInt(),
        finish = Finish.SOFT
    ) else Palette(
        background = 0xffeef2f9.toInt(),
        surface = 0xffffffff.toInt(),
        surfaceAlt = 0xfff1f5fb.toInt(),
        divider = 0xffdbe4f1.toInt(),
        text = 0xff111c2a.toInt(),
        sub = 0xff4c5e76.toInt(),
        faint = 0xff586a82.toInt(),
        control = 0xffd6e0ef.toInt(),
        controlText = 0xff314055.toInt(),
        accent = 0xff1b5cb0.toInt(),
        accentAlt = 0xff27479c.toInt(),
        darkInk = 0xffffffff.toInt(),
        finish = Finish.SOFT
        )
        return when (colorTheme) {
            1 -> base.copy(background = if (dark) 0xff221812.toInt() else 0xfffdf3e9.toInt(),
                surface = if (dark) 0xff2c2018.toInt() else 0xfffffbf6.toInt(),
                surfaceAlt = if (dark) 0xff382a20.toInt() else 0xfff8ebda.toInt(),
                control = if (dark) 0xff453426.toInt() else 0xfff2e0cc.toInt(),
                divider = if (dark) 0xff533f2e.toInt() else 0xffe7d3bd.toInt(),
                accent = if (dark) 0xffffb15c.toInt() else 0xff9c4408.toInt(),
                accentAlt = if (dark) 0xffffd08a.toInt() else 0xff8a3a05.toInt(),
                text = if (dark) 0xfff8efe7.toInt() else 0xff2b1c0f.toInt(),
                sub = if (dark) 0xffd0b7a2.toInt() else 0xff6e4a2f.toInt(),
                faint = if (dark) 0xffb89f8b.toInt() else 0xff8a6649.toInt(),
                controlText = if (dark) 0xfff0e2d6.toInt() else 0xff4a3527.toInt(),
                darkInk = if (dark) 0xff341500.toInt() else Color.WHITE,
                finish = Finish.SOFT)
            2 -> base.copy(background = if (dark) 0xff1d1c18.toInt() else 0xfff3f1ec.toInt(),
                surface = if (dark) 0xff262520.toInt() else 0xfffdfcf9.toInt(),
                surfaceAlt = if (dark) 0xff31302a.toInt() else 0xffece9e1.toInt(),
                control = if (dark) 0xff3d3b33.toInt() else 0xffe4e0d6.toInt(),
                divider = if (dark) 0xff4a473d.toInt() else 0xffd7d2c6.toInt(),
                accent = if (dark) 0xffd9c9ad.toInt() else 0xff60533c.toInt(),
                accentAlt = if (dark) 0xffeadcc4.toInt() else 0xff514836.toInt(),
                text = if (dark) 0xfff1eee7.toInt() else 0xff221f18.toInt(),
                sub = if (dark) 0xffbcb5a6.toInt() else 0xff5b5446.toInt(),
                faint = if (dark) 0xffa49c8d.toInt() else 0xff746c5c.toInt(),
                controlText = if (dark) 0xffece6db.toInt() else 0xff403a30.toInt(),
                darkInk = if (dark) 0xff2a2114.toInt() else Color.WHITE,
                finish = Finish.SOFT)
            3 -> base.copy(background = if (dark) 0xff24181d.toInt() else 0xfffdf0f4.toInt(),
                surface = if (dark) 0xff2e2027.toInt() else 0xfffffafb.toInt(),
                surfaceAlt = if (dark) 0xff3b2a33.toInt() else 0xfff8e5ec.toInt(),
                control = if (dark) 0xff47333e.toInt() else 0xfff2dbe3.toInt(),
                divider = if (dark) 0xff553d49.toInt() else 0xffe7ced8.toInt(),
                accent = if (dark) 0xffffabc0.toInt() else 0xff9c2848.toInt(),
                accentAlt = if (dark) 0xffffc2cf.toInt() else 0xff85264d.toInt(),
                text = if (dark) 0xfff9eef2.toInt() else 0xff29151c.toInt(),
                sub = if (dark) 0xffcbaeb9.toInt() else 0xff6b4451.toInt(),
                faint = if (dark) 0xffb397a3.toInt() else 0xff86606d.toInt(),
                controlText = if (dark) 0xfff5e4ea.toInt() else 0xff47232e.toInt(),
                darkInk = if (dark) 0xff350c1a.toInt() else Color.WHITE,
                finish = Finish.SOFT)
            4 -> base.copy(background = if (dark) 0xff1b1828.toInt() else 0xfff2effc.toInt(),
                surface = if (dark) 0xff242031.toInt() else 0xfffcfbff.toInt(),
                surfaceAlt = if (dark) 0xff2f2942.toInt() else 0xffebe6f9.toInt(),
                control = if (dark) 0xff3a3352.toInt() else 0xffe1daf3.toInt(),
                divider = if (dark) 0xff463d62.toInt() else 0xffd3cbe9.toInt(),
                accent = if (dark) 0xffc9b2ff.toInt() else 0xff5a3f96.toInt(),
                accentAlt = if (dark) 0xffb49aff.toInt() else 0xff47408f.toInt(),
                text = if (dark) 0xfff2eefc.toInt() else 0xff1b1530.toInt(),
                sub = if (dark) 0xffb8aecf.toInt() else 0xff53496f.toInt(),
                faint = if (dark) 0xffa397bd.toInt() else 0xff6f6588.toInt(),
                controlText = if (dark) 0xffece6f8.toInt() else 0xff332c49.toInt(),
                darkInk = if (dark) 0xff1c0d36.toInt() else Color.WHITE,
                finish = Finish.SOFT)
            5 -> base.copy(background = if (dark) 0xff17131f.toInt() else 0xfffbf4ff.toInt(),
                surface = if (dark) 0xff221b2d.toInt() else 0xffffffff.toInt(),
                surfaceAlt = if (dark) 0xff2c2339.toInt() else 0xfff6ecff.toInt(),
                control = if (dark) 0xff372c48.toInt() else 0xffefe2ff.toInt(),
                divider = if (dark) 0xff463a5b.toInt() else 0xffe5d5f7.toInt(),
                accent = if (dark) 0xffc084fc.toInt() else 0xff8b3fd9.toInt(),
                accentAlt = if (dark) 0xffff7ab8.toInt() else 0xffc9317f.toInt(),
                text = if (dark) 0xfff4effb.toInt() else 0xff221631.toInt(),
                sub = if (dark) 0xffb6a8c9.toInt() else 0xff5f4d75.toInt(),
                faint = if (dark) 0xffa99bbd.toInt() else 0xff75647f.toInt(),
                controlText = if (dark) 0xffefe6fb.toInt() else 0xff342347.toInt(),
                darkInk = if (dark) 0xff1c0a2b.toInt() else Color.WHITE,
                finish = Finish.VIBRANT)
            6 -> base.copy(background = if (dark) 0xff0f1720.toInt() else 0xffeef6fd.toInt(),
                surface = if (dark) 0xec16222d.toInt() else 0xf7ffffff.toInt(),
                surfaceAlt = if (dark) 0xe61d2d3b.toInt() else 0xf0e7f2fc.toInt(),
                control = if (dark) 0xe624374a.toInt() else 0xebdcedfb.toInt(),
                divider = if (dark) 0xff33506a.toInt() else 0xffcfe3f4.toInt(),
                accent = if (dark) 0xff67d4ff.toInt() else 0xff0a76b0.toInt(),
                accentAlt = if (dark) 0xffa78bfa.toInt() else 0xff6d5ce0.toInt(),
                text = if (dark) 0xffeaf4ff.toInt() else 0xff102b3a.toInt(),
                sub = if (dark) 0xffa9c1d8.toInt() else 0xff4a6a80.toInt(),
                faint = if (dark) 0xff93aec7.toInt() else 0xff587589.toInt(),
                controlText = if (dark) 0xffe3f1fb.toInt() else 0xff213c4d.toInt(),
                darkInk = if (dark) 0xff04283a.toInt() else Color.WHITE,
                finish = Finish.GLASS)
            7 -> base.copy(background = if (dark) 0xff1c1e1d.toInt() else 0xfff1f3f1.toInt(),
                surface = if (dark) 0xff252827.toInt() else 0xfffafbfa.toInt(),
                surfaceAlt = if (dark) 0xff303432.toInt() else 0xffeaeeeb.toInt(),
                control = if (dark) 0xff3a3f3c.toInt() else 0xffe2e7e3.toInt(),
                divider = if (dark) 0xff474c48.toInt() else 0xffd5dcd7.toInt(),
                accent = if (dark) 0xff9fd3b8.toInt() else 0xff4a7f66.toInt(),
                accentAlt = if (dark) 0xffc9c1a8.toInt() else 0xff7a6d4a.toInt(),
                text = if (dark) 0xffedf1ee.toInt() else 0xff1c2420.toInt(),
                sub = if (dark) 0xffaeb8b2.toInt() else 0xff52625a.toInt(),
                faint = if (dark) 0xff98a39c.toInt() else 0xff65746b.toInt(),
                controlText = if (dark) 0xffe9ede9.toInt() else 0xff303a34.toInt(),
                darkInk = if (dark) 0xff12291f.toInt() else Color.WHITE,
                finish = Finish.FROSTED)
            8 -> base.copy(background = if (dark) 0xff08161a.toInt() else 0xffebf8f5.toInt(),
                surface = if (dark) 0xff0e2026.toInt() else 0xfff9fefd.toInt(),
                surfaceAlt = if (dark) 0xff132b33.toInt() else 0xffdff3ef.toInt(),
                control = if (dark) 0xff183740.toInt() else 0xffd2ece7.toInt(),
                divider = if (dark) 0xff21454f.toInt() else 0xffc3e2dc.toInt(),
                accent = if (dark) 0xff43e0b0.toInt() else 0xff087f65.toInt(),
                accentAlt = if (dark) 0xff7aa2ff.toInt() else 0xff2c5dc4.toInt(),
                text = if (dark) 0xffe8fbf6.toInt() else 0xff0c2924.toInt(),
                sub = if (dark) 0xffa3c9c2.toInt() else 0xff426b62.toInt(),
                faint = if (dark) 0xff8db6af.toInt() else 0xff54786f.toInt(),
                controlText = if (dark) 0xffe2f7f2.toInt() else 0xff173f36.toInt(),
                darkInk = if (dark) 0xff03241b.toInt() else Color.WHITE,
                finish = Finish.AURORA)
            else -> base
        }
    }

    fun dp(context: Context, v: Float): Int =
        (v * context.resources.displayMetrics.density + 0.5f).toInt()

    fun space(context: Context, value: Float): Int = dp(context, value * metrics.spacingScale)

    fun controlHeight(context: Context, value: Float = 40f): Int = dp(context,
        (value * maxOf(metrics.spacingScale, context.resources.configuration.fontScale)).coerceAtLeast(minOf(value, 40f)))

    fun bg(view: View, color: Int, radiusDp: Float) {
        view.background = bgDrawable(view.context, color, radiusDp)
    }

    fun applyBackground(view: View, p: Palette) {
        view.background = backgroundDrawable(view.context, p)
    }

    fun backgroundDrawable(context: Context, p: Palette): Drawable {
        if (p.finish == Finish.FLAT) return ColorDrawable(p.background)
        return StyleDrawable(0f).apply {
            tagColor = p.background
            orientation = GradientDrawable.Orientation.TL_BR
            colors = backgroundColors(p)
        }
    }

    /** 页面与可视化画布共用的主题渐变，保证全屏动效不再固定为纯黑或纯白。 */
    fun backgroundColors(p: Palette): IntArray = when (p.finish) {
        Finish.SOFT -> intArrayOf(
            mix(p.background, p.accent, 0.08f),
            p.background)
        Finish.VIBRANT -> intArrayOf(
            mix(p.background, p.accentAlt, 0.20f),
            p.background,
            mix(p.background, p.accent, 0.18f))
        Finish.GLASS -> intArrayOf(
            mix(p.background, p.accent, 0.24f),
            mix(p.background, p.surface, 0.12f),
            mix(p.background, p.accentAlt, 0.18f))
        Finish.FROSTED -> intArrayOf(
            lighten(p.background, 0.05f),
            p.background,
            darken(p.background, 0.04f))
        Finish.AURORA -> intArrayOf(
            mix(p.background, p.accentAlt, 0.18f),
            p.background,
            mix(p.background, p.accent, 0.22f))
        Finish.FLAT -> intArrayOf(p.background, p.background)
    }

    /**
     * 卡片内嵌可视化的背景：以卡片底色为起点和终点，
     * 中间只做轻微主题着色，避免渐变在卡片四边形成可见边界。
     */
    fun embeddedVisualColors(p: Palette): IntArray {
        val tint = if (p.finish == Finish.FLAT) 0f else 0.06f
        return intArrayOf(p.surface, mix(p.surface, p.accent, tint), p.surface)
    }

    /**
     * 带有角色信息的圆角背景。主题切换时按旧调色板角色重新上色，
     * 避免渐变背景因为读不到纯色而失去主题联动。
     */
    private class StyleDrawable(val radiusDp: Float) : GradientDrawable() {
        var tagColor: Int = 0
    }

    fun alternatingRowBackground(view: View, palette: Palette, index: Int, active: Boolean) =
        bgDrawable(view.context, when {
            active -> palette.control
            index % 2 == 0 -> palette.surfaceAlt
            else -> palette.surface
        }, 8f)

    /** 列表项按压缩放反馈；不消费触摸事件，保留原有点击与滚动行为。 */
    fun pressFeedback(view: View, scale: Float = 0.985f) {
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target.animate().cancel()
                    target.animate().scaleX(scale).scaleY(scale).setDuration(90)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    target.animate().cancel()
                    target.animate().scaleX(1f).scaleY(1f).setDuration(150)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
            }
            false
        }
    }

    fun text(context: Context, value: String, sp: Float, p: Palette, bold: Boolean = false, role: String = ROLE_TEXT): TextView =
        TextView(context).apply {
            text = value
            textSize = sp
            includeFontPadding = false
            setLineSpacing(0f, 1.12f)
            setPadding(0, space(context, 2f), 0, space(context, 2f))
            if (bold) typeface = Typeface.DEFAULT_BOLD
            tag = role
            setTextColor(when (role) {
                ROLE_SUB -> p.sub
                ROLE_FAINT -> p.faint
                ROLE_ACCENT -> p.accent
                ROLE_DARK_INK -> p.darkInk
                else -> p.text
            })
        }

    fun button(context: Context, p: Palette, label: String, role: String = ROLE_CONTROL, minHeightDp: Float = 38f): Button =
        Button(context).apply {
            text = label
            textSize = TEXT_BODY
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = controlHeight(context, minHeightDp)
            minimumHeight = controlHeight(context, minHeightDp)
            stateListAnimator = null
            setPadding(space(context, PAGE_INSET), 0, space(context, PAGE_INSET), 0)
            tag = role
            applyButton(this, p)
        }

    fun button(context: Context, p: Palette, label: String, onClick: (View) -> Unit): Button =
        button(context, p, label).apply { setOnClickListener(onClick) }

    fun button(context: Context, p: Palette, label: String, role: String, onClick: (View) -> Unit): Button =
        button(context, p, label, role).apply { setOnClickListener(onClick) }

    fun button(context: Context, p: Palette, label: String, role: String, minHeightDp: Float,
               onClick: (View) -> Unit): Button =
        button(context, p, label, role, minHeightDp).apply { setOnClickListener(onClick) }

    fun input(context: Context, p: Palette, hintText: String): EditText =
        EditText(context).apply {
            hint = hintText
            textSize = TEXT_BODY
            setSingleLine()
            setTextColor(p.text)
            setHintTextColor(p.faint)
            setPadding(space(context, 10f), 0, space(context, 10f), 0)
            background = bgDrawable(context, p.control, 8f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, controlHeight(context)).apply {
                bottomMargin = space(context, ITEM_GAP)
            }
        }

    fun applyTheme(view: View, p: Palette, previous: Palette? = null) {
        when (view) {
            is EditText -> {
                view.setTextColor(p.text)
                view.setHintTextColor(p.faint)
                view.background = bgDrawable(view.context, p.control, 8f)
            }
            is Button -> applyButton(view, p)
            is TextView -> {
                val role = view.tag as? String ?: ROLE_TEXT
                view.setTextColor(when (role) {
                    ROLE_SUB -> p.sub
                    ROLE_FAINT -> p.faint
                    ROLE_ACCENT -> p.accent
                    ROLE_DARK_INK -> p.darkInk
                    ROLE_CONTROL -> p.controlText
                    else -> p.text
                })
            }
            is SwitchCompat -> view.setTextColor(p.text)
        }
        if (view.tag == "card") {
            bg(view, p.surface, 14f)
        } else if (view !is Button) {
            val olds = listOfNotNull(previous) + listOf(palette(true), palette(false))
            val themed = view.background as? StyleDrawable
            if (themed != null) {
                // 主题切换时角色色仍指向旧调色板，按角色映射到新配色。
                val color = themed.tagColor
                val role = olds.firstNotNullOfOrNull { old ->
                    when (color) {
                        old.surface -> p.surface
                        old.surfaceAlt -> p.surfaceAlt
                        old.control -> p.control
                        else -> null
                    }
                }
                val isBackground = olds.any { color == it.background }
                when {
                    isBackground -> view.background = backgroundDrawable(view.context, p)
                    role != null -> view.background = bgDrawable(view.context, role, themed.radiusDp)
                }
            } else {
                // 兼容直接创建的纯色背景；未识别的语义色保持原样。
                val background = view.background as? GradientDrawable
                val color = background?.color?.defaultColor
                olds.forEach { old ->
                    when (color) {
                        old.surface -> background.setColor(p.surface)
                        old.control -> background.setColor(p.control)
                        old.surfaceAlt -> background.setColor(p.surfaceAlt)
                    }
                }
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) applyTheme(view.getChildAt(i), p, previous)
        }
    }

    fun sheetBody(dialog: Dialog): LinearLayout? =
        dialog.findViewById<ViewGroup>(android.R.id.content)?.findViewWithTag("sheetBody")

    fun applyButton(v: Button, p: Palette) {
        val role = v.tag as? String ?: ROLE_CONTROL
        val textColor = when (role) {
            ROLE_ACCENT_FILL -> p.darkInk
            ROLE_ACCENT -> p.accent
            else -> p.controlText
        }
        v.setTextColor(textColor)
        val bg = when (role) {
            ROLE_ACCENT_FILL -> p.accent
            ROLE_SURFACE_ALT -> p.surfaceAlt
            ROLE_SURFACE -> p.surface
            ROLE_HOME_CONTROL -> if (colorTheme == 0) p.surface else p.control
            ROLE_TEXT -> null
            else -> p.control
        }
        if (bg == null) v.background = null else bg(v, bg, 8f)
    }

    fun picker(view: TextView, p: Palette) {
        view.setTextColor(p.controlText)
        view.background = bgDrawable(view.context, p.control, 8f)
    }

    fun divider(context: Context, p: Palette, heightDp: Float = 1f): View =
        View(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, heightDp)
            )
            setBackgroundColor(p.divider)
        }

    fun card(context: Context, p: Palette, block: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            bg(this, p.surface, CARD_RADIUS)
            setPadding(space(context, PAGE_INSET), space(context, 8f), space(context, PAGE_INSET), space(context, 8f))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(space(context, 10f), space(context, 8f), space(context, 10f), 0)
            layoutParams = lp
            tag = "card"
            block()
        }

    fun row(context: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            this.gravity = gravity
        }

    fun showSheet(
        context: Context,
        p: Palette,
        title: String,
        subtitle: String? = null,
        cancelLabel: String? = "取消",
        onCancel: (() -> Unit)? = null,
        fullHeight: Boolean = false,
        scrollable: Boolean = true,
        compactPicker: Boolean = false,
        block: LinearLayout.() -> Unit
    ): Dialog {
        var dlg: Dialog? = null
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(space(context, PAGE_INSET), 0, space(context, PAGE_INSET), space(context, if (compactPicker) 8f else SECTION_GAP))
            bg(this, p.surface, SHEET_RADIUS)
            gravity = Gravity.TOP
        }
        root.addView(FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(context, 22f))
            addView(View(context).apply {
                background = bgDrawable(context, if ((p.background and 0xff) < 128)
                    0xff4a4f57.toInt() else 0xffd5d9df.toInt(), 2f)
                layoutParams = FrameLayout.LayoutParams(dp(context, 36f), dp(context, 4f), Gravity.CENTER)
            })
            setOnClickListener {
                onCancel?.invoke()
                dlg?.dismiss()
            }
            contentDescription = AppLanguage.text(context, "close")
            minimumHeight = dp(context, 48f)
        })
        root.addView(FrameLayout(context).apply {
            tag = "sheetHeader"
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            addView(text(context, title, TEXT_TITLE, p, bold = true).apply {
                // 满屏弹层右上角有关闭按钮；限制标题宽度并单行省略，避免长合集名遮挡“取消”。
                hideOverflow(this)
                setPadding(0, 0, dp(context, 56f), 0)
            }, FrameLayout.LayoutParams(-1, -2, Gravity.START or Gravity.CENTER_VERTICAL))
        })
        if (subtitle != null) {
            root.addView(text(context, subtitle, TEXT_META, p, role = ROLE_SUB))
        }
        if (!fullHeight) root.addView(divider(context, p, heightDp = 1f).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 1f)
            ).apply { setMargins(0, space(context, if (compactPicker) 2f else 8f), 0, space(context, if (compactPicker) 2f else 8f)) }
        })
        val cancelText = cancelLabel?.takeIf { it != "取消" } ?: AppLanguage.text(context, "cancel")
        // Full-height content may own its scrolling regions (station/online lists).
        val body = if (scrollable) SheetScrollView(context) else FrameLayout(context)
        body.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (fullHeight) 0 else ViewGroup.LayoutParams.WRAP_CONTENT,
            if (fullHeight) 1f else 0f
        )
        if (!fullHeight && body is SheetScrollView)
            body.maxHeight = (context.resources.displayMetrics.heightPixels * 0.55).toInt()
        if (body is ScrollView) body.isFillViewport = true
        val bodyRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = "sheetBody"
            block()
        }
        body.addView(bodyRoot)
        root.addView(body)
        if (cancelText != null) {
            if (fullHeight) {
                // 满屏页与列表一致使用右上角轻量关闭，不把底部留白换成大按钮。
                val close = text(context, cancelText, TEXT_BODY, p, role = ROLE_ACCENT).apply {
                    gravity = Gravity.CENTER
                    setPadding(space(context, PAGE_INSET), space(context, 8f), space(context, PAGE_INSET), space(context, 8f))
                    minHeight = controlHeight(context)
                }
                close.setOnClickListener {
                    onCancel?.invoke()
                    dlg?.dismiss()
                }
                (root.getChildAt(1) as? ViewGroup)?.addView(close, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
            }
            root.addView(button(context, p, cancelText, role = ROLE_SURFACE_ALT).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, controlHeight(context)).apply {
                    topMargin = space(context, if (compactPicker) 4f else SECTION_GAP)
                }
                visibility = if (fullHeight) View.GONE else View.VISIBLE
            })
        }
        return Dialog(context).apply {
            dlg = this
            setContentView(root, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (fullHeight) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            window?.setBackgroundDrawable(null)
            window?.setDimAmount(0.45f)
            window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
            layoutSheet(this, fullHeight)
            setOnShowListener { layoutSheet(this, fullHeight) }
            if (cancelText != null) {
                root.getChildAt(root.childCount - 1)?.setOnClickListener {
                    onCancel?.invoke()
                    dlg?.dismiss()
                }
            }
        }
    }

    fun replaceSheetBody(dialog: Dialog, block: LinearLayout.() -> Unit) {
        val body = sheetBody(dialog) ?: return
        body.removeAllViews()
        body.block()
    }

    fun layoutSheet(dialog: Dialog, fullHeight: Boolean = true) {
        val window = dialog.window ?: return
        val context = dialog.context
        val top = if (fullHeight) statusBarHeight(context) + dp(context, 64f) else 0
        val height = if (fullHeight)
            (context.resources.displayMetrics.heightPixels - top - dp(context, 12f)).coerceAtLeast(0)
        else ViewGroup.LayoutParams.WRAP_CONTENT
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height)
        val bottom = if (fullHeight) 0 else navigationBarHeight(context)
        window.attributes = window.attributes.apply {
            x = 0
            y = 0
            verticalMargin = 0f
        }
        window.setGravity(Gravity.BOTTOM)
        dialog.findViewById<ViewGroup>(android.R.id.content)?.setPadding(0, 0, 0, bottom)
    }

    @Suppress("DEPRECATION")
    private fun statusBarHeight(context: Context): Int {
        val insets = activityInsets(context) ?: return 0
        return if (android.os.Build.VERSION.SDK_INT >= 30)
            insets.getInsets(WindowInsets.Type.statusBars()).top
        else insets.systemWindowInsetTop
    }

    @Suppress("DEPRECATION")
    private fun navigationBarHeight(context: Context): Int {
        val insets = activityInsets(context) ?: return 0
        return if (android.os.Build.VERSION.SDK_INT >= 30)
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        else insets.systemWindowInsetBottom
    }

    private fun activityInsets(context: Context): WindowInsets? =
        (context as? Activity)?.window?.decorView?.rootWindowInsets

    fun hideOverflow(textView: TextView) {
        textView.ellipsize = TextUtils.TruncateAt.END
        textView.maxLines = 1
    }

    fun configureSeekBar(bar: SeekBar, p: Palette, playback: Boolean = false) {
        val dark = p.darkInk == 0xff0b0c0e.toInt()
        bar.progressTintList = ColorStateList.valueOf(p.accent)
        bar.progressBackgroundTintList = ColorStateList.valueOf(if (playback) {
            if (dark) 0xff4a505a.toInt() else 0xffd4dae3.toInt()
        } else {
            if (dark) p.control else 0xffe6e9ee.toInt()
        })
        val size = dp(bar.context, if (playback) 12f else 16f)
        val inset = dp(bar.context, 2f)
        val thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (dark) 0xffaab4c2.toInt() else 0xff6d7887.toInt())
            setSize(size, size)
        }
        bar.thumb = LayerDrawable(arrayOf(thumb)).apply {
            setLayerInset(0, inset, inset, inset, inset)
        }
        // SeekBar clips thumbs at its content bounds; preserve room at both ends.
        val horizontalInset = size + inset
        bar.setPadding(horizontalInset, bar.paddingTop, horizontalInset, bar.paddingBottom)
    }

    fun configurePlaybackSeekBar(bar: SeekBar, p: Palette) {
        val progress = playbackAccent
        val background = ColorUtils.setAlphaComponent(progress, 62)
        val density = bar.context.resources.displayMetrics.density
        val trackHeight = 2f * density
        val tailWidth = 39f * density
        val tailHalfMax = 6.5f * density
        val headHalf = 1.6f * density
        val bow = 4.5f * density
        val headLen = 12f * density
        val headHeight = 3.2f * density
        val progressDrawable = object : android.graphics.drawable.Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private var fraction = 0f
            override fun draw(canvas: Canvas) {
                val bounds = this.bounds
                if (bounds.isEmpty) return
                val centerY = bounds.exactCenterY()
                paint.color = background
                canvas.drawRoundRect(bounds.left.toFloat(), centerY - trackHeight / 2f,
                    bounds.right.toFloat(), centerY + trackHeight / 2f, trackHeight / 2f, trackHeight / 2f, paint)
                val end = bounds.left + (bounds.width() * fraction)
                if (end > bounds.left) {
                    paint.color = progress
                    canvas.drawRoundRect(bounds.left.toFloat(), centerY - trackHeight / 2f,
                        end, centerY + trackHeight / 2f, trackHeight / 2f, trackHeight / 2f, paint)
                }
                val tailStart = (end - tailWidth).coerceAtLeast(bounds.left.toFloat())
                val span = end - tailStart
                val comet = android.graphics.Path().apply {
                    moveTo(end, centerY - headHalf)
                    cubicTo(end - span * .33f, centerY - headHalf - bow,
                        tailStart + span * .25f, centerY - tailHalfMax - bow * .4f,
                        tailStart, centerY - tailHalfMax)
                    lineTo(tailStart, centerY + tailHalfMax)
                    cubicTo(tailStart + span * .25f, centerY + tailHalfMax + bow * .4f,
                        end - span * .33f, centerY + headHalf + bow,
                        end, centerY + headHalf)
                    close()
                }
                fillPaint.shader = android.graphics.LinearGradient(end, centerY, tailStart, centerY,
                    intArrayOf(Color.argb(220, 255, 255, 255),
                        ColorUtils.setAlphaComponent(progress, 110), Color.TRANSPARENT),
                    floatArrayOf(0f, .32f, 1f), Shader.TileMode.CLAMP)
                val saveCount = canvas.save()
                canvas.clipPath(comet)
                canvas.drawRect(tailStart, centerY - tailHalfMax - bow,
                    end + 2f * density, centerY + tailHalfMax + bow, fillPaint)
                canvas.restoreToCount(saveCount)
                fillPaint.shader = null
                paint.color = Color.argb(235, 255, 255, 255)
                canvas.drawRoundRect(end - headLen, centerY - headHeight / 2f,
                    end + 1.5f * density, centerY + headHeight / 2f,
                    headHeight / 2f, headHeight / 2f, paint)
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha; fillPaint.alpha = alpha }
            override fun setColorFilter(filter: android.graphics.ColorFilter?) {
                paint.colorFilter = filter; fillPaint.colorFilter = filter
            }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
            override fun getIntrinsicHeight(): Int = ((tailHalfMax + bow) * 2f).toInt()
            override fun getIntrinsicWidth(): Int = -1
            override fun onBoundsChange(bounds: android.graphics.Rect) {
                fraction = if (fraction > 0f) fraction else 0f
            }
            override fun onLevelChange(level: Int): Boolean {
                fraction = (level.coerceIn(0, 10000) / 10000f)
                invalidateSelf()
                return true
            }
        }
        bar.progressDrawable = progressDrawable
        bar.thumb = null
        bar.setPadding(0, bar.paddingTop, 0, bar.paddingBottom)
    }

    fun configureSpinner(spinner: Spinner, p: Palette) {
        spinner.background = bgDrawable(spinner.context, p.control, 8f)
        spinner.setPopupBackgroundDrawable(bgDrawable(spinner.context, p.surfaceAlt, 8f))
        spinner.adapter?.let { if (it !is StyledAdapter) spinner.adapter = StyledAdapter(spinner.context, it, p) }
    }

    fun bgDrawable(context: Context, color: Int, radiusDp: Float): GradientDrawable {
        val drawable = StyleDrawable(radiusDp)
        drawable.tagColor = color
        drawable.cornerRadius = dp(context, radiusDp).toFloat()
        styleFill(drawable, context, color)
        return drawable
    }

    fun plainSurfaceDrawable(context: Context, color: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(color)
        }

    private fun styleFill(drawable: StyleDrawable, context: Context, color: Int) {
        val dark = color in darkRoleColors()
        val p = palette(dark)
        val role = when (color) {
            p.surface -> FinishRole.SURFACE
            p.surfaceAlt -> FinishRole.SURFACE_ALT
            p.control -> FinishRole.CONTROL
            p.accent -> FinishRole.ACCENT
            else -> FinishRole.PLAIN
        }
        if (p.finish == Finish.FLAT || role == FinishRole.PLAIN) {
            drawable.setColor(color)
            return
        }
        val stroke = dp(context, 1f).coerceAtLeast(1)
        val highlight = if (dark) 0x33ffffff else 0x1a000000
        when (p.finish) {
            Finish.SOFT -> {
                drawable.setStroke(stroke, p.divider)
                drawable.colors = when (role) {
                    FinishRole.ACCENT -> intArrayOf(color, p.accentAlt)
                    FinishRole.SURFACE -> intArrayOf(lighten(color, 0.025f), color)
                    FinishRole.SURFACE_ALT -> intArrayOf(color, mix(color, p.accent, 0.05f))
                    FinishRole.CONTROL -> intArrayOf(lighten(color, 0.02f), color)
                    FinishRole.PLAIN -> intArrayOf(color, color)
                }
            }
            Finish.VIBRANT -> when (role) {
                FinishRole.ACCENT -> drawable.colors = intArrayOf(color, p.accentAlt)
                FinishRole.SURFACE -> drawable.colors = intArrayOf(
                    color, mix(color, p.accentAlt, 0.10f))
                FinishRole.SURFACE_ALT -> drawable.colors = intArrayOf(
                    color, mix(color, p.accent, 0.10f))
                FinishRole.CONTROL -> drawable.colors = intArrayOf(
                    color, mix(color, p.accentAlt, 0.08f))
                FinishRole.PLAIN -> Unit
            }
            Finish.GLASS -> {
                drawable.setStroke(stroke, highlight)
                drawable.colors = when (role) {
                    FinishRole.ACCENT -> intArrayOf(color, p.accentAlt)
                    FinishRole.SURFACE_ALT -> intArrayOf(color, mix(color, p.accent, 0.10f))
                    FinishRole.CONTROL -> intArrayOf(color, mix(color, p.accent, 0.14f))
                    else -> intArrayOf(mix(color, 0xffffffff.toInt(), if (dark) 0.08f else 0.30f), color)
                }
            }
            Finish.FROSTED -> {
                drawable.setStroke(stroke, p.divider)
                drawable.colors = when (role) {
                    FinishRole.SURFACE -> intArrayOf(lighten(color, 0.025f), darken(color, 0.02f))
                    FinishRole.SURFACE_ALT -> intArrayOf(color, darken(color, 0.025f))
                    FinishRole.CONTROL -> intArrayOf(lighten(color, 0.02f), color)
                    else -> intArrayOf(color, darken(color, 0.03f))
                }
            }
            Finish.AURORA -> when (role) {
                FinishRole.ACCENT -> drawable.colors = intArrayOf(color, p.accentAlt)
                FinishRole.SURFACE -> drawable.colors = intArrayOf(
                    mix(color, p.accentAlt, 0.08f), color, mix(color, p.accent, 0.10f))
                FinishRole.SURFACE_ALT -> drawable.colors = intArrayOf(
                    mix(color, p.accent, 0.10f), color)
                FinishRole.CONTROL -> drawable.colors = intArrayOf(
                    mix(color, p.accentAlt, 0.10f), color)
                FinishRole.PLAIN -> Unit
            }
            Finish.FLAT -> drawable.setColor(color)
        }
    }

    private enum class FinishRole { SURFACE, SURFACE_ALT, CONTROL, ACCENT, PLAIN }

    private fun darkRoleColors(): Set<Int> {
        val p = palette(true)
        return setOf(p.surface, p.surfaceAlt, p.control, p.accent, p.background)
    }

    private fun mix(a: Int, b: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        return Color.argb(
            Color.alpha(a),
            (Color.red(a) * (1f - r) + Color.red(b) * r).toInt().coerceIn(0, 255),
            (Color.green(a) * (1f - r) + Color.green(b) * r).toInt().coerceIn(0, 255),
            (Color.blue(a) * (1f - r) + Color.blue(b) * r).toInt().coerceIn(0, 255))
    }

    private fun lighten(color: Int, ratio: Float): Int = mix(color, Color.WHITE, ratio)

    private fun darken(color: Int, ratio: Float): Int = mix(color, Color.BLACK, ratio)

    private class SheetScrollView(context: Context) : ScrollView(context) {
        var maxHeight = Int.MAX_VALUE

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val size = MeasureSpec.getSize(heightMeasureSpec)
            val boundedHeight = if (maxHeight == Int.MAX_VALUE) heightMeasureSpec else
                MeasureSpec.makeMeasureSpec(if (mode == MeasureSpec.UNSPECIFIED) maxHeight else minOf(size, maxHeight),
                    if (mode == MeasureSpec.EXACTLY) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, boundedHeight)
        }
    }

    class StyledAdapter(
        context: Context,
        private val original: SpinnerAdapter,
        private val p: Palette
    ) : android.widget.BaseAdapter() {
        override fun getCount(): Int = original.count
        override fun getItem(position: Int): Any? = original.getItem(position)
        override fun getItemId(position: Int): Long = original.getItemId(position)
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            original.getView(position, convertView, parent).apply {
                (this as? TextView)?.setTextColor(p.text)
                (this as? TextView)?.apply {
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(dp(context, 10f), dp(context, 8f), dp(context, 24f), dp(context, 8f))
                }
                setBackgroundColor(Color.TRANSPARENT)
            }
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            (original as? android.widget.BaseAdapter)?.getDropDownView(position, convertView, parent)?.apply {
                (this as? TextView)?.setTextColor(p.text)
                (this as? TextView)?.textSize = 12f
                setPadding(dp(context, 12f), dp(context, 10f), dp(context, 12f), dp(context, 10f))
            } ?: getView(position, convertView, parent)
    }
}
