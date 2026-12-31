package j5i.spatial8d.feature.ui
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.Manifest
import android.content.Intent
import android.content.ContentValues
import android.content.pm.PackageManager
import android.app.Dialog
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import android.content.res.ColorStateList
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import j5i.spatial8d.audio.PlaybackService
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.core.SLIDERS
import j5i.spatial8d.core.SPACE_PRESETS
import j5i.spatial8d.core.formatValue
import j5i.spatial8d.core.matchPresetIn
import j5i.spatial8d.data.PlayMode
import j5i.spatial8d.ui.SpatialVisualization
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.updatePlaybackIcon
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.pow

internal fun MainActivity.buildUi() {
        val frame = FrameLayout(this)
        ThemeUi.applyBackground(frame, palette)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            ThemeUi.applyBackground(this, palette)
        }
        root.addView(navbar())
        val home = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        curveCard()
        hiddenLyricsHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 1)
            visibility = View.INVISIBLE
        }
        val hiddenLyricsHost = this.hiddenLyricsHost!!
        (lyricsView.parent as? ViewGroup)?.removeView(lyricsView)
        hiddenLyricsHost.addView(lyricsView)
        home.addView(hiddenLyricsHost)

        visualization = visualizerView.spatialAvatar.apply {
            preset = this@buildUi.preset
            dark = this@buildUi.dark
            isClickable = true
            contentDescription = t("player.visualize")
            setOnClickListener { if (!isPlayerPageVisible()) showVisualEffectPicker() }
            setOnLongClickListener {
                if (!isPlayerPageVisible()) showVisualizerSheet()
                true
            }
        }
        (visualizerView.parent as? ViewGroup)?.removeView(visualizerView)
        visualizerView.compact = true
        visualizerView.visibility = View.VISIBLE
        visualizerView.isClickable = false
        val reclaimedNavbarHeight = ThemeUi.dp(this, 52f) - ThemeUi.dp(this, 40f)
        val visualStage = object : FrameLayout(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) showHomeVisualControls()
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@buildUi, 168f) + reclaimedNavbarHeight).apply {
                setMargins(
                    ThemeUi.dp(this@buildUi, 10f), ThemeUi.dp(this@buildUi, 6f),
                    ThemeUi.dp(this@buildUi, 10f), 0
                )
            }
            background = null
            clipToOutline = false
            clipChildren = true
        }
        homeVisualHost = visualStage
        visualStage.addView(visualizerView, FrameLayout.LayoutParams(-1, -1))
        homeVisualLabel = ThemeUi.text(this, t("player.visualize"), 9f, palette,
            role = ThemeUi.ROLE_ACCENT).apply {
            tag = "visualPill"
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(ThemeUi.dp(this@buildUi, 9f), 0, ThemeUi.dp(this@buildUi, 9f), 0)
            background = ThemeUi.bgDrawable(this@buildUi, softAccent(42), 9f)
            contentDescription = t("visual.choose")
            setOnClickListener { if (!isPlayerPageVisible()) showVisualEffectPicker() }
            visibility = View.GONE
        }
        visualStage.addView(homeVisualLabel, FrameLayout.LayoutParams(-2, ThemeUi.dp(this@buildUi, 26f),
            Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = ThemeUi.dp(this@buildUi, 8f)
            bottomMargin = ThemeUi.dp(this@buildUi, 8f)
        })
        refreshHomeVisualLabel()
        showHomeVisualControls(4200L)
        home.addView(visualStage)
        status = ThemeUi.text(this, t("ui.audio.select"), 13f, palette.copy(faint = palette.sub), role = ThemeUi.ROLE_SUB)
        val panelHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val spaceCard = spaceSettingsCard()
        val effectsCard = transformCard()
        panelHost.addView(spaceCard)
        panelHost.addView(effectsCard)
        home.addView(homeControlCard(spaceCard, effectsCard, panelHost))
        homeQueuePanel = HomeQueuePanel(this)
        home.addView(homeQueuePanel!!.root)
        val pager = AppPageHost(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        appPages = pager
        pager.pageChangeListener = { page ->
            if (page == AppPage.HOME) homeQueuePanel?.scrollToTop()
            if (page == AppPage.FM) fmScrollToPlaying?.invoke()
        }
        pager.register(AppPage.HOME, home)
        val fm = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            ThemeUi.applyBackground(this, palette)
        }
        val fmBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fm.addView(fmBody, LinearLayout.LayoutParams(-1, 0, 1f))
        populateSourceSheet(fmBody, false)
        pager.register(AppPage.FM, fm)
        val online = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            ThemeUi.applyBackground(this, palette)
        }
        val onlineBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        online.addView(onlineBody, LinearLayout.LayoutParams(-1, 0, 1f))
        populateSourceSheet(onlineBody, true)
        pager.register(AppPage.ONLINE, online)
        val video = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var videoCatalogKey: Pair<String, String>? = null
        var loadVideoCatalog: () -> Unit = {}
        val previousPageChange = pager.pageChangeListener
        pager.pageChangeListener = { page ->
            previousPageChange?.invoke(page)
            if (page == AppPage.VIDEO) {
                val liveEntry = runCatching { pluginStore.list().firstOrNull {
                    it.enabled && it.descriptor.id == "platform.iyouhun" && "live-tv" in it.descriptor.capabilities
                } }.getOrNull()
                val key = liveEntry?.descriptor?.let { it.id to it.fileSha256 }
                if (video.childCount == 0 || key != videoCatalogKey) {
                    val (catalog, loadCatalog) = buildLiveCatalog(liveEntry, "tv", embedded = true)
                    video.removeAllViews()
                    video.addView(catalog, LinearLayout.LayoutParams(-1, -1))
                    videoCatalogKey = key
                    loadVideoCatalog = loadCatalog
                }
                loadVideoCatalog()
            }
        }
        pager.register(AppPage.VIDEO, video)
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))
        frame.addView(root, FrameLayout.LayoutParams(-1, -1))
        frame.addView(buildMiniPlayerBar())
        val player = PlayerPage(this)
        playerPage = player
        player.root.visibility = View.GONE
        frame.addView(player.root, FrameLayout.LayoutParams(-1, -1))
        rememberFullscreenHost(visualizerView, visualStage)
        rememberFullscreenHost(lyricsView, hiddenLyricsHost)
        playerBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val barHeight = bottom - top
            if (barHeight > 0) {
                playerBarHeight = barHeight
                val bottomMargin = (playerBar.layoutParams as FrameLayout.LayoutParams).bottomMargin
                val reservedHeight = barHeight + bottomMargin + ThemeUi.dp(this@buildUi, 6f)
                if (root.paddingBottom != reservedHeight) {
                    root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, reservedHeight)
                }
            }
        }
        setContentView(frame)
        refreshPlayback()
        tint(root, palette.text)
        ThemeUi.applyTheme(playerBar, palette)
    }

internal fun MainActivity.showHomeVisualControls(delayMs: Long = 3600L) {
        homeVisualLabel ?: return
        hideHomeVisualControls()
    }

internal fun MainActivity.hideHomeVisualControls() {
        homeVisualHideTask?.let(main::removeCallbacks)
        homeVisualHideTask = null
        homeVisualLabel?.let { view ->
            view.animate().cancel()
            view.alpha = 0f
            view.visibility = View.INVISIBLE
        }
    }

internal fun MainActivity.resizeCurveToRemainingSpace() {
        if (!isViewReady(this@resizeCurveToRemainingSpace::curveContent)) return
        val available = resources.displayMetrics.heightPixels - ThemeUi.dp(this, 420f)
        val height = available.coerceAtLeast(ThemeUi.dp(this, 96f))
        curveContent.layoutParams = curveContent.layoutParams.apply { this.height = height }
    }

internal fun MainActivity.displayPresetName(name: String): String {
    if (name == "自定义") return t("preset.custom")
    val prefix = listOf("标准绕头 · ", "标准模式 · ").firstOrNull { name.startsWith(it) } ?: return name
    val suffix = name.removePrefix(prefix)
    val number = Regex("自定义 ([0-9]+)").matchEntire(suffix)?.groupValues?.get(1)
    return t("preset.standard_prefix") + if (number != null) t("preset.generated").format(number) else suffix
}

