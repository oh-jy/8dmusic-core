package j5i.spatial8d.feature.ui

import android.app.Dialog
import android.widget.CheckBox
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.PlaybackHistoryEntry
import j5i.spatial8d.data.PlaybackStats
import j5i.spatial8d.data.historyId
import j5i.spatial8d.feature.playback.load
import j5i.spatial8d.feature.source.playRadioUrl
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.ThemeUi

/** 听歌统计页：最近播放 / 歌手 / 歌曲 / 时间 四个 tab，共享一次聚合。 */
internal fun MainActivity.showPlaybackHistory() {
    lateinit var historyDialog: Dialog
    var entries = playbackHistory.entries()
    var stats = PlaybackStats(entries)
    val selectedIds = mutableSetOf<String>()
    val tabs = listOf(t("history.tab.recent"), t("history.tab.artist"), t("history.tab.song"),
        t("history.tab.time"))
    var selected = 0
    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val tabHost = ThemeUi.row(this)
    val scroll = ScrollView(this).apply {
        addView(content, ViewGroup.LayoutParams(-1, -2))
        clipToPadding = false
    }
    var render: () -> Unit = {}
    var renderTabs: () -> Unit = {}
    var refreshData: (Boolean) -> Unit = {}
    var confirmDelete: (Set<String>) -> Unit = {}
    var updateSelectionUi: () -> Unit = {}

    fun statsCard(label: String, value: String, color: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ThemeUi.bgDrawable(this@showPlaybackHistory, palette.surfaceAlt, 10f)
            setPadding(ThemeUi.dp(this@showPlaybackHistory, 10f), ThemeUi.dp(this@showPlaybackHistory, 8f),
                ThemeUi.dp(this@showPlaybackHistory, 10f), ThemeUi.dp(this@showPlaybackHistory, 8f))
            addView(ThemeUi.text(this@showPlaybackHistory, label, 10f, palette, role = ThemeUi.ROLE_SUB).apply {
                compoundDrawablePadding = ThemeUi.dp(context, 4f)
                val dot = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.dot_accent)?.apply {
                    setTint(color)
                    setBounds(0, 0, ThemeUi.dp(context, 8f), ThemeUi.dp(context, 8f))
                }
                setCompoundDrawablesRelative(dot, null, null, null)
            })
            addView(ThemeUi.text(this@showPlaybackHistory, value, 18f, palette, bold = true).apply {
                includeFontPadding = false
            })
        }

    fun summaryCards(): LinearLayout = ThemeUi.row(this).apply {
        val todayMinutes = stats.todaySeconds() / 60
        val weekHours = "%.1f".format(java.util.Locale.US, stats.weekSeconds() / 3600.0)
        val topArtist = stats.topArtist() ?: t("history.empty.artist")
        val streak = stats.streakDays()
        addView(statsCard(t("history.card.today"), "$todayMinutes", palette.accent),
            LinearLayout.LayoutParams(0, -2, 1f))
        addView(statsCard(t("history.card.week"), weekHours, 0xffff8a5c.toInt()),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ThemeUi.dp(context, 6f) })
        addView(statsCard(t("history.card.artist"), topArtist, 0xffff5d8f.toInt()),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ThemeUi.dp(context, 6f) })
        addView(statsCard(t("history.card.streak"), "$streak", 0xff5c9dff.toInt()),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ThemeUi.dp(context, 6f) })
    }

    fun dailyBars(): View = object : View(this@showPlaybackHistory) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val days = stats.dailySeconds(14)
            val max = days.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: return
            val barWidth = ThemeUi.dp(context, 8f)
            val gap = (width - days.size * barWidth) / (days.size - 1).coerceAtLeast(1)
            days.forEachIndexed { index, pair ->
                val seconds = pair.second
                val ratio = seconds.toFloat() / max
                val barHeight = (height * ratio).coerceAtLeast(ThemeUi.dp(context, 4f).toFloat())
                val left = index * (barWidth + gap)
                paint.shader = LinearGradient(0f, height - barHeight, 0f, height.toFloat(),
                    palette.accent, android.graphics.Color.argb(90, (palette.accent shr 16) and 0xff,
                        (palette.accent shr 8) and 0xff, palette.accent and 0xff), Shader.TileMode.CLAMP)
                canvas.drawRoundRect(RectF(left.toFloat(), height - barHeight, left + barWidth.toFloat(),
                    height.toFloat()),
                    barWidth / 2f, barWidth / 2f, paint)
            }
        }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showPlaybackHistory, 90f))
    }

    fun recentRows(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val tracks = stats.recentTracks(20)
        if (tracks.isEmpty()) {
            addView(ThemeUi.text(this@showPlaybackHistory, t("history.empty"), 12f, palette,
                role = ThemeUi.ROLE_SUB).apply { gravity = Gravity.CENTER; setPadding(0, ThemeUi.dp(context, 24f), 0, ThemeUi.dp(context, 24f)) })
            return@apply
        }
        tracks.forEachIndexed { index, entry ->
            val id = historyId(entry)
            val songTitle = Lyrics.displaySongTitle(entry.name, entry.artist)
                .ifBlank { entry.name }
                .ifBlank { t("history.title") }
            addView(ThemeUi.row(this@showPlaybackHistory).apply {
                setPadding(ThemeUi.dp(context, 4f), ThemeUi.dp(context, 8f), ThemeUi.dp(context, 4f), ThemeUi.dp(context, 8f))
                background = if (index % 2 == 1) ThemeUi.bgDrawable(context,
                    android.graphics.Color.argb(14, palette.text shr 16 and 0xff, palette.text shr 8 and 0xff,
                        palette.text and 0xff), 8f) else null
                isClickable = true
                addView(CheckBox(this@showPlaybackHistory).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                    }
                    isChecked = id in selectedIds
                    buttonTintList = android.content.res.ColorStateList.valueOf(palette.accent)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedIds += id else selectedIds -= id
                        updateSelectionUi()
                    }
                }, LinearLayout.LayoutParams(-2, -2))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(ThemeUi.text(this@showPlaybackHistory,
                        songTitle, ThemeUi.TEXT_BODY, palette).apply {
                        ThemeUi.hideOverflow(this)
                    })
                    addView(ThemeUi.text(this@showPlaybackHistory,
                        "${AppLanguage.artist(this@showPlaybackHistory, entry.artist.ifBlank { "未知歌手" })} · ${historyTimestamp(entry.playedAt)}",
                        ThemeUi.TEXT_CAPTION, palette,
                        role = ThemeUi.ROLE_SUB).apply { ThemeUi.hideOverflow(this) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(ThemeUi.text(this@showPlaybackHistory,
                    historyDuration(entry.listenedSeconds), 10f, palette, role = ThemeUi.ROLE_FAINT).apply {
                    gravity = Gravity.END
                    maxLines = 1
                    setPadding(ThemeUi.dp(context, 8f), 0, 0, 0)
                })
                setOnClickListener {
                    pickOption(songTitle, listOf(t("history.tab.recent"), t("history.delete.one")), 0) { action ->
                        if (action == 0) {
                            historyDialog.dismiss()
                            playHistoryEntry(entry)
                        } else confirmDelete(setOf(id))
                    }
                }
            })
        }
    }

    fun durationBar(seconds: Int, max: Float): View = object : View(this@showPlaybackHistory) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val ratio = seconds / max
            paint.shader = LinearGradient(0f, 0f, width * ratio, 0f,
                palette.accent, android.graphics.Color.argb(120, (palette.accent shr 16) and 0xff,
                    (palette.accent shr 8) and 0xff, palette.accent and 0xff), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(0f, (height - ThemeUi.dp(context, 6f)) / 2f,
                (width * ratio).coerceAtLeast(ThemeUi.dp(context, 6f).toFloat()),
                (height + ThemeUi.dp(context, 6f)) / 2f,
                ThemeUi.dp(context, 3f).toFloat(), ThemeUi.dp(context, 3f).toFloat(), paint)
        }
    }.apply { layoutParams = LinearLayout.LayoutParams(0, ThemeUi.dp(this@showPlaybackHistory, 18f), 0.46f) }

    fun artistRows(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val totals = stats.artistTotals(10)
        if (totals.isEmpty()) {
            addView(ThemeUi.text(this@showPlaybackHistory, t("history.empty"), 12f, palette,
                role = ThemeUi.ROLE_SUB).apply { gravity = Gravity.CENTER; setPadding(0, ThemeUi.dp(context, 24f), 0, ThemeUi.dp(context, 24f)) })
            return@apply
        }
        val max = totals.first().second.toFloat()
        totals.forEachIndexed { index, (artist, seconds) ->
            addView(ThemeUi.row(this@showPlaybackHistory).apply {
                setPadding(ThemeUi.dp(context, 4f), ThemeUi.dp(context, 8f), 0, ThemeUi.dp(context, 8f))
                addView(ThemeUi.text(this@showPlaybackHistory, "${index + 1} $artist", ThemeUi.TEXT_BODY, palette,
                    bold = index == 0).apply { ThemeUi.hideOverflow(this) },
                    LinearLayout.LayoutParams(0, -2, 0.34f))
                addView(durationBar(seconds, max))
                addView(ThemeUi.text(this@showPlaybackHistory, historyMinutes(seconds), ThemeUi.TEXT_BODY, palette,
                    role = ThemeUi.ROLE_FAINT), LinearLayout.LayoutParams(0, -2, 0.2f).apply {
                    gravity = Gravity.END
                })
            })
        }
    }

    fun songRows(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val totals = stats.songTotals(20)
        if (totals.isEmpty()) {
            addView(ThemeUi.text(this@showPlaybackHistory, t("history.empty"), 12f, palette,
                role = ThemeUi.ROLE_SUB).apply { gravity = Gravity.CENTER; setPadding(0, ThemeUi.dp(context, 24f), 0, ThemeUi.dp(context, 24f)) })
            return@apply
        }
        val max = totals.first().second.toFloat()
        totals.forEachIndexed { index, (entry, seconds) ->
            val title = Lyrics.displaySongTitle(entry.name, entry.artist)
                .ifBlank { entry.name }
                .ifBlank { t("history.title") }
            val artist = AppLanguage.artist(this@showPlaybackHistory, entry.artist.ifBlank { "未知歌手" })
            addView(ThemeUi.row(this@showPlaybackHistory).apply {
                setPadding(ThemeUi.dp(context, 4f), ThemeUi.dp(context, 8f), 0, ThemeUi.dp(context, 8f))
                isClickable = true
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(ThemeUi.text(this@showPlaybackHistory, "${index + 1} $title", ThemeUi.TEXT_BODY, palette,
                        bold = index == 0).apply { ThemeUi.hideOverflow(this) })
                    addView(ThemeUi.text(this@showPlaybackHistory, artist, ThemeUi.TEXT_CAPTION, palette,
                        role = ThemeUi.ROLE_SUB).apply { ThemeUi.hideOverflow(this) })
                }, LinearLayout.LayoutParams(0, -2, 0.42f))
                addView(durationBar(seconds, max), LinearLayout.LayoutParams(0, ThemeUi.dp(context, 18f), 0.30f))
                addView(ThemeUi.text(this@showPlaybackHistory, historyDuration(seconds), 10f, palette,
                    role = ThemeUi.ROLE_FAINT).apply {
                    gravity = Gravity.END
                    maxLines = 1
                }, LinearLayout.LayoutParams(0, -2, 0.28f).apply {
                    gravity = Gravity.END
                })
                setOnClickListener {
                    historyDialog.dismiss()
                    playHistoryEntry(entry)
                }
            })
        }
    }

    fun timeCards(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val buckets = listOf(t("history.bucket.night"), t("history.bucket.morning"),
            t("history.bucket.afternoon"), t("history.bucket.evening"), t("history.bucket.late"))
        val matrix = stats.weekdayHourMatrix()
        val weekdays = listOf(t("history.weekday.mon"), t("history.weekday.tue"), t("history.weekday.wed"),
            t("history.weekday.thu"), t("history.weekday.fri"), t("history.weekday.sat"), t("history.weekday.sun"))
        addView(ThemeUi.text(this@showPlaybackHistory, t("history.heatmap.title"), 12f, palette,
            bold = true, role = ThemeUi.ROLE_ACCENT))
        addView(ThemeUi.row(this@showPlaybackHistory).apply {
            addView(View(context), LinearLayout.LayoutParams(ThemeUi.dp(context, 28f), 1))
            weekdays.forEach { day ->
                addView(ThemeUi.text(this@showPlaybackHistory, day, 8.5f, palette, role = ThemeUi.ROLE_FAINT).apply {
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        })
        buckets.forEachIndexed { rowIndex, bucket ->
            addView(ThemeUi.row(this@showPlaybackHistory).apply {
                addView(ThemeUi.text(this@showPlaybackHistory, bucket, 9f, palette, role = ThemeUi.ROLE_SUB).apply {
                    width = ThemeUi.dp(context, 28f)
                }, LinearLayout.LayoutParams(ThemeUi.dp(context, 28f), -2))
                val maxCell = matrix.maxOf { row -> row.max() }.takeIf { it > 0 } ?: 1
                matrix[rowIndex].forEach { seconds ->
                    val alpha = (60 + 195.0 * seconds / maxCell).toInt().coerceIn(60, 255)
                    addView(View(context).apply {
                        background = ThemeUi.bgDrawable(context,
                            android.graphics.Color.argb(alpha, palette.accent shr 16 and 0xff,
                                palette.accent shr 8 and 0xff, palette.accent and 0xff), 4f)
                    }, LinearLayout.LayoutParams(0, ThemeUi.dp(context, 18f), 1f).apply {
                        marginStart = ThemeUi.dp(context, 3f)
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 3f) })
        }
    }

    render = fun() {
        content.removeAllViews()
        updateSelectionUi = {}
        content.addView(summaryCards(), LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = ThemeUi.dp(this@showPlaybackHistory, 10f)
        })
        when (selected) {
            0 -> {
                content.addView(ThemeUi.row(this@showPlaybackHistory).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val selectButton = ThemeUi.button(this@showPlaybackHistory, palette,
                        t("history.select_all"), ThemeUi.ROLE_CONTROL, 36f).apply {
                        setOnClickListener {
                            if (selectedIds.size == entries.size && entries.isNotEmpty()) selectedIds.clear()
                            else selectedIds.addAll(entries.map(::historyId))
                            render()
                        }
                    }
                    addView(selectButton, LinearLayout.LayoutParams(-2, -2))
                    val deleteButton = ThemeUi.button(this@showPlaybackHistory, palette,
                        t("history.delete_selected"), ThemeUi.ROLE_ACCENT_FILL, 36f).apply {
                        setOnClickListener { confirmDelete(selectedIds.toSet()) }
                    }
                    addView(deleteButton, LinearLayout.LayoutParams(-2, -2).apply {
                        leftMargin = ThemeUi.dp(context, 8f)
                    })
                    val selectionCount = ThemeUi.text(this@showPlaybackHistory,
                        "${selectedIds.size}/${entries.size}", 10f, palette, role = ThemeUi.ROLE_SUB).apply {
                        gravity = Gravity.END
                    }
                    addView(selectionCount, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        leftMargin = ThemeUi.dp(context, 8f)
                    })
                    updateSelectionUi = {
                        selectButton.text = if (selectedIds.size == entries.size && entries.isNotEmpty())
                            t("history.select_none") else t("history.select_all")
                        deleteButton.isEnabled = selectedIds.isNotEmpty()
                        deleteButton.alpha = if (deleteButton.isEnabled) 1f else .45f
                        selectionCount.text = "${selectedIds.size}/${entries.size}"
                    }
                    updateSelectionUi()
                }, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = ThemeUi.dp(this@showPlaybackHistory, 8f)
                })
                content.addView(ThemeUi.text(this@showPlaybackHistory, t("history.chart.14d"), 12f, palette,
                    bold = true, role = ThemeUi.ROLE_ACCENT))
                content.addView(dailyBars())
                content.addView(ThemeUi.text(this@showPlaybackHistory, t("history.recent.title"), 12f, palette,
                    bold = true, role = ThemeUi.ROLE_ACCENT).apply {
                    setPadding(0, ThemeUi.dp(context, 10f), 0, 0)
                })
                content.addView(recentRows())
            }
            1 -> content.addView(artistRows())
            2 -> content.addView(songRows())
            else -> content.addView(timeCards())
        }
    }

    renderTabs = fun() {
        tabHost.removeAllViews()
        tabs.forEachIndexed { index, label ->
            tabHost.addView(ThemeUi.text(this@showPlaybackHistory, label, 11.5f, palette,
                bold = index == selected,
                role = if (index == selected) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.CENTER
                minHeight = ThemeUi.controlHeight(this@showPlaybackHistory, 34f)
                background = ThemeUi.bgDrawable(context, if (index == selected) palette.control else palette.surfaceAlt, 10f)
                setOnClickListener { selected = index; renderTabs(); render() }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) marginStart = ThemeUi.dp(this@showPlaybackHistory, 4f)
            })
        }
    }

    refreshData = fun(rebuildTabs: Boolean) {
        entries = playbackHistory.entries()
        stats = PlaybackStats(entries)
        selectedIds.retainAll(entries.map(::historyId).toSet())
        if (rebuildTabs) renderTabs()
        render()
    }

    confirmDelete = fun(ids: Set<String>) {
        if (ids.isEmpty()) return
        lateinit var confirm: Dialog
        confirm = Dialog(this).apply {
            val body = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ThemeUi.dp(context, 20f), ThemeUi.dp(context, 18f),
                    ThemeUi.dp(context, 20f), ThemeUi.dp(context, 14f))
                background = ThemeUi.bgDrawable(context, palette.surface, 14f)
                addView(ThemeUi.text(context, t("history.delete.confirm").format(ids.size),
                    ThemeUi.TEXT_BODY, palette))
                addView(ThemeUi.button(context, palette, t("history.delete_selected"),
                    ThemeUi.ROLE_ACCENT_FILL).apply {
                    setOnClickListener {
                        dismiss()
                        playbackHistory.remove(entries.filter { historyId(it) in ids })
                        selectedIds.removeAll(ids)
                        toast(t("history.delete_selected"))
                        refreshData(true)
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = ThemeUi.dp(context, 16f)
                })
            }
            setContentView(body)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            setCanceledOnTouchOutside(false)
            setOnShowListener { window?.setLayout(ThemeUi.dp(context, 280f), -2) }
        }
        confirm.show()
    }

    renderTabs()
    render()
    historyDialog = ThemeUi.showSheet(this, palette, t("history.title"), fullHeight = true, compactPicker = true) {
        addView(tabHost, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = ThemeUi.dp(this@showPlaybackHistory, 8f)
        })
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }.apply {
        setOnDismissListener { /* 数据快照，无状态需清理 */ }
    }
    addHistoryMenu(historyDialog,
        onRefresh = { refreshData(true) },
        onManage = {
            selected = 0
            selectedIds.clear()
            renderTabs()
            render()
        })
    historyDialog.show()
}

