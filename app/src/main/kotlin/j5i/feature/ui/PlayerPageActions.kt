package j5i.spatial8d.feature.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.feature.audio.EqualizerPresets
import j5i.spatial8d.feature.playback.showPlaylist
import j5i.spatial8d.feature.playback.togglePlaybackRecording
import j5i.spatial8d.feature.source.downloadOnlineFavorite
import j5i.spatial8d.feature.source.openCurrentRadioSchedule
import j5i.spatial8d.feature.source.openOnlineSearch
import j5i.spatial8d.feature.source.playbackCommentTrack
import j5i.spatial8d.feature.source.showOnlineTrackComments
import j5i.spatial8d.feature.source.showProviderManager
import j5i.spatial8d.feature.source.showSourceSheet
import j5i.spatial8d.feature.source.tryRadioSource
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.audio.PlaybackService
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.R
import j5i.spatial8d.ui.ThemeUi

internal fun MainActivity.openPlayerPage(tab: Int? = null, restoreTab: Boolean = true) {
    val player = playerPage?.root ?: return
    cancelPlayerPageTransition()
    cancelHomeTransition()
    playerPageClosing = false
    val alreadyOpen = player.visibility == View.VISIBLE &&
        player.alpha >= 0.999f && player.translationY == 0f &&
        player.scaleX >= 0.999f && player.scaleY >= 0.999f
    setPageSwipeEnabled(false)
    if (player.visibility != View.VISIBLE) {
        player.alpha = 0f
        player.translationY = ThemeUi.dp(this, 44f).toFloat()
        player.scaleX = 0.965f
        player.scaleY = 0.965f
    }
    player.bringToFront()
    player.visibility = View.VISIBLE
    updatePlayerSystemBars()
    androidx.core.view.ViewCompat.requestApplyInsets(player)
    if (tab == 2 || tab == 3) playerPage?.selectLyricsTab(remember = !restoreTab)
    playerPage?.refresh()
    playerPage?.onPageShown()
    if (!alreadyOpen) {
        player.post {
            if (player.visibility == View.VISIBLE && !playerPageClosing) {
                startPlayerPageTransition(player, show = true)
            }
        }
    }
}

internal fun MainActivity.closePlayerPage() {
    val player = playerPage?.root
    if (player == null || player.visibility != View.VISIBLE) {
        finishClosePlayerPage()
        return
    }
    if (playerPageClosing) return
    cancelPlayerPageTransition()
    playerPageClosing = true
    startPlayerPageTransition(player, show = false) {
        playerPageClosing = false
        finishClosePlayerPage()
    }
}

private fun MainActivity.finishClosePlayerPage() {
    playerPage?.stopImageMotion()
    playerPage?.stopArtistCarousel()
    playerPage?.hideOverlays()
    playerPage?.detachLyrics()
    detachVisualizer()
    playerPage?.root?.let { player ->
        player.visibility = View.GONE
        player.alpha = 1f
        player.translationY = 0f
        player.scaleX = 1f
        player.scaleY = 1f
    }
    updatePlayerSystemBars()
    setPageSwipeEnabled(true)
    homeQueuePanel?.scrollToCurrent()
    animateHomeRestore()
}

private fun MainActivity.cancelPlayerPageTransition() {
    playerPageTransition?.cancel()
    playerPageTransition = null
}

