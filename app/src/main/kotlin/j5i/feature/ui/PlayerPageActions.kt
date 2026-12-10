package j5i.spatial8d.feature.ui

import android.content.Intent
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.feature.audio.EqualizerPresets
import j5i.spatial8d.feature.playback.showPlaylist
import j5i.spatial8d.feature.playback.togglePlaybackRecording
import j5i.spatial8d.feature.source.openCurrentRadioSchedule
import j5i.spatial8d.feature.source.openOnlineSearch
import j5i.spatial8d.feature.source.showSourceSheet
import j5i.spatial8d.feature.source.tryRadioSource
import j5i.spatial8d.audio.PlaybackService
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.ui.ThemeUi

internal fun MainActivity.openPlayerPage(tab: Int? = null) {
    val player = playerPage?.root ?: return
    setPageSwipeEnabled(false)
    player.bringToFront()
    player.visibility = android.view.View.VISIBLE
    if (tab == 2 || tab == 3) playerPage?.selectLyricsTab()
    playerPage?.refresh()
    playerPage?.onPageShown()
}

internal fun MainActivity.closePlayerPage() {
    playerPage?.stopImageMotion()
    playerPage?.stopArtistCarousel()
    playerPage?.hideOverlays()
    playerPage?.detachLyrics()
    detachVisualizer()
    playerPage?.root?.visibility = android.view.View.GONE
    setPageSwipeEnabled(true)
    homeQueuePanel?.scrollToCurrent()
}

/** FM 模式下从播放详情页回到 FM 独立列表页，不依赖来源解锁状态，避免点击无反应。 */
internal fun MainActivity.openFmListPage() {
    closePlayerPage()
    appPages?.switchTo(AppPage.FM)
}

internal fun MainActivity.attachLyricsView(container: ViewGroup) {
    if (!isViewReady(this::lyricsView)) return
    if (lyricsView.parent === container) {
        lyricsView.visibility = android.view.View.VISIBLE
        return
    }
    (lyricsView.parent as? ViewGroup)?.removeView(lyricsView)
    lyricsView.visibility = android.view.View.VISIBLE
    container.addView(lyricsView, android.widget.FrameLayout.LayoutParams(-1, -1))
}

internal fun MainActivity.attachVisualizerView(container: ViewGroup) {
    if (!isViewReady(this::visualizerView)) return
    if (visualizerDialog?.isShowing == true || popupVisualizer === visualizerView) {
        visualizerView.visibility = android.view.View.VISIBLE
        return
    }
    if (visualizerView.parent === container) {
        visualizerView.visibility = android.view.View.VISIBLE
        return
    }
    (visualizerView.parent as? ViewGroup)?.removeView(visualizerView)
    visualizerView.fullScreen = false
    visualizerView.compact = false
    visualizerView.visibility = android.view.View.VISIBLE
    container.addView(visualizerView, android.widget.FrameLayout.LayoutParams(-1, -1))
}

internal fun MainActivity.detachVisualizer() {
    if (!isViewReady(this::visualizerView) || !isViewReady(this::homeVisualHost)) return
    if (visualizerDialog?.isShowing == true || popupVisualizer === visualizerView) return
    if (visualizerView.parent === homeVisualHost) return
    (visualizerView.parent as? ViewGroup)?.removeView(visualizerView)
    visualizerView.fullScreen = false
    visualizerView.compact = true
    visualizerView.visibility = android.view.View.VISIBLE
    homeVisualHost.addView(visualizerView, android.widget.FrameLayout.LayoutParams(-1, -1))
}

internal fun MainActivity.visualizerInPlayer(): Boolean =
    playerPage?.containsVisualizer(visualizerView) == true

internal fun MainActivity.coverBytesForDataset() = currentItem?.takeUnless { isLive }?.let(::coverBytesForExport)