private fun MainActivity.playHistoryEntry(entry: PlaybackHistoryEntry) {
    val uri = entry.uri.ifBlank {
        entry.trackKey.takeUnless { it.startsWith("radio:") }.orEmpty()
    }
    if (uri.isBlank()) {
        toast(t("history.play_unavailable"))
        return
    }
    if (entry.source == "radio") {
        val http = uri.startsWith("http://", ignoreCase = true)
        if (!http && !uri.startsWith("https://", ignoreCase = true)) {
            toast(t("history.play_unavailable"))
            return
        }
        playRadioUrl(entry.name.ifBlank { t("history.title") }, entry.artist, uri, http)
        return
    }
    val item = songs.firstOrNull { it.uri == uri } ?: MusicItem(
        id = uri.hashCode().toLong(),
        name = entry.name.ifBlank { Lyrics.displaySongTitle(entry.name, entry.artist).ifBlank { t("history.title") } },
        uri = uri,
        artist = entry.artist.ifBlank { "未知歌手" },
        album = entry.album.ifBlank { "未知专辑" },
    )
    pendingQueue = listOf(item)
    load(item)
}

private fun MainActivity.historyDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = safe % 3600 / 60
    val remaining = safe % 60
    return when {
        hours > 0 -> t("history.duration.hms").format(hours, minutes, remaining)
        minutes > 0 -> t("history.duration.ms").format(minutes, remaining)
        else -> t("history.duration.s").format(remaining)
    }
}

