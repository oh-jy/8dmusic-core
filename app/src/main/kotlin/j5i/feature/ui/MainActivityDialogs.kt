package j5i.spatial8d.feature.ui
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.BuildConfig
import j5i.spatial8d.data.MusicItem
import androidx.core.content.pm.PackageInfoCompat
import android.app.Dialog
import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.RadioButton
import androidx.appcompat.widget.SwitchCompat
import android.content.Intent
import android.net.Uri
import android.content.res.ColorStateList
import j5i.spatial8d.core.PARAM_INFO
import j5i.spatial8d.data.isOnlineAudio
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.PlaybackProgressStyle
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.DrivingView
import j5i.spatial8d.ui.DrivingLibrary
import j5i.spatial8d.nfc.showNfcWriteSheet

internal fun MainActivity.showSettingsSheet() {
    lateinit var dialog: Dialog
    val context = this
    val miniLayouts = listOf(t("settings.mini_player.balanced"), t("settings.mini_player.focus"))
    val edgeSpeeds = listOf("rhythm", "slow", "normal", "fast").map { t("settings.edge_light.speed.$it") }
    val updateAvailable = hasAvailableUpdate()
    val version = "v${BuildConfig.VERSION_NAME}"
    fun LinearLayout.category(key: String, block: LinearLayout.() -> Unit) {
        addView(ThemeUi.text(context, t(key), ThemeUi.TEXT_META, palette, bold = true,
            role = ThemeUi.ROLE_ACCENT).apply {
            setPadding(0, ThemeUi.space(context, 8f), 0, ThemeUi.space(context, 3f))
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        })
        block()
    }
    fun entry(key: String, value: String = "", highlighted: Boolean = false, iconRes: Int? = null,
              action: () -> Unit): View =
        ThemeUi.button(context, palette, listOf(t(key), value).filter { it.isNotBlank() }.joinToString(" · "),
            if (highlighted) ThemeUi.ROLE_CONTROL else ThemeUi.ROLE_SURFACE_ALT) {
            action()
        }.apply {
            tag = "settingsEntry.$key"
            minHeight = ThemeUi.controlHeight(context, 36f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(ThemeUi.space(context, 8f), ThemeUi.space(context, 3f),
                ThemeUi.space(context, 8f), ThemeUi.space(context, 3f))
            iconRes?.let { icon ->
                val size = ThemeUi.dp(context, 14f)
                val drawable = androidx.core.content.ContextCompat.getDrawable(context, icon)?.apply {
                    setTint(palette.controlText)
                    setBounds(0, 0, size, size)
                }
                setCompoundDrawablesRelative(drawable, null, null, null)
                compoundDrawablePadding = ThemeUi.dp(context, 6f)
            }
        }
    fun LinearLayout.buttons(vararg entries: View) {
        entries.toList().chunked(2).forEach { cells ->
            addView(ThemeUi.row(context).apply {
                cells.forEachIndexed { index, cell ->
                    addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (index > 0) marginStart = ThemeUi.space(context, 4f)
                    })
                }
                if (cells.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply {
                    marginStart = ThemeUi.space(context, 4f)
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ThemeUi.space(context, 4f) })
        }
    }

    fun toggle(label: String, preference: String, checked: Boolean, update: (Boolean) -> Unit): SwitchCompat =
        SwitchCompat(context).apply {
            text = t(label)
            tag = "settingsToggle.$label"
            textSize = ThemeUi.TEXT_BODY
            maxLines = 2
            switchPadding = ThemeUi.space(context, 4f)
            setPadding(ThemeUi.space(context, 8f), ThemeUi.space(context, 3f),
                ThemeUi.space(context, 8f), ThemeUi.space(context, 3f))
            minimumHeight = ThemeUi.controlHeight(context, 48f)
            ThemeUi.applySwitch(this, palette)
            isChecked = checked
            setOnCheckedChangeListener { _, enabled ->
                preferences.edit().putBoolean(preference, enabled).apply()
                update(enabled)
            }
        }

    dialog = ThemeUi.showSheet(this, palette, t("settings"), cancelLabel = t("close"),
        fullHeight = true, compactPicker = true) {
        tag = "settingsPage"
        category("settings.player") {
            addView(ThemeUi.text(context, t("settings.mini_player"), ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB))
            val layoutButtons = mutableListOf<android.widget.Button>()
            fun updateLayoutButtons() {
                val selected = preferences.getInt("miniPlayerLayout", 0).coerceIn(miniLayouts.indices)
                layoutButtons.forEachIndexed { index, button ->
                    val active = selected == index
                    button.isSelected = active
                    button.setTextColor(if (active) palette.accent else palette.text)
                    button.background = ThemeUi.bgDrawable(context, if (active) palette.control else palette.surfaceAlt, 10f)
                }
            }
            miniLayouts.forEachIndexed { index, label ->
                layoutButtons.add(ThemeUi.button(context, palette, label) {
                        preferences.edit().putInt("miniPlayerLayout", index).apply()
                        updateMiniPlayerLayout()
                        refreshPlayback()
                        updateLayoutButtons()
                }.apply { minHeight = ThemeUi.controlHeight(context, 48f) })
            }
            updateLayoutButtons()
            buttons(*layoutButtons.toTypedArray())
        }
        category("settings.appearance") {
            val edgeControls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val edgeEnabled = preferences.getBoolean(EDGE_LIGHT_ENABLED, false)
            edgeControls.apply {
                visibility = if (edgeEnabled) View.VISIBLE else View.GONE
                val width = preferences.getInt(EDGE_LIGHT_WIDTH, EDGE_LIGHT_DEFAULT_WIDTH).coerceIn(1, EDGE_LIGHT_MAX_WIDTH)
                val widthKey = "settings.edge_light.width"
                val label = ThemeUi.text(context, t(widthKey).format(width), ThemeUi.TEXT_BODY, palette)
                addView(ThemeUi.row(context).apply {
                    addView(label, LinearLayout.LayoutParams(-2, -2))
                    addView(SeekBar(context).apply {
                        max = EDGE_LIGHT_MAX_WIDTH - 1
                        progress = width - 1
                        contentDescription = t(widthKey).format(width)
                        ThemeUi.configureSeekBar(this, palette)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                                if (!fromUser) return
                                val newWidth = progress + 1
                                label.text = t(widthKey).format(newWidth)
                                bar.contentDescription = label.text
                                preferences.edit().putInt(EDGE_LIGHT_WIDTH, newWidth).apply()
                                playerPage?.refreshEdgeLightSettings()
                            }
                            override fun onStartTrackingTouch(bar: SeekBar) = Unit
                            override fun onStopTrackingTouch(bar: SeekBar) = Unit
                        })
                    }, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(context, 48f), 1f))
                })
                val speedButton = ThemeUi.button(context, palette, "").apply {
                    fun refreshLabel() {
                        text = "${t("settings.edge_light.speed")} · ${edgeSpeeds[preferences.getInt(EDGE_LIGHT_SPEED, 0).coerceIn(edgeSpeeds.indices)]}"
                    }
                    refreshLabel()
                    setOnClickListener {
                        pickOption(t("settings.edge_light.speed"), edgeSpeeds,
                            preferences.getInt(EDGE_LIGHT_SPEED, 0).coerceIn(edgeSpeeds.indices)) { index ->
                            preferences.edit().putInt(EDGE_LIGHT_SPEED, index).apply()
                            playerPage?.refreshEdgeLightSettings()
                            refreshLabel()
                        }
                    }
                }
                addView(speedButton, LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(context, 48f)))
            }
            val colors = ThemeUi.themeTitleKeys.map { t(it) }
            val selectedColor = ThemeUi.colorTheme.coerceIn(colors.indices)
            buttons(entry("theme", iconRes = R.drawable.ic_settings) { showThemePicker() },
                entry("theme.color", colors[selectedColor], iconRes = R.drawable.ic_orbit) {
                    val active = ThemeUi.colorTheme.coerceIn(colors.indices)
                    val order = ThemeUi.themePickerOrder()
                    pickOption(t("theme.color"), order.map { colors[it] }, order.indexOf(active), twoColumns = true,
                        columnLabels = listOf(t("theme.solid"), t("theme.mixed")),
                        optionPalette = { ThemeUi.palette(dark, order[it]) }) { position ->
                        val index = order[position]
                        preferences.edit().putInt("colorThemeV2", index).apply()
                        ThemeUi.colorTheme = index
                        refreshTheme()
                        settingsDialog?.takeIf { it.isShowing }?.let { current ->
                            current.findViewById<ViewGroup>(android.R.id.content)?.let { content ->
                                ThemeUi.applyTheme(content, palette)
                                content.findViewWithTag<TextView>("settingsEntry.theme.color")?.text =
                                    listOf(t("theme.color"), colors[index]).joinToString(" · ")
                            }
                        }
                    }
                })
            buttons(entry("language", languageLabel(), iconRes = R.drawable.ic_note) { showLanguagePicker() },
                entry("settings.display", iconRes = R.drawable.ic_fullscreen) { showDisplaySettings() })
            buttons(entry("settings.progress_style", t(ThemeUi.playbackProgressStyle.titleKey),
                iconRes = R.drawable.ic_orbit) { showPlaybackProgressStylePicker() },
                toggle("settings.edge_light", EDGE_LIGHT_ENABLED, edgeEnabled) { enabled ->
                    edgeControls.visibility = if (enabled) View.VISIBLE else View.GONE
                    playerPage?.refreshEdgeLightSettings()
                })
            buttons(toggle("settings.theme.elements", ThemeUi.PREF_THEME_ELEMENTS_ENABLED, ThemeUi.themeElementsEnabled) {
                ThemeUi.themeElementsEnabled = it
                refreshTheme()
            }, toggle("settings.theme.home_borders", ThemeUi.PREF_HOME_MODULE_BORDERS_ENABLED, ThemeUi.homeModuleBordersEnabled) {
                ThemeUi.homeModuleBordersEnabled = it
                refreshTheme()
            })
            addView(edgeControls)
        }
        category("settings.content") {
            buttons(entry("source.manager", iconRes = R.drawable.ic_more_vertical) {
                val settingsDialog = dialog
                showProviderManager {
                    if (settingsDialog.isShowing) settingsDialog.dismiss()
                    showSettingsSheet()
                }
            }, entry("settings.modules", iconRes = R.drawable.ic_list) {
                val settingsDialog = dialog
                showModuleManager {
                    if (settingsDialog.isShowing) settingsDialog.dismiss()
                    showSettingsSheet()
                }
            })
        }
        category("settings.utilities") {
            buttons(entry("settings.transfer", iconRes = R.drawable.ic_export) { showTransferSheet() },
                entry("tools", iconRes = R.drawable.ic_settings) { showToolsSheet() })
            val utilityExtras = mutableListOf<View>().apply {
                add(entry("practice.separate", iconRes = R.drawable.ic_audio_lines) { showSeparationSheet() })
                if (nfcHardwareSupported) add(entry("nfc.write.title", iconRes = R.drawable.ic_headphones) { showNfcWriteSheet() })
            }
            buttons(*utilityExtras.toTypedArray())
        }
        category("settings.storage_updates") {
            buttons(entry("cache.title", iconRes = R.drawable.ic_list_music) { showPlaybackCacheManager() },
                entry("settings.update", if (updateAvailable) t("update.new") else version, updateAvailable,
                    iconRes = R.drawable.ic_mini_loop) { showUpdateManager() })
        }
    }
    settingsDialog = dialog
    dialog.setOnDismissListener { if (settingsDialog === dialog) settingsDialog = null }
    dialog.show()
}

