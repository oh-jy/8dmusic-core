package j5i.spatial8d.feature.ui

import android.widget.LinearLayout
import j5i.spatial8d.MainActivity
import j5i.spatial8d.audio.AbLoopRange
import j5i.spatial8d.audio.OfflineAsrModels
import j5i.spatial8d.audio.OfflineSeparation
import j5i.spatial8d.data.isOnlineAudio
import j5i.spatial8d.ui.ThemeUi
import java.util.Locale

internal fun MainActivity.showAbLoopSheet() {
    val playback = service ?: return
    if (!playback.supportsAbLoop) { toast(t("practice.local_only")); return }
    val range = playback.abLoop
    val start = ThemeUi.input(this, palette, t("practice.time_hint")).apply {
        setText(String.format(Locale.ROOT, "%.3f", range?.start ?: playback.playbackPosition))
    }
    val end = ThemeUi.input(this, palette, t("practice.time_hint")).apply {
        setText(String.format(Locale.ROOT, "%.3f", range?.end ?: playback.playbackDuration))
    }
    val itemUri = playback.currentTrack?.uri
    lateinit var dialog: android.app.Dialog
    dialog = ThemeUi.showSheet(this, palette, t("practice.ab")) {
        addView(ThemeUi.text(this@showAbLoopSheet, t("practice.ab_hint"), 13f, palette))
        addView(ThemeUi.text(this@showAbLoopSheet, "A", 14f, palette)); addView(start)
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.mark_a")) {
            start.setText(String.format(Locale.ROOT, "%.3f", playback.playbackPosition))
        })
        addView(ThemeUi.text(this@showAbLoopSheet, "B", 14f, palette)); addView(end)
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.mark_b")) {
            end.setText(String.format(Locale.ROOT, "%.3f", playback.playbackPosition))
        })
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.enable")) {
            val first = AbLoopRange.parse(start.text.toString())
            val last = AbLoopRange.parse(end.text.toString())
            if (itemUri != playback.currentTrack?.uri || first == null || last == null ||
                !playback.setAbLoop(AbLoopRange(first, last))) toast(t("practice.invalid_range"))
            else { dialog.dismiss(); toast(t("practice.enabled")) }
        }, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.clear")) {
            playback.clearAbLoop(); dialog.dismiss()
        }, LinearLayout.LayoutParams(-1, -2))
    }
    dialog.show()
}

internal fun MainActivity.showSeparationSheet() {
    val source = service?.currentTrack?.takeUnless { it.isOnlineAudio() || isLive }
    val status = ThemeUi.text(this, "", 14f, palette)
    lateinit var dialog: android.app.Dialog
    val import = ThemeUi.button(this, palette, t("practice.import_model")) {
        dialog.dismiss()
        openSeparationModel.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    val download = ThemeUi.button(this, palette, t("model.download")) { OfflineSeparation.downloadModel(this) }
    val toggle = ThemeUi.button(this, palette, t("model.disable")) {
        OfflineSeparation.setEnabled(this, !OfflineSeparation.enabled(this))
    }
    val start = ThemeUi.button(this, palette, t("practice.start_separation")) {
        if (source != null) OfflineSeparation.start(this, source)
    }
    val cancel = ThemeUi.button(this, palette, t("practice.cancel_job")) { OfflineSeparation.cancel() }
    fun playStem(voice: Boolean) {
        val result = OfflineSeparation.result ?: return
        val item = result.item(this, voice)
        service?.load(item, queue = listOf(item))
        dialog.dismiss()
    }
    val accompaniment = ThemeUi.button(this, palette, t("practice.play_instrumental")) { playStem(false) }
    val vocals = ThemeUi.button(this, palette, t("practice.play_vocals")) { playStem(true) }
    dialog = ThemeUi.showSheet(this, palette, t("practice.separate")) {
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.model_hint"), 13f, palette))
        addView(status)
        listOf(download, import, toggle, start, cancel, accompaniment, vocals).forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
    }
    var wasBusy = OfflineSeparation.busy
    val refresh = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !dialog.isShowing) return
            val busy = OfflineSeparation.busy
            val model = OfflineSeparation.model(this@showSeparationSheet)
            val enabled = OfflineSeparation.enabled(this@showSeparationSheet)
            status.text = buildString {
                append(model?.name ?: t("practice.no_model"))
                if (model != null) append(" · ").append(t(if (enabled) "model.enabled" else "model.disabled"))
                source?.let { append("\n").append(it.name) }
                if (busy) append("\n").append(OfflineSeparation.progress).append("%")
                if (OfflineSeparation.message.isNotBlank()) append("\n").append(OfflineSeparation.message)
                OfflineSeparation.result?.let { append("\n").append(it.name) }
            }
            import.isEnabled = !busy
            download.isEnabled = !busy
            toggle.isEnabled = !busy && model != null
            toggle.text = t(if (enabled) "model.disable" else "model.enable")
            start.isEnabled = !busy && enabled && model != null && source != null
            cancel.isEnabled = busy
            accompaniment.isEnabled = !busy && OfflineSeparation.result != null
            vocals.isEnabled = accompaniment.isEnabled
            if (wasBusy && !busy && OfflineSeparation.message.isBlank()) refreshPlayback()
            wasBusy = busy
            main.postDelayed(this, 400)
        }
    }
    dialog.setOnDismissListener { main.removeCallbacks(refresh) }
    dialog.show()
    main.post(refresh)
}

internal fun MainActivity.showAsrModelSheet() {
    val status = ThemeUi.text(this, "", 14f, palette)
    lateinit var dialog: android.app.Dialog
    val download = ThemeUi.button(this, palette, t("model.download")) { OfflineAsrModels.download(this) }
    val import = ThemeUi.button(this, palette, t("practice.import_model")) {
        dialog.dismiss()
        openAsrModel.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    val toggle = ThemeUi.button(this, palette, t("model.enable")) { setOfflineAsrPreference(!offlineAsrConfigured) }
    val cancel = ThemeUi.button(this, palette, t("practice.cancel_job")) { OfflineAsrModels.cancel() }
    dialog = ThemeUi.showSheet(this, palette, t("model.asr")) {
        addView(ThemeUi.text(this@showAsrModelSheet, t("model.asr_hint"), 13f, palette))
        addView(status)
        listOf(download, import, toggle, cancel).forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
    }
    val refresh = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !dialog.isShowing) return
            val busy = OfflineAsrModels.busy
            val installed = OfflineAsrModels.directory(this@showAsrModelSheet) != null
            val enabled = offlineAsrConfigured
            status.text = buildString {
                append(t(if (!installed) "practice.no_model" else if (enabled) "model.enabled" else "model.disabled"))
                if (busy) append(" · ").append(OfflineAsrModels.progress).append("%")
                if (OfflineAsrModels.message.isNotBlank()) append("\n").append(OfflineAsrModels.message)
            }
            download.isEnabled = !busy && !enabled
            import.isEnabled = download.isEnabled
            toggle.isEnabled = !busy && (enabled || installed)
            toggle.text = t(if (enabled) "model.disable" else "model.enable")
            cancel.isEnabled = busy
            main.postDelayed(this, 400)
        }
    }
    dialog.setOnDismissListener { main.removeCallbacks(refresh) }
    dialog.show()
    main.post(refresh)
}