internal fun MainActivity.displayPresetNote(name: String, note: String): String = when {
    name == "自定义" -> t("preset.custom.note")
    note == "用户保存的自定义空间风格" -> t("preset.saved.note")
    note == "自定义空间风格" -> t("preset.saved.legacy_note")
    else -> note
}

internal fun MainActivity.refreshAll() {
        updatingControls = true
        palette = ThemeUi.palette(dark)
        // Styling changes SeekBar padding/thumb bounds. Apply it before progress writes,
        // so opening a panel never leaves a deferred visual correction until the first touch.
        refreshControls()
        refreshPresetSummary()
        val dirLabels = listOf(t("direction.cw") to 1.0, t("direction.ccw") to -1.0, t("direction.random") to 0.0)
        dirButtons.forEachIndexed { i, btn ->
            val (label, value) = dirLabels[i]
            btn.text = label
            btn.tag = if (preset.direction == value) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(btn, palette)
        }
        parameterPanel.findViewWithTag<Button>("trajectoryPicker")?.text =
            t("trajectory." + listOf("orbit", "figure8", "vertical", "spiral", "wander")[preset.trajectory.coerceIn(0, 4)]) +
                if (preset.raw) " · ${t("trajectory.raw.short")}" else " ▾"
        sliderControls.forEach { (key, slider) ->
            val value = parameter(key)
            val definition = SLIDERS.first { it.key == key }
            val steps = ((definition.max - definition.min) * 10.0.pow(definition.digits)).roundToInt()
            slider.max = steps
            slider.progress = ((value - definition.min) * 10.0.pow(definition.digits)).roundToInt()
            sliderValues[key]?.text = localizedParameterValue(key, value)
        }
        visualization.preset = preset
        val playing = if (isLive) service?.radio?.isPlaying == true else service?.player?.isPlaying == true
        visualization.playing = playing
        updateDriving()
        visualization.invalidate()
        visualizerView.setSpatialPreset(preset)
        curve.playing = playing
        updateDriving()
        curve.invalidate()
        if (isViewReady(this@refreshAll::pitchLabel)) {
            pitchLabel.text = when {
                transform.semi == 0.0 -> t("original")
                transform.semi > 0 -> "+${transform.semi.toInt()} ${t("semitone")}"
                else -> "${transform.semi.toInt()} ${t("semitone")}"
            }
            pitchSlider.progress = (transform.semi.roundToInt() + 12).coerceIn(0, 24)
                speedLabel.text = String.format(Locale.US, "%.2f×", transform.speed)
            speedSlider.progress = progressForSpeed(transform.speed)
            reverseSwitch.isChecked = reverse
            tapeSwitch.isChecked = transform.tape
        }
        if (speedChipButtons.isNotEmpty()) {
            speedPresets.forEachIndexed { i, v ->
                val btn = speedChipButtons[i]
                btn.text = "${formatSpeedShort(v)}×"
                btn.gravity = Gravity.CENTER
                btn.setLineSpacing(0f, 0.85f)
                btn.setTextColor(if (transform.speed == v) palette.accent else palette.faint)
                ((btn.parent as? LinearLayout)?.getChildAt(0))?.setBackgroundColor(
                    if (transform.speed == v) palette.accent else palette.faint)
            }
        }
        pitchTicks.forEachIndexed { index, button ->
            val semi = listOf(-12.0, -8.0, -4.0, 0.0, 4.0, 8.0, 12.0)[index]
            button.setTextColor(if (transform.semi == semi) palette.accent else palette.faint)
            ((button.parent as? LinearLayout)?.getChildAt(0))?.setBackgroundColor(
                if (transform.semi == semi) palette.accent else palette.faint)
        }
        transformCardRoot.visibility = View.VISIBLE
        for (i in 0 until transformBody.childCount) {
            val child = transformBody.getChildAt(i)
            if (child.tag == "localOnly") child.visibility = if (isLive) View.GONE else View.VISIBLE
        }
        if (isViewReady(this@refreshAll::denoiseLabel)) {
            denoiseLabel.text = if (transform.denoiseLevel == 0) t("off") else "${transform.denoiseLevel}%"
            denoiseSlider.progress = transform.denoiseLevel
        }
        if (isViewReady(this@refreshAll::clarityLabel)) {
            clarityLabel.text = "${transform.clarityLevel}%"
            claritySlider.progress = transform.clarityLevel
        }
        updatingControls = false
        rebuildTransport()
        refreshCardState()
        refreshPlayback()
    }

internal fun MainActivity.localizedParameterValue(key: String, value: Double): String {
        val formatted = formatValue(key, value)
        val definition = SLIDERS.firstOrNull { it.key == key } ?: return formatted
        val unit = when (key) {
            "period", "rt60" -> t("unit.seconds")
            "room", "sourceDistance" -> t("unit.meters")
            else -> return formatted
        }
        return formatted.removeSuffix(definition.unit) + unit
    }

internal fun MainActivity.refreshPresetSummary() {
        val presetIndex = SPACE_PRESETS.indexOfFirst { it.name == preset.name }
        presetNote.text = if (presetIndex >= 0) AppLanguage.preset(this, presetIndex, note = true)
            else displayPresetNote(preset.name, preset.note)
        refreshPresetSaveVisibility()
    }

internal fun MainActivity.refreshPresetSaveVisibility() {
        if (!isViewReady(this@refreshPresetSaveVisibility::parameterPanel)) return
        val card = parameterPanel.parent as? ViewGroup ?: return
        val visibility = if (preset.name == j5i.spatial8d.core.CUSTOM_SPACE) View.VISIBLE else View.GONE
        presetSheetSave?.visibility = visibility
        card.findViewWithTag<View>("savePresetRow")?.visibility = visibility
    }

internal fun MainActivity.refreshHomePickers() {
        if (isViewReady(this@refreshHomePickers::homePresetButton)) {
            setMenuLabel(homePresetButton, spaceStyleLabel())
        }
        if (isViewReady(this@refreshHomePickers::homePitchButton)) {
            setMenuLabel(homePitchButton, pitchStyleLabel())
        }
        if (isViewReady(this@refreshHomePickers::homeEqualizerQuick)) {
            setMenuLabel(homeEqualizerQuick, equalizerStyleLabel())
        }
    }

internal fun MainActivity.refreshControls() {
        ThemeUi.configurePlaybackSeekBar(seek, palette)
        sliderControls.values.forEach { ThemeUi.configureSeekBar(it, palette) }
        ThemeUi.configureSeekBar(speedSlider, palette)
        ThemeUi.configureSeekBar(pitchSlider, palette)
        if (isViewReady(this@refreshControls::denoiseSlider)) ThemeUi.configureSeekBar(denoiseSlider, palette)
        if (isViewReady(this@refreshControls::claritySlider)) ThemeUi.configureSeekBar(claritySlider, palette)
    }

internal fun MainActivity.rebuildTransport() {
        val first = transportRow.getChildAt(0) as? LinearLayout ?: return
        val modeButton = first.getChildAt(0) as? ImageButton ?: return
        val icon = when (currentMode()) {
            PlayMode.LOOP_ONE -> j5i.spatial8d.R.drawable.ic_loop1
            PlayMode.SHUFFLE -> j5i.spatial8d.R.drawable.ic_shuffle
            else -> j5i.spatial8d.R.drawable.ic_loop
        }
        modeButton.setImageResource(icon)
        modeButton.contentDescription = modeText()
    }

