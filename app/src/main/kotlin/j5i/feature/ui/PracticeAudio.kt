package j5i.spatial8d.feature.ui

import android.content.res.ColorStateList
import android.text.format.Formatter
import android.widget.SeekBar
import android.widget.LinearLayout
import android.widget.ProgressBar
import j5i.spatial8d.MainActivity
import j5i.spatial8d.audio.AbLoopRange
import j5i.spatial8d.audio.InferenceRuntime
import j5i.spatial8d.audio.OfflineAsrModels
import j5i.spatial8d.audio.OfflineSeparation
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.feature.playback.load
import j5i.spatial8d.ui.ThemeUi

internal fun MainActivity.showAbLoopSheet() {
    val playback = service ?: return
    if (!playback.supportsAbLoop) { toast(t("practice.local_only")); return }
    val range = playback.abLoop
    val duration = playback.playbackDuration.coerceAtLeast(0.25)
    var start = (range?.start ?: playback.playbackPosition).coerceIn(0.0, duration)
    var end = (range?.end ?: duration).coerceIn(start + 0.25, duration)
    val itemUri = playback.currentTrack?.uri
    lateinit var dialog: android.app.Dialog

    fun seekBar(initial: Double, label: (Double) -> String): Pair<SeekBar, android.widget.TextView> {
        val text = ThemeUi.text(this, label(initial), 12f, palette, role = ThemeUi.ROLE_SUB)
        val bar = SeekBar(this).apply {
            max = (duration * 100).toInt().coerceAtLeast(25)
            progress = (initial * 100).toInt().coerceIn(0, max)
            ThemeUi.configurePlaybackSeekBar(this, palette)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val seconds = value / 100.0
                    text.text = label(seconds)
                    playback.seekPlayback(seconds)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        return bar to text
    }

    val (startBar, startText) = seekBar(start) { t("practice.ab_a_position").format(it) }
    val (endBar, endText) = seekBar(end) { t("practice.ab_b_position").format(it) }
    dialog = ThemeUi.showSheet(this, palette, t("practice.ab")) {
        addView(ThemeUi.text(this@showAbLoopSheet, t("practice.ab_hint"), 13f, palette))
        addView(startText)
        addView(startBar, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.mark_a")) {
            start = playback.playbackPosition.coerceIn(0.0, end - 0.25)
            startBar.progress = (start * 100).toInt().coerceIn(0, startBar.max)
            startText.text = t("practice.ab_a_position").format(start)
            playback.seekPlayback(start)
        })
        addView(endText)
        addView(endBar, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.mark_b")) {
            end = playback.playbackPosition.coerceIn(start + 0.25, duration)
            endBar.progress = (end * 100).toInt().coerceIn(0, endBar.max)
            endText.text = t("practice.ab_b_position").format(end)
            playback.seekPlayback(end)
        })
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.enable")) {
            val first = startBar.progress / 100.0
            val last = endBar.progress / 100.0
            if (itemUri != playback.currentTrack?.uri || last - first < 0.25 ||
                !playback.setAbLoop(AbLoopRange(first, last))) toast(t("practice.invalid_range"))
            else { dialog.dismiss(); toast(t("practice.enabled")) }
        }, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.button(this@showAbLoopSheet, palette, t("practice.clear")) {
            playback.clearAbLoop(); dialog.dismiss()
        }, LinearLayout.LayoutParams(-1, -2))
    }
    dialog.show()
}

