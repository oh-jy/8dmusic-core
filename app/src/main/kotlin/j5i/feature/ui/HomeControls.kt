package j5i.spatial8d.feature.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.ui.SPATIAL_AVATAR_MODE
import j5i.spatial8d.ui.SPATIAL_CURVE_MODE
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.visualTitleKey

/**
 * 首页中部控制区：一张卡片内保持“主入口 + 当前快捷选择”的定稿结构。
 */
internal fun MainActivity.homeControlCard(
    spaceCard: LinearLayout,
    effectsCard: LinearLayout,
    panelHost: LinearLayout
): LinearLayout {
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ThemeUi.bgDrawable(this@homeControlCard, palette.surface, 14f)
        setPadding(
            ThemeUi.space(this@homeControlCard, 8f), ThemeUi.space(this@homeControlCard, 6f),
            ThemeUi.space(this@homeControlCard, 8f), ThemeUi.space(this@homeControlCard, 7f)
        )
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(
                ThemeUi.space(this@homeControlCard, 10f), ThemeUi.space(this@homeControlCard, 8f),
                ThemeUi.space(this@homeControlCard, 10f), 0
            )
        }
        tag = "card"
    }
    card.addView(ThemeUi.row(this, Gravity.CENTER_VERTICAL).apply {
        setPadding(ThemeUi.dp(this@homeControlCard, 2f), 0, ThemeUi.dp(this@homeControlCard, 2f), 0)
        addView(ThemeUi.text(this@homeControlCard, t("home.audio_control"), ThemeUi.TEXT_SECTION, palette, bold = true),
            LinearLayout.LayoutParams(0, -2, 1f))
        addView(ThemeUi.text(this@homeControlCard, t("home.audio_control.hint"), ThemeUi.TEXT_CAPTION, palette,
            role = ThemeUi.ROLE_FAINT).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
    })

    fun openPanel(view: View, title: String) {
        if (service?.dualTracks != null) {
            toast(dualText("disabled"))
            return
        }
        (view.parent as? ViewGroup)?.removeView(view)
        val dialog = ThemeUi.showSheet(this, palette, title, fullHeight = true) {
            addView(view)
        }
        if (view === spaceCard) {
            val header = dialog.findViewById<ViewGroup>(android.R.id.content)
                ?.findViewWithTag<FrameLayout>("sheetHeader")
            presetSheetSave = ThemeUi.text(this, t("preset.save"), 12f, palette,
                role = ThemeUi.ROLE_ACCENT).apply {
                gravity = Gravity.CENTER
                minHeight = ThemeUi.dp(this@homeControlCard, 48f)
                setPadding(
                    ThemeUi.dp(this@homeControlCard, 8f), 0,
                    ThemeUi.dp(this@homeControlCard, 8f), 0
                )
                setOnClickListener { saveCustomPreset() }
            }
            header?.addView(presetSheetSave, FrameLayout.LayoutParams(-2, -2,
                Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = ThemeUi.dp(this@homeControlCard, 58f)
            })
        }
        dialog.setOnDismissListener {
            if (view === spaceCard) presetSheetSave = null
            (view.parent as? ViewGroup)?.removeView(view)
            panelHost.addView(view)
        }
        if (view === spaceCard) parameterOpen = true else transformOpen = true
        refreshCardState()
        refreshAll()
        dialog.show()
    }

    val grid = ThemeUi.row(this).apply {
        setPadding(0, ThemeUi.space(this@homeControlCard, 4f), 0, 0)
    }
    fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }

    val spaceColumn = column()
    spaceColumn.addView(homeControlMain(R.drawable.ic_orbit, t("space.style")) {
        openPanel(spaceCard, t("space.style"))
    }.apply { tag = "homeSpaceMain" }, LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(this, 34f)))
    homePresetButton = ThemeUi.button(this, palette, t("space.style"),
        ThemeUi.ROLE_SURFACE_ALT, minHeightDp = 30f).apply {
        textSize = ThemeUi.TEXT_CAPTION
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(ThemeUi.dp(this@homeControlCard, 4f), 0,
            ThemeUi.dp(this@homeControlCard, 4f), 0)
        setOnClickListener {
            if (service?.dualTracks != null) toast(dualText("disabled")) else presetPicker.performClick()
        }
    }
    spaceColumn.addView(homePresetButton, LinearLayout.LayoutParams(-1,
        ThemeUi.controlHeight(this, 30f)).apply {
        topMargin = ThemeUi.space(this@homeControlCard, 3f)
    })
    grid.addView(spaceColumn, LinearLayout.LayoutParams(0, -2, 1f))

    val transformColumn = column()
    transformColumn.addView(homeControlMain(R.drawable.ic_audio_lines, t("transform")) {
        openPanel(effectsCard, t("transform"))
    }.apply { tag = "homeTransformMain" }, LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(this, 34f)))
    homePitchButton = ThemeUi.button(this, palette, t("pitch"),
        ThemeUi.ROLE_SURFACE_ALT, minHeightDp = 30f).apply {
        textSize = ThemeUi.TEXT_CAPTION
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(ThemeUi.dp(this@homeControlCard, 4f), 0,
            ThemeUi.dp(this@homeControlCard, 4f), 0)
        setOnClickListener {
            if (service?.dualTracks != null) toast(dualText("disabled")) else pitchPicker.performClick()
        }
    }
    transformColumn.addView(homePitchButton, LinearLayout.LayoutParams(-1,
        ThemeUi.controlHeight(this, 30f)).apply {
        topMargin = ThemeUi.space(this@homeControlCard, 3f)
    })
    grid.addView(transformColumn, LinearLayout.LayoutParams(0, -2, 1f).apply {
        leftMargin = ThemeUi.space(this@homeControlCard, 6f)
        rightMargin = ThemeUi.space(this@homeControlCard, 6f)
    })

    val equalizerColumn = column()
    equalizerColumn.addView(homeControlMain(R.drawable.ic_equalizer, t("player.equalizer")) {
        showEqualizerSheet()
    }, LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(this, 34f)))
    // 与空间风格、变调两个快捷选择保持一致：同样的按钮角色、文字颜色和背景。
    homeEqualizerQuick = ThemeUi.button(this, palette, "${equalizer.presetName} ▾",
        ThemeUi.ROLE_SURFACE_ALT, minHeightDp = 30f).apply {
        textSize = ThemeUi.TEXT_CAPTION
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(ThemeUi.dp(this@homeControlCard, 4f), 0,
            ThemeUi.dp(this@homeControlCard, 4f), 0)
        setOnClickListener { showEqualizerPresetPicker() }
    }
    equalizerColumn.addView(homeEqualizerQuick, LinearLayout.LayoutParams(-1,
        ThemeUi.controlHeight(this, 30f)).apply {
        topMargin = ThemeUi.space(this@homeControlCard, 3f)
    })
    grid.addView(equalizerColumn, LinearLayout.LayoutParams(0, -2, 1f))
    card.addView(grid)
    return card
}