internal fun MainActivity.showPlaybackProgressStylePicker() {
    val context = this
    val previews = mutableListOf<SeekBar>()
    lateinit var dialog: Dialog
    dialog = ThemeUi.showSheet(this, palette, t("settings.progress_style"), cancelLabel = t("close"),
        fullHeight = true, compactPicker = true) {
        PlaybackProgressStyle.entries.forEach { style ->
            val selected = ThemeUi.playbackProgressStyle == style
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isSelected = selected
                contentDescription = t(style.titleKey)
                setPadding(ThemeUi.space(context, 12f), ThemeUi.space(context, 8f),
                    ThemeUi.space(context, 12f), ThemeUi.space(context, 6f))
                background = ThemeUi.surfaceDrawable(context, palette, 12f,
                    if (selected) palette.control else palette.surfaceAlt)
                setOnClickListener {
                    preferences.edit().putString(ThemeUi.PREF_PLAYBACK_PROGRESS_STYLE, style.key).apply()
                    ThemeUi.playbackProgressStyle = style
                    refreshTheme()
                    settingsDialog?.findViewById<ViewGroup>(android.R.id.content)
                        ?.findViewWithTag<TextView>("settingsEntry.settings.progress_style")?.text =
                        listOf(t("settings.progress_style"), t(style.titleKey)).joinToString(" · ")
                    dialog.dismiss()
                }
            }
            row.addView(ThemeUi.text(context, t(style.titleKey), ThemeUi.TEXT_BODY, palette,
                bold = selected, role = if (selected) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_TEXT).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            val preview = SeekBar(context).apply {
                max = 1000
                progress = 550
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                ThemeUi.configurePlaybackSeekBar(this, palette, style)
                ThemeUi.setPlaybackSeekBarPlaying(this, true)
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_UP) row.performClick()
                    true
                }
            }
            previews.add(preview)
            row.addView(preview, LinearLayout.LayoutParams(-1, ThemeUi.dp(context, 28f)))
            addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = ThemeUi.space(context, 6f)
            })
        }
    }
    val animate = ValueAnimator.ofInt(0, 1000).apply {
        duration = 12000L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { animation ->
            previews.forEach { preview ->
                ThemeUi.setPlaybackSeekBarPlaying(preview, pageActive)
                if (pageActive) preview.progress = animation.animatedValue as Int
            }
        }
    }
    dialog.setOnDismissListener {
        animate.cancel()
        previews.forEach { ThemeUi.setPlaybackSeekBarPlaying(it, false) }
    }
    dialog.show()
    animate.start()
}

