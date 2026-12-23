package j5i.spatial8d.feature.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.core.DEFAULT_SPACE_PRESET
import j5i.spatial8d.core.PITCH_PRESETS
import j5i.spatial8d.core.SELECTABLE_SPACE_PRESETS
import j5i.spatial8d.core.SPACE_PRESETS
import j5i.spatial8d.core.TransformParams
import j5i.spatial8d.ui.SPATIAL_AVATAR_MODE
import j5i.spatial8d.ui.SPATIAL_CURVE_MODE
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.visualTitleKey

internal fun MainActivity.homeControlCard(
    spaceCard: LinearLayout,
    effectsCard: LinearLayout,
    panelHost: LinearLayout
): LinearLayout {
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ThemeUi.surfaceDrawable(this@homeControlCard, palette, ThemeUi.CARD_RADIUS, homeModule = true)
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

    fun showSpaceMenu() {
        if (service?.dualTracks != null) {
            toast(dualText("disabled"))
            return
        }
        val pinned = listOfNotNull(SELECTABLE_SPACE_PRESETS.firstOrNull { it.raw },
            SELECTABLE_SPACE_PRESETS.firstOrNull { !it.raw })
        val all = pinned + (SELECTABLE_SPACE_PRESETS + customPresets).filter { it !in pinned }
            .sortedWith(compareBy({ it.room }, { it.name }))
        val names = all.map { item ->
            val index = SPACE_PRESETS.indexOfFirst { it.name == item.name }
            val name = if (index >= 0) AppLanguage.preset(this@homeControlCard, index)
            else displayPresetName(item.name)
            val path = if (item.raw) "" else " · " + t("trajectory." +
                listOf("orbit", "figure8", "vertical", "spiral", "wander")[item.trajectory.coerceIn(0, 4)])
            "$name$path · ${item.room.toInt()}${t("unit.meters")}"
        }
        pickOption(t("space.choose"), names, all.indexOf(preset), twoColumns = true,
            headerLabel = t("config.custom_entry"),
            headerAction = { openPanel(spaceCard, t("space.style")) }) {
            preset = all[it]
            applyPreset()
        }
    }

    fun showTransformMenu() {
        if (service?.dualTracks != null) {
            toast(dualText("disabled"))
            return
        }
        val options = interleavedPitchOptions(PITCH_PRESETS)
        pickOption(t("pitch.choose"), options.map { formatPitchLabel(it.semi) },
            options.indexOfFirst { it.semi == transform.semi }, twoColumns = true,
            headerLabel = t("config.custom_entry"),
            headerAction = { openPanel(effectsCard, t("transform")) }) {
            transform = transform.copy(semi = options[it].semi)
            applyTransform()
        }
    }

    val grid = ThemeUi.row(this).apply {
        setPadding(0, ThemeUi.space(this@homeControlCard, 2f), 0, 0)
    }
    homePresetButton = audioControlDropdown(R.drawable.ic_orbit, spaceStyleLabel()) { showSpaceMenu() }
    grid.addView(homePresetButton, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(this, 34f), 1f))

    homePitchButton = audioControlDropdown(R.drawable.ic_audio_lines, pitchStyleLabel()) { showTransformMenu() }
    grid.addView(homePitchButton, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(this, 34f), 1f).apply {
        leftMargin = ThemeUi.space(this@homeControlCard, 6f)
        rightMargin = ThemeUi.space(this@homeControlCard, 6f)
    })

    homeEqualizerQuick = audioControlDropdown(R.drawable.ic_equalizer, equalizerStyleLabel()) {
        showEqualizerPresetPicker()
    }
    grid.addView(homeEqualizerQuick, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(this, 34f), 1f))
    card.addView(grid)
    return card
}

internal fun MainActivity.audioControlDropdown(iconRes: Int, label: String, action: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = ThemeUi.bgDrawable(this@audioControlDropdown, palette.control, 11f)
        isClickable = true
        isFocusable = true
        contentDescription = label
        setOnClickListener { action() }
        setPadding(ThemeUi.dp(this@audioControlDropdown, 6f), 0,
            ThemeUi.dp(this@audioControlDropdown, 6f), 0)
        addView(ImageView(this@audioControlDropdown).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(palette.accent)
            tag = "homeAccentIcon"
            layoutParams = LinearLayout.LayoutParams(
                ThemeUi.dp(this@audioControlDropdown, 15f), ThemeUi.dp(this@audioControlDropdown, 15f)
            )
        })
        addView(TextView(this@audioControlDropdown).apply {
            text = label
            textSize = ThemeUi.TEXT_META
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(palette.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(ThemeUi.dp(this@audioControlDropdown, 5f), 0, 0, 0)
            tag = "homeMenuLabel"
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ThemeUi.text(this@audioControlDropdown, "▾", 10f, palette, role = ThemeUi.ROLE_SUB).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }

internal fun MainActivity.spaceStyleLabel(): String {
    if (preset == DEFAULT_SPACE_PRESET || preset == SPACE_PRESETS.first()) return t("space.style")
    val presetIndex = SPACE_PRESETS.indexOfFirst { it.name == preset.name }
    val name = if (presetIndex >= 0) AppLanguage.preset(this, presetIndex)
    else displayPresetName(preset.name)
    return name
}

internal fun MainActivity.pitchStyleLabel(): String =
    when {
        transform == defaultAudioTransform && !reverse -> t("transform")
        transform.semi == 0.0 -> t("preset.custom")
        else -> pitchPickerLabel()
    }

internal fun MainActivity.equalizerStyleLabel(): String =
    equalizer.presetName.takeUnless { equalizer.presetIndex == 0 || it.isBlank() }
        ?: t("player.equalizer")

private val defaultAudioTransform = TransformParams()

internal fun MainActivity.setMenuLabel(menu: LinearLayout, text: String) {
    (menu.findViewWithTag<View>("homeMenuLabel") as? TextView)?.let { label ->
        if (label.text.toString() != text) label.text = text
    }
    if (menu.contentDescription != text) menu.contentDescription = text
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