private fun MainActivity.startPlayerPageTransition(
    player: View,
    show: Boolean,
    onFinished: (() -> Unit)? = null
) {
    cancelPlayerPageTransition()
    val parent = player.parent as? View
    val playerWidth = player.width.takeIf { it > 0 } ?: parent?.width ?: 1
    val playerHeight = player.height.takeIf { it > 0 } ?: parent?.height ?: 1
    player.pivotX = playerWidth / 2f
    player.pivotY = playerHeight.toFloat()
    val home = runCatching { root }.getOrNull()
    val bar = runCatching { playerBar }.getOrNull()
    val offset = ThemeUi.dp(this, 44f).toFloat()
    val animators = mutableListOf<Animator>()
    if (show) {
        animators += ObjectAnimator.ofFloat(player, View.ALPHA, player.alpha, 1f)
        animators += ObjectAnimator.ofFloat(player, View.TRANSLATION_Y, player.translationY, 0f)
        animators += ObjectAnimator.ofFloat(player, View.SCALE_X, player.scaleX, 1f)
        animators += ObjectAnimator.ofFloat(player, View.SCALE_Y, player.scaleY, 1f)
        home?.let { view ->
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
            animators += ObjectAnimator.ofFloat(view, View.ALPHA, view.alpha, 0f)
            animators += ObjectAnimator.ofFloat(view, View.SCALE_X, view.scaleX, 0.985f)
            animators += ObjectAnimator.ofFloat(view, View.SCALE_Y, view.scaleY, 0.985f)
        }
        bar?.let { view ->
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
            animators += ObjectAnimator.ofFloat(view, View.ALPHA, view.alpha, 0f)
            animators += ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, view.translationY, offset)
            animators += ObjectAnimator.ofFloat(view, View.SCALE_X, view.scaleX, 0.97f)
            animators += ObjectAnimator.ofFloat(view, View.SCALE_Y, view.scaleY, 0.97f)
        }
    } else {
        animators += ObjectAnimator.ofFloat(player, View.ALPHA, player.alpha, 0f)
        animators += ObjectAnimator.ofFloat(player, View.TRANSLATION_Y, player.translationY, offset)
        animators += ObjectAnimator.ofFloat(player, View.SCALE_X, player.scaleX, 0.965f)
        animators += ObjectAnimator.ofFloat(player, View.SCALE_Y, player.scaleY, 0.965f)
    }
    val set = AnimatorSet().apply {
        playTogether(animators)
        duration = if (show) 340L else 260L
        interpolator = if (show) DecelerateInterpolator() else AccelerateInterpolator()
    }
    var cancelled = false
    set.addListener(object : AnimatorListenerAdapter() {
        override fun onAnimationCancel(animation: Animator) {
            cancelled = true
        }

        override fun onAnimationEnd(animation: Animator) {
            if (cancelled || playerPageTransition !== animation) return
            playerPageTransition = null
            onFinished?.invoke()
        }
    })
    playerPageTransition = set
    set.start()
}

private fun MainActivity.animateHomeRestore() {
    cancelHomeTransition()
    val home = runCatching { root }.getOrNull()
    val bar = runCatching { playerBar }.getOrNull()
    val animators = mutableListOf<Animator>()
    home?.let { view ->
        animators += ObjectAnimator.ofFloat(view, View.ALPHA, view.alpha, 1f)
        animators += ObjectAnimator.ofFloat(view, View.SCALE_X, view.scaleX, 1f)
        animators += ObjectAnimator.ofFloat(view, View.SCALE_Y, view.scaleY, 1f)
    }
    bar?.let { view ->
        animators += ObjectAnimator.ofFloat(view, View.ALPHA, view.alpha, 1f)
        animators += ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, view.translationY, 0f)
        animators += ObjectAnimator.ofFloat(view, View.SCALE_X, view.scaleX, 1f)
        animators += ObjectAnimator.ofFloat(view, View.SCALE_Y, view.scaleY, 1f)
    }
    if (animators.isEmpty()) return
    val set = AnimatorSet().apply {
        playTogether(animators)
        duration = 220L
        interpolator = DecelerateInterpolator()
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (homeTransition === animation) homeTransition = null
            }
        })
    }
    homeTransition = set
    set.start()
}

private fun MainActivity.cancelHomeTransition() {
    val animator = homeTransition
    homeTransition = null
    animator?.cancel()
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
    if (!isViewReady(this::visualizerView) || !isPlayerPageVisible()) return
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
    installPcmRenderer()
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
    installPcmRenderer()
}