internal fun MainActivity.showSeparationSheet(sourceItem: MusicItem? = null) {
    val playing = service?.currentTrack?.takeUnless { it.uri.startsWith("online://") || it.uri.startsWith("http") }
    var selected: MusicItem? = when {
        isLive -> null
        sourceItem != null -> sourceItem.takeUnless { it.uri.startsWith("online://") || it.uri.startsWith("http") }
        playing != null -> playing
        else -> currentItem?.takeUnless { it.uri.startsWith("online://") || it.uri.startsWith("http") }
    }
    val initialExisting = selected?.let { OfflineSeparation.findExisting(this, it) }
    initialExisting?.let(OfflineSeparation::restoreResult)
    val modelStatus = ThemeUi.text(this, "", 13f, palette, role = ThemeUi.ROLE_SUB)
    val sourceStatus = ThemeUi.text(this, "", 13f, palette, role = ThemeUi.ROLE_SUB)
    val stage = ThemeUi.text(this, "", 12f, palette, role = ThemeUi.ROLE_SUB)
    val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        isIndeterminate = false
        progressTintList = ColorStateList.valueOf(palette.accent)
        progressBackgroundTintList = ColorStateList.valueOf(palette.control)
        layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showSeparationSheet, 10f)).apply {
            topMargin = ThemeUi.space(this@showSeparationSheet, 4f)
            bottomMargin = ThemeUi.space(this@showSeparationSheet, 4f)
        }
    }
    lateinit var dialog: android.app.Dialog
    lateinit var start: android.widget.Button
    start = ThemeUi.button(this, palette, t("practice.start_separation")) {
        selected?.let { item ->
            val existing = OfflineSeparation.findExisting(this, item)
            if (existing != null) {
                OfflineSeparation.restoreResult(existing)
                return@let
            }
            val kinds = OfflineSeparation.MODEL_KINDS
            val labels = kinds.map { kind ->
                val name = OfflineSeparation.model(this, kind)?.name ?: t("practice.no_model")
                val label = t(when (kind) {
                    OfflineSeparation.MODEL_QUALITY -> "practice.model.quality"
                    OfflineSeparation.MODEL_HQ5 -> "practice.model.hq5"
                    else -> "practice.model.speed"
                })
                "$label · $name"
            }
            pickOption(t("practice.model.choice"), labels, -1) { index ->
                if (index !in kinds.indices) return@pickOption
                if (!OfflineSeparation.start(this, item, kinds[index])) toast(t("practice.no_model"))
            }
        }
    }
    val choose = ThemeUi.button(this, palette, t("practice.choose_song")) {
        dialog.dismiss()
        showSeparationSongPicker()
    }
    val cancel = ThemeUi.button(this, palette, t("practice.cancel_job")) { OfflineSeparation.cancel() }
    var history = OfflineSeparation.history(this).toMutableList()
    var result: OfflineSeparation.Result? = initialExisting ?: OfflineSeparation.result
    if (initialExisting == null && OfflineSeparation.result == null) result = history.firstOrNull()
    fun playStem(voice: Boolean) {
        val stem = result ?: return
        val item = stem.item(this, voice)
        service?.load(item, queue = listOf(item))
        dialog.dismiss()
    }
    fun playStemMix(instrumental: Float, vocals: Float) {
        val stem = result ?: return
        val instrumentalItem = stem.item(this, false)
        val vocalItem = stem.item(this, true)
        dialog.dismiss()
        service?.loadStemMix(instrumentalItem, vocalItem, autoplay = true,
            instrumentalGain = instrumental, vocalGain = vocals)
    }
    val accompaniment = ThemeUi.button(this, palette, t("practice.play_instrumental")) { playStem(false) }
    val vocals = ThemeUi.button(this, palette, t("practice.play_vocals")) { playStem(true) }
    var instrumentalGain = 1f
    var vocalGain = 0.65f
    fun gainLabel(value: Float) = "${Math.round(value * 100)}%"
    val instrumentalLabel = ThemeUi.text(this, "${t("practice.instrumental")} ${gainLabel(instrumentalGain)}", 12f, palette)
    val instrumentalSlider = SeekBar(this).apply {
        max = 200
        setProgress(100)
        ThemeUi.configurePlaybackSeekBar(this, palette)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                instrumentalGain = value / 100f
                instrumentalLabel.text = "${t("practice.instrumental")} ${gainLabel(instrumentalGain)}"
                service?.takeIf { it.isStemMix }?.setStemMixGains(instrumentalGain, vocalGain)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }
    val vocalLabel = ThemeUi.text(this, "${t("practice.vocals")} ${gainLabel(vocalGain)}", 12f, palette)
    val vocalSlider = SeekBar(this).apply {
        max = 200
        setProgress(65)
        ThemeUi.configurePlaybackSeekBar(this, palette)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                vocalGain = value / 100f
                vocalLabel.text = "${t("practice.vocals")} ${gainLabel(vocalGain)}"
                service?.takeIf { it.isStemMix }?.setStemMixGains(instrumentalGain, vocalGain)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }
    val mixInstrumental = ThemeUi.button(this, palette, t("practice.play_mix_instrumental")) {
        playStemMix(instrumentalGain, vocalGain)
    }
    val mixVocals = ThemeUi.button(this, palette, t("practice.play_mix_vocals")) {
        instrumentalGain = 0.65f
        vocalGain = 1f
        instrumentalSlider.progress = 65
        vocalSlider.progress = 100
        instrumentalLabel.text = "${t("practice.instrumental")} ${gainLabel(instrumentalGain)}"
        vocalLabel.text = "${t("practice.vocals")} ${gainLabel(vocalGain)}"
        playStemMix(instrumentalGain, vocalGain)
    }
    var selectedName = ""
    val historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun renderHistory() {
        historyList.removeAllViews()
        if (history.isEmpty()) {
            historyList.addView(ThemeUi.text(this, t("practice.history_empty"), 12f, palette, role = ThemeUi.ROLE_SUB))
            return
        }
        history.forEach { entry ->
            val active = result?.sourceKey == entry.sourceKey
            val button = ThemeUi.button(this, palette, "${entry.name} · ${entry.accompanimentName}",
                if (active) ThemeUi.ROLE_CONTROL else ThemeUi.ROLE_SURFACE_ALT, 36f)
            button.setOnClickListener {
                result = entry
                playStem(false)
            }
            historyList.addView(button, LinearLayout.LayoutParams(-1, -2))
        }
    }
    val resultInfo = ThemeUi.text(this, "", 11f, palette, role = ThemeUi.ROLE_FAINT)
    dialog = ThemeUi.showSheet(this, palette, t("practice.separate"), subtitle = t("practice.separate_hint")) {
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.model_section"), 12f, palette, bold = true))
        addView(modelStatus)
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.model_in_source"), 12f, palette, role = ThemeUi.ROLE_SUB))
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.job_section"), 12f, palette, bold = true))
        addView(sourceStatus)
        addView(progress)
        addView(stage)
        addView(choose, LinearLayout.LayoutParams(-1, -2))
        addView(start, LinearLayout.LayoutParams(-1, -2))
        addView(cancel, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.result_section"), 12f, palette, bold = true))
        addView(resultInfo)
        addView(accompaniment, LinearLayout.LayoutParams(-1, -2))
        addView(vocals, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.stem_gain"), 12f, palette, bold = true))
        addView(instrumentalLabel)
        addView(instrumentalSlider, LinearLayout.LayoutParams(-1, -2))
        addView(vocalLabel)
        addView(vocalSlider, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.stem_gain_hint"), 12f, palette, role = ThemeUi.ROLE_SUB))
        addView(mixInstrumental, LinearLayout.LayoutParams(-1, -2))
        addView(mixVocals, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationSheet, t("practice.history_hint"), 12f, palette, bold = true))
        addView(historyList)
    }
    var wasBusy = OfflineSeparation.busy
    val refresh = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !dialog.isShowing) return
            val busy = OfflineSeparation.busy
            val model = OfflineSeparation.model(this@showSeparationSheet)
            val enabled = OfflineSeparation.enabled(this@showSeparationSheet)
            modelStatus.text = buildString {
                append(model?.name ?: t("practice.no_model"))
                if (model != null) append(" · ").append(t(if (enabled) "model.enabled" else "model.disabled"))
            }
            val serviceSource = service?.currentTrack?.takeUnless { it.uri.startsWith("online://") || it.uri.startsWith("http") }
            if (selected == null && serviceSource != null) selected = serviceSource
            sourceStatus.text = when {
                isLive -> t("practice.local_only")
                selected != null -> selected?.name
                else -> t("practice.local_only")
            }
            progress.progress = when {
                busy -> OfflineSeparation.progress
                OfflineSeparation.result != null -> 100
                else -> 0
            }
            stage.text = when {
                busy -> buildString {
                    append(t(when (OfflineSeparation.phase) {
                        OfflineSeparation.Phase.MODEL -> "practice.stage_model"
                        OfflineSeparation.Phase.DECODING -> "practice.stage_decode"
                        OfflineSeparation.Phase.SEPARATING -> "practice.stage_separate"
                        OfflineSeparation.Phase.SAVING -> "practice.stage_save"
                        OfflineSeparation.Phase.IDLE -> "practice.stage_idle"
                    }))
                    append(" · ").append(OfflineSeparation.progress).append("%")
                    append(" · ").append(t("practice.elapsed").format(OfflineSeparation.elapsedSeconds()))
                    if (OfflineSeparation.stageDetail.isNotBlank()) append(" · ").append(OfflineSeparation.stageDetail)
                }
                OfflineSeparation.message.isNotBlank() -> OfflineSeparation.message
                OfflineSeparation.result != null -> t("practice.stage_done")
                else -> t("practice.stage_idle")
            }
            start.isEnabled = !busy && enabled && model != null && selected != null && !isLive
            choose.isEnabled = !busy
            cancel.isEnabled = busy
            if (selected?.name != selectedName) {
                selectedName = selected?.name.orEmpty()
                if (!OfflineSeparation.busy && OfflineSeparation.result == null) {
                    result = selected?.let { OfflineSeparation.findExisting(this@showSeparationSheet, it) }
                        ?: history.firstOrNull()
                    renderHistory()
                }
            }
            accompaniment.isEnabled = !busy && result != null
            vocals.isEnabled = accompaniment.isEnabled
            mixInstrumental.isEnabled = accompaniment.isEnabled
            mixVocals.isEnabled = accompaniment.isEnabled
            val stem = result
            resultInfo.text = if (stem == null) "" else buildString {
                append(t("practice.result_files").format(
                    stem.accompanimentName,
                    Formatter.formatShortFileSize(this@showSeparationSheet, stem.accompanimentSize),
                    stem.vocalsName,
                    Formatter.formatShortFileSize(this@showSeparationSheet, stem.vocalsSize)))
                if (stem.folder.isNotBlank()) append("\n").append(t("practice.result_folder").format(stem.folder))
            }
            if (wasBusy && !busy) {
                history = OfflineSeparation.history(this@showSeparationSheet).toMutableList()
                result = OfflineSeparation.result ?: history.firstOrNull()
                renderHistory()
                if (OfflineSeparation.message.isBlank()) refreshPlayback()
                else toast(OfflineSeparation.message)
            }
            wasBusy = busy
            main.postDelayed(this, 300)
        }
    }
    dialog.setOnDismissListener { main.removeCallbacks(refresh) }
    dialog.show()
    separationSheet = dialog
    main.post(refresh)
}