internal fun MainActivity.showModuleManager(onBack: (() -> Unit)? = null) {
    lateinit var dialog: Dialog
    var backHandled = false
    fun handleBack() {
        if (backHandled) return
        backHandled = true
        onBack?.invoke()
    }
    val pages = listOf(AppPage.FM, AppPage.ONLINE, AppPage.VIDEO)
    val labels = pages.map { t("module.${it.name.lowercase()}") }
    var enabled = appPages?.enabledPages()?.toMutableSet() ?: mutableSetOf(AppPage.HOME)
    fun persistAndReopen() {
        appPages?.setEnabledPages(enabled)
        dialog.dismiss()
        handleBack()
    }
    dialog = ThemeUi.showSheet(this, palette, t("settings.modules"), t("settings.modules.hint"), compactPicker = true) {
        fun refreshSummary() {
            val current = tag as? TextView ?: ThemeUi.text(this@showModuleManager, "", ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB).apply {
                tag = this
                addView(this, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = ThemeUi.space(this@showModuleManager, ThemeUi.ITEM_GAP)
                })
            }
            current.text = (listOf(AppPage.HOME) + pages).joinToString(" · ") { page ->
                "${t("module.${page.name.lowercase()}")} ${if (page in enabled) "✓" else "×"}"
            }
        }
        pages.forEachIndexed { index, page ->
            addView(ThemeUi.text(this@showModuleManager, labels[index],
                if (page in enabled) ThemeUi.TEXT_SECTION else ThemeUi.TEXT_BODY, palette,
                bold = page in enabled, role = if (page in enabled) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_SUB).apply {
                minimumHeight = ThemeUi.controlHeight(this@showModuleManager, 48f)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ThemeUi.space(this@showModuleManager, ThemeUi.PAGE_INSET), 0,
                    ThemeUi.space(this@showModuleManager, ThemeUi.PAGE_INSET), 0)
                background = ThemeUi.bgDrawable(this@showModuleManager, palette.surfaceAlt, 10f)
                setOnClickListener {
                    if (page in enabled) enabled.remove(page) else enabled.add(page)
                    persistAndReopen()
                }
            }, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showModuleManager, 48f)).apply {
                bottomMargin = ThemeUi.space(this@showModuleManager, ThemeUi.ITEM_GAP)
            })
        }
        refreshSummary()
    }.apply {
        setOnDismissListener { handleBack() }
    }
    dialog.show()
}

internal fun MainActivity.languageLabel(): String = when (AppLanguage.current(this)) {
        AppLanguage.SIMPLIFIED -> t("language.simplified")
        AppLanguage.TRADITIONAL -> t("language.traditional")
        AppLanguage.ENGLISH -> t("language.english")
        else -> t("language.system")
    }

internal fun MainActivity.showThemePicker() {
        val values = listOf(0, 1, 2)
        val labels = listOf(t("theme.dark"), t("theme.light"), t("theme.system"))
        pickOption(t("theme"), labels, values.indexOf(themeMode)) { index ->
            themeMode = values[index]
            dark = resolveDark()
            refreshTheme()
        }
    }

internal fun MainActivity.showLanguagePicker() {
        val values = listOf(AppLanguage.SYSTEM, AppLanguage.SIMPLIFIED, AppLanguage.TRADITIONAL, AppLanguage.ENGLISH)
        val labels = listOf(t("language.system"), t("language.simplified"), t("language.traditional"), t("language.english"))
        pickOption(t("language"), labels, values.indexOf(AppLanguage.current(this))) {
            AppLanguage.select(this, values[it])
            recreate()
        }
    }