internal fun MainActivity.restoreHomeVisualizer() {
    if (!isViewReady(this::visualizerView) || !isViewReady(this::homeVisualHost)) return
    if (isPlayerPageVisible()) return
    if (visualizerView.parent !== homeVisualHost) detachVisualizer()
    if (visualizerView.parent === homeVisualHost) installPcmRenderer()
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
    val actions = mutableListOf<Triple<String, Int?, () -> Unit>>()
    actions += Triple(t("cover.search"), R.drawable.ic_search) { showCoverActions() }
    actions += Triple(t("artist.image.title"), R.drawable.ic_search) { showArtistImageSheet() }
    actions += Triple(t("lyrics"), R.drawable.ic_search) { showLyricsActions(item, currentLyrics) }
    fun online(label: String, icon: Int, query: String, mvOnly: Boolean = false) {
        if (query.isBlank()) return
        actions += Triple(t(label), icon) {
            closePlayerPage()
            openOnlineSearch(query, mvOnly)
        }
    }
    online("playlist.search_same_online", R.drawable.ic_search, title)
    online("playlist.search_same_artist", R.drawable.ic_search, item.artist.trim())
    online("playlist.search_same_album", R.drawable.ic_search, item.album.takeUnless {
        it == "未知专辑" || it.startsWith("plugin:") || it.startsWith("provider:")
    }.orEmpty())
    online("playlist.search_same_mv", R.drawable.ic_search, title, true)
    actions += Triple(t("score.title"), R.drawable.ic_search) {
        showSheetMusicSearch(Lyrics.searchTitle(item.name, item.artist))
    }
    pickOption(t("player.related_search"), actions.map { it.first }, -1, twoColumns = true,
        optionIcons = { actions[it].second }) { actions[it].third() }
}

internal fun MainActivity.showEqualizerPresetPicker() {
    val labels = EqualizerPresets.all.map { it.label(this) }
    pickOption(t("player.equalizer"), labels, equalizer.presetIndex, twoColumns = true,
        headerLabel = t("config.custom_entry"), headerAction = { showEqualizerSheet() }) { index ->
        equalizer.apply(index)
        refreshPlayback()
        toast(labels[index])
    }
}

internal fun MainActivity.showVocalBalanceSheet() {
    if (isLive) return
    val playback = service ?: return
    var instrumental = preferences.getInt("vocalBalanceInstrumental", 100).coerceIn(0, 200)
    var vocals = preferences.getInt("vocalBalanceVocals", 100).coerceIn(0, 200)
    lateinit var instrumentalLabel: TextView
    lateinit var vocalsLabel: TextView
    fun label(value: Int) = "$value%"
    fun apply() {
        preferences.edit()
            .putInt("vocalBalanceInstrumental", instrumental)
            .putInt("vocalBalanceVocals", vocals).apply()
        instrumentalLabel.text = t("practice.instrumental") + " " + label(instrumental)
        vocalsLabel.text = t("practice.vocals") + " " + label(vocals)
        playback.setVocalBalance(instrumental.toFloat(), vocals.toFloat())
        if (playback.isStemMix) playback.setStemMixGains(instrumental.toFloat(), vocals.toFloat())
    }
    val dialog = ThemeUi.showSheet(this, palette, t("player.vocal_balance"), subtitle = t("player.vocal_balance_hint")) {
        instrumentalLabel = ThemeUi.text(this@showVocalBalanceSheet, "", 12f, palette)
        addView(instrumentalLabel)
        val instrumentalSlider = SeekBar(this@showVocalBalanceSheet).apply {
            max = 200
            progress = instrumental
            ThemeUi.configurePlaybackSeekBar(this, palette)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    instrumental = value
                    apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        addView(instrumentalSlider, LinearLayout.LayoutParams(-1, -2))
        vocalsLabel = ThemeUi.text(this@showVocalBalanceSheet, "", 12f, palette)
        addView(vocalsLabel)
        val vocalSlider = SeekBar(this@showVocalBalanceSheet).apply {
            max = 200
            progress = vocals
            ThemeUi.configurePlaybackSeekBar(this, palette)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    vocals = value
                    apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        addView(vocalSlider, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.button(this@showVocalBalanceSheet, palette, t("player.vocal_balance.reset")) {
            instrumental = 100
            vocals = 100
            instrumentalSlider.progress = instrumental
            vocalSlider.progress = vocals
            apply()
        }, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showVocalBalanceSheet, 40f)))
        apply()
    }
    dialog.setOnDismissListener { vocalBalanceSheet = null }
    vocalBalanceSheet = dialog
    dialog.show()
}