private fun MainActivity.showSeparationSongPicker() {
    val songs = musicStore.cached().filterNot { it.uri.startsWith("online://") || it.uri.startsWith("http") }
    if (songs.isEmpty()) {
        toast(t("practice.no_local_songs"))
        openAudio.launch(arrayOf("audio/*"))
        return
    }
    val labels = songs.map { it.name }
    pickOption(t("practice.choose_song"), labels, -1) { index ->
        if (index < 0) return@pickOption
        val item = songs[index]
        isLive = false
        reverse = false
        service?.player?.reverse = false
        load(item)
        showSeparationSheet(item)
    }
}

internal fun MainActivity.showSeparationModelSheet() {
    val status = ThemeUi.text(this, "", 13f, palette, role = ThemeUi.ROLE_SUB)
    val qualityStatus = ThemeUi.text(this, "", 12f, palette, role = ThemeUi.ROLE_SUB)
    val hq5Status = ThemeUi.text(this, "", 12f, palette, role = ThemeUi.ROLE_SUB)
    val speedStatus = ThemeUi.text(this, "", 12f, palette, role = ThemeUi.ROLE_SUB)
    val runtimeStatus = ThemeUi.text(this, "", 12f, palette, role = ThemeUi.ROLE_SUB)
    val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        isIndeterminate = false
        progressTintList = ColorStateList.valueOf(palette.accent)
        progressBackgroundTintList = ColorStateList.valueOf(palette.control)
        layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showSeparationModelSheet, 10f)).apply {
            topMargin = ThemeUi.space(this@showSeparationModelSheet, 4f)
            bottomMargin = ThemeUi.space(this@showSeparationModelSheet, 4f)
        }
    }
    lateinit var dialog: android.app.Dialog
    fun import(kind: String) {
        pendingSeparationModelKind = kind
        dialog.dismiss()
        openSeparationModel.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    val downloadAll = ThemeUi.button(this, palette, t("practice.model.download_all")) {
        OfflineSeparation.downloadAllModels(this)
    }
    val qualityImport = ThemeUi.button(this, palette, t("practice.model.import_quality")) {
        import(OfflineSeparation.MODEL_QUALITY)
    }
    val hq5Import = ThemeUi.button(this, palette, t("practice.model.import_hq5")) {
        import(OfflineSeparation.MODEL_HQ5)
    }
    val speedImport = ThemeUi.button(this, palette, t("practice.model.import_speed")) {
        import(OfflineSeparation.MODEL_FAST)
    }
    val toggle = ThemeUi.button(this, palette, t("model.disable")) {
        OfflineSeparation.setEnabled(this, !OfflineSeparation.enabled(this))
    }
    val cancel = ThemeUi.button(this, palette, t("practice.cancel_job")) { OfflineSeparation.cancel() }
    val runtimeManage = ThemeUi.button(this, palette, t("runtime.manage")) {
        dialog.dismiss()
        showInferenceRuntimeSheet()
    }
    dialog = ThemeUi.showSheet(this, palette, t("model.separation"), subtitle = t("practice.model_hint")) {
        addView(downloadAll, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationModelSheet, t("practice.model.quality"), 13f, palette, bold = true))
        addView(qualityStatus)
        addView(qualityImport, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationModelSheet, t("practice.model.hq5"), 13f, palette, bold = true))
        addView(hq5Status)
        addView(hq5Import, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationModelSheet, t("practice.model.speed"), 13f, palette, bold = true))
        addView(speedStatus)
        addView(speedImport, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(this@showSeparationModelSheet, t("practice.model.kind_hint"), 12f, palette, role = ThemeUi.ROLE_SUB))
        addView(status)
        addView(runtimeStatus)
        addView(progress)
        listOf(runtimeManage, toggle, cancel).forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
    }
    val refresh = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !dialog.isShowing) return
            val busy = OfflineSeparation.busy
            val qualityModel = OfflineSeparation.model(this@showSeparationModelSheet, OfflineSeparation.MODEL_QUALITY)
            val hq5Model = OfflineSeparation.model(this@showSeparationModelSheet, OfflineSeparation.MODEL_HQ5)
            val speedModel = OfflineSeparation.model(this@showSeparationModelSheet, OfflineSeparation.MODEL_FAST)
            val enabled = OfflineSeparation.enabled(this@showSeparationModelSheet)
            val runtimeInstalled = InferenceRuntime.installed(this@showSeparationModelSheet)
            fun kindStatus(kind: String): String {
                val installedModel = OfflineSeparation.model(this@showSeparationModelSheet, kind)
                return installedModel?.name ?: t("practice.no_model")
            }
            qualityStatus.text = kindStatus(OfflineSeparation.MODEL_QUALITY)
            hq5Status.text = kindStatus(OfflineSeparation.MODEL_HQ5)
            speedStatus.text = kindStatus(OfflineSeparation.MODEL_FAST)
            runtimeStatus.text = buildString {
                append(t(if (runtimeInstalled) "runtime.installed" else "runtime.not_installed"))
                if (InferenceRuntime.busy) append(" · ").append(InferenceRuntime.progress).append("%")
                if (InferenceRuntime.message.isNotBlank()) append("\n").append(InferenceRuntime.message)
            }
            status.text = buildString {
                val installedModels = listOfNotNull(qualityModel, hq5Model, speedModel)
                if (installedModels.isEmpty()) append(t("practice.no_model"))
                else append(installedModels.joinToString(" · ") { it.name })
                if (installedModels.isNotEmpty()) append(" · ").append(t(if (enabled) "model.enabled" else "model.disabled"))
                if (!runtimeInstalled) append(" · ").append(t("runtime.not_installed"))
                if (busy) append("\n").append(t("practice.stage_model")).append(" · ")
                    .append(OfflineSeparation.progress).append("%")
                if (OfflineSeparation.message.isNotBlank()) append("\n").append(OfflineSeparation.message)
            }
            val hasModel = qualityModel != null || hq5Model != null || speedModel != null
            progress.progress = if (busy) OfflineSeparation.progress else if (hasModel) 100 else 0
            downloadAll.isEnabled = !busy
            qualityImport.isEnabled = !busy
            hq5Import.isEnabled = !busy
            speedImport.isEnabled = !busy
            toggle.isEnabled = !busy && hasModel && runtimeInstalled
            toggle.text = t(if (enabled) "model.disable" else "model.enable")
            cancel.isEnabled = busy
            main.postDelayed(this, 300)
        }
    }
    dialog.setOnDismissListener { main.removeCallbacks(refresh) }
    dialog.show()
    main.post(refresh)
}