internal fun MainActivity.showDrivingMode(autoEntered: Boolean = false) {
        if (drivingDialog?.isShowing == true) return
        val library = drivingLibrary()
        if (!isLive && currentItem?.let { item ->
                library.favoriteSongs.any { it.id == item.id && it.uri == item.uri }
            } == true) {
            currentQueue = library.favoriteSongs
            service?.syncQueue(currentQueue, currentUri)
        }
        drivingEnteredByCarMode = autoEntered
        val view = DrivingView(this, library).apply {
            applyTheme(dark)
            onClose = { drivingDialog?.dismiss() }
            onPlayPause = { togglePlayback() }
            onPrevious = { previous() }
            onNext = { next() }
            onSongSelected = { item, queueForSection ->
                pendingQueue = queueForSection
                queue = queueForSection
                load(item, true)
            }
            onStationSelected = { playRadio(it) }
            onCycleMode = {
                if (isLive) {
                    showRadioStreamPicker()
                } else {
                    val modes = j5i.spatial8d.data.PlayMode.entries
                    val nextMode = modes[(modes.indexOf(currentMode()) + 1) % modes.size]
                    preferences.edit().putString("mode", nextMode.name).apply()
                    refreshPlayback()
                }
            }
            onShowList = { if (isLive) openCurrentRadioSchedule() else showPlaylist() }
            onShowMore = { showMiniPlayerMoreSheet() }
            onSeek = { target ->
                if (!isLive) service?.player?.seek(target, userInitiated = true)
                updateDriving()
            }
        }
        drivingView = view
        drivingDialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            setContentView(view)
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setOnDismissListener {
                drivingAutoDismissed = true
                drivingEnteredByCarMode = false
                drivingView = null
            }
            show()
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateDriving()
    }

internal fun MainActivity.drivingLibrary(): DrivingLibrary {
        val localSongs = songs.filterNot { it.isOnlineAudio() }
        val favoriteSongs = localSongs.filter { musicStore.isFavorite(it.id) }
        val pinned = runCatching {
            org.json.JSONArray(preferences.getString("pinnedRadioStations", "[]"))
        }.getOrDefault(org.json.JSONArray())
        val stationById = importedStations().associateBy { it.id }
        val favoriteStations = (0 until pinned.length()).mapNotNull { stationById[pinned.optString(it)] }
        return DrivingLibrary(localSongs, favoriteSongs, favoriteStations)
}

internal fun MainActivity.refreshDrivingLibrary() {
        if (drivingDialog?.isShowing == true) drivingView?.updateLibrary(drivingLibrary())
}

internal fun MainActivity.updateDriving() {
        val view = drivingView ?: return
        val playing = if (isLive) service?.radio?.isPlaying == true else service?.player?.isPlaying == true
        val station = if (isLive) importedStations().firstOrNull { it.id == currentStationId } else null
        view.update(
            if (isLive) null else currentItem,
            station?.id,
            isLive,
            playing,
            currentMode(),
            t("live.lines"),
            if (isLive) 0.0 else (service?.player?.position ?: 0.0),
            if (isLive) 0.0 else (service?.player?.duration ?: 0.0)
        )
    }

internal fun MainActivity.showMetadataEditor() {
        val item = currentItem ?: return
        showMetadataEditor(item)
}

internal fun MainActivity.showMetadataEditor(item: MusicItem) {
        if (isLive || item.uri.startsWith("http")) { toast(t("metadata.read.only")); return }
        lateinit var dialog: Dialog
        dialog = ThemeUi.showSheet(this, palette, t("metadata"), fullHeight = false) {
            val title = ThemeUi.input(this@showMetadataEditor, palette, t("metadata.title")).apply { setText(item.name.substringBeforeLast('.')) }
            val artist = ThemeUi.input(this@showMetadataEditor, palette, t("metadata.artist")).apply { setText(item.artist) }
            val album = ThemeUi.input(this@showMetadataEditor, palette, t("metadata.album")).apply { setText(item.album) }
            addView(title); addView(artist); addView(album)
            val uri: android.net.Uri? = runCatching { musicStore.readableUri(item) }.getOrNull()
            val file: java.io.File? = uri?.path?.let { path -> java.io.File(path) }
            val info = listOf(
                t("metadata.file_path") to (uri?.toString() ?: item.uri),
                t("metadata.file_size") to android.text.format.Formatter.formatShortFileSize(this@showMetadataEditor,
                    file?.takeIf { it.isFile }?.length() ?: item.size),
                t("metadata.created") to readableTimestamp(item.addedAt),
                t("metadata.modified") to readableTimestamp(item.modifiedAt),
                t("metadata.duration") to readableDuration(item.duration)
            )
            addView(ThemeUi.text(this@showMetadataEditor, t("metadata.readonly_section"), 12f, palette, bold = true))
            info.forEach { (label, value) ->
                addView(ThemeUi.text(this@showMetadataEditor, "$label：$value", 12f, palette, role = ThemeUi.ROLE_SUB))
            }
            addView(ThemeUi.button(this@showMetadataEditor, palette, t("metadata.save"), ThemeUi.ROLE_ACCENT_FILL) {
                try {
                    val updated = musicStore.updateMetadata(item, title.text.toString(), artist.text.toString(), album.text.toString())
                    if (currentItem?.uri == updated.uri) currentItem = updated
                    songs = songs.map { if (it.uri == updated.uri) updated else it }.toMutableList()
                    currentQueue = currentQueue.map { if (it.uri == updated.uri) updated else it }
                    dialog.dismiss()
                    refreshAll()
                    toast(t("metadata.saved"))
                } catch (e: Exception) { toast(errorDetail(e).ifBlank { t("metadata.read.only") }) }
            })
        }
        dialog.show()
    }

private fun readableTimestamp(value: Long): String = if (value <= 0) "—" else
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(value))

private fun readableDuration(value: Long): String {
    val seconds = value / 1000
    return "%d:%02d".format(java.util.Locale.getDefault(), seconds / 60, seconds % 60)
}

internal fun MainActivity.unlockSource() {
        val now = SystemClock.elapsedRealtime()
        sourceTapCount = if (now - sourceTapAt <= 1200) sourceTapCount + 1 else 1
        sourceTapAt = now
        if (sourceTapCount >= 3) {
            if (sourceTapCount >= 5) {
                onlineUnlocked = true
                sourceTapCount = 0
            } else if (sourceTapCount == 3) {
                fmUnlocked = true
            }
        }
    }