internal fun MainActivity.showSleepTimerSheet() {
    val labels = listOf(
        t("player.sleep_timer.off"),
        t("player.sleep_timer.15m"),
        t("player.sleep_timer.30m"),
        t("player.sleep_timer.60m")
    )
    pickOption(t("player.sleep_timer"), labels,
        if (sleepTimerTask == null) 0 else preferences.getInt("sleepTimer", 0)) { index ->
        setSleepTimer(index)
        toast(labels[index])
    }
}

internal fun MainActivity.setSleepTimer(index: Int, remainingMillis: Long? = null) {
    val minutes = listOf(0, 15, 30, 60).getOrElse(index) { 0 }
    sleepTimerTask?.let(main::removeCallbacks)
    sleepTimerTask = null
    sleepTimerDeadline = 0L
    preferences.edit().putInt("sleepTimer", if (minutes == 0) 0 else index).apply()
    if (minutes > 0) {
        val delay = remainingMillis ?: minutes * 60_000L
        sleepTimerDeadline = android.os.SystemClock.elapsedRealtime() + delay
        val task = Runnable {
            sleepTimerTask = null
            sleepTimerDeadline = 0L
            service?.pause()
            service?.radio?.pause()
            stopService(Intent(this, PlaybackService::class.java))
            finishAndRemoveTask()
        }
        sleepTimerTask = task
        main.postDelayed(task, delay)
    }
    refreshPlayback()
}

internal fun MainActivity.showLyricsSearch() {
    if (isLive || isRadioReplay) {
        openCurrentRadioSchedule()
        return
    }
    val item = currentItem ?: run { toast(t("ui.lyrics.empty")); return }
    val title = j5i.spatial8d.audio.Lyrics.searchTitle(item.name, defaultCoverArtist(item))
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    actions += t("lyrics") to { showLyricsActions(item, currentLyrics) }
    if (!isLive) {
        actions += t("cover.search") to { showCoverActions() }
        actions += t("artist.image.title") to { showArtistImageSheet() }
    }
    fun online(label: String, query: String, mvOnly: Boolean = false) {
        if (query.isBlank()) return
        actions += t(label) to {
            closePlayerPage()
            openOnlineSearch(query, mvOnly)
        }
    }
    online("playlist.search_same_online", title)
    online("playlist.search_same_artist", artistNameForImage(item))
    online("playlist.search_same_album", item.album.takeUnless {
        it == "未知专辑" || it.startsWith("plugin:") || it.startsWith("provider:")
    }.orEmpty())
    online("playlist.search_same_mv", title, true)
    actions += t("player.search.custom") to {
        lateinit var query: android.widget.EditText
        lateinit var dialog: android.app.Dialog
        dialog = ThemeUi.showSheet(this, palette, t("player.song_search")) {
            query = ThemeUi.input(this@showLyricsSearch, palette, t("plugin.search.hint")).apply {
                setText(title)
            }
            addView(query)
            addView(ThemeUi.button(this@showLyricsSearch, palette, t("common.search")) {
                val text = query.text.toString().trim()
                if (text.isNotBlank()) {
                    dialog.dismiss()
                    closePlayerPage()
                    openOnlineSearch(text)
                }
            })
        }
        dialog.show()
    }
    pickOption(t("player.related_search"), actions.map { it.first }, -1) { actions[it].second() }
}

internal fun MainActivity.showEqualizerPresetPicker() {
    val labels = EqualizerPresets.all.map { it.label(this) }
    pickOption(t("equalizer.presets"), labels, equalizer.presetIndex, twoColumns = true) { index ->
        equalizer.apply(index)
        refreshPlayback()
        toast(labels[index])
    }
}