internal fun MainActivity.showEqualizerSheet() {
    val sliders = mutableListOf<SeekBar>()
    val values = mutableListOf<TextView>()
    fun gainText(gain: Short): String = if (gain > 0) "+$gain dB" else "$gain dB"

    fun refreshBands() {
        equalizer.gains().forEachIndexed { index, gain ->
            sliders.getOrNull(index)?.progress = gain + 12
            values.getOrNull(index)?.text = gainText(gain)
        }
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
        addView(ThemeUi.button(this@showEqualizerSheet, palette, t("equalizer.reset"), ThemeUi.ROLE_CONTROL) {
            equalizer.reset()
            refreshBands()
            refreshPlayback()
        }, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showEqualizerSheet, 40f)).apply {
            topMargin = ThemeUi.dp(this@showEqualizerSheet, 8f)
        })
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
        val actions = listOf<Triple<String, Int?, () -> Unit>>(
            Triple(t("source.radio.schedule"), R.drawable.ic_list) { if (isLive) openCurrentRadioSchedule() },
            Triple(t("source.manager"), R.drawable.ic_search) { showProviderManager() },
            Triple(t("live.lines"), R.drawable.ic_list) { showRadioStreamPicker() },
            Triple(t(if (recordingKind == "playback") "playlist.record.stop" else "ui.record.radio"),
                R.drawable.ic_record) {
                if (isLive) togglePlaybackRecording(status)
            },
            Triple(t(if (isPinned) "source.radio.unpin" else "source.radio.pin"), R.drawable.ic_list) {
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
            Triple(t("fm"), R.drawable.ic_list) { if (isLive) openFmListPage() else showSourceSheet(false) },
            Triple(t("player.sleep_timer"), R.drawable.ic_timer) { showSleepTimerSheet() },
            Triple(t("settings.transfer"), R.drawable.ic_list_music) { showTransferSheet() },
            Triple(t("settings"), R.drawable.ic_settings) { showSettingsSheet() }
        )
        pickOption(t("player.more"), actions.map { it.first }, -1, twoColumns = true,
            optionIcons = { actions[it].second }) { actions[it].third() }
        return
    }
    val actions = buildList<Triple<String, Int?, () -> Unit>> {
        add(Triple(t("practice.ab"), R.drawable.ic_timer) { showAbLoopSheet() })
        add(Triple(t("practice.separate"), R.drawable.ic_audio_lines) { showSeparationSheet() })
        add(Triple(t("settings.transfer"), R.drawable.ic_list_music) { showTransferSheet() })
        add(Triple(t("player.related_search"), R.drawable.ic_search) { showLyricsSearch() })
        add(Triple(t("metadata.edit"), R.drawable.ic_note) { if (!isLive) showMetadataEditor() })
        add(Triple(t("tools.jianpu"), R.drawable.ic_note) { showJianpuSheet() })
        add(Triple(t("player.song_list"), R.drawable.ic_list_music) { showPlaylist() })
        add(Triple(t("settings"), R.drawable.ic_settings) { showSettingsSheet() })
    }
    pickOption(t("player.more"), actions.map { it.first }, -1, twoColumns = true,
        optionIcons = { actions[it].second }) { actions[it].third() }
}

internal fun MainActivity.showCurrentTrackComments() {
    if (isLive) return
    val item = currentItem ?: return
    val track = playbackCommentTrack(item, onlineCommentReference)
        ?: playbackCommentTrack(item, onlineQueue.firstOrNull { it.id == item.id })
    showOnlineTrackComments(item, track)
}