internal fun MainActivity.showExitDialog() {
        if (exitDialog?.isShowing == true) return
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ThemeUi.dp(this@showExitDialog, 18f), ThemeUi.dp(this@showExitDialog, 20f),
                ThemeUi.dp(this@showExitDialog, 18f), ThemeUi.dp(this@showExitDialog, 10f))
            background = ThemeUi.bgDrawable(this@showExitDialog, palette.surface, 14f)
            addView(ThemeUi.text(this@showExitDialog, t("exit.confirm"), 18f, palette, bold = true))
            addView(ThemeUi.text(this@showExitDialog, t("exit.hint"), 12f, palette,
                role = ThemeUi.ROLE_SUB).apply { setPadding(0, ThemeUi.dp(this@showExitDialog, 8f), 0, ThemeUi.dp(this@showExitDialog, 16f)) })
            addView(ThemeUi.row(this@showExitDialog, gravity = Gravity.END).apply {
                addView(ThemeUi.text(this@showExitDialog, t("exit.background"), 13f, palette, role = ThemeUi.ROLE_ACCENT).apply {
                    setPadding(ThemeUi.dp(this@showExitDialog, 12f), ThemeUi.dp(this@showExitDialog, 10f),
                        ThemeUi.dp(this@showExitDialog, 12f), ThemeUi.dp(this@showExitDialog, 10f))
                    setOnClickListener { exitDialog?.dismiss(); moveTaskToBack(true) }
                })
                addView(ThemeUi.text(this@showExitDialog, t("cancel"), 13f, palette, role = ThemeUi.ROLE_SUB).apply {
                    setPadding(ThemeUi.dp(this@showExitDialog, 12f), ThemeUi.dp(this@showExitDialog, 10f),
                        ThemeUi.dp(this@showExitDialog, 12f), ThemeUi.dp(this@showExitDialog, 10f))
                    setOnClickListener { exitDialog?.dismiss() }
                })
                addView(ThemeUi.text(this@showExitDialog, t("exit.action"), 13f, palette).apply {
                    setTextColor(0xffff7070.toInt())
                    setPadding(ThemeUi.dp(this@showExitDialog, 12f), ThemeUi.dp(this@showExitDialog, 10f),
                        ThemeUi.dp(this@showExitDialog, 12f), ThemeUi.dp(this@showExitDialog, 10f))
                    setOnClickListener {
                        exitDialog?.dismiss()
                        shutdownForExit()
                        finishAndRemoveTask()
                    }
                })
            })
        }
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0x73000000)
            addView(content, FrameLayout.LayoutParams(
                ThemeUi.dp(this@showExitDialog, 292f), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        exitDialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar).apply {
            setContentView(overlay, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window?.setGravity(Gravity.CENTER)
            window?.setDimAmount(0f)
            setCanceledOnTouchOutside(false)
        }
        exitDialog?.show()
    }

internal fun MainActivity.withUsageGuide(kind: String, action: () -> Unit) {
    if (preferences.getBoolean("guideConfirmed.$kind", false)) action()
    else showUsageGuide(kind, action)
}

internal fun MainActivity.showUsageGuide(kind: String, onConfirmed: (() -> Unit)? = null) {
    lateinit var dialog: Dialog
    dialog = ThemeUi.showSheet(this, palette, t("guide.$kind.title"), cancelLabel = t("guide.later")) {
        addView(ThemeUi.text(this@showUsageGuide, t("guide.$kind.body"), 13f, palette, role = ThemeUi.ROLE_SUB).apply {
            setPadding(0, ThemeUi.dp(this@showUsageGuide, 8f), 0, ThemeUi.dp(this@showUsageGuide, 8f))
        })
        addView(ThemeUi.button(this@showUsageGuide, palette, t("guide.confirm"), ThemeUi.ROLE_ACCENT_FILL) {
            preferences.edit().putBoolean("guideConfirmed.$kind", true).apply()
            dialog.dismiss()
            onConfirmed?.invoke()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showUsageGuide, 42f)).apply {
                topMargin = ThemeUi.dp(this@showUsageGuide, 10f)
            }
        })
    }
    dialog.show()
}

private val featureGuideSteps = listOf("music", "space", "visuals")

internal fun MainActivity.showPendingFeatureGuide() {
    val index = featureGuideSteps.indexOfFirst { !preferences.getBoolean("featureGuideConfirmed.$it", false) }
    if (index >= 0 && !isFinishing && !isDestroyed) showFeatureGuide(index)
}

internal fun MainActivity.showFeatureGuide(index: Int = 0) {
    val step = featureGuideSteps[index]
    lateinit var dialog: Dialog
    dialog = ThemeUi.showSheet(this, palette, t("featureGuide.$step.title"),
        subtitle = "${index + 1} / ${featureGuideSteps.size}", cancelLabel = t("guide.later")) {
        addView(ThemeUi.text(this@showFeatureGuide, t("featureGuide.$step.body"), 13f, palette, role = ThemeUi.ROLE_SUB).apply {
            setPadding(0, ThemeUi.dp(this@showFeatureGuide, 8f), 0, ThemeUi.dp(this@showFeatureGuide, 8f))
        })
        addView(ThemeUi.button(this@showFeatureGuide, palette, t("featureGuide.$step.action"), ThemeUi.ROLE_CONTROL) {
            preferences.edit().putBoolean("featureGuideConfirmed.$step", true).apply()
            dialog.dismiss()
            when (step) {
                "music" -> showPlaylist()
                "space" -> homePresetButton.performClick()
                "visuals" -> showVisualizerSheet()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showFeatureGuide, 42f))
        })
        addView(ThemeUi.button(this@showFeatureGuide, palette,
            t(if (index == featureGuideSteps.lastIndex) "guide.confirm" else "featureGuide.next"), ThemeUi.ROLE_ACCENT_FILL) {
            preferences.edit().putBoolean("featureGuideConfirmed.$step", true).apply()
            dialog.dismiss()
            if (index < featureGuideSteps.lastIndex) showFeatureGuide(index + 1)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showFeatureGuide, 42f)).apply {
                topMargin = ThemeUi.dp(this@showFeatureGuide, 10f)
            }
        })
    }
    dialog.show()
}