internal fun MainActivity.refreshTheme() {
        val previous = palette
        palette = ThemeUi.palette(dark)
        ThemeUi.applyTheme(root, palette, previous)
        if (isViewReady(this@refreshTheme::playerBar)) ThemeUi.applyTheme(playerBar, palette, previous)
        tint(root, palette.text)
        tintHomeControlIcons()
        ThemeUi.applyBackground(root, palette)
        (root.parent?.parent as? FrameLayout)?.let { ThemeUi.applyBackground(it, palette) }
        root.findViewWithTag<View>("navbar")?.let { ThemeUi.applyBackground(it, palette) }
        visualization.dark = dark
        curve.dark = dark
        visualizerView.spatialPalette = palette
        visualizerView.dark = dark
        popupVisualizer?.dark = dark
        if (isViewReady(this@refreshTheme::lyricsView)) lyricsView.dark = dark
        drivingView?.applyTheme(dark)
        // 透明圆形应用图标自带颜色，深浅模式下都不叠 tint。
        if (isViewReady(this@refreshTheme::disc)) disc.imageTintList = null
        tint(root, palette.text)
        if (isViewReady(this@refreshTheme::favoriteButton)) favoriteButton.tag = null
        fun tintIcons(view: View) {
            if (view is ImageButton && !(isViewReady(this@refreshTheme::favoriteButton) && view === favoriteButton)) {
                if (view.tag == "miniPlayButton" || view.tag == ThemeUi.ROLE_ACCENT_FILL) {
                    view.background = ThemeUi.bgDrawable(this, palette.accent, 26f, palette)
                    view.imageTintList = ColorStateList.valueOf(palette.darkInk)
                } else view.imageTintList = ColorStateList.valueOf(palette.controlText)
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) tintIcons(view.getChildAt(i))
        }
        root.findViewWithTag<View>("navbar")?.let(::tintIcons)
        if (isViewReady(this@refreshTheme::playerBar)) tintIcons(playerBar)
        playerPage?.root?.let { ThemeUi.applyTheme(it, palette, previous) }
        playerPage?.root?.let { ThemeUi.applyBackground(it, palette) }
        playerPage?.refreshTheme()
        tint(root, palette.text)
        refreshControls()
        refreshAll()
        listOf(settingsDialog, fmDialog, onlineDialog, infoDialog, exportDialog, visualizerDialog).forEach { dialog ->
            if (dialog?.isShowing == true) {
                val content = dialog.findViewById<ViewGroup>(android.R.id.content)
                if (content != null) ThemeUi.applyTheme(content, palette)
            }
        }
        appPages?.view(AppPage.FM)?.let { ThemeUi.applyTheme(it, palette, previous) }
        appPages?.view(AppPage.ONLINE)?.let { ThemeUi.applyTheme(it, palette, previous) }
        appPages?.view(AppPage.VIDEO)?.let { ThemeUi.applyTheme(it, palette, previous) }
        // 状态栏/导航栏图标随背景切换，浅色的时间、电量必须保持深色可读。
        preferences.edit().putInt("themeMode", themeMode).putBoolean("dark", dark).apply()
    }

    /** 解析当前应生效的深色状态；跟随系统时读 Configuration.uiMode。 */