/** 统计页右上角菜单：导出 CSV 到 Download/8DTransfer，清空需确认。 */
private fun MainActivity.addHistoryMenu(dialog: Dialog, onRefresh: () -> Unit, onManage: () -> Unit) {
    val header = dialog.findViewById<ViewGroup>(android.R.id.content)
        ?.findViewWithTag<ViewGroup>("sheetHeader") ?: return
    (header.getChildAt(0) as? TextView)?.setPadding(0, 0, ThemeUi.dp(this, 104f), 0)
    val menuButton = TextView(this).apply {
        text = "⋯"
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(palette.controlText)
        minHeight = ThemeUi.dp(this@addHistoryMenu, 40f)
        minWidth = ThemeUi.dp(this@addHistoryMenu, 40f)
        setOnClickListener {
            pickOption(t("player.more"), listOf(t("history.menu.manage"), t("history.menu.export"),
                t("history.menu.clear")), 0) { index ->
                when (index) {
                    0 -> onManage()
                    1 -> exportPlaybackHistoryCsv()
                    else -> pickOption(t("history.clear.confirm"),
                        listOf(t("cancel"), t("history.menu.clear")), 0) { action ->
                        if (action != 0) {
                        playbackHistory.clear()
                        toast(t("history.menu.clear"))
                        onRefresh()
                    }
                }
                }
            }
        }
    }
    header.addView(menuButton, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
        rightMargin = ThemeUi.dp(this@addHistoryMenu, 56f)
    })
}

