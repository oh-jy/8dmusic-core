package j5i.spatial8d.ui

import android.app.Activity
import android.content.Context
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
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
    const val MINI_PLAYER_BORDER_ALPHA = 160
    const val PREF_THEME_ELEMENTS_ENABLED = "themeElementsEnabled"
    const val PREF_HOME_MODULE_BORDERS_ENABLED = "homeModuleBordersEnabled"
    const val PREF_PLAYBACK_PROGRESS_STYLE = "playbackProgressStyle"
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
        val finish: Finish = Finish.FLAT,
        val themeIndex: Int = 0,
        val themeElementsEnabled: Boolean = true,
        val homeModuleBordersEnabled: Boolean = true
    )

    var colorTheme: Int = 0
    var themeElementsEnabled: Boolean = true
    var homeModuleBordersEnabled: Boolean = true
    var playbackProgressStyle: PlaybackProgressStyle = PlaybackProgressStyle.COMET

    var playbackAccent: Int = 0xff5b8def.toInt()

    /** 内置配色数量；设置页与新主题接入都以此为准。 */
    val themeTitleKeys = listOf(
        "theme.blue", "theme.orange", "theme.neutral", "theme.rose", "theme.violet",
        "theme.vibrant", "theme.glass", "theme.frosted", "theme.aurora",
        "theme.christmas", "theme.new_year", "theme.festival", "theme.gourd",
        "theme.ocean", "theme.sunset", "theme.sakura", "theme.mint", "theme.coffee")
    val solidThemeIndices = (0..8).toList()
    val mixedThemeIndices = (9 until themeTitleKeys.size).toList()

    fun themeCount(): Int = themeTitleKeys.size

    fun themePickerOrder(): List<Int> = solidThemeIndices.zip(mixedThemeIndices).flatMap { (solid, mixed) ->
        listOf(solid, mixed)
    }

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

    fun palette(dark: Boolean): Palette = palette(dark, colorTheme)

    fun palette(dark: Boolean, themeIndex: Int): Palette {
        val key = (themeIndex shl 3) or (if (dark) 1 else 0) or
            (if (themeElementsEnabled) 2 else 0) or (if (homeModuleBordersEnabled) 4 else 0)
        paletteCache[key]?.let { return it }
        return buildPalette(dark, themeIndex).copy(themeIndex = themeIndex,
            themeElementsEnabled = themeElementsEnabled,
            homeModuleBordersEnabled = homeModuleBordersEnabled).also { paletteCache[key] = it }
    }

    private val paletteCache = HashMap<Int, Palette>()

    private fun buildPalette(dark: Boolean, themeIndex: Int): Palette {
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
        return when (themeIndex) {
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
                faint = if (dark) 0xff93aec7.toInt() else 0xff49667a.toInt(),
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
                faint = if (dark) 0xff8db6af.toInt() else 0xff46685f.toInt(),
                controlText = if (dark) 0xffe2f7f2.toInt() else 0xff173f36.toInt(),
                darkInk = if (dark) 0xff03241b.toInt() else Color.WHITE,
                finish = Finish.AURORA)
            9 -> base.copy(background = if (dark) 0xff101d1a.toInt() else 0xfff1faf4.toInt(),
                surface = if (dark) 0xff172721.toInt() else 0xfffcfffd.toInt(),
                surfaceAlt = if (dark) 0xff21362b.toInt() else 0xffe5f1e8.toInt(),
                control = if (dark) 0xff2f493a.toInt() else 0xffd4e8da.toInt(),
                divider = if (dark) 0xff466052.toInt() else 0xffbfd8c8.toInt(),
                accent = if (dark) 0xffd88788.toInt() else 0xffa84f5b.toInt(),
                accentAlt = if (dark) 0xff83b99b.toInt() else 0xff3f7558.toInt(),
                text = if (dark) 0xfff2faf5.toInt() else 0xff1d2a22.toInt(),
                sub = if (dark) 0xffb6d2c0.toInt() else 0xff526b5b.toInt(),
                faint = if (dark) 0xff9dbba8.toInt() else 0xff4f6b59.toInt(),
                controlText = if (dark) 0xffe7f5ec.toInt() else 0xff294838.toInt(),
                darkInk = if (dark) 0xff311719.toInt() else Color.WHITE,
                finish = Finish.FROSTED)
            10 -> base.copy(background = if (dark) 0xff0d1424.toInt() else 0xfffff9e8.toInt(),
                surface = if (dark) 0xff182338.toInt() else 0xfffffdf6.toInt(),
                surfaceAlt = if (dark) 0xff243451.toInt() else 0xfff5ebca.toInt(),
                control = if (dark) 0xff304565.toInt() else 0xffeddfb3.toInt(),
                divider = if (dark) 0xff466084.toInt() else 0xffdfca91.toInt(),
                accent = if (dark) 0xffe1bc6b.toInt() else 0xff8e671f.toInt(),
                accentAlt = if (dark) 0xff8eafd8.toInt() else 0xff58749f.toInt(),
                text = if (dark) 0xfff2f5ff.toInt() else 0xff1b2438.toInt(),
                sub = if (dark) 0xffb7c4df.toInt() else 0xff5d687d.toInt(),
                faint = if (dark) 0xff9daecc.toInt() else 0xff5d687d.toInt(),
                controlText = if (dark) 0xffe8edfc.toInt() else 0xff3b465d.toInt(),
                darkInk = if (dark) 0xff291b00.toInt() else Color.WHITE,
                finish = Finish.VIBRANT)
            11 -> base.copy(background = if (dark) 0xff24101d.toInt() else 0xfffff3f0.toInt(),
                surface = if (dark) 0xff32202b.toInt() else 0xfffffbf8.toInt(),
                surfaceAlt = if (dark) 0xff432d39.toInt() else 0xffffe8e1.toInt(),
                control = if (dark) 0xff563b47.toInt() else 0xfff3d5cc.toInt(),
                divider = if (dark) 0xff704f5b.toInt() else 0xffe4bfb6.toInt(),
                accent = if (dark) 0xffe79aaa.toInt() else 0xffa94c67.toInt(),
                accentAlt = if (dark) 0xffd7b37d.toInt() else 0xff765838.toInt(),
                text = if (dark) 0xfffff1f4.toInt() else 0xff32131e.toInt(),
                sub = if (dark) 0xffd9b8c1.toInt() else 0xff765563.toInt(),
                faint = if (dark) 0xffc39da8.toInt() else 0xff704f5d.toInt(),
                controlText = if (dark) 0xffffe9ed.toInt() else 0xff5a3040.toInt(),
                darkInk = if (dark) 0xff3a1b27.toInt() else Color.WHITE,
                finish = Finish.VIBRANT)
            12 -> buildPalette(dark, 8).copy(
                background = if (dark) 0xff1a1d17.toInt() else 0xfff4f5e8.toInt(),
                surface = if (dark) 0xff22271d.toInt() else 0xfffcfdf6.toInt(),
                surfaceAlt = if (dark) 0xff2b3323.toInt() else 0xffe9eed8.toInt(),
                control = if (dark) 0xff35402b.toInt() else 0xffdfe7c7.toInt(),
                divider = if (dark) 0xff465238.toInt() else 0xffcbd7ae.toInt(),
                accent = if (dark) 0xffd7bd62.toInt() else 0xff7a681f.toInt(),
                accentAlt = if (dark) 0xff91b66a.toInt() else 0xff4f7a43.toInt(),
                text = if (dark) 0xfff1f2e7.toInt() else 0xff222919.toInt(),
                sub = if (dark) 0xffbdc5a9.toInt() else 0xff59634d.toInt(),
                faint = if (dark) 0xff9ca68d.toInt() else 0xff62704f.toInt(),
                controlText = if (dark) 0xffe8ecd8.toInt() else 0xff39452f.toInt(),
                darkInk = if (dark) 0xff20250f.toInt() else Color.WHITE,
                finish = Finish.AURORA)
            13 -> buildPalette(dark, 6).copy(
                background = if (dark) 0xff101b24.toInt() else 0xffedf7f8.toInt(),
                surface = if (dark) 0xff172733.toInt() else 0xfffbfefe.toInt(),
                surfaceAlt = if (dark) 0xff203747.toInt() else 0xffdceef1.toInt(),
                control = if (dark) 0xff2a4655.toInt() else 0xffcfe5ea.toInt(),
                divider = if (dark) 0xff395b6b.toInt() else 0xffb5d4da.toInt(),
                accent = if (dark) 0xff69b8c8.toInt() else 0xff176f7c.toInt(),
                accentAlt = if (dark) 0xff8aa4dc.toInt() else 0xff5269a4.toInt(),
                text = if (dark) 0xffe8f3f5.toInt() else 0xff172a31.toInt(),
                sub = if (dark) 0xffabc6cf.toInt() else 0xff527079.toInt(),
                faint = if (dark) 0xff8faeb9.toInt() else 0xff48636c.toInt(),
                controlText = if (dark) 0xffd5e8ed.toInt() else 0xff2f5661.toInt(),
                darkInk = if (dark) 0xff0a2530.toInt() else Color.WHITE,
                finish = Finish.AURORA)
            14 -> buildPalette(dark, 1).copy(
                background = if (dark) 0xff241c1c.toInt() else 0xfffff3ed.toInt(),
                surface = if (dark) 0xff302323.toInt() else 0xfffffaf7.toInt(),
                surfaceAlt = if (dark) 0xff42302c.toInt() else 0xfff7e1d7.toInt(),
                control = if (dark) 0xff503a31.toInt() else 0xffefd1c1.toInt(),
                divider = if (dark) 0xff6b4b3e.toInt() else 0xffe1b9a7.toInt(),
                accent = if (dark) 0xffe1a06f.toInt() else 0xffa8583c.toInt(),
                accentAlt = if (dark) 0xffb68dbb.toInt() else 0xff795879.toInt(),
                text = if (dark) 0xfff7ece6.toInt() else 0xff3b2420.toInt(),
                sub = if (dark) 0xffd1b9ae.toInt() else 0xff765b53.toInt(),
                faint = if (dark) 0xffbca197.toInt() else 0xff7a5f56.toInt(),
                controlText = if (dark) 0xffeedbd2.toInt() else 0xff5b3d35.toInt(),
                darkInk = if (dark) 0xff321710.toInt() else Color.WHITE,
                finish = Finish.VIBRANT)
            15 -> buildPalette(dark, 3).copy(
                background = if (dark) 0xff201a24.toInt() else 0xfffff2f7.toInt(),
                surface = if (dark) 0xff2b222e.toInt() else 0xfffffafd.toInt(),
                surfaceAlt = if (dark) 0xff3a2b3d.toInt() else 0xfff4e0ea.toInt(),
                control = if (dark) 0xff4a374a.toInt() else 0xffedd1df.toInt(),
                divider = if (dark) 0xff61485f.toInt() else 0xffdfb8ce.toInt(),
                accent = if (dark) 0xffe3a2b8.toInt() else 0xffa44970.toInt(),
                accentAlt = if (dark) 0xffa4b5d8.toInt() else 0xff5e709f.toInt(),
                text = if (dark) 0xfffaeef5.toInt() else 0xff39242e.toInt(),
                sub = if (dark) 0xffd0b8c8.toInt() else 0xff765568.toInt(),
                faint = if (dark) 0xffb39db0.toInt() else 0xff7b5f70.toInt(),
                controlText = if (dark) 0xffeedbe9.toInt() else 0xff593b4e.toInt(),
                darkInk = if (dark) 0xff3a1e2c.toInt() else Color.WHITE,
                finish = Finish.VIBRANT)
            16 -> buildPalette(dark, 8).copy(
                background = if (dark) 0xff14221f.toInt() else 0xffeffaf5.toInt(),
                surface = if (dark) 0xff1d2e2a.toInt() else 0xfffbfefa.toInt(),
                surfaceAlt = if (dark) 0xff294039.toInt() else 0xffdfefe8.toInt(),
                control = if (dark) 0xff34534a.toInt() else 0xffd1e7df.toInt(),
                divider = if (dark) 0xff467064.toInt() else 0xffb7d5ca.toInt(),
                accent = if (dark) 0xff82c6ae.toInt() else 0xff267b68.toInt(),
                accentAlt = if (dark) 0xffd0b38c.toInt() else 0xff855d45.toInt(),
                text = if (dark) 0xffeaf7f2.toInt() else 0xff182b26.toInt(),
                sub = if (dark) 0xffb2d0c5.toInt() else 0xff527269.toInt(),
                faint = if (dark) 0xff91b4a8.toInt() else 0xff4f6c62.toInt(),
                controlText = if (dark) 0xffdcefe8.toInt() else 0xff31564b.toInt(),
                darkInk = if (dark) 0xff102b24.toInt() else Color.WHITE,
                finish = Finish.AURORA)
            17 -> buildPalette(dark, 2).copy(
                background = if (dark) 0xff211c18.toInt() else 0xfffaf5ec.toInt(),
                surface = if (dark) 0xff2c251f.toInt() else 0xfffffdf8.toInt(),
                surfaceAlt = if (dark) 0xff3c3027.toInt() else 0xfff1e5d5.toInt(),
                control = if (dark) 0xff4b3b2f.toInt() else 0xffead8c4.toInt(),
                divider = if (dark) 0xff634c3c.toInt() else 0xffd9c2a8.toInt(),
                accent = if (dark) 0xffd1ab83.toInt() else 0xff80573f.toInt(),
                accentAlt = if (dark) 0xffc7a86a.toInt() else 0xff9b6d34.toInt(),
                text = if (dark) 0xfff6ede3.toInt() else 0xff32251d.toInt(),
                sub = if (dark) 0xffd2beb0.toInt() else 0xff725d50.toInt(),
                faint = if (dark) 0xffb9a395.toInt() else 0xff80685b.toInt(),
                controlText = if (dark) 0xffead8c6.toInt() else 0xff513d31.toInt(),
                darkInk = if (dark) 0xff352418.toInt() else Color.WHITE,
                finish = Finish.VIBRANT)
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

    fun backgroundDrawable(context: Context, p: Palette): Drawable =
        StyleDrawable(0f, p.background, p, context.resources.displayMetrics.density,
            artwork = if (p.themeElementsEnabled) ThemeArtwork() else null).apply {
            orientation = GradientDrawable.Orientation.TL_BR
            colors = backgroundColors(p)
        }

    /** 页面与可视化画布共用的主题渐变，保证全屏动效不再固定为纯黑或纯白。 */
    fun backgroundColors(p: Palette): IntArray = when (p.themeIndex) {
        9 -> intArrayOf(mix(p.background, p.accentAlt, .10f), p.background, mix(p.background, p.accent, .07f))
        10 -> intArrayOf(mix(p.background, p.accentAlt, .23f), p.background, mix(p.background, p.accent, .25f))
        11 -> intArrayOf(mix(p.background, p.accent, .25f), p.background, mix(p.background, p.accentAlt, .24f))
        else -> finishBackgroundColors(p)
    }

    private fun finishBackgroundColors(p: Palette): IntArray = when (p.finish) {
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
        return if (p.themeIndex in 9..11) {
            intArrayOf(p.surface, mix(p.surface, p.accentAlt, .13f), mix(p.surface, p.accent, .12f), p.surface)
        } else {
            val tint = if (p.finish == Finish.FLAT) 0f else 0.06f
            intArrayOf(p.surface, mix(p.surface, p.accent, tint), p.surface)
        }
    }

    /**
     * 带有角色信息的圆角背景。主题切换时按旧调色板角色重新上色，
     * 避免渐变背景因为读不到纯色而失去主题联动。
     */
    private class StyleDrawable(
        val radiusDp: Float,
        val tagColor: Int,
        val palette: Palette,
        private val density: Float,
        private val artwork: ThemeArtwork? = null,
        framed: Boolean = false,
        private val borderAlpha: Int = 255,
        val homeModule: Boolean = false,
        private val selected: Boolean = false
    ) : GradientDrawable() {
        private val artworkClip = artwork?.let { Path() }
        private val outline = if (framed) RectF() else null
        private val border = if (framed) Paint(Paint.ANTI_ALIAS_FLAG) else null

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            artworkClip?.apply {
                rewind()
                addRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(),
                    bounds.bottom.toFloat(), cornerRadius, cornerRadius, Path.Direction.CW)
            }
            if (outline == null || border == null || bounds.isEmpty) return
            val width = density * if (selected) 2f else 1.25f
            outline.set(bounds)
            outline.inset(width / 2f, width / 2f)
            border.style = Paint.Style.STROKE
            border.strokeWidth = width
            if (selected) {
                border.shader = null
                border.color = palette.accent
            } else if (palette.themeIndex == 9) {
                border.color = palette.divider
            } else {
                border.shader = LinearGradient(outline.left, outline.top, outline.right, outline.bottom,
                    intArrayOf(palette.accent, palette.accentAlt, palette.accent), null, Shader.TileMode.CLAMP)
            }
        }

        override fun draw(canvas: Canvas) {
            super.draw(canvas)
            if (artwork != null && artworkClip != null && !bounds.isEmpty) {
                val save = canvas.save()
                canvas.clipPath(artworkClip)
                canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                artwork.draw(canvas, bounds.width(), bounds.height(), palette, muted = tagColor != palette.background)
                canvas.restoreToCount(save)
            }
            if (outline == null || border == null || outline.isEmpty) return
            val radius = (cornerRadius - border.strokeWidth / 2f).coerceAtLeast(0f)
            border.alpha = borderAlpha
            canvas.drawRoundRect(outline, radius, radius, border)
        }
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
            is SwitchCompat -> applySwitch(view, p)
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
        }
        val themed = view.background as? StyleDrawable
        if (view.tag == "card" || view.tag == "miniPlayer") {
            if (themed?.palette != p) {
                view.background = surfaceDrawable(view.context, p, CARD_RADIUS,
                    borderAlpha = if (view.tag == "miniPlayer") MINI_PLAYER_BORDER_ALPHA else 255,
                    homeModule = themed?.homeModule == true)
            }
        } else if (view !is Button && themed?.palette != p) {
            val olds = listOfNotNull(themed?.palette, previous) + listOf(palette(true), palette(false))
            if (themed != null) {
                // 主题切换时角色色仍指向旧调色板，按角色映射到新配色。
                val color = themed.tagColor
                val role = olds.firstNotNullOfOrNull { old ->
                    when (color) {
                        old.surface -> p.surface
                        old.surfaceAlt -> p.surfaceAlt
                        old.control -> p.control
                        old.accent -> p.accent
                        else -> null
                    }
                }
                val isBackground = olds.any { color == it.background }
                when {
                    isBackground -> view.background = backgroundDrawable(view.context, p)
                    role != null -> view.background = bgDrawable(view.context, role, themed.radiusDp, p)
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
            ROLE_HOME_CONTROL -> if (p.themeIndex == 0) p.surface else p.control
            ROLE_TEXT -> null
            else -> p.control
        }
        v.background = bg?.let { bgDrawable(v.context, it, 8f, p) }
    }

    fun applySwitch(view: SwitchCompat, p: Palette) {
        view.setTextColor(p.text)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        view.thumbTintList = ColorStateList(states, intArrayOf(p.accent, p.sub))
        view.trackTintList = ColorStateList(states,
            intArrayOf(ColorUtils.setAlphaComponent(p.accent, 96), p.control))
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

    internal fun addPickerGrid(body: LinearLayout, count: Int, labeled: Boolean = false, option: (Int) -> View) {
        val context = body.context
        val height = controlHeight(context, if (labeled) 36f else 38f)
        val gap = dp(context, 4f)
        (0 until count).chunked(2).forEach { indices ->
            body.addView(row(context).apply {
                indices.forEachIndexed { column, index ->
                    addView(option(index), LinearLayout.LayoutParams(0, height, 1f).apply {
                        if (column == 0) marginEnd = gap
                        topMargin = dp(context, 2f)
                        bottomMargin = if (labeled) dp(context, 2f) else gap
                    })
                }
                if (indices.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            })
        }
    }

    internal fun pickerOption(context: Context, p: Palette, label: String, twoColumns: Boolean,
                              selected: Boolean = false, preview: Palette? = null, icon: Int? = null,
                              action: () -> Unit): TextView =
        text(context, label, if (twoColumns) 11f else 13f, p, bold = selected,
            role = if (selected) ROLE_ACCENT else ROLE_TEXT).apply {
            if (preview != null) setTextColor(if (selected) preview.accent else preview.text)
            gravity = Gravity.CENTER_VERTICAL
            hideOverflow(this)
            isSelected = selected
            setPadding(dp(context, 10f), 0, dp(context, 10f), 0)
            if (icon != null) {
                val drawable = androidx.core.content.ContextCompat.getDrawable(context, icon)
                drawable?.setTint(preview?.accent ?: p.accent)
                val size = dp(context, if (twoColumns) 13f else 15f)
                drawable?.setBounds(0, 0, size, size)
                setCompoundDrawablesRelative(drawable, null, null, null)
                compoundDrawablePadding = dp(context, 6f)
            }
            val colors = preview ?: p
            val surface = if (selected) colors.surfaceAlt else colors.surface
            background = if (preview != null) surfaceDrawable(context, preview, 8f, color = surface, selected = selected)
                else bgDrawable(context, surface, 8f, colors)
            setOnClickListener { action() }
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

    fun configurePlaybackSeekBar(bar: SeekBar, p: Palette, style: PlaybackProgressStyle = playbackProgressStyle) {
        val previous = bar.progressDrawable as? PlaybackProgressDrawable
        if (previous?.palette == p && previous.progressColor == playbackAccent && previous.style == style) return
        val playing = previous?.playing == true
        previous?.updatePlaying(false)
        bar.progressDrawable = PlaybackProgressDrawable(p, playbackAccent, style,
            bar.context.resources.displayMetrics.density).apply { updatePlaying(playing) }
        val minimum = if (android.os.Build.VERSION.SDK_INT >= 26) bar.min else 0
        val range = bar.max.toLong() - minimum
        bar.progressDrawable.level = if (range > 0L) ((bar.progress.toLong() - minimum) * 10000L / range).toInt() else 0
        bar.thumb = null
        bar.setPadding(0, bar.paddingTop, 0, bar.paddingBottom)
    }

    fun setPlaybackSeekBarPlaying(bar: SeekBar, playing: Boolean) {
        (bar.progressDrawable as? PlaybackProgressDrawable)?.updatePlaying(playing)
    }

    fun configureSpinner(spinner: Spinner, p: Palette, compact: Boolean = false) {
        spinner.background = bgDrawable(spinner.context, p.control, 8f)
        spinner.setPopupBackgroundDrawable(bgDrawable(spinner.context, p.surfaceAlt, 8f))
        spinner.adapter?.let { if (it !is StyledAdapter) spinner.adapter = StyledAdapter(spinner.context, it, p, compact) }
    }

    fun bgDrawable(context: Context, color: Int, radiusDp: Float, palette: Palette = paletteForColor(color)): GradientDrawable =
        styledSurface(context, color, radiusDp, palette)

    fun surfaceDrawable(context: Context, p: Palette, radiusDp: Float, color: Int = p.surface,
                        borderAlpha: Int = 255, homeModule: Boolean = false, selected: Boolean = false): GradientDrawable =
        styledSurface(context, color, radiusDp, p, decorated = radiusDp > 0f,
            borderAlpha = borderAlpha, homeModule = homeModule, selected = selected)

    private fun styledSurface(context: Context, color: Int, radiusDp: Float, p: Palette,
                              decorated: Boolean = false, borderAlpha: Int = 255,
                              homeModule: Boolean = false, selected: Boolean = false): GradientDrawable {
        val role = finishRole(p, color)
        val density = context.resources.displayMetrics.density
        val strokeAlpha = if (homeModule && !p.homeModuleBordersEnabled) 0 else borderAlpha.coerceIn(0, 255)
        val framed = strokeAlpha > 0 && p.themeIndex in 9..11 && (decorated || homeModule) &&
            radiusDp > 0f && role != FinishRole.PLAIN
        return StyleDrawable(radiusDp, color, p, density,
            if (decorated && p.themeElementsEnabled) ThemeArtwork() else null, framed, strokeAlpha, homeModule, selected).apply {
            val radius = when {
                radiusDp < 4f || radiusDp >= 24f || role == FinishRole.PLAIN -> radiusDp
                p.themeIndex == 9 -> radiusDp + 3f
                p.themeIndex == 10 -> (radiusDp - 4f).coerceAtLeast(4f)
                p.themeIndex == 11 -> radiusDp + 6f
                p.finish == Finish.GLASS -> radiusDp + 3f
                p.finish == Finish.FROSTED -> (radiusDp - 2f).coerceAtLeast(4f)
                else -> radiusDp
            }
            cornerRadius = radius * density
            val fill = fillColors(p, color)
            if (fill.size == 1) setColor(color) else {
                orientation = if (p.themeIndex in 9..11 || p.finish == Finish.GLASS || p.finish == Finish.AURORA ||
                    p.finish == Finish.VIBRANT) GradientDrawable.Orientation.TL_BR else GradientDrawable.Orientation.TOP_BOTTOM
                colors = fill
            }
            if (strokeAlpha > 0 && radiusDp > 0f && role != FinishRole.PLAIN &&
                (selected || (!framed && p.finish != Finish.FLAT))) {
                val tint = when (p.finish) {
                    Finish.GLASS, Finish.AURORA, Finish.VIBRANT -> p.accentAlt
                    else -> p.accent
                }
                val strokeColor = mix(p.divider, tint, if (decorated) .32f else .20f)
                val color = if (selected) p.accent else strokeColor
                val width = if (selected) 2f else 1f
                setStroke(dp(context, width).coerceAtLeast(1), ColorUtils.setAlphaComponent(color, strokeAlpha))
            }
        }
    }

    internal fun fillColors(p: Palette, color: Int): IntArray {
        val role = finishRole(p, color)
        if (p.finish == Finish.FLAT || role == FinishRole.PLAIN) return intArrayOf(color)
        if (role == FinishRole.ACCENT) return intArrayOf(color, p.accentAlt)
        if (p.themeIndex in 9..11) {
            val strength = if (role == FinishRole.CONTROL) .17f else .10f
            return intArrayOf(mix(color, p.accentAlt, strength), color, mix(color, p.accent, strength))
        }
        return when (p.finish) {
            Finish.SOFT -> when (role) {
                FinishRole.SURFACE -> intArrayOf(color, mix(color, p.accent, .035f))
                FinishRole.SURFACE_ALT -> intArrayOf(color, mix(color, p.accent, .05f))
                else -> intArrayOf(lighten(color, .025f), color)
            }
            Finish.VIBRANT -> intArrayOf(color, mix(color, p.accentAlt, .08f))
            Finish.GLASS -> intArrayOf(lighten(color, .08f), mix(color, p.accent, .10f))
            Finish.FROSTED -> intArrayOf(lighten(color, .025f), darken(color, .02f))
            Finish.AURORA -> intArrayOf(mix(color, p.accentAlt, .08f), color, mix(color, p.accent, .08f))
            Finish.FLAT -> intArrayOf(color)
        }
    }

    private enum class FinishRole { SURFACE, SURFACE_ALT, CONTROL, ACCENT, PLAIN }

    private fun finishRole(p: Palette, color: Int): FinishRole = when (color) {
        p.surface -> FinishRole.SURFACE
        p.surfaceAlt -> FinishRole.SURFACE_ALT
        p.control -> FinishRole.CONTROL
        p.accent -> FinishRole.ACCENT
        else -> FinishRole.PLAIN
    }

    private fun paletteForColor(color: Int): Palette {
        val dark = palette(true)
        return if (finishRole(dark, color) != FinishRole.PLAIN || color == dark.background) dark else palette(false)
    }

    private fun mix(first: Int, second: Int, ratio: Float): Int {
        val weight = ratio.coerceIn(0f, 1f)
        fun channel(shift: Int): Int {
            val start = first ushr shift and 255
            val end = second ushr shift and 255
            return (start + (end - start) * weight).toInt() shl shift
        }
        return (first and 0xff000000.toInt()) or channel(16) or channel(8) or channel(0)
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
        private val p: Palette,
        private val compact: Boolean
    ) : android.widget.BaseAdapter() {
        override fun getCount(): Int = original.count
        override fun getItem(position: Int): Any? = original.getItem(position)
        override fun getItemId(position: Int): Long = original.getItemId(position)
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            original.getView(position, convertView, parent).apply {
                (this as? TextView)?.setTextColor(p.text)
                (this as? TextView)?.apply {
                    textSize = 12f
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(dp(context, 8f), dp(context, if (compact) 4f else 8f), dp(context, 20f), dp(context, if (compact) 4f else 8f))
                }
                setBackgroundColor(Color.TRANSPARENT)
            }
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            (original as? android.widget.BaseAdapter)?.getDropDownView(position, convertView, parent)?.apply {
                (this as? TextView)?.setTextColor(p.text)
                (this as? TextView)?.textSize = 12f
                (this as? TextView)?.isSingleLine = true
                (this as? TextView)?.ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(context, 10f), dp(context, if (compact) 4f else 10f), dp(context, 10f), dp(context, if (compact) 4f else 10f))
            } ?: getView(position, convertView, parent)
    }
}