internal fun MainActivity.resolveDark(): Boolean = when (themeMode) {
        0 -> true
        1 -> false
        else -> (android.content.res.Resources.getSystem().configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /** 系统深浅色切换时，跟随模式自动刷新。 */

internal fun MainActivity.tint(view: View, color: Int) {
        updatePlayerSystemBars()
        ThemeUi.applyTheme(view, palette)
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.setSystemBarsAppearance(
                if (dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            var flags = window.decorView.systemUiVisibility
            if (Build.VERSION.SDK_INT >= 23) {
                flags = if (dark) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            }
            if (Build.VERSION.SDK_INT >= 26) {
                flags = if (dark) flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                else flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = flags
        }
    }

@Suppress("DEPRECATION")
internal fun MainActivity.updatePlayerSystemBars() {
    val fullscreen = isPlayerPageVisible() && preferences.getBoolean(EDGE_LIGHT_ENABLED, false)
    window.statusBarColor = if (fullscreen) android.graphics.Color.TRANSPARENT else palette.background
    window.navigationBarColor = if (fullscreen) android.graphics.Color.TRANSPARENT else palette.surface
    if (Build.VERSION.SDK_INT >= 29) {
        window.isStatusBarContrastEnforced = !fullscreen
        window.isNavigationBarContrastEnforced = !fullscreen
    }
    if (Build.VERSION.SDK_INT >= 28) {
        val cutoutMode = if (fullscreen)
            android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        if (window.attributes.layoutInDisplayCutoutMode != cutoutMode) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = cutoutMode }
        }
    }
    if (Build.VERSION.SDK_INT < 30) {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, !fullscreen)
    }
}

/** 统一锁屏/通知栏的标题与封面来源，避免 FM 退后台后标题被服务端空曲目覆盖成应用名。 */
internal fun MainActivity.publishNowPlaying(playing: Boolean) {
    val s = service ?: return
    val title = currentItem?.name ?: t("app.name")
    val subtitle = if (isLive) t("ui.radio.media")
    else currentItem?.artist?.let { AppLanguage.artist(this, it) } ?: playbackStatus
    s.updateMedia(title, subtitle, playing,
        if (isLive) 0.0 else s.player.position, if (isLive) 0.0 else s.player.duration)
}

internal fun MainActivity.refreshPlayback() {
        refreshTimbreLabel()
        val player = service?.player
        val radio = service?.radio
        val dual = service?.dualTracks
        if (dual != displayedDualTracks) {
            displayedDualTracks = dual
            if (dual == null) clearDualLyrics() else loadDualLyrics(dual.first, dual.second)
        }
        if (dual != null) refreshDualLyrics()
        // 自动续播的真实曲目以服务为准；即使首块通知丢失，也不能让标题和歌词停留在旧曲。
        service?.currentTrack?.takeIf { dual == null }?.let { active ->
            if (!isLive && currentUri != active.uri) adoptServiceTrack(active)
        }
        val playing = if (isLive) radio?.isPlaying == true else player?.isPlaying == true
        ThemeUi.setPlaybackSeekBarPlaying(seek, playing && !isLive && pageActive)
        val playbackLoading = isPlaybackLoading
        if (playButton is ImageButton) {
            (playButton as ImageButton).updatePlaybackIcon(playbackLoading, playButtonLoading, playing)
        } else {
            (playButton as Button).text = if (playing) t("pause") else t("play")
        }
        playButton.isEnabled = !playbackLoading
        playButtonLoading = playbackLoading
        visualization.playing = playing
        curve.playing = playing
        val lyricPositionMs = ((if (isLive) 0.0 else player?.position ?: 0.0) * 1000).toLong()
        if (isLive && isViewReady(this@refreshPlayback::lyricsView)) {
            lyricsView.setLiveCaption(asrTranscript)
        }
        playerPage?.updateLiveCaption(asrTranscript)
        if (isViewReady(this@refreshPlayback::lyricsView)) {
            if (isViewReady(this@refreshPlayback::visualizerView)) {
                val creative = visualizerView.creative
                lyricsView.visualClock = visualizerView.pcmClock
                lyricsView.dark = dark
                lyricsView.backgroundAlpha = creative.lyricBackgroundAlpha
                lyricsView.backgroundBlur = creative.lyricBackgroundBlur.toFloat()
                lyricsView.applyVisualStyle(currentLyricLines(),
                    creative.lyricEffect, creative.lyricFontSize)
            }
            lyricsView.seekEnabled = !isLive && player?.isPrepared == true
            lyricsView.setPosition(lyricPositionMs)
        }
        if (isViewReady(this@refreshPlayback::visualizerView)) {
            visualizerView.setVisualTrack(currentItem?.uri?.toString())
            visualizerView.setSandPlayback((player?.duration?.times(1000))?.toLong() ?: 0L, isLive)
            visualizerView.setPosition(lyricPositionMs)
            refreshDanmaku()
        }
        popupVisualizer?.setPosition(lyricPositionMs)
        maybeAutoRecognizeStaff(lyricPositionMs)
        val titleText = dual?.let { "${Lyrics.displayTitle(it.first.name)} / ${Lyrics.displayTitle(it.second.name)}" }
            ?: currentItem?.let { Lyrics.displayTitleWithArtist(it.name, it.artist) } ?: t("no.song")
        if (!android.text.TextUtils.equals(songTitle.text, titleText)) songTitle.text = titleText
        refreshTrackTechnicalInfo()
        position.visibility = View.GONE
        val currentTimeText = when {
            seeking -> currentTime.text?.toString() ?: time(player?.position ?: 0.0)
            else -> time(service?.playbackPosition ?: 0.0)
        }
        if (currentTime.text != currentTimeText) currentTime.text = currentTimeText
        val durationTimeText = time(service?.playbackDuration ?: 0.0)
        if (durationTime.text != durationTimeText) durationTime.text = durationTimeText
        val station = if (isLive || isRadioReplay) importedStations().firstOrNull { it.id == currentStationId } else null
        val radioLabel = station?.let {
            Regex("(?:FM|AM)\\s?\\d+(?:\\.\\d+)?", RegexOption.IGNORE_CASE).find("${it.name} ${it.note}")?.value
                ?: t(if (it.type == "网络台") "ui.radio.network" else "ui.radio.live")
        }.orEmpty()
        playerBar.findViewWithTag<TextView>("radioMode")?.let {
            if (it.text != radioLabel) it.text = radioLabel
            it.visibility = if (isLive || isRadioReplay) View.VISIBLE else View.GONE
        }
        val dualLabel = dualText(if (dual == null) "title" else "active")
        if (modeTextView.text != dualLabel) modeTextView.text = dualLabel
        modeTextView.visibility = if (isLive) View.GONE else View.VISIBLE
        playerBar.findViewWithTag<View>("dualAction")?.visibility = if (isLive) View.GONE else View.VISIBLE
        playerBar.findViewWithTag<View>("radioSchedule")?.visibility = if (isLive || isRadioReplay) View.VISIBLE else View.GONE
        val effectiveStatus = when {
            playing -> t("status.playing")
            playbackStatus == t("status.preparing") && service?.player?.isPrepared == true -> t("status.ready")
            else -> playbackStatus
        }
        status.text = effectiveStatus
        // 歌词同时只出现在一处：仅首页/播放页/全屏可视化实际展示歌词时，迷你播放条才退避。
        val homeVisualLyrics = appPages?.currentPage == AppPage.HOME &&
            !isPlayerPageVisible() && curvePanel != 1 && curvePanel != 4 && visualizerView.showsLyrics
        val visualLyrics = homeVisualLyrics || visualizerInPlayer() ||
            popupVisualizer?.showsLyrics == true
        val currentLine = if (!isLive && curvePanel != 4 && !visualLyrics) {
            val lines = currentLyrics?.lines
            lines?.let { ls ->
                val idx = ls.indexOfLast { it.timeMs <= lyricPositionMs }
                if (idx >= 0) ls[idx].text else null
            }?.takeIf { it.isNotBlank() }
        } else null
        playerBar.findViewWithTag<TextView>("miniArtist")?.let { artist ->
            artist.visibility = View.GONE
        }
        val statusLine = if (isLive) "● LIVE · ${latestAsrText ?: "${t("ui.radio.processing")} · $effectiveStatus"}"
            else if (isRadioReplay) effectiveStatus
            else if (dual != null) {
                val leftDuration = player?.dualLeftDuration?.takeIf { it > 0 } ?: dual.first.duration / 1000.0
                val rightDuration = player?.dualOtherDuration?.takeIf { it > 0 } ?: dual.second.duration / 1000.0
                val current = player?.position ?: 0.0
                val remaining = when {
                    leftDuration > 0 && leftDuration < rightDuration && current >= leftDuration -> dual.second
                    rightDuration > 0 && rightDuration < leftDuration && current >= rightDuration -> dual.first
                    else -> null
                }
                val left = remaining ?: if (player?.dualSwapped == true) dual.second else dual.first
                val right = remaining ?: if (player?.dualSwapped == true) dual.first else dual.second
                "${dualText("left")} · ${Lyrics.displayTitle(left.name)}  |  ${dualText("right")} · ${Lyrics.displayTitle(right.name)}"
            } else currentLine ?: effectiveStatus
        val album = currentItem?.album?.takeUnless { it.isBlank() || it in listOf("未知专辑", "<unknown>") }.orEmpty()
        (playerBar.findViewWithTag<TextView>("playerStatus"))?.let { subtitle ->
            val newText = if (isLive) SpannableString(statusLine).apply {
                setSpan(ForegroundColorSpan(if (dark) 0xff66d990.toInt() else 0xff168345.toInt()), 0, "● LIVE".length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (playing && currentLine == null && !isRadioReplay)
                playbackStatusWithInfo(statusLine, trackTechnicalInfo, album) else statusLine
            val oldColor = (subtitle.text as? Spanned)?.getSpans(0, subtitle.text.length, ForegroundColorSpan::class.java)?.firstOrNull()?.foregroundColor
            val newColor = (newText as? Spanned)?.getSpans(0, newText.length, ForegroundColorSpan::class.java)?.firstOrNull()?.foregroundColor
            if (!android.text.TextUtils.equals(subtitle.text, newText) || oldColor != newColor) subtitle.text = newText
        }
        recordingLabel.visibility = if (recordingKind.isEmpty()) View.GONE else View.VISIBLE
        val recordingText = if (recordingKind.isEmpty()) "" else "● REC ${time((SystemClock.elapsedRealtime() - recordingStartedAt) / 1000.0)}"
        if (recordingLabel.text != recordingText) recordingLabel.text = recordingText
        recordingLabel.setTextColor(0xffff5d5d.toInt())
        if (isViewReady(this@refreshPlayback::liveTimeline)) {
            seek.visibility = if (isLive) View.INVISIBLE else View.VISIBLE
            seek.isEnabled = !isLive
            timelineHost?.visibility = if (isLive) View.GONE else View.VISIBLE
            playerBar.findViewWithTag<TextView>("miniLiveStatus")?.let { live ->
                live.visibility = if (isLive) View.VISIBLE else View.GONE
                live.text = effectiveStatus
            }
            currentTime.visibility = if (isLive) View.GONE else View.VISIBLE
            durationTime.visibility = if (isLive) View.GONE else View.VISIBLE
            liveTimeline.visibility = View.GONE
        }
        if (isViewReady(this@refreshPlayback::exportButton)) {
            exportButton.setImageResource(if (!isLive) j5i.spatial8d.R.drawable.ic_export else if (recordingKind == "playback") j5i.spatial8d.R.drawable.ic_record_stop else j5i.spatial8d.R.drawable.ic_record)
            exportButton.imageTintList = ColorStateList.valueOf(if (isLive && recordingKind == "playback") 0xffff5d5d.toInt() else palette.controlText)
            exportButton.contentDescription = t(if (!isLive) "ui.export.description" else if (recordingKind == "playback") "playlist.record.stop" else "ui.record.radio")
        }
        if (isViewReady(this@refreshPlayback::favoriteButton)) {
            favoriteButton.background = null
            val item = currentItem
            val canFavorite = if (isLive || isRadioReplay) currentStationId.isNotBlank() else item != null && item.uri.isNotBlank()
            favoriteButton.visibility = View.VISIBLE
            favoriteButton.isEnabled = canFavorite
            favoriteButton.alpha = if (canFavorite) 1f else 0.4f
            if (canFavorite && item != null) {
                val favorite = if (isLive || isRadioReplay) {
                    val pinned = runCatching { org.json.JSONArray(preferences.getString("pinnedRadioStations", "[]")) }
                        .getOrDefault(org.json.JSONArray())
                    (0 until pinned.length()).any { pinned.optString(it) == currentStationId }
                } else musicStore.isFavorite(item.id)
                val color = if (favorite) 0xffff5c7a.toInt() else palette.controlText
                val appearance = favorite to color
                if (favoriteButton.tag != appearance) {
                    favoriteButton.setImageResource(if (favorite)
                        j5i.spatial8d.R.drawable.ic_mini_heart_filled else j5i.spatial8d.R.drawable.ic_mini_heart)
                    favoriteButton.imageTintList = ColorStateList.valueOf(color)
                    favoriteButton.tag = appearance
                }
                favoriteButton.contentDescription = t(if (isLive || isRadioReplay) {
                    if (favorite) "source.radio.unpin" else "source.radio.pin"
                } else if (favorite) "ui.favorite.remove" else "ui.favorite.add")
            }
        }
        val displayedPosition = service?.playbackPosition ?: 0.0
        val effectiveDuration = service?.playbackDuration ?: 0.0
        if (!seeking) {
            seek.progress = if (effectiveDuration > 0.0)
                (displayedPosition / effectiveDuration * 1000).toInt() else 0
        }
        durationHint.text = if (effectiveDuration > 0) time(effectiveDuration / transform.speed) else "--:--"
        service?.updateMedia(currentItem?.name ?: t("app.name"),
            if (isLive) t("ui.radio.media") else currentItem?.artist?.let { AppLanguage.artist(this, it) } ?: playbackStatus,
            playing, if (isLive) 0.0 else displayedPosition,
            if (isLive) 0.0 else effectiveDuration)
        // 应用图标旋转（约 30 秒一圈），跟随播放状态。
        if (playing) disc.rotation = (SystemClock.uptimeMillis() / 83f) % 360f
        refreshCover()
        miniLoopButton?.let { icon ->
            icon.setImageResource(when (currentMode()) {
                PlayMode.LOOP_ONE -> j5i.spatial8d.R.drawable.ic_mini_loop1
                PlayMode.SHUFFLE -> j5i.spatial8d.R.drawable.ic_mini_shuffle
                else -> j5i.spatial8d.R.drawable.ic_mini_loop
            })
            if (isLive) icon.setImageResource(j5i.spatial8d.R.drawable.ic_mini_loop)
            icon.contentDescription = if (isLive) t("live.lines") else modeText()
            icon.isEnabled = !isLive || radioSources.isNotEmpty()
            icon.alpha = if (icon.isEnabled) 1f else 0.4f
        }
        playerBar.findViewWithTag<ImageButton>("miniQueue")?.contentDescription =
            t(if (isLive || isRadioReplay) "source.radio.schedule" else "player.song_list")
        playerBar.findViewWithTag<LinearLayout>("miniCommentAction")?.let { action ->
            action.visibility = if (isLive) View.GONE else View.VISIBLE
            val enabled = currentItem != null && !isLive
            action.isEnabled = enabled
            action.getChildAt(0).isEnabled = enabled
            action.alpha = if (enabled) 1f else .4f
        }
        playerPage?.refresh()
        homeQueuePanel?.refresh()
        refreshHomeVisualLabel()
        refreshHomePickers()
        updateDriving()
        equalizer.sync(service?.player, service?.radio)
    }

internal fun MainActivity.refreshPlaybackProgress() {
    val player = service?.player
    val radio = service?.radio
    val playing = if (isLive) radio?.isPlaying == true else player?.isPlaying == true
    visualization.playing = playing
    curve.playing = playing
    val position = if (isLive) 0.0 else service?.playbackPosition ?: 0.0
    val duration = if (isLive) 0.0 else service?.playbackDuration ?: 0.0
    val positionMs = (position * 1000.0).toLong()
    if (isViewReady(this@refreshPlaybackProgress::seek)) {
        ThemeUi.setPlaybackSeekBarPlaying(seek, playing && !isLive && pageActive)
    }
    if (!seeking && isViewReady(this@refreshPlaybackProgress::seek)) {
        seek.progress = if (duration > 0.0) (position / duration * 1000.0).toInt() else 0
    }
    if (isViewReady(this@refreshPlaybackProgress::currentTime)) {
        val text = if (seeking) currentTime.text?.toString() ?: time(position) else time(position)
        if (currentTime.text?.toString() != text) currentTime.text = text
    }
    if (isViewReady(this@refreshPlaybackProgress::durationTime)) {
        val text = time(duration)
        if (durationTime.text?.toString() != text) durationTime.text = text
    }
    if (isViewReady(this@refreshPlaybackProgress::durationHint)) {
        val text = if (duration > 0.0) time(duration / transform.speed) else "--:--"
        if (durationHint.text?.toString() != text) durationHint.text = text
    }
    service?.updateMedia(currentItem?.name ?: t("app.name"),
        if (isLive) t("ui.radio.media") else currentItem?.artist?.let { AppLanguage.artist(this, it) } ?: playbackStatus,
        playing, position, duration)
    if (playing) disc.rotation = (SystemClock.uptimeMillis() / 83f) % 360f
    if (isViewReady(this@refreshPlaybackProgress::lyricsView)) lyricsView.setPosition(positionMs)
    if (isViewReady(this@refreshPlaybackProgress::visualizerView)) visualizerView.setPosition(positionMs)
    popupVisualizer?.setPosition(positionMs)
    maybeAutoRecognizeStaff(positionMs)
    refreshMiniPlayerLyricProgress(positionMs, playing)
    playerPage?.refreshProgress()
}

private fun MainActivity.refreshMiniPlayerLyricProgress(positionMs: Long, playing: Boolean) {
    val statusView = playerBar.findViewWithTag<TextView>("playerStatus") ?: return
    val visualLyrics = (isViewReady(this@refreshMiniPlayerLyricProgress::visualizerView) && visualizerView.showsLyrics) ||
        visualizerInPlayer() || popupVisualizer?.showsLyrics == true
    val currentLine = if (!isLive && !isRadioReplay && !visualLyrics && service?.dualTracks == null) {
        currentLyrics?.lines?.let { lines ->
            val index = lines.indexOfLast { it.timeMs <= positionMs }
            lines.getOrNull(index)?.text?.takeIf { it.isNotBlank() }
        }
    } else null
    val effectiveStatus = when {
        playing -> t("status.playing")
        playbackStatus == t("status.preparing") && service?.player?.isPrepared == true -> t("status.ready")
        else -> playbackStatus
    }
    val finalText = if (isLive) "● LIVE · " + (latestAsrText ?: effectiveStatus)
        else currentLine ?: effectiveStatus
    if (statusView.text?.toString() != finalText) statusView.text = finalText
}

internal fun MainActivity.applyPreset() {
        service?.player?.preset = preset
        service?.controlsPreset = preset
        service?.radio?.preset = preset
        savePlaybackState()
        refreshAll()
    }

internal fun MainActivity.applyTransform(syncControls: Boolean = true) {
        if (isLive) {
            service?.radio?.semi = transform.semi.roundToInt()
            playbackStatus = if (transform.semi == 0.0) t("ui.radio.original") else t("ui.radio.pitch").format(transform.semi.toInt())
            if (syncControls) refreshAll()
            return
        }
        service?.player?.transform = transform
        service?.controlsTransform = transform
        service?.controlsReverse = reverse
        service?.radio?.denoise = transform.denoiseLevel
        playbackStatus = if (transform.active) t("ui.audio.transform").format(formatSpeedShort(transform.speed), transform.semi.toInt())
            else t("ui.audio.speed_original")
        savePlaybackState()
        // 所有滑块、快捷标签、下拉和实际 transform 共用同一次回写，避免只改引擎不改文字。
        if (syncControls) refreshAll()
    }

internal fun MainActivity.updateParameter(key: String, value: Double) {
        preset = when (key) {
            "period" -> preset.copy(period = value)
            "elev" -> preset.copy(elev = value)
            "depth" -> preset.copy(depth = value)
            "sourceDistance" -> preset.copy(sourceDistance = value)
            "phase" -> preset.copy(phase = value)
            "room" -> preset.copy(room = value)
            "wet" -> preset.copy(wet = value)
            "rt60" -> preset.copy(rt60 = value)
            "direction" -> preset.copy(direction = value)
            "trajectory" -> preset.copy(trajectory = value.toInt().coerceIn(0, 4))
            "width" -> preset.copy(width = value)
            else -> return
        }
        val matched = matchPresetIn(SPACE_PRESETS + customPresets, preset.period, preset.elev,
            preset.depth, preset.room, preset.wet, preset.rt60, preset.phase,
            preset.direction, preset.width, preset.raw, preset.trajectory, preset.sourceDistance)
        if (matched != preset.name) {
            preset = preset.copy(name = matched,
                note = if (matched == "自定义") "当前参数为手动调整，未匹配任何预设。" else preset.note)
        }
        refreshPresetSaveVisibility()
        // 滑块或方向按钮修改后，同时同步中间下拉文本、全部展开控件与预设说明。
        service?.player?.preset = preset
        service?.controlsPreset = preset
        service?.radio?.preset = preset
        service?.radio?.denoise = transform.denoiseLevel
        savePlaybackState()
        if (!draggingControl) refreshAll()
    }

internal fun MainActivity.parameter(key: String): Double = when (key) {
        "period" -> preset.period
        "elev" -> preset.elev
        "depth" -> preset.depth
        "sourceDistance" -> preset.sourceDistance
        "phase" -> preset.phase
        "room" -> preset.room
        "wet" -> preset.wet
        "rt60" -> preset.rt60
        "direction" -> preset.direction
        "width" -> preset.width
        else -> 0.0
    }

internal fun MainActivity.togglePlaylist() {
        if (playlistDialog?.isShowing() == true) playlistDialog?.dismiss() else showPlaylist()
    }

internal fun MainActivity.showVisualizerSheet() {
        if (drivingDialog?.isShowing == true) return
        if (visualizerDialog?.isShowing == true) { visualizerDialog?.dismiss(); return }
        rememberCurrentFullscreenHost(visualizerView)
        setPageSwipeEnabled(false)
        (visualizerView.parent as? ViewGroup)?.removeView(visualizerView)
        visualizerView.compact = false
        visualizerView.fullScreen = true
        visualizerView.visibility = View.VISIBLE
        popupVisualizer = visualizerView
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            setContentView(visualizerView, ViewGroup.LayoutParams(-1, -1))
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        dialog.setOnDismissListener {
            popupVisualizer = null
            (visualizerView.parent as? ViewGroup)?.removeView(visualizerView)
            restoreFullscreenHost(visualizerView)
            visualizerView.fullScreen = false
            val embedded = visualizerInPlayer()
            visualizerView.compact = !embedded
            visualizerView.visibility = if (embedded || curvePanel != 4) View.VISIBLE else View.GONE
            setPageSwipeEnabled(!isPlayerPageVisible())
            homeQueuePanel?.scrollToCurrent()
            showHomeVisualControls(2600L)
        }
        visualizerDialog = dialog
        dialog.show()
    }

internal fun MainActivity.showLyricsFullScreen() {
    if (lyricsFullscreenDialog?.isShowing == true) {
        lyricsFullscreenDialog?.dismiss()
        return
    }
    rememberCurrentFullscreenHost(lyricsView)
    setPageSwipeEnabled(false)
    (lyricsView.parent as? ViewGroup)?.removeView(lyricsView)
    lyricsView.dark = dark
    lyricsView.transparentBackground = false
    lyricsView.backgroundAlpha = visualizerView.creative.lyricBackgroundAlpha
    lyricsView.backgroundBlur = visualizerView.creative.lyricBackgroundBlur.toFloat()
    lyricsView.applyVisualStyle(detailLyricLines(),
        visualizerView.creative.lyricEffect, visualizerView.creative.lyricFontSize)
    lyricsView.fullScreen = true
    lyricsView.visibility = View.VISIBLE
    val appearance = ThemeUi.button(this, palette, t("lyrics.appearance"), ThemeUi.ROLE_CONTROL, 36f).apply {
        setOnClickListener { showLyricsAppearance() }
    }
    val hideAppearance = Runnable { appearance.fadePlayerControls() }
    fun revealAppearance() {
        appearance.removeCallbacks(hideAppearance)
        appearance.animate().cancel()
        appearance.alpha = 1f
        appearance.visibility = View.VISIBLE
        appearance.postDelayed(hideAppearance, OVERLAY_AUTO_HIDE_MS)
    }
    val titleView = ThemeUi.text(this, currentItem?.name?.let(Lyrics::displayTitle) ?: t("lyrics"),
        16f, palette, bold = true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.TOP
        setPadding(ThemeUi.dp(context, 16f), ThemeUi.dp(context, 12f),
            ThemeUi.dp(context, 16f), ThemeUi.dp(context, 8f))
        background = ThemeUi.bgDrawable(this@showLyricsFullScreen,
            androidx.core.graphics.ColorUtils.setAlphaComponent(palette.surface, 210), 10f)
    }
    val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
        val body = object : FrameLayout(this@showLyricsFullScreen) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                val handled = super.dispatchTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_DOWN) revealAppearance()
                return handled
            }
        }.apply {
            setBackgroundColor(palette.surface)
            addView(lyricsView, FrameLayout.LayoutParams(-1, -1))
            addView(titleView, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(appearance, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = ThemeUi.dp(context, 104f)
                marginEnd = ThemeUi.dp(context, 6f)
            })
        }
        setContentView(body, ViewGroup.LayoutParams(-1, -1))
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window?.let { win ->
            WindowCompat.setDecorFitsSystemWindows(win, false)
            win.statusBarColor = android.graphics.Color.TRANSPARENT
            win.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) {
                win.isStatusBarContrastEnforced = false
                win.isNavigationBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= 28) {
                win.attributes = win.attributes.apply {
                    layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (Build.VERSION.SDK_INT >= 30) {
                win.insetsController?.setSystemBarsAppearance(
                    if (dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
            } else {
                @Suppress("DEPRECATION")
                var flags = win.decorView.systemUiVisibility or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                if (!dark) {
                    @Suppress("DEPRECATION")
                    if (Build.VERSION.SDK_INT >= 23) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    @Suppress("DEPRECATION")
                    if (Build.VERSION.SDK_INT >= 26) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                @Suppress("DEPRECATION")
                win.decorView.systemUiVisibility = flags
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(body) { _, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val lyricTop = top + ThemeUi.dp(this@showLyricsFullScreen, 104f)
            val lyricBottom = bottom + ThemeUi.dp(this@showLyricsFullScreen, 28f)
            lyricsView.enforceSafeArea = true
            lyricsView.topSafe = lyricTop
            lyricsView.bottomSafe = lyricBottom
            (titleView.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val margin = top + ThemeUi.dp(this@showLyricsFullScreen, 16f)
                if (lp.topMargin != margin) {
                    lp.topMargin = margin
                    titleView.layoutParams = lp
                }
            }
            (appearance.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val margin = lyricTop
                if (lp.topMargin != margin) {
                    lp.topMargin = margin
                    appearance.layoutParams = lp
                }
            }
            insets
        }
        ViewCompat.requestApplyInsets(body)
    }
    dialog.setOnDismissListener {
        appearance.removeCallbacks(hideAppearance)
        appearance.animate().cancel()
        (lyricsView.parent as? ViewGroup)?.removeView(lyricsView)
        restoreFullscreenHost(lyricsView)
        lyricsView.transparentBackground = playerPage?.containsLyrics(lyricsView) == true
        lyricsView.topSafe = 0
        lyricsView.bottomSafe = 0
        lyricsView.enforceSafeArea = false
        lyricsView.fullScreen = false
        lyricsView.applyVisualStyle(currentLyricLines(), visualizerView.creative.lyricEffect,
            visualizerView.creative.lyricFontSize)
        lyricsView.visibility = if (curvePanel == 4 || playerPage?.containsLyrics(lyricsView) == true) View.VISIBLE else View.GONE
        lyricsFullscreenDialog = null
        setPageSwipeEnabled(!isPlayerPageVisible())
        homeQueuePanel?.scrollToCurrent()
    }
    lyricsFullscreenDialog = dialog
    dialog.show()
    revealAppearance()
}

internal fun MainActivity.saveCustomPreset() {
        lateinit var dialog: Dialog
        dialog = ThemeUi.showSheet(this, palette, t("preset.save"), compactPicker = true) {
            val name = ThemeUi.input(this@saveCustomPreset, palette, t("preset.name.hint"))
            addView(name)
            addView(ThemeUi.button(this@saveCustomPreset, palette, t("preset.save"), ThemeUi.ROLE_ACCENT_FILL) {
                saveCustomPreset(name.text.toString())
                dialog.dismiss()
            }, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@saveCustomPreset, 48f)))
        }
        dialog.show()
    }

internal fun MainActivity.saveCustomPreset(rawInput: String) {
        val raw = rawInput.ifBlank { "自定义 ${customPresets.size + 1}" }
        var name = if (" · " in raw) raw else "标准模式 · $raw"
        val base = name
        var suffix = 2
        while (customPresets.any { it.name == name }) name = "$base ${suffix++}"
        customPresets.add(preset.copy(name = name, note = "用户保存的自定义空间风格"))
        presetStore.save(customPresets)
        preset = customPresets.last()
        refreshAll()
    }

    @Suppress("DEPRECATION")

internal fun MainActivity.chooseExport() {
        showExportSheet()
    }

internal fun MainActivity.pickOption(title: String, names: List<String>, selected: Int, twoColumns: Boolean = false,
        headerLabel: String? = null, headerAction: (() -> Unit)? = null,
        optionPalette: (Int) -> ThemeUi.Palette? = { null },
        optionIcons: (Int) -> Int? = { null },
        columnLabels: List<String> = emptyList(),
        action: (Int) -> Unit) {
        lateinit var dialog: Dialog
        dialog = ThemeUi.showSheet(this, palette, title, compactPicker = true) {
            if (headerLabel != null && headerAction != null) {
                addView(ThemeUi.text(this@pickOption, headerLabel, 13f, palette,
                    bold = true, role = ThemeUi.ROLE_ACCENT).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    ThemeUi.hideOverflow(this)
                    setPadding(ThemeUi.dp(this@pickOption, 10f), 0,
                        ThemeUi.dp(this@pickOption, 10f), 0)
                    background = ThemeUi.bgDrawable(this@pickOption, palette.surfaceAlt, 8f)
                    setOnClickListener { dialog.dismiss(); headerAction() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ThemeUi.dp(this@pickOption, 40f)).apply {
                    bottomMargin = ThemeUi.dp(this@pickOption, 6f)
                })
            }
            if (twoColumns && columnLabels.isNotEmpty()) {
                addView(ThemeUi.row(this@pickOption).apply {
                    columnLabels.forEach { label ->
                        addView(ThemeUi.text(this@pickOption, label, ThemeUi.TEXT_SECTION, palette,
                            bold = true, role = ThemeUi.ROLE_SUB).apply {
                            setPadding(ThemeUi.dp(context, 10f), ThemeUi.dp(context, 4f), 0, ThemeUi.dp(context, 4f))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                    }
                })
            }
            fun option(index: Int) = ThemeUi.pickerOption(this@pickOption, palette, names[index], twoColumns,
                selected = index == selected, preview = optionPalette(index), icon = optionIcons(index)) {
                dialog.dismiss(); action(index)
            }
            if (twoColumns) {
                ThemeUi.addPickerGrid(this, names.size, labeled = columnLabels.isNotEmpty(), option = ::option)
            } else {
                names.forEachIndexed { index, _ ->
                    addView(option(index), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ThemeUi.dp(this@pickOption, 38f)))
                }
            }
        }
        dialog.show()
    }

internal fun MainActivity.hasAudioPermission() =
        ContextCompat.checkSelfPermission(this, audioPermission()) == PackageManager.PERMISSION_GRANTED

internal fun MainActivity.audioPermission() = if (Build.VERSION.SDK_INT >= 33)
        // Android 13 拆分媒体权限；12 及以下仍读取外置存储权限。
        Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

internal fun MainActivity.currentMode() = try {
        PlayMode.valueOf(preferences.getString("mode", PlayMode.LOOP_LIST.name)!!)
    } catch (_: Exception) { PlayMode.LOOP_LIST }

internal fun MainActivity.modeText() = when (currentMode()) {
        PlayMode.LOOP_LIST -> t("mode.list")
        PlayMode.LOOP_ONE -> t("mode.one")
        PlayMode.SHUFFLE -> t("mode.shuffle")
    }

internal fun MainActivity.time(seconds: Double): String {
        val value = seconds.toInt().coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", value / 60, value % 60)
    }

internal fun MainActivity.toast(message: String): Unit { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }

internal fun MainActivity.navbar(): LinearLayout {
        val bar = ThemeUi.row(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ThemeUi.dp(this@navbar, 10f), 0, ThemeUi.dp(this@navbar, 10f), 0)
            ThemeUi.applyBackground(this, palette)
            tag = "navbar"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(this@navbar, 40f))
        }
        bar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ThemeUi.row(this@navbar).apply {
                addView(ThemeUi.text(this@navbar, t("app.name"), 16f, palette, bold = true).apply {
                })
                addView(ThemeUi.text(this@navbar, "ⓘ", 18f, palette, role = ThemeUi.ROLE_SUB).apply {
                    gravity = Gravity.CENTER
                    contentDescription = t("info")
                    layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@navbar, 30f), ThemeUi.dp(this@navbar, 30f)).apply {
                        leftMargin = ThemeUi.dp(this@navbar, 5f)
                    }
                    setOnClickListener { showInfoSheet() }
                })
                addView(ImageButton(this@navbar).apply {
                    setImageResource(j5i.spatial8d.R.drawable.ic_list_music)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    imageTintList = ColorStateList.valueOf(palette.sub)
                    background = null
                    setPadding(ThemeUi.dp(this@navbar, 5f), 0, ThemeUi.dp(this@navbar, 5f), 0)
                    contentDescription = t("history.title")
                    layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@navbar, 30f), ThemeUi.dp(this@navbar, 30f)).apply {
                        leftMargin = ThemeUi.dp(this@navbar, 4f)
                    }
                    setOnClickListener { showPlaybackHistory() }
                })
            })
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        fun navButton(label: String, action: () -> Unit) = ThemeUi.button(this, palette, label, minHeightDp = 30f).apply {
            textSize = 11f
            setPadding(ThemeUi.dp(this@navbar, 8f), 0, ThemeUi.dp(this@navbar, 8f), 0)
            setOnClickListener { action() }
        }
        bar.addView(ImageButton(this).apply {
            setImageResource(j5i.spatial8d.R.drawable.ic_driving)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(palette.controlText)
            background = ThemeUi.bgDrawable(this@navbar, palette.control, 15f)
            setPadding(ThemeUi.dp(this@navbar, 6f), 0, ThemeUi.dp(this@navbar, 6f), 0)
            contentDescription = t("driving")
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@navbar, 30f), ThemeUi.dp(this@navbar, 30f)).apply {
                leftMargin = ThemeUi.dp(this@navbar, 4f)
            }
            setOnClickListener { showDrivingMode() }
        })
        bar.addView(ImageButton(this).apply {
            setImageResource(j5i.spatial8d.R.drawable.ic_settings)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(palette.controlText)
            background = ThemeUi.bgDrawable(this@navbar, palette.control, 15f)
            setPadding(ThemeUi.dp(this@navbar, 7f), 0, ThemeUi.dp(this@navbar, 7f), 0)
            contentDescription = t("settings")
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@navbar, 30f), ThemeUi.dp(this@navbar, 30f)).apply {
                leftMargin = ThemeUi.dp(this@navbar, 4f)
            }
            setOnClickListener { showSettingsSheet() }
        })
        return bar
    }