private fun MainActivity.exportPlaybackHistoryCsv() {
    val rows = playbackHistory.entries()
    val csv = buildString {
        appendLine("playedAt,trackKey,name,artist,album,listenedSeconds,source,uri")
        rows.forEach { entry ->
            appendLine(listOf(entry.playedAt.toString(), entry.trackKey, entry.name,
                entry.artist, entry.album, entry.listenedSeconds.toString(), entry.source, entry.uri)
                .joinToString(",") { value -> "\"${value.replace("\"", "\"\"")}\"" })
        }
    }
    runCatching {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val name = "history-$stamp.csv"
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/csv")
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_DOWNLOADS + "/8DTransfer")
                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Cannot create CSV")
            contentResolver.openOutputStream(uri)?.use { output -> output.write(csv.toByteArray(Charsets.UTF_8)) }
            contentResolver.update(uri, android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
            }, null, null)
        } else {
            val directory = java.io.File(
                getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "8DTransfer"
            ).apply { mkdirs() }
            java.io.File(directory, name).writeText(csv, Charsets.UTF_8)
        }
        toast(t("history.menu.export"))
    }.onFailure { toast(errorDetail(it)) }
}

internal fun MainActivity.historyTimestamp(millis: Long): String {
    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val now = java.util.Calendar.getInstance()
    val sameDay = calendar.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR) &&
        calendar.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR)
    val time = "%02d:%02d".format(java.util.Locale.US, calendar.get(java.util.Calendar.HOUR_OF_DAY),
        calendar.get(java.util.Calendar.MINUTE))
    return if (sameDay) t("history.time.today").format(time)
    else t("history.time.earlier").format("%02d-%02d".format(java.util.Locale.US,
        calendar.get(java.util.Calendar.MONTH) + 1, calendar.get(java.util.Calendar.DAY_OF_MONTH)), time)
}

internal fun MainActivity.historyMinutes(seconds: Int): String =
    if (seconds >= 3600) t("history.hours").format("%.1f".format(java.util.Locale.US, seconds / 3600.0))
    else t("history.minutes").format(seconds / 60)