internal fun MainActivity.showEqualizerSheet() {
    val sliders = mutableListOf<SeekBar>()
    val values = mutableListOf<TextView>()
    val presetChips = mutableListOf<TextView>()

    fun gainText(gain: Short): String = if (gain > 0) "+$gain dB" else "$gain dB"

    fun refreshChips() {
        presetChips.forEachIndexed { index, chip ->
            val selected = equalizer.isPresetSelected(index)
            chip.background = ThemeUi.bgDrawable(this,
                if (selected) palette.accent else palette.surfaceAlt, 8f)
            chip.setTextColor(if (selected) palette.darkInk else palette.sub)
            chip.typeface = if (selected) android.graphics.Typeface.DEFAULT_BOLD
                else android.graphics.Typeface.DEFAULT
        }
    }

    fun refreshBands() {
        equalizer.gains().forEachIndexed { index, gain ->
            sliders.getOrNull(index)?.progress = gain + 12
            values.getOrNull(index)?.text = gainText(gain)
        }
        refreshChips()
    }

    lateinit var dialog: android.app.Dialog
    dialog = ThemeUi.showSheet(this, palette, t("player.equalizer")) {
        addView(ThemeUi.text(this@showEqualizerSheet, t("equalizer.adjust"), 12f, palette, bold = true,
            role = ThemeUi.ROLE_TEXT))
        EqualizerPresets.bandLabels.forEachIndexed { index, band ->
            val row = ThemeUi.row(this@showEqualizerSheet).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ThemeUi.dp(this@showEqualizerSheet, 2f), 0, 0)
            }
            row.addView(ThemeUi.text(this@showEqualizerSheet, "$band Hz", 9f, palette,
                role = ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(ThemeUi.dp(this@showEqualizerSheet, 48f), -2))
            val slider = SeekBar(this@showEqualizerSheet).apply {
                max = 24
                progress = equalizer.gains()[index] + 12
                contentDescription = "$band Hz"
            }
            ThemeUi.configureSeekBar(slider, palette)
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val gain = (progress - 12).coerceIn(-12, 12)
                    equalizer.setBandGain(index, gain)
                    values[index].text = gainText(gain.toShort())
                    refreshChips()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    refreshPlayback()
                }
            })
            sliders.add(slider)
            row.addView(slider, LinearLayout.LayoutParams(0, ThemeUi.dp(this@showEqualizerSheet, 30f), 1f))
            val value = ThemeUi.text(this@showEqualizerSheet, gainText(equalizer.gains()[index]), 9f,
                palette, role = ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
            }
            values.add(value)
            row.addView(value, LinearLayout.LayoutParams(ThemeUi.dp(this@showEqualizerSheet, 52f), -2))
            addView(row)
        }
        addView(ThemeUi.text(this@showEqualizerSheet, t("equalizer.presets"), 12f, palette, bold = true,
            role = ThemeUi.ROLE_SUB).apply {
            setPadding(0, ThemeUi.dp(this@showEqualizerSheet, 8f), 0, ThemeUi.dp(this@showEqualizerSheet, 4f))
        })
        val grid = LinearLayout(this@showEqualizerSheet).apply { orientation = LinearLayout.VERTICAL }
        EqualizerPresets.all.chunked(3).forEachIndexed { rowIndex, presets ->
            val row = ThemeUi.row(this@showEqualizerSheet)
            presets.forEachIndexed { index, preset ->
                val chip = ThemeUi.text(this@showEqualizerSheet, preset.label(this@showEqualizerSheet), 10f,
                    palette, role = ThemeUi.ROLE_SUB).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, 0)
                    setOnClickListener {
                        equalizer.apply(rowIndex * 3 + index)
                        refreshBands()
                        refreshPlayback()
                    }
                }
                presetChips.add(chip)
                row.addView(chip, LinearLayout.LayoutParams(0, ThemeUi.dp(this@showEqualizerSheet, 32f), 1f).apply {
                    if (index > 0) leftMargin = ThemeUi.dp(this@showEqualizerSheet, 4f)
                })
            }
            if (presets.size < 3) row.addView(android.view.View(this@showEqualizerSheet),
                LinearLayout.LayoutParams(0, 1, (3 - presets.size).toFloat()))
            grid.addView(row)
        }
        addView(grid)
        addView(ThemeUi.button(this@showEqualizerSheet, palette, t("equalizer.reset"), ThemeUi.ROLE_CONTROL) {
            equalizer.reset()
            refreshBands()
            refreshPlayback()
        }, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showEqualizerSheet, 40f)).apply {
            topMargin = ThemeUi.dp(this@showEqualizerSheet, 8f)
        })
        refreshChips()
    }
    dialog.show()
}

