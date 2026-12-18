package j5i.spatial8d.feature.ui

import android.app.Dialog
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import j5i.spatial8d.MainActivity
import j5i.spatial8d.audio.InferenceRuntime
import j5i.spatial8d.core.timbre.InstrumentCatalog
import j5i.spatial8d.core.timbre.InstrumentEngine
import j5i.spatial8d.ui.ThemeUi
import java.util.Locale

internal fun MainActivity.refreshTimbreLabel() {
    if (!isViewReady(this::timbreButton)) return
    val controller = service
    val id = controller?.timbreId ?: "original"
    val state = controller?.timbreStatus.orEmpty()
    val name = t(if (id == "original") "original" else "timbre.$id")
    val status = when (state) {
        "" -> ""
        "timbre.partial" -> t(state).format(controller?.timbreProgress ?: 0)
        else -> t(state)
    }
    val label = "${t("timbre.title")} · $name" + if (status.isEmpty()) "" else "\n$status"
    if (timbreButton.text.toString() != label) timbreButton.text = label
    timbreButton.isEnabled = controller != null
}

internal fun MainActivity.showTimbreSheet() {
    val playback = service ?: return
    val missingRuntime = !InferenceRuntime.installed(this)
    val selected = playback.timbreId
    val categories = listOf(null, InstrumentEngine.MODAL, InstrumentEngine.PLUCKED, InstrumentEngine.BOWED,
        InstrumentEngine.WIND_REED, InstrumentEngine.SYNTH)
    lateinit var sheet: Dialog
    sheet = ThemeUi.showSheet(this, palette, t("timbre.title"), t("timbre.hint"), fullHeight = true) {
        val page = this@showTimbreSheet
        val filters = ThemeUi.row(page)
        val choices = LinearLayout(page).apply { orientation = LinearLayout.VERTICAL }
        fun choose(id: String) {
            sheet.dismiss()
            playback.selectTimbre(id)
            refreshTimbreLabel()
        }
        fun render(category: InstrumentEngine?) {
            filters.removeAllViews()
            categories.forEach { group ->
                val label = t("timbre.group.${group?.name?.lowercase(Locale.ROOT) ?: "all"}")
                filters.addView(ThemeUi.button(page, palette, label,
                    if (group == category) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL) { render(group) })
            }
            choices.removeAllViews()
            fun addChoice(id: String, label: String) {
                choices.addView(ThemeUi.button(page, palette, label,
                    if (selected == id) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL) { choose(id) })
            }
            addChoice("original", t("original"))
            InstrumentCatalog.presets.filter { category == null || it.group == category }.forEach { preset ->
                addChoice(preset.id, t("timbre.${preset.id}"))
            }
        }
        if (missingRuntime || playback.timbreStatus == "timbre.runtime") {
            addView(ThemeUi.button(page, palette, t("timbre.runtime.manage")) {
                sheet.dismiss()
                showInferenceRuntimeSheet()
            })
        }
        addView(ThemeUi.button(page, palette, t("timbre.plugin.manage")) {
            sheet.dismiss()
            showJianpuSheet()
        })
        addView(HorizontalScrollView(page).apply {
            isHorizontalScrollBarEnabled = false
            addView(filters)
        })
        addView(choices)
        render(null)
    }
    sheet.show()
}