internal fun MainActivity.themeLabel() = when (themeMode) {
        0 -> t("theme.dark"); 1 -> t("theme.light"); else -> t("theme.system")
    }

    /** 统一设置入口：外观与语言先归入此处，后续新增设置项也加入这个弹层。 */

internal fun MainActivity.nowPlayingBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ThemeUi.dp(this@nowPlayingBar, 12f), ThemeUi.dp(this@nowPlayingBar, 6f), ThemeUi.dp(this@nowPlayingBar, 12f), ThemeUi.dp(this@nowPlayingBar, 4f))
            bg(this, palette.surface, 0f)
            gravity = Gravity.BOTTOM
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        playerBar = bar
        val meta = ThemeUi.row(this)
        disc = ImageView(this).apply {
            // 透明圆形应用图标：深浅模式下不再依赖 tint 或背景。
            setImageResource(j5i.spatial8d.R.drawable.ic_app_round)
            imageTintList = null
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(0, 0, 0, 0)
            background = null
            contentDescription = t("playlist")
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@nowPlayingBar, 48f), ThemeUi.dp(this@nowPlayingBar, 48f))
        }
        disc.setOnClickListener { openPlayerPage() }
        disc.setOnLongClickListener { showCoverActions(); true }
        meta.addView(disc)
        songTitle = ThemeUi.text(this, t("ui.audio.unloaded"), 14f, palette, bold = true).apply {
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, if (isLive) t("ui.schedule.open") else t("edit.metadata")))
                }
            }
            setOnClickListener {
                if (isLive) openCurrentRadioSchedule()
                else if (service?.dualTracks != null) showDualMode()
                else showMetadataEditor()
            }
        }
        val sub = ThemeUi.row(this)
        position = ThemeUi.text(this, "00:00 / 00:00", 11f, palette, role = ThemeUi.ROLE_SUB)
        position.layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this, 76f), ViewGroup.LayoutParams.WRAP_CONTENT)
        modeTextView = ThemeUi.text(this, "", 11f, palette, role = ThemeUi.ROLE_ACCENT).apply {
            gravity = Gravity.CENTER
            setOnClickListener { showDualMode() }
        }
        recordingLabel = ThemeUi.text(this, "", 10f, palette).apply {
            setTextColor(0xffff5d5d.toInt()); visibility = View.GONE
            setPadding(ThemeUi.dp(this@nowPlayingBar, 6f), 0, 0, 0)
        }
        sub.addView(position)
        sub.addView(ThemeUi.text(this, "", 11f, palette, role = ThemeUi.ROLE_ACCENT).apply {
            tag = "radioMode"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        sub.addView(recordingLabel)
        // 状态栏（含当前行歌词）独立成行，跟歌曲名左缘对齐，不再被时间/模式字段挤到右边。
        val statusTxt = ThemeUi.text(this, status.text.toString(), 11f, palette, role = ThemeUi.ROLE_SUB).apply {
            tag = "playerStatus"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setOnClickListener { openLyricsTab() }
        }
        meta.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(songTitle)
            addView(sub)
            addView(statusTxt)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = ThemeUi.dp(this@nowPlayingBar, 10f)
            }
        })
        favoriteButton = ImageButton(this).apply {
            setImageDrawable(j5i.spatial8d.ui.HeartDrawable(false, palette.controlText))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = null
            background = null
            setPadding(ThemeUi.dp(this@nowPlayingBar, 8f), ThemeUi.dp(this@nowPlayingBar, 6f), ThemeUi.dp(this@nowPlayingBar, 8f), ThemeUi.dp(this@nowPlayingBar, 6f))
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@nowPlayingBar, 34f), ThemeUi.dp(this@nowPlayingBar, 30f))
            contentDescription = t("ui.favorite.add")
            setOnClickListener {
                val item = currentItem ?: return@setOnClickListener
                if (isLive || item.uri.isBlank()) return@setOnClickListener
                val onlineProviderTrack = (item.album.startsWith("plugin:https:") || item.album.startsWith("provider:")) &&
                    item.uri.startsWith("http", ignoreCase = true)
                if ((currentUri == onlinePlayingUri || onlineProviderTrack) && !musicStore.isFavorite(item.id)) {
                    downloadOnlineFavorite(item)
                    return@setOnClickListener
                }
                musicStore.toggleFavorite(item.id)
                playbackStatus = t(if (musicStore.isFavorite(item.id)) "ui.favorite.added" else "ui.favorite.removed")
                queue = musicStore.view(songs)
                if (musicStore.playlistIndex == j5i.spatial8d.data.FAVORITES_INDEX) currentQueue = queue
                refreshPlayback()
                if (playlistDialog?.isShowing() == true) playlistDialog?.refreshContent()
            }
        }
        val actions = ThemeUi.row(this)
        actions.addView(favoriteButton)
        exportButton = ImageButton(this).apply {
            background = null
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(ThemeUi.dp(this@nowPlayingBar, 8f), ThemeUi.dp(this@nowPlayingBar, 6f), ThemeUi.dp(this@nowPlayingBar, 8f), ThemeUi.dp(this@nowPlayingBar, 6f))
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@nowPlayingBar, 34f), ThemeUi.dp(this@nowPlayingBar, 30f))
            setOnClickListener {
                if (isLive) playerBar.findViewWithTag<TextView>("playerStatus")?.let(::togglePlaybackRecording)
                else showExportSheet()
            }
        }
        actions.addView(exportButton)
        actions.addView(ThemeUi.text(this, "⋯", 18f, palette, role = ThemeUi.ROLE_ACCENT).apply {
            gravity = Gravity.CENTER
            contentDescription = t("player.more")
            setPadding(ThemeUi.dp(this@nowPlayingBar, 8f), 0, ThemeUi.dp(this@nowPlayingBar, 4f), 0)
            setOnClickListener { showMiniPlayerMoreSheet() }
        })
        meta.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(modeTextView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(this@nowPlayingBar, 24f)))
            addView(actions)
        })
        bar.addView(meta)
        val timeline = ThemeUi.row(this)
        currentTime = ThemeUi.text(this, "00:00", 11f, palette, role = ThemeUi.ROLE_SUB)
        currentTime.layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this, 38f), ViewGroup.LayoutParams.WRAP_CONTENT)
        currentTime.gravity = Gravity.CENTER
        timeline.addView(currentTime)
        seek = SeekBar(this).apply {
            max = 1000
            contentDescription = t("seek.position")
            bindPlaybackSeek(this) { target -> currentTime.text = time(target) }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = ThemeUi.dp(this@nowPlayingBar, 6f); rightMargin = ThemeUi.dp(this@nowPlayingBar, 6f)
            }
        }
        timeline.addView(seek)
        durationTime = ThemeUi.text(this, "00:00", 11f, palette, role = ThemeUi.ROLE_SUB)
        durationTime.layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this, 38f), ViewGroup.LayoutParams.WRAP_CONTENT)
        durationTime.gravity = Gravity.CENTER
        timeline.addView(durationTime)
        bar.addView(timeline)
        liveTimeline = LinearLayout(this).apply { visibility = View.GONE }
        val controls = ThemeUi.row(this, gravity = Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(this@nowPlayingBar, 62f)).apply { topMargin = ThemeUi.dp(this@nowPlayingBar, 4f) }
        }
        transportRow = controls
        controls.addView(LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(iconControl(j5i.spatial8d.R.drawable.ic_loop, action = {
                val modes = PlayMode.entries
                val nextMode = modes[(modes.indexOf(currentMode()) + 1) % modes.size]
                preferences.edit().putString("mode", nextMode.name).apply()
                refreshPlayback()
            }))
        })
        controls.addView(iconControl(j5i.spatial8d.R.drawable.ic_prev) { previous() }.apply {
            contentDescription = t("previous")
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@nowPlayingBar, 38f), ThemeUi.dp(this@nowPlayingBar, 38f))
        })
        playButton = iconControl(j5i.spatial8d.R.drawable.ic_play, big = true, action = { togglePlayback() }).apply {
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@nowPlayingBar, 48f), ThemeUi.dp(this@nowPlayingBar, 48f)).apply { leftMargin = ThemeUi.dp(this@nowPlayingBar, 20f); rightMargin = ThemeUi.dp(this@nowPlayingBar, 20f) }
        }
        controls.addView(playButton)
        controls.addView(iconControl(j5i.spatial8d.R.drawable.ic_next) { next() }.apply {
            contentDescription = t("next")
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@nowPlayingBar, 38f), ThemeUi.dp(this@nowPlayingBar, 38f))
        })
        controls.addView(LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.RIGHT
            addView(iconControl(j5i.spatial8d.R.drawable.ic_list) { togglePlaylist() }.apply {
                contentDescription = t("playlist")
            })
        })
        bar.addView(controls)
        return bar
    }