private fun MainActivity.homeControlMain(iconRes: Int, label: String, action: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = ThemeUi.bgDrawable(this@homeControlMain, palette.control, 11f)
        isClickable = true
        isFocusable = true
        contentDescription = label
        setOnClickListener { action() }
        addView(ImageView(this@homeControlMain).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(palette.accent)
            tag = "homeAccentIcon"
            layoutParams = LinearLayout.LayoutParams(
                ThemeUi.dp(this@homeControlMain, 15f), ThemeUi.dp(this@homeControlMain, 15f)
            )
        })
        addView(TextView(this@homeControlMain).apply {
            text = label
            textSize = ThemeUi.TEXT_META
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(palette.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(ThemeUi.dp(this@homeControlMain, 5f), 0, 0, 0)
        })
    }

internal fun MainActivity.tintHomeControlIcons(view: View = root) {
    when (view.tag) {
        "homeAccentIcon" -> (view as? ImageView)?.imageTintList = ColorStateList.valueOf(palette.accent)
        "homeNeutralIcon" -> (view as? ImageView)?.imageTintList = ColorStateList.valueOf(palette.controlText)
        "visualPill" -> (view as? TextView)?.let {
            it.setTextColor(palette.accent)
            it.background = ThemeUi.bgDrawable(this, softAccent(42), 9f)
        }
    }
    if (view is ViewGroup) {
        for (index in 0 until view.childCount) tintHomeControlIcons(view.getChildAt(index))
    }
}

internal fun MainActivity.softAccent(alpha: Int = 36): Int =
    Color.argb(alpha, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))

internal fun MainActivity.refreshHomeVisualLabel() {
    val label = homeVisualLabel ?: return
    val state = visualizerView.visualState
    val key = when {
        !state.first -> "analysis"
        state.second == SPATIAL_CURVE_MODE -> "curve"
        state.second == SPATIAL_AVATAR_MODE -> "visual.spatial_avatar"
        else -> visualTitleKey(state.second)
    }
    val text = t(key)
    if (label.text.toString() != text) label.text = text
    if (label.contentDescription != t("visual.choose")) label.contentDescription = t("visual.choose")
}