internal fun MainActivity.showInfoSheet() {
        if (infoDialog?.isShowing == true) return
        infoDialog = ThemeUi.showSheet(this, palette, t("info"), cancelLabel = t("close"),
            fullHeight = true, compactPicker = true) {
            tag = "infoPage"
            val version = packageManager.getPackageInfo(packageName, 0)
            val code = PackageInfoCompat.getLongVersionCode(version)
            addView(ThemeUi.text(this@showInfoSheet,
                "${t("app.name")}  v${version.versionName}  ·  ${formatReleaseTime(code)}",
                ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB))
            fun actionButton(key: String, role: String, action: () -> Unit) =
                ThemeUi.button(this@showInfoSheet, palette, t(key), role) {
                    infoDialog?.dismiss()
                    action()
                }.apply {
                    isSingleLine = true
                }
            addView(actionButton("update.check", ThemeUi.ROLE_CONTROL) { checkAppUpdate() },
                LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(this@showInfoSheet, 36f)).apply {
                    bottomMargin = ThemeUi.space(this@showInfoSheet, 4f)
                })
            addView(ThemeUi.row(this@showInfoSheet).apply {
                listOf(
                    actionButton("guide.restart", ThemeUi.ROLE_SURFACE_ALT) {
                        showUsageGuide("notification") {
                            showUsageGuide("audio") { showUsageGuide("microphone") }
                        }
                    },
                    actionButton("featureGuide.restart", ThemeUi.ROLE_SURFACE_ALT) { showFeatureGuide() },
                    actionButton("info.open_source", ThemeUi.ROLE_SURFACE_ALT) {
                        val uri = Uri.parse("https://github.com/oh-jy/8dmusic-core")
                        if (!runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }.isSuccess) {
                            toast(t("info.open_source"))
                        }
                    }
                ).forEachIndexed { index, button ->
                    addView(button, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(this@showInfoSheet, 36f), 1f).apply {
                        if (index > 0) marginStart = ThemeUi.space(this@showInfoSheet, 4f)
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = ThemeUi.space(this@showInfoSheet, ThemeUi.ITEM_GAP)
            })
            val tabs = listOf(t("info.tab.quick"), t("info.tab.params"))
            val tabButtons = mutableListOf<android.widget.Button>()
            val tabRow = ThemeUi.row(this@showInfoSheet)
            val pages = LinearLayout(this@showInfoSheet).apply { orientation = LinearLayout.VERTICAL }
            fun selectTab(index: Int) {
                tabButtons.forEachIndexed { buttonIndex, button ->
                    val role = if (buttonIndex == index) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_SURFACE_ALT
                    button.tag = role
                    ThemeUi.applyButton(button, palette)
                }
                pages.removeAllViews()
                val sections = if (index == 0) listOf(
                    t("info.quick") to t("info.quick.body"),
                    t("info.lyrics") to t("info.lyrics.body"),
                    t("info.visualizer") to t("info.visualizer.body"),
                    t("info.export") to t("info.export.body"),
                    t("info.privacy") to t("info.privacy.body")
                ) else PARAM_INFO.map { t("slider.${it.key}") to t("param.${it.key}") }
                sections.forEach { (title, content) ->
                    pages.addView(ThemeUi.text(this@showInfoSheet, title, ThemeUi.TEXT_SECTION, palette,
                        bold = true, role = ThemeUi.ROLE_ACCENT).apply {
                        setPadding(0, ThemeUi.space(this@showInfoSheet, 4f), 0, ThemeUi.space(this@showInfoSheet, 2f))
                    })
                    pages.addView(ThemeUi.text(this@showInfoSheet, content, ThemeUi.TEXT_BODY, palette,
                        role = ThemeUi.ROLE_SUB).apply {
                        setPadding(0, 0, 0, ThemeUi.space(this@showInfoSheet, ThemeUi.ITEM_GAP))
                    })
                }
                if (index == 0) pages.addView(ThemeUi.text(this@showInfoSheet, t("info.legend"),
                    ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB))
            }
            tabs.forEachIndexed { index, label ->
                ThemeUi.button(this@showInfoSheet, palette, label, ThemeUi.ROLE_SURFACE_ALT) {
                    selectTab(index)
                }.apply {
                    tabButtons += this
                    tabRow.addView(this, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(this@showInfoSheet, 36f), 1f).apply {
                        if (index > 0) marginStart = ThemeUi.space(this@showInfoSheet, 4f)
                    })
                }
            }
            addView(tabRow, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = ThemeUi.space(this@showInfoSheet, ThemeUi.ITEM_GAP)
            })
            addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
            selectTab(0)
        }.apply {
            infoDialog = this
            show()
        }
    }