internal fun MainActivity.showRadioStreamPicker() {
    if (!isLive) return
    val sources = radioSources
    if (sources.isEmpty()) { toast(t("main.radio.unavailable")); return }
    if (recordingKind.isNotEmpty()) { toast(t("radio.stop_recording")); return }
    val generation = radioGeneration
    val labels = sources.mapIndexed { index, source ->
        val generatedLine = Regex("线路 ([0-9]+)").matchEntire(source.label)?.groupValues?.get(1)
        val label = when {
            generatedLine != null -> t("source.radio.line").format(generatedLine)
            source.label.isBlank() || source.label.contains("://") -> t("source.radio.line").format(index + 1)
            else -> source.label
        }
        val quality = source.quality.takeUnless { it.isBlank() || it == "自动" || it.contains("://") }
        listOfNotNull(label, quality).joinToString(" · ")
    }
    pickOption(t("live.lines"), labels, radioSourceIndex) { selected ->
        if (!isLive || generation != radioGeneration || radioSources != sources) return@pickOption
        if (recordingKind.isNotEmpty()) { toast(t("radio.stop_recording")); return@pickOption }
        if (selected in sources.indices) tryRadioSource(selected)
    }
}

internal fun MainActivity.showMiniPlayerMoreSheet() {
    if (isLive) {
        val stationId = currentStationId
        val storedPins = runCatching {
            org.json.JSONArray(preferences.getString("pinnedRadioStations", "[]"))
        }.getOrDefault(org.json.JSONArray())
        val isPinned = stationId.isNotBlank() &&
            (0 until storedPins.length()).any { storedPins.optString(it) == stationId }
        val actions = listOf<Pair<String, () -> Unit>>(
            t("source.radio.schedule") to { if (isLive) openCurrentRadioSchedule() },
            t("live.lines") to { showRadioStreamPicker() },
            t(if (recordingKind == "playback") "playlist.record.stop" else "ui.record.radio") to {
                if (isLive) togglePlaybackRecording(status)
            },
            t(if (isPinned) "source.radio.unpin" else "source.radio.pin") to {
                if (isLive && stationId.isNotBlank() && currentStationId == stationId) {
                    val stored = runCatching {
                        org.json.JSONArray(preferences.getString("pinnedRadioStations", "[]"))
                    }.getOrDefault(org.json.JSONArray())
                    val pinned = (0 until stored.length())
                        .mapNotNull { stored.optString(it).takeIf(String::isNotBlank) }
                        .toMutableList()
                    if (!pinned.remove(stationId)) pinned.add(0, stationId)
                    preferences.edit().putString("pinnedRadioStations", org.json.JSONArray(pinned).toString()).apply()
                    playerPage?.refresh()
                }
            },
            t("fm") to { if (isLive) openFmListPage() else showSourceSheet(false) },
            t("player.sleep_timer") to { showSleepTimerSheet() },
            t("settings.transfer") to { showTransferSheet() },
            t("settings") to { showSettingsSheet() }
        )
        pickOption(t("player.more"), actions.map { it.first }, -1) { actions[it].second() }
        return
    }
    val labels = listOf(
        t("settings.transfer"),
        t("player.related_search"),
        t("metadata.edit"),
        t("player.song_list"),
        t("settings")
    )
    pickOption(t("player.more"), labels, -1) { index ->
        when (index) {
            0 -> showTransferSheet()
            1 -> showLyricsSearch()
            2 -> if (!isLive) showMetadataEditor()
            3 -> showPlaylist()
            4 -> showSettingsSheet()
        }
    }
}