internal fun MainActivity.showAsrModelSheet() {
    val status = ThemeUi.text(this, "", 14f, palette)
    val runtimeStatus = ThemeUi.text(this, "", 12f, palette, role = ThemeUi.ROLE_SUB)
    lateinit var dialog: android.app.Dialog
    val download = ThemeUi.button(this, palette, t("model.download")) { OfflineAsrModels.download(this) }
    val import = ThemeUi.button(this, palette, t("practice.import_model")) {
        dialog.dismiss()
        openAsrModel.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    val toggle = ThemeUi.button(this, palette, t("model.enable")) { setOfflineAsrPreference(!offlineAsrConfigured) }
    val cancel = ThemeUi.button(this, palette, t("practice.cancel_job")) { OfflineAsrModels.cancel() }
    val runtimeManage = ThemeUi.button(this, palette, t("runtime.manage")) {
        dialog.dismiss()
        showInferenceRuntimeSheet()
    }
    dialog = ThemeUi.showSheet(this, palette, t("model.asr")) {
        addView(ThemeUi.text(this@showAsrModelSheet, t("model.asr_hint"), 13f, palette))
        addView(status)
        addView(runtimeStatus)
        listOf(download, import, runtimeManage, toggle, cancel).forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
    }
    val refresh = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !dialog.isShowing) return
            val busy = OfflineAsrModels.busy
            val installed = OfflineAsrModels.directory(this@showAsrModelSheet) != null
            val runtimeInstalled = InferenceRuntime.installed(this@showAsrModelSheet)
            val enabled = offlineAsrConfigured
            status.text = buildString {
                append(t(if (!installed) "practice.no_model" else if (enabled) "model.enabled" else "model.disabled"))
                if (busy) append(" · ").append(OfflineAsrModels.progress).append("%")
                if (OfflineAsrModels.message.isNotBlank()) append("\n").append(OfflineAsrModels.message)
            }
            runtimeStatus.text = buildString {
                append(t(if (runtimeInstalled) "runtime.installed" else "runtime.not_installed"))
                if (InferenceRuntime.busy) append(" · ").append(InferenceRuntime.progress).append("%")
                if (InferenceRuntime.message.isNotBlank()) append("\n").append(InferenceRuntime.message)
            }
            download.isEnabled = !busy && !enabled
            import.isEnabled = download.isEnabled
            toggle.isEnabled = !busy && (enabled || (installed && runtimeInstalled))
            toggle.text = t(if (enabled) "model.disable" else "model.enable")
            cancel.isEnabled = busy
            main.postDelayed(this, 400)
        }
    }
    dialog.setOnDismissListener { main.removeCallbacks(refresh) }
    dialog.show()
    main.post(refresh)
}

