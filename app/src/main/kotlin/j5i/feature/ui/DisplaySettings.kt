package j5i.spatial8d.feature.ui

import android.app.Dialog
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.SeekBar
import j5i.spatial8d.MainActivity
import j5i.spatial8d.feature.playback.savePlaybackState
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.UiMetrics

internal fun MainActivity.showDisplaySettings() {
    val current = UiMetrics.load(this)
    var fontPercent = current.fontPercent
    var spacingPercent = current.spacingPercent
    val sliders = mutableListOf<SeekBar>()
    val preview = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ThemeUi.bgDrawable(this@showDisplaySettings, palette.surfaceAlt, 12f)
    }
    val samples = listOf(
        Triple("settings.display.sample.title", ThemeUi.TEXT_SECTION, ThemeUi.ROLE_TEXT),
        Triple("settings.display.sample.body", ThemeUi.TEXT_BODY, ThemeUi.ROLE_TEXT),
        Triple("settings.display.sample.caption", ThemeUi.TEXT_META, ThemeUi.ROLE_SUB)
    ).map { (key, size, role) ->
        ThemeUi.text(this, t(key), size, palette, bold = size == ThemeUi.TEXT_SECTION, role = role).also(preview::addView)
    }
    val originalSizes = samples.map { it.textSize }
    fun updatePreview() {
        val selected = UiMetrics(fontPercent, spacingPercent)
        val inset = ThemeUi.dp(this, ThemeUi.PAGE_INSET * selected.spacingScale)
        preview.setPadding(inset, inset, inset, inset)
        samples.forEachIndexed { index, text ->
            text.setTextSize(TypedValue.COMPLEX_UNIT_PX, originalSizes[index] * selected.fontScale / current.fontScale)
            val padding = ThemeUi.dp(this, 2f * selected.spacingScale)
            text.setPadding(0, padding, 0, padding)
        }
    }
    lateinit var dialog: Dialog
    dialog = ThemeUi.showSheet(this, palette, t("settings.display"), t("settings.display.hint")) {
        fun slider(key: String, min: Int, max: Int, selected: Int, changed: (Int) -> Unit) {
            val label = ThemeUi.text(this@showDisplaySettings, "${t(key)} · $selected%", ThemeUi.TEXT_BODY, palette)
            addView(label)
            addView(SeekBar(this@showDisplaySettings).apply {
                this.max = (max - min) / 5
                progress = (selected - min) / 5
                contentDescription = t(key)
                ThemeUi.configureSeekBar(this, palette)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        val value = min + progress * 5
                        label.text = "${t(key)} · $value%"
                        changed(value)
                        updatePreview()
                    }
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
                sliders.add(this)
            }, LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(this@showDisplaySettings)))
        }
        slider("settings.display.font", 85, 130, fontPercent) { fontPercent = it }
        slider("settings.display.spacing", 80, 130, spacingPercent) { spacingPercent = it }
        addView(preview, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = ThemeUi.space(this@showDisplaySettings, ThemeUi.ITEM_GAP)
        })
        addView(ThemeUi.button(this@showDisplaySettings, palette, t("settings.display.reset")) {
            sliders[0].progress = (100 - 85) / 5
            sliders[1].progress = (100 - 80) / 5
        })
        addView(ThemeUi.button(this@showDisplaySettings, palette, t("save"), ThemeUi.ROLE_ACCENT_FILL) {
            val selected = UiMetrics(fontPercent, spacingPercent)
            if (selected != current && recordingKind.isNotEmpty()) {
                toast(t("record.stop_current"))
                return@button
            }
            dialog.dismiss()
            if (selected != current) {
                selected.save(this@showDisplaySettings)
                savePlaybackState()
                recreate()
            }
        })
    }
    updatePreview()
    dialog.show()
}