internal fun MainActivity.showExportSheet() {
        if (exportDialog?.isShowing == true) return
        if (exporting) { showExportProgress(); return }
        if (isLive) { toast(t("export.live.unsupported")); return }
        if (service?.player?.duration ?: 0.0 <= 0.0) { toast(t("export.load_first")); return }
        var format = 0
        var landscape = true
        var resolution = 720
        var previewSeconds = 5
        val sheet = ThemeUi.showSheet(this, palette, t("plugin.login.export"), subtitle = t("export.select_hint")) {
            val formatRow = ThemeUi.row(this@showExportSheet)
            val wav = RadioButton(this@showExportSheet).apply { text = t("export.wav.label"); textSize = 11f; gravity = Gravity.CENTER; setPadding(0, 0, 0, 0) }
            val mp3Btn = RadioButton(this@showExportSheet).apply { text = "MP3\n192kbps"; textSize = 11f; gravity = Gravity.CENTER; setPadding(0, 0, 0, 0) }
            val mp4Btn = RadioButton(this@showExportSheet).apply { text = t("export.mp4.label"); textSize = 11f; gravity = Gravity.CENTER; setPadding(0, 0, 0, 0) }
            val gifBtn = RadioButton(this@showExportSheet).apply { text = t("export.gif.label"); textSize = 11f; gravity = Gravity.CENTER; setPadding(0, 0, 0, 0) }
            val orientationRow = ThemeUi.row(this@showExportSheet)
            val portrait = RadioButton(this@showExportSheet).apply { text = t("export.portrait"); textSize = 12f }
            val horizontal = RadioButton(this@showExportSheet).apply { text = t("export.landscape"); textSize = 12f }
            val resolutionRow = ThemeUi.row(this@showExportSheet)
            val clipRow = ThemeUi.row(this@showExportSheet)
            val smoothGifLoop = android.widget.CheckBox(this@showExportSheet).apply {
                text = t("export.gif.smooth"); setTextColor(palette.text)
                buttonTintList = ColorStateList.valueOf(palette.accent)
            }
            val creativeButton = ThemeUi.button(this@showExportSheet, palette, t("export.creative"), ThemeUi.ROLE_CONTROL) {
                showVisualCreative()
            }
            val copyrightHint = ThemeUi.text(this@showExportSheet, t("export.copyright"), 11f, palette, role = ThemeUi.ROLE_SUB)
            val clipStart = ThemeUi.input(this@showExportSheet, palette, t("export.clip.start")).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
            val clipDuration = ThemeUi.input(this@showExportSheet, palette, t("export.clip.duration")).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
            fun clip(): Pair<Double, Double>? {
                if (format >= 2 && visualizerView.creative.randomVisual &&
                    visualizerView.creative.randomModes.all { it == 39 } && !visualizerView.hasSandImages) {
                    toast(t("creative.random_visual.sand")); return null
                }
                val startText = clipStart.text.toString().trim()
                val durationText = clipDuration.text.toString().trim()
                val start = if (startText.isEmpty()) 0.0 else startText.toDoubleOrNull()
                val length = if (durationText.isEmpty()) 0.0 else durationText.toDoubleOrNull()
                if (start == null || length == null || !start.isFinite() || !length.isFinite() || start < 0 || length < 0 ||
                    start >= (service?.player?.duration ?: 0.0) /
                        (service?.player?.let { if (it.isDual) 1.0 else it.transform.speed } ?: 1.0)) {
                    toast(t("export.clip.invalid")); return null
                }
                if (format == 3 && length != 0.0 && length !in 1.0..10.0) {
                    toast(t("export.gif.duration")); return null
                }
                if (format == 3 && visualizerView.creative.outroText.isNotBlank() &&
                    (if (length == 0.0) 5.0 else length) + visualizerView.creative.outroDuration > 10.0) {
                    toast(t("export.gif.outro")); return null
                }
                return start to length
            }
            val previewDurationButton = ThemeUi.button(this@showExportSheet, palette, t("export.duration.short").format(previewSeconds), ThemeUi.ROLE_CONTROL) {
                val options = listOf(2, 5, 10)
                pickOption(t("export.preview.duration"), options.map { "$it ${t("creative.seconds")}" }, options.indexOf(previewSeconds)) { index ->
                    previewSeconds = options[index]
                    (it as android.widget.Button).text = t("export.duration.short").format(previewSeconds)
                }
            }
            val previewButton = ThemeUi.button(this@showExportSheet, palette, t("export.preview.start"), ThemeUi.ROLE_CONTROL) {
                val selectedClip = clip() ?: return@button
                val length = if (format == 3 && selectedClip.second == 0.0) 5.0 else selectedClip.second
                exportMp4(null, landscape, resolution, selectedClip.first,
                    if (length > 0) minOf(previewSeconds.toDouble(), length) else previewSeconds.toDouble(), preview = true)
            }
            val previewEndButton = ThemeUi.button(this@showExportSheet, palette, t("export.preview.end"), ThemeUi.ROLE_CONTROL) {
                val selectedClip = clip() ?: return@button
                val length = if (format == 3 && selectedClip.second == 0.0) 5.0 else selectedClip.second
                exportMp4(null, landscape, resolution, selectedClip.first, length, preview = true,
                    previewTailSeconds = previewSeconds)
            }
            val durationRow = ThemeUi.row(this@showExportSheet)
            val gap = ThemeUi.dp(this@showExportSheet, 4f)
            listOf("15 ${t("creative.seconds")}" to "15", "30 ${t("creative.seconds")}" to "30", t("export.full_track") to "").forEachIndexed { index, (label, seconds) ->
                durationRow.addView(ThemeUi.button(this@showExportSheet, palette, label, ThemeUi.ROLE_CONTROL) {
                    clipDuration.setText(seconds)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = gap })
            }
            val previewRow = ThemeUi.row(this@showExportSheet).apply {
                listOf(previewButton, previewEndButton, previewDurationButton).forEachIndexed { index, button ->
                    button.setPadding(gap, 0, gap, 0)
                    button.isSingleLine = true
                    addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = gap })
                }
            }
            val hd = RadioButton(this@showExportSheet).apply { text = "720p"; textSize = 12f }
            val fullHd = RadioButton(this@showExportSheet).apply { text = "1080p"; textSize = 12f }
            fun setResolution(value: Int) {
                resolution = value; hd.isChecked = value == 720; fullHd.isChecked = value == 1080
                listOf(hd, fullHd).forEach { it.setTextColor(palette.text); it.buttonTintList = ColorStateList.valueOf(palette.accent) }
            }
            fun setOrientation(value: Boolean) {
                landscape = value; portrait.isChecked = !value; horizontal.isChecked = value
                listOf(portrait, horizontal).forEach { it.setTextColor(palette.text); it.buttonTintList = ColorStateList.valueOf(palette.accent) }
            }
            fun setFormat(value: Int) {
                format = value
                wav.isChecked = value == 0; mp3Btn.isChecked = value == 1; mp4Btn.isChecked = value == 2; gifBtn.isChecked = value == 3
                orientationRow.visibility = if (value >= 2) View.VISIBLE else View.GONE
                resolutionRow.visibility = if (value == 2) View.VISIBLE else View.GONE
                clipRow.visibility = if (value >= 2) View.VISIBLE else View.GONE
                smoothGifLoop.visibility = if (value == 3) View.VISIBLE else View.GONE
                creativeButton.visibility = if (value >= 2) View.VISIBLE else View.GONE
                copyrightHint.visibility = if (value >= 2) View.VISIBLE else View.GONE
                previewRow.visibility = if (value >= 2) View.VISIBLE else View.GONE
                durationRow.visibility = if (value == 2) View.VISIBLE else View.GONE
                clipDuration.hint = t(if (value == 3) "export.gif.duration_hint" else "export.clip.duration")
                listOf(wav, mp3Btn, mp4Btn, gifBtn).forEach { it.setTextColor(palette.text); it.buttonTintList = ColorStateList.valueOf(palette.accent) }
            }
            wav.setOnClickListener { setFormat(0) }
            mp3Btn.setOnClickListener { setFormat(1) }
            mp4Btn.setOnClickListener { setFormat(2) }
            gifBtn.setOnClickListener { setFormat(3) }
            portrait.setOnClickListener { setOrientation(false) }
            horizontal.setOnClickListener { setOrientation(true) }
            hd.setOnClickListener { setResolution(720) }
            fullHd.setOnClickListener { setResolution(1080) }
            setOrientation(true); setResolution(720); setFormat(0)
            listOf(wav, mp3Btn, mp4Btn, gifBtn).forEachIndexed { index, button ->
                button.maxLines = 2
                button.setAutoSizeTextTypeUniformWithConfiguration(8, 11, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                formatRow.addView(button, LinearLayout.LayoutParams(0, ThemeUi.dp(this@showExportSheet, 54f), 1f).apply {
                    if (index > 0) marginStart = gap
                })
            }
            addView(formatRow)
            orientationRow.addView(portrait, LinearLayout.LayoutParams(0, -2, 1f))
            orientationRow.addView(horizontal, LinearLayout.LayoutParams(0, -2, 1f))
            addView(orientationRow)
            resolutionRow.addView(hd, LinearLayout.LayoutParams(0, -2, 1f))
            resolutionRow.addView(fullHd, LinearLayout.LayoutParams(0, -2, 1f))
            addView(resolutionRow)
            val clipInputHeight = ThemeUi.dp(this@showExportSheet, 42f)
            clipRow.addView(clipStart, LinearLayout.LayoutParams(0, clipInputHeight, 1f))
            clipRow.addView(clipDuration, LinearLayout.LayoutParams(0, clipInputHeight, 1f).apply { marginStart = gap })
            addView(clipRow)
            addView(smoothGifLoop)
            addView(durationRow)
            addView(creativeButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(previewRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(copyrightHint)
            fun destination(title: String, description: String, actionLabel: String, action: () -> Unit) = ThemeUi.row(this@showExportSheet).apply {
                background = ThemeUi.bgDrawable(this@showExportSheet, palette.surfaceAlt, 8f)
                setPadding(ThemeUi.dp(this@showExportSheet, 12f), 0, ThemeUi.dp(this@showExportSheet, 12f), 0)
                layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showExportSheet, 58f)).apply { topMargin = ThemeUi.dp(this@showExportSheet, 8f) }
                addView(LinearLayout(this@showExportSheet).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    addView(ThemeUi.text(this@showExportSheet, title, 13f, palette, bold = true))
                    addView(ThemeUi.text(this@showExportSheet, description, 10f, palette, role = ThemeUi.ROLE_SUB))
                })
                addView(ThemeUi.text(this@showExportSheet, actionLabel, 12f, palette, role = ThemeUi.ROLE_ACCENT))
                setOnClickListener { action() }
            }
            addView(destination(t("export.destination.default"), t("export.destination.default_hint"), "${t("plugin.login.export")} ▸") {
                val selectedClip = if (format >= 2) clip() ?: return@destination else 0.0 to 0.0
                exportDialog?.dismiss()
                val name = currentItem?.name?.substringBeforeLast('.') ?: "8d_export"
                if (format >= 2) exportPublicVideo(name, landscape, resolution, selectedClip.first, selectedClip.second, format == 3,
                    smoothGifLoop.isChecked) else exportPublic(name, format == 1)
            })
            addView(destination(t("export.destination.custom"), t("export.destination.custom_hint"), "${t("export.choose")} ▸") {
                val selectedClip = if (format >= 2) clip() ?: return@destination else 0.0 to 0.0
                exportDialog?.dismiss()
                val name = currentItem?.name?.substringBeforeLast('.') ?: "8d_export"
                when (format) {
                    2 -> { exportVideoLandscape = landscape; exportVideoResolution = resolution; exportVideoStart = selectedClip.first; exportVideoDuration = selectedClip.second; saveMp4.launch("$name-8D.mp4") }
                    3 -> { exportVideoLandscape = landscape; exportVideoResolution = resolution; exportVideoStart = selectedClip.first; exportVideoDuration = selectedClip.second; exportVideoSmoothGifLoop = smoothGifLoop.isChecked; saveGif.launch("$name-8D.gif") }
                    1 -> saveMp3.launch("$name-8D.mp3")
                    else -> saveWav.launch("$name-8D.wav")
                }
            })
        }
        exportDialog = sheet
        sheet.show()
    }

/** versionCode 为 yyMMddHH + 同小时序号（共 9 位），换算成可读发布时间。 */
private fun MainActivity.formatReleaseTime(code: Long): String {
    val text = code.toString()
    if (text.length != 9 || text.any { !it.isDigit() }) return t("about.build_number").format(code)
    val year = "20${text.substring(0, 2)}"
    val month = text.substring(2, 4)
    val day = text.substring(4, 6)
    val hour = text.substring(6, 8)
    val sequence = text.substring(8).toInt()
    return t("about.release_time").format(year, month, day, hour, sequence)
}