internal fun MainActivity.showTransferSheet(initialShare: MusicItem? = null) {
    val page = j5i.spatial8d.feature.transfer.TransferPage(this, initialShare)
    val dialog = j5i.spatial8d.ui.ThemeUi.showSheet(this, palette, t("settings.transfer"), fullHeight = true, scrollable = false) {
        addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    page.onClose = { dialog.dismiss() }
    dialog.setOnDismissListener { page.shutdown() }
    dialog.show()
}

internal fun MainActivity.playerActionLabel(key: String): String = when (key) {
    "loop" -> t("player.loop")
    "sleep" -> t("player.sleep_timer")
    "search" -> t("player.song_search")
    "songs" -> t("player.song_list")
    "style" -> t("player.style")
    "equalizer" -> t("player.equalizer")
    "playback" -> t("player.playback")
    else -> t(key)
}

private val lyricFontSizeChoices = listOf(50, 75, 100, 125, 150, 175, 200)

/** 歌词 Tab 与全屏歌词页共用的展示配置入口：行数、字号、17 种歌词特效，复用可视化创作配置持久化。 */
internal fun MainActivity.showLyricsAppearance() {
    lateinit var dialog: android.app.Dialog
    lateinit var linesButton: android.widget.Button
    lateinit var sizeButton: android.widget.Button
    lateinit var effectButton: android.widget.Button
    fun paintLabels() {
        val creative = visualizerView.creative
        linesButton.text = "${t("visual.lyrics.lines")}：${t(lyricLineOptions.first { it.second == creative.lyricLines }.first)}"
        sizeButton.text = "${t("visual.lyrics.font_size")}：${creative.lyricFontSize}%"
        effectButton.text = "${t("visual.lyrics.effect")}：${t(lyricEffectKeys[creative.lyricEffect.coerceIn(0, lyricEffectKeys.lastIndex)])}"
    }
    fun applyStyle(updated: j5i.spatial8d.ui.VisualCreative) {
        visualizerView.setCreative(updated)
        lyricsView.applyVisualStyle(updated.lyricLines, updated.lyricEffect, updated.lyricFontSize)
        paintLabels()
        refreshPlayback()
    }
    dialog = ThemeUi.showSheet(this, palette, t("lyrics.appearance"), compactPicker = true) {
        linesButton = ThemeUi.button(this@showLyricsAppearance, palette, "", ThemeUi.ROLE_CONTROL) {
            val creative = visualizerView.creative
            pickOption(t("visual.lyrics.lines"),
                lyricLineOptions.map { t(it.first) },
                lyricLineOptions.indexOfFirst { it.second == creative.lyricLines }) { index ->
                applyStyle(creative.copy(lyricLines = lyricLineOptions[index].second))
            }
        }
        addView(linesButton, LinearLayout.LayoutParams(-1, -2))
        sizeButton = ThemeUi.button(this@showLyricsAppearance, palette, "", ThemeUi.ROLE_CONTROL) {
            val creative = visualizerView.creative
            val selected = lyricFontSizeChoices.indexOf(
                lyricFontSizeChoices.minByOrNull { kotlin.math.abs(it - creative.lyricFontSize) })
            pickOption(t("visual.lyrics.font_size"), lyricFontSizeChoices.map { "$it%" },
                selected.coerceAtLeast(0)) { index ->
                applyStyle(creative.copy(lyricFontSize = lyricFontSizeChoices[index]))
            }
        }
        addView(sizeButton, LinearLayout.LayoutParams(-1, -2))
        effectButton = ThemeUi.button(this@showLyricsAppearance, palette, "", ThemeUi.ROLE_CONTROL) {
            val creative = visualizerView.creative
            val current = creative.lyricEffect.coerceIn(0, lyricEffectKeys.lastIndex)
            pickOption(t("visual.lyrics.effect"), lyricEffectKeys.map { t(it) }, current,
                twoColumns = true) { index ->
                applyStyle(creative.copy(lyricEffect = index))
            }
        }
        addView(effectButton, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.button(this@showLyricsAppearance, palette,
            t("creative.config"), ThemeUi.ROLE_TEXT) {
            dialog.dismiss()
            showVisualCreative()
        }, LinearLayout.LayoutParams(-1, -2))
    }
    paintLabels()
    dialog.show()
}