internal fun MainActivity.iconControl(icon: Int, big: Boolean = false, action: () -> Unit): ImageButton = ImageButton(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(if (big) palette.darkInk else palette.controlText)
        tag = if (big) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
        bg(this, if (big) palette.accent else palette.control, if (big) 26f else 19f)
        setPadding(ThemeUi.dp(this@iconControl, if (big) 12f else 9f), 0, ThemeUi.dp(this@iconControl, if (big) 12f else 9f), 0)
        layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@iconControl, if (big) 48f else 38f), ThemeUi.dp(this@iconControl, if (big) 48f else 38f))
        setOnClickListener { action() }
        contentDescription = t("playback.controls")
    }

internal fun MainActivity.bg(view: View, color: Int, radiusDp: Float = 12f) {
        ThemeUi.bg(view, color, radiusDp)
    }

internal fun MainActivity.shutdownForExit() {
        service?.player?.stopRecording()
        service?.radio?.stopRecording()
        service?.radio?.stop()
        service?.stopLocal()
        try {
            stopService(Intent(this, PlaybackService::class.java))
        } catch (_: Exception) {}
        service = null
        bound = false
    }

    /** 返回键没有其它弹层可关闭时，明确由用户选择后台保留或彻底退出。 */

internal fun MainActivity.isPlaying(): Boolean =
        if (isLive) service?.radio?.isPlaying == true else service?.player?.isPlaying == true

internal fun MainActivity.finishRecording(label: String, statusView: TextView) {
        val path = recordingPath
        recordingKind = ""; recordingPath = ""
        statusView.text = t("record.stopped").format(label)
        dismissSource()
        publishRecording(java.io.File(path))
        refreshPlayback()
        playlistDialog?.refreshContent()
    }

internal fun MainActivity.publishRecording(file: java.io.File) {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/8D")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        try {
            if (uri == null) error(t("record.create_failed"))
            contentResolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
                ?: error(t("record.write_failed"))
            values.clear(); values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            playbackStatus = t("record.saved").format("Music/8D/${file.name}")
        } catch (e: Exception) {
            if (uri != null) contentResolver.delete(uri, null, null)
            playbackStatus = "${t("record.save_failed")}: ${e.message}"
        } finally { file.delete(); refreshPlayback() }
    }