internal fun MainActivity.showInferenceRuntimeSheet() {
    val status = ThemeUi.text(this, "", 14f, palette)
    lateinit var dialog: android.app.Dialog
    val download = ThemeUi.button(this, palette, t("runtime.download")) { InferenceRuntime.download(this) }
    val import = ThemeUi.button(this, palette, t("runtime.import")) {
        dialog.dismiss()
        openInferenceRuntime.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    val importDownload = ThemeUi.button(this, palette, t("runtime.import_download")) {
        InferenceRuntime.importFromDownloads(this)
    }
    val cancel = ThemeUi.button(this, palette, t("practice.cancel_job")) { InferenceRuntime.cancel() }
    dialog = ThemeUi.showSheet(this, palette, t("runtime.title")) {
        addView(ThemeUi.text(this@showInferenceRuntimeSheet, t("runtime.hint"), 13f, palette))
        addView(status)
        listOf(download, import, importDownload, cancel).forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
    }
    val refresh = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !dialog.isShowing) return
            val busy = InferenceRuntime.busy
            val installed = InferenceRuntime.installed(this@showInferenceRuntimeSheet)
            status.text = buildString {
                append(t(if (installed) "runtime.installed" else "runtime.not_installed"))
                if (busy) append(" · ").append(InferenceRuntime.progress).append("%")
                if (InferenceRuntime.message.isNotBlank()) append("\n").append(InferenceRuntime.message)
            }
            download.isEnabled = !busy && !installed
            import.isEnabled = !busy
            importDownload.isEnabled = !busy
            cancel.isEnabled = busy
            main.postDelayed(this, 400)
        }
    }
    dialog.setOnDismissListener { main.removeCallbacks(refresh) }
    android.util.Log.i("InferenceRuntime", "show inference runtime sheet")
    dialog.show()
    android.util.Log.i("InferenceRuntime", "inference runtime sheet isShowing=${dialog.isShowing}")
    main.post(refresh)
}