internal fun MainActivity.toggleCurrentFavorite() {
    if (isLive) {
        if (currentStationId.isBlank()) return
        val stored = runCatching {
            org.json.JSONArray(preferences.getString("pinnedRadioStations", "[]"))
        }.getOrDefault(org.json.JSONArray())
        val pinned = (0 until stored.length()).map { stored.optString(it) }.toMutableList()
        if (!pinned.remove(currentStationId)) pinned.add(0, currentStationId)
        preferences.edit().putString("pinnedRadioStations", org.json.JSONArray(pinned).toString()).apply()
        playerPage?.refresh()
        return
    }
    val item = currentItem ?: return
    if (item.uri.isBlank()) return
    val onlineProviderTrack = (item.album.startsWith("plugin:https:") || item.album.startsWith("provider:")) &&
        item.uri.startsWith("http", ignoreCase = true)
    if ((item.uri == onlinePlayingUri || onlineProviderTrack) && !musicStore.isFavorite(item.id)) {
        downloadOnlineFavorite(item)
        return
    }
    musicStore.toggleFavorite(item.id)
    playbackStatus = t(if (musicStore.isFavorite(item.id)) "ui.favorite.added" else "ui.favorite.removed")
    playerPage?.refresh()
    if (playlistDialog?.isShowing() == true) playlistDialog?.refreshContent()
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

/** 歌词 Tab 与全屏共用独立行数设置，字号与特效复用可视化创作配置。 */
internal fun MainActivity.showLyricsAppearance() {
    lateinit var dialog: android.app.Dialog
    lateinit var linesButton: android.widget.Button
    lateinit var sizeButton: android.widget.Button
    lateinit var effectButton: android.widget.Button
    lateinit var backgroundAlphaLabel: android.widget.TextView
    lateinit var backgroundBlurLabel: android.widget.TextView
    fun paintLabels() {
        val creative = visualizerView.creative
        linesButton.text = "${t("visual.lyrics.lines")}：${t(lyricLineOptions.first { it.second == detailLyricLines() }.first)}"
        sizeButton.text = "${t("visual.lyrics.font_size")}：${creative.lyricFontSize}%"
        effectButton.text = "${t("visual.lyrics.effect")}：${t(lyricEffectKeys[creative.lyricEffect.coerceIn(0, lyricEffectKeys.lastIndex)])}"
        backgroundAlphaLabel.text = "${t("lyrics.background.opacity")}：${creative.lyricBackgroundAlpha}%"
        backgroundBlurLabel.text = "${t("lyrics.background.blur")}：${creative.lyricBackgroundBlur}"
    }
    fun applyStyle(source: j5i.spatial8d.ui.VisualCreative) {
        val updated = source.copy(
            lyricBackgroundAlpha = source.lyricBackgroundAlpha.coerceIn(0, 100),
            lyricBackgroundBlur = source.lyricBackgroundBlur.coerceIn(0, 28)
        )
        visualizerView.setCreative(updated)
        lyricsView.applyVisualStyle(detailLyricLines(), updated.lyricEffect, updated.lyricFontSize)
        lyricsView.backgroundAlpha = updated.lyricBackgroundAlpha
        lyricsView.backgroundBlur = updated.lyricBackgroundBlur.toFloat()
        paintLabels()
        refreshPlayback()
    }
    dialog = ThemeUi.showSheet(this, palette, t("lyrics.appearance"), compactPicker = true) {
        linesButton = ThemeUi.button(this@showLyricsAppearance, palette, "", ThemeUi.ROLE_CONTROL) {
            val creative = visualizerView.creative
            pickOption(t("visual.lyrics.lines"),
                lyricLineOptions.map { t(it.first) },
                lyricLineOptions.indexOfFirst { it.second == detailLyricLines() }) { index ->
                preferences.edit().putInt("detailLyricLines", lyricLineOptions[index].second).apply()
                lyricsView.applyVisualStyle(detailLyricLines(), creative.lyricEffect, creative.lyricFontSize)
                paintLabels()
                refreshPlayback()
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
        val creative = visualizerView.creative
        backgroundAlphaLabel = ThemeUi.text(this@showLyricsAppearance,
            "${t("lyrics.background.opacity")}：${creative.lyricBackgroundAlpha}%", 13f, palette)
        addView(backgroundAlphaLabel, LinearLayout.LayoutParams(-1, -2))
        addView(SeekBar(this@showLyricsAppearance).apply {
            max = 100
            progress = creative.lyricBackgroundAlpha
            ThemeUi.configureSeekBar(this, palette)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, amount: Int, fromUser: Boolean) {
                    if (fromUser) applyStyle(visualizerView.creative.copy(lyricBackgroundAlpha = amount))
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }, LinearLayout.LayoutParams(-1, -2))
        backgroundBlurLabel = ThemeUi.text(this@showLyricsAppearance,
            "${t("lyrics.background.blur")}：${creative.lyricBackgroundBlur}", 13f, palette)
        addView(backgroundBlurLabel, LinearLayout.LayoutParams(-1, -2))
        addView(SeekBar(this@showLyricsAppearance).apply {
            max = 28
            progress = creative.lyricBackgroundBlur
            ThemeUi.configureSeekBar(this, palette)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, amount: Int, fromUser: Boolean) {
                    if (fromUser) applyStyle(visualizerView.creative.copy(lyricBackgroundBlur = amount))
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.button(this@showLyricsAppearance, palette,
            t("creative.config"), ThemeUi.ROLE_TEXT) {
            dialog.dismiss()
            showVisualCreative()
        }, LinearLayout.LayoutParams(-1, -2))
    }
    paintLabels()
    dialog.show()
}
