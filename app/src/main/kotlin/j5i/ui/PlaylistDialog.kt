package j5i.spatial8d.ui

import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import j5i.spatial8d.data.FAVORITES_INDEX
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.estimatedKbps
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.data.MusicStore

/**
 * 本地歌曲列表：底部弹窗和首页“本地歌曲”页签共用同一套列表与操作。
 * 弹窗只保留本地歌曲，FM 与在线内容由独立页面承接。
 */
class PlaylistDialog(
    private val context: android.content.Context,
    private val store: MusicStore,
    private var dark: Boolean,
    private var currentId: Long,
    private val onPlay: (MusicItem) -> Unit,
    private val onChanged: (List<MusicItem>) -> Unit,
    private var source: List<MusicItem>,
    private val onSearchOnline: (String, Boolean) -> Unit = { _, _ -> },
    private val embedded: Boolean = false
) {
    private val compact = embedded
    private var dialog: Dialog? = null
    private val p get() = ThemeUi.palette(dark)
    private lateinit var root: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var listScroll: ScrollView
    private lateinit var tabs: LinearLayout
    private lateinit var count: TextView
    private lateinit var status: TextView
    private lateinit var sortButton: TextView
    private lateinit var groupButton: TextView
    private lateinit var orderButton: ImageView
    private lateinit var locate: ImageView
    private lateinit var rescan: ImageView
    private lateinit var search: EditText
    private lateinit var filterArea: LinearLayout
    private lateinit var filterToggle: TextView
    private lateinit var saveButton: Button
    private lateinit var cleanupButton: Button
    private var songs = emptyList<MusicItem>()
    private var dragging = -1
    private var dragTarget = -1
    private var dragView: View? = null
    private var dragOffsetY = 0f
    private var dragOriginTop = 0f
    private var lastDragRawY = 0f
    private val rowTops = mutableListOf<Float>()
    private val autoScroll = object : Runnable {
        override fun run() {
            if (dragging < 0 || !::listScroll.isInitialized) return
            val localY = lastDragRawY - listLocationOnScreen()[1]
            val edge = dp(48).toFloat()
            val speed = dp(6)
            val distance = when {
                localY < edge -> -(speed * (1f - localY.coerceAtLeast(0f) / edge)).toInt()
                localY > listScroll.height - edge -> (speed * (1f - (listScroll.height - localY).coerceAtLeast(0f) / edge)).toInt()
                else -> 0
            }
            if (distance != 0) {
                listScroll.scrollBy(0, distance)
                moveDrag(lastDragRawY)
            }
            listScroll.postOnAnimation(this)
        }
    }
    private var saveOpen = false
    private var reorderMode = false
    private var dismissing = false
    private var dismissAnimationToken = 0
    private var filtersExpanded = !embedded
    private var folderPath = emptyList<String>()
    private val rowViews = mutableMapOf<Long, View>()
    private fun t(key: String) = AppLanguage.text(context, key)

    fun isShowing(): Boolean = dialog?.isShowing == true

    fun dismiss() {
        resetDrag()
        if (!embedded) {
            dismissing = false
            dismissAnimationToken++
            if (::root.isInitialized) {
                root.animate().cancel()
                root.alpha = 1f
                root.translationY = 0f
            }
            dialog?.dismiss()
        }
    }

    fun refreshContent() {
        refresh()
    }

    fun relayout() {
        if (!embedded) dialog?.takeIf { it.isShowing }?.let { ThemeUi.layoutSheet(it) }
    }

    fun content(): View {
        if (!::root.isInitialized) buildContent()
        return root
    }

    fun updateLibrary(items: List<MusicItem>, playingId: Long, isDark: Boolean = dark) {
        source = items
        currentId = playingId
        dark = isDark
        if (::root.isInitialized) refresh(scrollToPlaying = false)
    }

    fun currentSongs(): List<MusicItem> = songs

    fun scrollToCurrent(quiet: Boolean = false) {
        scrollToCurrentRow(quiet = quiet)
    }

    fun show() {
        if (embedded) return
        if (!::root.isInitialized) buildContent()
        dismissing = false
        dismissAnimationToken++
        root.animate().cancel()
        root.alpha = 0f
        root.translationY = dp(28).toFloat()
        dialog = Dialog(context).apply {
            setContentView(root, ViewGroup.LayoutParams(-1, -1))
            window?.setBackgroundDrawable(null)
            window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window?.setDimAmount(0.45f)
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog?.show()
        dialog?.let { ThemeUi.layoutSheet(it) }
        root.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun close() {
        if (dismissing) return
        resetDrag()
        dismissAnimated()
    }

    private fun dismissAnimated(delayMs: Long = 0L) {
        if (embedded) return
        val d = dialog ?: return
        if (!d.isShowing || dismissing) return
        if (!::root.isInitialized) {
            d.dismiss()
            return
        }
        dismissing = true
        val token = ++dismissAnimationToken
        root.animate().cancel()
        root.animate()
            .alpha(0f)
            .translationY(dp(28).toFloat())
            .setStartDelay(delayMs)
            .setDuration(210L)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (token != dismissAnimationToken || !d.isShowing) return@withEndAction
                dismissing = false
                root.alpha = 1f
                root.translationY = 0f
                resetDrag()
                d.dismiss()
            }
            .start()
    }

    private fun buildContent() {
        val c = context
        root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            if (!embedded) {
                setPadding(gap(12), 0, gap(12), gap(12))
                background = ThemeUi.bgDrawable(c, p.surface, ThemeUi.SHEET_RADIUS)
            }
        }
        if (!embedded) {
            root.addView(FrameLayout(c).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(22))
                addView(View(c).apply {
                    background = ThemeUi.bgDrawable(c, if (dark) 0xff4a4f57.toInt() else 0xffd5d9df.toInt(), 2f)
                    layoutParams = FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER)
                })
                setOnClickListener { close() }
            })
        }
        tabs = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        if (!compact) {
            root.addView(HorizontalScrollView(c).apply {
                isHorizontalScrollBarEnabled = false
                addView(tabs)
                layoutParams = LinearLayout.LayoutParams(-1, dp(40))
            })
        }
        val actions = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        count = ThemeUi.text(c, "", ThemeUi.TEXT_META, p, role = ThemeUi.ROLE_SUB).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(gap(6), gap(2), gap(4), gap(2))
            gravity = Gravity.CENTER_VERTICAL
        }
        saveButton = actionChip(t("playlist.save")) { toggleSave() }
        cleanupButton = actionChip(t("playlist.clear_online")) { (context as? PlaylistHost)?.pruneOnlineReferences() }
        if (!compact) {
            actions.addView(saveButton)
            actions.addView(cleanupButton)
            root.addView(HorizontalScrollView(c).apply {
                isHorizontalScrollBarEnabled = false
                addView(actions)
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            })
        }
        sortButton = textAction(t("sort.${store.sort}")) { showSortOptions() }
        groupButton = textAction(t("local.group.none.short")) { showGroupOptions() }
        // 升降序对全部排序方式共用，固定在列表头部，不再作为排序菜单里的选项。
        orderButton = iconButton(
            if (store.ascending) HeaderGlyph.ARROW_UP else HeaderGlyph.ARROW_DOWN,
            t(if (store.ascending) "sort.ascending" else "sort.descending")
        ) {
            store.toggleAscending()
            refresh()
        }
        filterToggle = ThemeUi.text(c, "", ThemeUi.TEXT_META, p, role = ThemeUi.ROLE_SUB).apply {
            gravity = Gravity.CENTER
            setSingleLine()
            setPadding(gap(8), 0, gap(8), 0)
            setOnClickListener {
                filtersExpanded = !filtersExpanded
                applyFilterVisibility()
            }
        }
        locate = locateButton()
        rescan = iconButton(HeaderGlyph.SCAN, t("scan")) { (context as? PlaylistHost)?.scanMusic() }
        root.addView(ThemeUi.row(c).apply {
            addView(sortButton, LinearLayout.LayoutParams(-2, dp(32)))
            addView(groupButton, LinearLayout.LayoutParams(-2, dp(32)))
            addView(count, LinearLayout.LayoutParams(0, dp(32), 1f))
            addView(filterToggle, LinearLayout.LayoutParams(-2, dp(32)))
            addView(rescan, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(locate, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(orderButton, LinearLayout.LayoutParams(dp(32), dp(32)))
        }, LinearLayout.LayoutParams(-1, dp(32)))
        search = ThemeUi.input(c, p, t("playlist.filter")).apply {
            textSize = ThemeUi.TEXT_BODY
            setText(store.query)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    store.query = s.toString()
                    refresh()
                }

                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        filterArea = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            if (compact) {
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(saveButton)
                    addView(cleanupButton)
                })
            }
            addView(search)
        }
        root.addView(filterArea)
        list = DropIndicatorList(c, this).apply { orientation = LinearLayout.VERTICAL }
        list.setWillNotDraw(false)
        if (!hasAudioPermission()) {
            list.addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(36), dp(18), dp(24))
                addView(ThemeUi.text(c, t("playlist.permission"), if (compact) 12f else 13f, p, bold = true))
                addView(ThemeUi.text(c, t("playlist.permission.hint"), if (compact) 10f else 11f, p, role = ThemeUi.ROLE_SUB))
                addView(ThemeUi.row(c).apply {
                    gravity = Gravity.CENTER
                    addView(inlineButton(t("playlist.permission.retry")) {
                        (context as? PlaylistHost)?.scanMusic()
                        if (!embedded) dismiss()
                    })
                    addView(inlineButton(t("playlist.permission.settings")) {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:${context.packageName}")))
                    })
                })
            })
        }
        listScroll = ScrollView(c).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            addView(list)
        }
        root.addView(listScroll)
        status = ThemeUi.text(c, t("playlist.instructions"), ThemeUi.TEXT_META, p, role = ThemeUi.ROLE_SUB).apply {
            if (compact) {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        }
        root.addView(status)
        applyFilterVisibility()
        refresh(scrollToPlaying = !embedded)
    }

    private fun applyFilterVisibility() {
        if (!::filterArea.isInitialized) return
        filterArea.visibility = if (filtersExpanded) View.VISIBLE else View.GONE
        if (::filterToggle.isInitialized) {
            val active = filtersExpanded || store.query.isNotBlank()
            filterToggle.text = t("playlist.filter.toggle")
            filterToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(
                null,
                null,
                HeaderIconDrawable(
                    if (filtersExpanded) HeaderGlyph.CHEVRON_UP else HeaderGlyph.CHEVRON_DOWN,
                    if (active) p.accent else p.sub,
                    dp(12),
                    dp(1.6f)
                ),
                null
            )
            filterToggle.compoundDrawablePadding = dp(4)
            filterToggle.setTextColor(if (active) p.accent else p.sub)
        }
    }

    private fun drawInsertionLine(canvas: Canvas) {
        if (dragging < 0 || dragTarget !in rowTops.indices) return
        val gap = when {
            dragTarget < dragging -> rowTops[dragTarget] - dp(3)
            dragTarget > dragging -> rowTops[dragTarget] + rowHeight()
            else -> return
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.accent; strokeWidth = dp(2).toFloat() }
        canvas.drawLine(dp(24).toFloat(), gap, (list.width - dp(8)).toFloat(), gap, paint)
        canvas.drawCircle(dp(24).toFloat(), gap, dp(3).toFloat(), paint)
    }

    private fun refresh(scrollToPlaying: Boolean = true) {
        if (!::list.isInitialized) return
        if (compact) store.playlistIndex = -1
        songs = store.view(source)
        cleanupButton.visibility = if (source.any { it.uri.startsWith("online://") }) View.VISIBLE else View.GONE
        saveButton.visibility = if (store.query.isNotBlank() && songs.isNotEmpty()) View.VISIBLE else View.GONE
        count.text = t("playlist.count").format(
            if (songs.size == source.size) "${source.size}" else "${songs.size} / ${source.size}"
        )
        tabs.removeAllViews()
        if (!compact) {
            tabs.addView(chip(t("playlist.all"), store.playlistIndex == -1) {
                store.playlistIndex = -1
                refresh()
            })
            tabs.addView(chip("♥ ${t("playlist.favorites")}", store.playlistIndex == FAVORITES_INDEX) {
                store.playlistIndex = FAVORITES_INDEX
                refresh()
            })
        }
        if (!compact) {
            store.playlists.forEachIndexed { index, playlist ->
                tabs.addView(chip(playlist.name, store.playlistIndex == index) {
                    store.playlistIndex = index
                    refresh()
                }.apply {
                    setOnLongClickListener {
                        lateinit var sheet: Dialog
                        sheet = ThemeUi.showSheet(context, p, t("playlist.delete.title"),
                            t("playlist.delete.confirm").format(playlist.name)) {
                            addView(sheetButton(t("delete"), ThemeUi.ROLE_ACCENT_FILL) {
                                sheet.dismiss(); store.deletePlaylist(index); refresh()
                            })
                        }
                        sheet.show()
                        true
                    }
                })
            }
        }
        sortButton.contentDescription = "${t("playlist.sort")}: ${t("sort.${store.sort}")}"
        sortButton.text = t("sort.${store.sort}")
        sortButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
            null, null,
            HeaderIconDrawable(HeaderGlyph.CHEVRON_DOWN, p.accent, dp(12), dp(1.6f)),
            null
        )
        sortButton.compoundDrawablePadding = dp(4)
        val groupMode = store.localGroup
        val groupLabel = if (groupMode == "none") t("local.group.none.short") else t("local.group.$groupMode")
        groupButton.text = groupLabel
        groupButton.contentDescription = "${t("local.group.menu.title")}: $groupLabel"
        groupButton.setTextColor(if (groupMode == "none") p.sub else p.accent)
        groupButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
            null, null,
            HeaderIconDrawable(HeaderGlyph.CHEVRON_DOWN, if (groupMode == "none") p.sub else p.accent,
                dp(12), dp(1.6f)),
            null
        )
        groupButton.compoundDrawablePadding = dp(4)
        orderButton.visibility = if (store.sort == "manual") View.GONE else View.VISIBLE
        orderButton.setImageDrawable(HeaderIconDrawable(
            if (store.ascending) HeaderGlyph.ARROW_UP else HeaderGlyph.ARROW_DOWN,
            p.accent,
            dp(16),
            dp(1.7f)
        ))
        orderButton.contentDescription = t(if (store.ascending) "sort.ascending" else "sort.descending")
        rescan.setImageDrawable(HeaderIconDrawable(HeaderGlyph.SCAN, p.accent, dp(16), dp(1.7f)))
        locate.setImageDrawable(HeaderIconDrawable(HeaderGlyph.LOCATE, p.accent, dp(16), dp(1.7f)))
        val localPlaying = (context as? PlaylistHost)?.isLocalMusicPlaying() == true
        locate.alpha = if (localPlaying) 1f else 0.4f
        if (groupMode == "folder" && folderPath.isNotEmpty()) {
            val prefix = folderPath.joinToString("/")
            val exists = songs.any { song ->
                val folder = folderOf(song)
                folder == prefix || folder.startsWith("$prefix/")
            }
            if (!exists) folderPath = emptyList()
        }
        list.removeAllViews()
        rowTops.clear()
        rowViews.clear()
        when (groupMode) {
            "folder" -> renderFolderGroups()
            "artist", "album" -> renderDimensionGroups(groupMode)
            else -> songs.forEachIndexed { index, song ->
                list.addView(row(song, index, index, draggable = true))
            }
        }
        if (scrollToPlaying) scrollToCurrentRow(quiet = true)
        if (songs.isEmpty() && hasAudioPermission()) {
            list.addView(ThemeUi.text(context,
                t(if (store.playlistIndex == FAVORITES_INDEX) "playlist.empty.favorites"
                else if (source.isEmpty()) "playlist.empty.library" else "playlist.empty.filter"),
                if (compact) 11f else 12f, p, role = ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(40), dp(16), dp(40))
            })
        }
        if (songs.isEmpty() && store.query.isNotBlank()) {
            list.addView(ThemeUi.button(context, p, t("playlist.search_online"), ThemeUi.ROLE_CONTROL) {
                searchOnline(store.query.trim())
            })
        }
        applyFilterVisibility()
        onChanged(songs)
    }

    private fun showSortOptions() {
        lateinit var sheet: Dialog
        sheet = ThemeUi.showSheet(context, p, t("playlist.sort")) {
            listOf("name", "artist", "duration", "size", "time", "folder", "manual").forEach { key ->
                addView(sheetButton(t("sort.$key"),
                    if (store.sort == key) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL) {
                    store.setSort(key)
                    sheet.dismiss()
                    refresh()
                })
            }
            if (store.sort == "manual") {
                addView(sheetButton(t(if (reorderMode) "playlist.order.finish" else "playlist.order.organize"),
                    ThemeUi.ROLE_CONTROL) {
                    reorderMode = !reorderMode
                    status.text = t(if (reorderMode) "playlist.order.hint" else "playlist.order.done")
                    sheet.dismiss()
                    refresh()
                })
            }
        }
        sheet.show()
    }

    private fun showGroupOptions() {
        lateinit var sheet: Dialog
        sheet = ThemeUi.showSheet(context, p, t("local.group.menu.title")) {
            listOf("none", "folder", "artist", "album").forEach { key ->
                addView(sheetButton(t("local.group.$key"),
                    if (store.localGroup == key) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL) {
                    store.setLocalGroup(key)
                    folderPath = emptyList()
                    sheet.dismiss()
                    refresh()
                })
            }
        }
        sheet.show()
    }

    private fun folderOf(song: MusicItem): String =
        song.folder.replace('\\', '/').split('/').filter { it.isNotBlank() }.joinToString("/")

    private fun groupCollator() = java.text.Collator.getInstance(java.util.Locale.CHINA)

    /** 歌手 / 专辑：分组标题直接嵌在当前列表里，组内歌曲沿用现有排序。 */
    private fun renderDimensionGroups(mode: String) {
        val unknown = t(if (mode == "artist") "local.group.unknown_artist" else "local.group.unknown_album")
        val grouped = songs.groupBy { song ->
            if (mode == "artist") song.artist.ifBlank { unknown } else song.album.ifBlank { unknown }
        }
        val collator = groupCollator()
        val entries = grouped.entries.sortedWith(compareBy(collator) { it.key })
        val ordered = if (store.ascending) entries else entries.reversed()
        ordered.forEach { (label, items) ->
            list.addView(sectionHeader(label, items.size))
            items.forEachIndexed { index, song ->
                list.addView(row(song, -1, index, draggable = false))
            }
        }
    }

    /** 文件夹：当前层级只展示直接子目录与直属歌曲，点目录继续下钻。 */
    private fun renderFolderGroups() {
        val current = folderPath.joinToString("/")
        if (folderPath.isNotEmpty()) list.addView(folderBackRow())
        val children = linkedSetOf<String>()
        songs.forEach { song ->
            val folder = folderOf(song)
            val rest = when {
                current.isEmpty() -> folder
                folder.startsWith("$current/") -> folder.removePrefix("$current/")
                else -> ""
            }
            if (rest.isNotEmpty()) children.add(rest.substringBefore('/'))
        }
        val collator = groupCollator()
        val ordered = children.sortedWith(collator)
        val folders = if (store.ascending) ordered else ordered.reversed()
        folders.forEach { name ->
            val full = if (current.isEmpty()) name else "$current/$name"
            val count = songs.count { song ->
                val folder = folderOf(song)
                folder == full || folder.startsWith("$full/")
            }
            list.addView(folderHeader(name, count) {
                folderPath = folderPath + name
                refresh(scrollToPlaying = false)
                listScroll.post { listScroll.scrollTo(0, 0) }
            })
        }
        songs.filter { folderOf(it) == current }.forEachIndexed { index, song ->
            list.addView(row(song, -1, index, draggable = false))
        }
    }

    private fun sectionHeader(label: String, count: Int): View {
        val c = context
        return ThemeUi.row(c).apply {
            setPadding(dp(8), dp(5), dp(6), dp(5))
            background = ThemeUi.bgDrawable(c, p.control, 8f)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = gap(3)
                bottomMargin = gap(3)
            }
            addView(ThemeUi.text(c, label, if (compact) 12f else 13f, p, bold = true).apply {
                ThemeUi.hideOverflow(this)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ThemeUi.text(c, t("local.group.song_count").format(count),
                ThemeUi.TEXT_CAPTION, p, role = ThemeUi.ROLE_SUB))
        }
    }

    private fun folderHeader(label: String, count: Int, action: () -> Unit): View {
        val c = context
        return ThemeUi.row(c).apply {
            setPadding(dp(8), dp(5), dp(6), dp(5))
            background = ThemeUi.bgDrawable(c, p.control, 8f)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = gap(3)
                bottomMargin = gap(3)
            }
            contentDescription = "$label, ${t("local.group.song_count").format(count)}"
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            ThemeUi.pressFeedback(this)
            addView(ThemeUi.text(c, label, if (compact) 12f else 13f, p, bold = true).apply {
                ThemeUi.hideOverflow(this)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ThemeUi.text(c, t("local.group.song_count").format(count),
                ThemeUi.TEXT_CAPTION, p, role = ThemeUi.ROLE_SUB))
            addView(ThemeUi.text(c, "›", 17f, p, role = ThemeUi.ROLE_FAINT).apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), 0, 0, 0)
            })
        }
    }

    private fun folderBackRow(): View {
        val c = context
        return ThemeUi.row(c).apply {
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = ThemeUi.bgDrawable(c, p.surfaceAlt, 8f)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = gap(2)
                bottomMargin = gap(3)
            }
            setOnClickListener {
                folderPath = folderPath.dropLast(1)
                refresh(scrollToPlaying = false)
            }
            ThemeUi.pressFeedback(this)
            addView(ThemeUi.text(c, "↑ ${t("local.group.back")}", ThemeUi.TEXT_META, p,
                role = ThemeUi.ROLE_ACCENT))
            addView(ThemeUi.text(c, folderPath.joinToString(" / "), ThemeUi.TEXT_CAPTION, p,
                role = ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, 0, 0)
                ThemeUi.hideOverflow(this)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun scrollToCurrentRow(quiet: Boolean = false, revealFolder: Boolean = false) {
        var target = rowViews[currentId]
        if (target == null && revealFolder && store.localGroup == "folder") {
            val song = source.firstOrNull { it.id == currentId }
            if (song != null) {
                val path = folderOf(song).split('/').filter { it.isNotBlank() }
                if (path != folderPath) {
                    folderPath = path
                    refresh(scrollToPlaying = false)
                    scrollToCurrentRow(quiet = quiet, revealFolder = false)
                    return
                }
            }
        }
        if (target == null) {
            if (!quiet) Toast.makeText(context, t("playlist.locate.missing"), Toast.LENGTH_SHORT).show()
            return
        }
        val rowView = target
        listScroll.post {
            val center = rowView.top + rowView.height / 2
            listScroll.smoothScrollTo(0, (center - listScroll.height / 2).coerceAtLeast(0))
        }
    }

    private fun locateButton(): ImageView =
        iconButton(HeaderGlyph.LOCATE, t("playlist.locate")) {
            if ((context as? PlaylistHost)?.isLocalMusicPlaying() == true) scrollToCurrentRow(revealFolder = true)
            else Toast.makeText(context, t("playlist.locate.local"), Toast.LENGTH_SHORT).show()
        }

    private fun row(song: MusicItem, index: Int, zebraIndex: Int = index, draggable: Boolean = true): View {
        val c = context
        val active = song.id == currentId
        val height = ThemeUi.controlHeight(c)
        val row = ThemeUi.row(c).apply {
            setPadding(dp(if (draggable) 2 else 8), 0, 0, 0)
            background = ThemeUi.alternatingRowBackground(this, p, zebraIndex, active)
            layoutParams = LinearLayout.LayoutParams(-1, height).apply { bottomMargin = gap(2) }
            isSelected = active
        }
        rowViews[song.id] = row
        if (draggable) {
            row.addView(ThemeUi.text(c, "☰", ThemeUi.TEXT_META, p, role = ThemeUi.ROLE_FAINT).apply {
                tag = "dragHandle"
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(if (compact) 22 else 30), height)
            })
        }
        row.addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, height, 1f)
            // 列表中去掉 .mp3 / .flac 等扩展名，保持标题干净；原始 song.name 仍用于播放与检索。
            val displayName = Lyrics.displayTitleWithArtist(song.name, song.artist)
            addView(ThemeUi.text(c, (if (active) "▶ " else "") + displayName,
                ThemeUi.TEXT_BODY, p,
                bold = active, role = if (active) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_TEXT).apply {
                ThemeUi.hideOverflow(this)
            })
            addView(ThemeUi.row(c).apply {
                if (song.album == "B站音频" || song.uri.startsWith("file://") && song.uri.contains("/files/bili/")) {
                    addView(ThemeUi.text(c, t("playlist.bili.badge"), if (compact) 8f else 9f, p,
                        role = ThemeUi.ROLE_ACCENT).apply {
                        background = ThemeUi.bgDrawable(c, p.control, 4f)
                        setPadding(dp(4), 0, dp(4), 0)
                        contentDescription = t("playlist.bili.audio")
                    }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(4) })
                }
                val folder = song.folder.trimEnd('/').substringAfterLast('/').ifBlank {
                    Uri.parse(song.uri).path?.let { java.io.File(it).parentFile?.name }.orEmpty()
                }.ifBlank { t("metadata.unknown_album") }
                addView(ThemeUi.text(c,
                    listOfNotNull(AppLanguage.artist(c, song.artist), folder, clock(song.duration),
                        song.estimatedKbps(), fileSize(song.size)).joinToString(" · "),
                    ThemeUi.TEXT_CAPTION, p, role = ThemeUi.ROLE_SUB).apply {
                    ThemeUi.hideOverflow(this)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            })
        })
        row.addView(ImageButton(c).apply {
            val favorite = store.isFavorite(song.id)
            background = null
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setImageDrawable(HeartDrawable(favorite, if (favorite) 0xffff5c7a.toInt() else p.controlText))
            contentDescription = t(if (favorite) "ui.favorite.remove" else "ui.favorite.add")
            layoutParams = LinearLayout.LayoutParams(dp(if (compact) 36 else 44), height)
            setOnClickListener { store.toggleFavorite(song.id); refresh(scrollToPlaying = false) }
        })
        row.addView(ThemeUi.text(c, "⋯", 16f, p, role = ThemeUi.ROLE_ACCENT).apply {
            contentDescription = "${song.name}, ${t("playlist.more")}"
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(if (compact) 34 else 48), height)
            setOnClickListener { showRowActions(song) }
        })
        row.setOnClickListener {
            if (dragging < 0 && (!reorderMode || !draggable)) play(song)
        }
        ThemeUi.pressFeedback(row)
        if (draggable) {
            row.findViewWithTag<TextView>("dragHandle")?.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        beginDrag(index, row, event.rawY)
                        view.parent.requestDisallowInterceptTouchEvent(true)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> { moveDrag(event.rawY); true }
                    MotionEvent.ACTION_UP -> { finishDrag(cancel = false); true }
                    MotionEvent.ACTION_CANCEL -> { finishDrag(cancel = true); true }
                    else -> dragging >= 0
                }
            }
        }
        return row
    }

    private fun play(song: MusicItem) {
        if (dismissing) return
        onPlay(song)
        if (!embedded) dismissAnimated(70L)
    }

    private fun searchOnline(query: String, mvOnly: Boolean = false) {
        if (!embedded) dismiss()
        onSearchOnline(query, mvOnly)
    }

    private fun showRowActions(song: MusicItem) {
        lateinit var sheet: Dialog
        val displayName = song.name.replace(Regex("\\.[A-Za-z0-9]{1,8}$"), "")
        sheet = ThemeUi.showSheet(context, p, displayName.take(28),
            "${AppLanguage.artist(context, song.artist)} · ${AppLanguage.album(context, song.album)}") {
            fun action(label: String, role: String = ThemeUi.ROLE_CONTROL, run: () -> Unit) =
                Triple(label, role, { sheet.dismiss(); run() })
            fun section(title: String) {
                addView(ThemeUi.text(context, title, 11f, p, bold = true, role = ThemeUi.ROLE_SUB).apply {
                    setPadding(0, dp(10), 0, dp(2))
                })
            }
            fun grid(actions: List<Triple<String, String, () -> Unit>>) {
                actions.chunked(2).forEach { chunk ->
                    addView(ThemeUi.row(context).apply {
                        chunk.forEachIndexed { index, (label, role, run) ->
                            addView(ThemeUi.button(context, p, label, role) { run() },
                                LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                                    topMargin = dp(5)
                                    if (index > 0) leftMargin = dp(6)
                                })
                        }
                        if (chunk.size == 1) addView(View(context),
                            LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                                topMargin = dp(5); leftMargin = dp(6)
                            })
                    })
                }
            }
            val online = j5i.spatial8d.provider.ProviderTrackRef.isOnline(song)
            if (store.playlistIndex >= 0) {
                section(t("playlist.actions.playback"))
                grid(listOf(action(t("remove")) { confirmRemove(song) }))
            }
            if (!online) {
                section(t("playlist.actions.search"))
                val searchActions = buildList {
                    add(action(t("playlist.search_same_online")) { searchOnline(displayName) })
                    if (song.artist.isNotBlank()) add(action(t("playlist.search_same_artist")) { searchOnline(song.artist) })
                    if (song.album.isNotBlank()) add(action(t("playlist.search_same_album")) { searchOnline(song.album) })
                    add(action(t("playlist.search_same_mv")) { searchOnline(displayName, mvOnly = true) })
                }
                grid(searchActions)
            }
            section(t("playlist.actions.manage"))
            if (online) {
                grid(listOf(action(t("playlist.remove.library")) {
                    store.removePermanently(song); syncLibrary()
                }))
            } else {
                grid(listOf(
                    action(t("export.share")) { showShareOptions(song) },
                    action(t("playlist.rename")) { rename(song) },
                    action(t("metadata.edit")) { (context as? PlaylistMetadataHost)?.editMetadata(song) },
                    action(t("delete")) { confirmDelete(song) }
                ))
            }
        }
        sheet.show()
    }

    private fun showShareOptions(song: MusicItem) {
        lateinit var sheet: Dialog
        sheet = ThemeUi.showSheet(context, p, t("share.choose.title")) {
            addView(sheetButton(t("share.system"), ThemeUi.ROLE_CONTROL) {
                sheet.dismiss()
                (context as? PlaylistLibraryHost)?.shareLibrarySource(song)
            })
            addView(sheetButton(t("share.app_channel"), ThemeUi.ROLE_ACCENT_FILL) {
                sheet.dismiss()
                (context as? PlaylistLibraryHost)?.transferLibrarySource(song)
            })
        }
        sheet.show()
    }

    private fun rename(song: MusicItem) {
        val extension = song.name.substringAfterLast('.', "").takeIf { song.name.contains('.') && it.isNotBlank() }
        val input = ThemeUi.input(context, p, t("playlist.rename")).apply {
            setText(if (extension != null) song.name.dropLast(extension.length + 1) else song.name)
            selectAll()
        }
        lateinit var sheet: Dialog
        sheet = ThemeUi.showSheet(context, p, t("playlist.rename")) {
            addView(input)
            addView(sheetButton(t("save"), ThemeUi.ROLE_ACCENT_FILL) {
                val name = input.text.toString().trim()
                if (name.isBlank() || name == "." || name == ".." || name.any { it in "/\\\u0000" }) {
                    Toast.makeText(context, t("playlist.rename.invalid"), Toast.LENGTH_SHORT).show()
                } else {
                    val fullName = if (extension != null && !name.endsWith(".$extension", true)) "$name.$extension" else name
                    (context as? PlaylistLibraryHost)?.renameLibrarySource(song, fullName) { renamed ->
                        if (renamed != null) { sheet.dismiss(); syncLibrary() }
                        else Toast.makeText(context, t("playlist.rename.failed"), Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
        sheet.show()
    }

    private fun confirmRemove(song: MusicItem) {
        lateinit var sheet: Dialog
        sheet = ThemeUi.showSheet(context, p, t("remove"),
            t("playlist.remove.confirm").format(song.name)) {
            addView(sheetButton(t("remove"), ThemeUi.ROLE_ACCENT_FILL) {
                sheet.dismiss()
                store.removeFromCurrentPlaylist(song)
                status.text = t("playlist.remove.done")
                refresh()
            })
        }
        sheet.show()
    }

    private fun confirmDelete(song: MusicItem) {
        lateinit var sheet: Dialog
        sheet = ThemeUi.showSheet(context, p, t("delete"),
            t("playlist.file.delete.confirm").format(song.name)) {
            addView(sheetButton(t("delete"), ThemeUi.ROLE_ACCENT_FILL) {
                sheet.dismiss(); requestDelete(song)
            })
        }
        sheet.show()
    }

    /** 删除原文件后永久移出所有列表；需要系统授权时只由 Activity 拉起系统确认。 */
    private fun requestDelete(song: MusicItem) {
        (context as? PlaylistLibraryHost)?.let { host ->
            host.deleteLibrarySource(song) { deleted ->
                if (deleted) {
                    store.removePermanently(song)
                    status.text = t("playlist.file.deleted")
                    syncLibrary()
                } else status.text = t("playlist.file.cancelled")
            }
            return
        }
        val uri = Uri.parse(song.uri)
        val deleted = if (uri.scheme == "file" || song.uri.startsWith("file://"))
            runCatching { java.io.File(song.uri.removePrefix("file://")).delete() }.getOrDefault(false)
        else false
        if (deleted) {
            store.removePermanently(song)
            status.text = t("playlist.file.deleted")
            syncLibrary()
        } else status.text = t("playlist.file.not_deleted")
    }

    private fun syncLibrary() {
        source = store.cached()
        (context as? PlaylistLibraryHost)?.onLibraryChanged(source)
        refresh()
    }

    private fun sheetButton(label: String, role: String, action: () -> Unit) =
        ThemeUi.button(context, p, label, role) { action() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42))
                .apply { topMargin = dp(8) }
        }

    private fun beginDrag(index: Int, row: View, rawY: Float) {
        if (dragging >= 0 || store.localGroup != "none" || index !in songs.indices) return
        // 以用户当前看见的顺序为基准，不套用可能已过期的手动缓存。
        store.adoptManualOrder(songs.map { it.id })
        store.commitManualOrder()
        reorderMode = true
        dragging = index
        dragTarget = index
        dragView = row
        dragOriginTop = row.top.toFloat()
        dragOffsetY = rawY - listLocationOnScreen()[1] + listScroll.scrollY - dragOriginTop
        lastDragRawY = rawY
        rowTops.clear()
        for (i in 0 until list.childCount) rowTops.add(list.getChildAt(i).top.toFloat())
        row.elevation = dp(8).toFloat()
        row.alpha = 0.96f
        list.invalidate()
        listScroll.postOnAnimation(autoScroll)
        status.text = t("playlist.dragging")
    }

    private fun moveDrag(rawY: Float) {
        val row = dragView ?: return
        lastDragRawY = rawY
        val desired = rawY - listLocationOnScreen()[1] + listScroll.scrollY - dragOffsetY
        row.translationY = desired - dragOriginTop
        val center = desired + row.height / 2f
        // 只越过相邻行中心才切换目标，消除按原始位置取最近值产生的反向死区。
        val hysteresis = dp(4)
        while (dragTarget < rowTops.lastIndex && center > rowTops[dragTarget + 1] + row.height / 2f + hysteresis) {
            dragTarget++
        }
        while (dragTarget > 0 && center < rowTops[dragTarget - 1] + row.height / 2f - hysteresis) {
            dragTarget--
        }
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child === row) continue
            child.translationY = when {
                dragging < dragTarget && i in (dragging + 1)..dragTarget -> -(row.height + dp(4)).toFloat()
                dragging > dragTarget && i in dragTarget until dragging -> (row.height + dp(4)).toFloat()
                else -> 0f
            }
            child.alpha = if (i == dragTarget) 0.72f else 1f
        }
        status.text = t("playlist.drag.position").format(dragTarget + 1)
        list.invalidate()
    }

    private fun finishDrag(cancel: Boolean) {
        if (dragView == null) return
        if (!cancel && dragTarget != dragging) store.move(dragging, dragTarget, songs)
        store.commitManualOrder()
        dragging = -1
        dragTarget = -1
        dragView = null
        rowTops.clear()
        status.text = t(if (cancel) "playlist.order.cancelled" else "playlist.order.saved")
        refresh()
    }

    private fun resetDrag() {
        if (::listScroll.isInitialized) listScroll.removeCallbacks(autoScroll)
        dragging = -1
        dragTarget = -1
        dragView = null
        rowTops.clear()
        reorderMode = false
    }

    private fun listLocationOnScreen() = IntArray(2).also(listScroll::getLocationOnScreen)

    private fun rowHeight(): Float = (dragView?.layoutParams as? LinearLayout.LayoutParams)?.let {
        (dragView!!.height + it.bottomMargin).toFloat()
    } ?: dp(if (compact) 42 else 58).toFloat()

    private class DropIndicatorList(context: android.content.Context, private val owner: PlaylistDialog) :
        LinearLayout(context) {
        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            owner.drawInsertionLine(canvas)
        }
    }

    private fun toggleSave() {
        saveOpen = !saveOpen
        val index = root.indexOfChild(search)
        if (saveOpen) {
            val row = ThemeUi.row(context).apply { tag = "save" }
            val input = ThemeUi.input(context, p, t("playlist.new"))
            row.addView(input.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f) })
            row.addView(ThemeUi.text(context, t("save"), 12f, p, role = ThemeUi.ROLE_ACCENT).apply {
                setPadding(dp(10), dp(8), dp(4), dp(8))
                setOnClickListener {
                    if (store.addPlaylist(input.text.toString(), store.view(source))) {
                        saveOpen = false; root.removeView(row); refresh()
                    } else {
                        Toast.makeText(context, t("playlist.create.invalid"), Toast.LENGTH_SHORT).show()
                    }
                }
            })
            root.addView(row, index)
        } else {
            root.findViewWithTag<View>("save")?.let(root::removeView)
        }
    }

    private fun actionChip(label: String, action: () -> Unit): Button =
        ThemeUi.button(context, p, label, ThemeUi.ROLE_CONTROL) { action() }.apply {
            textSize = ThemeUi.TEXT_META
            minHeight = ThemeUi.controlHeight(context)
            minimumHeight = minHeight
            setPadding(gap(8), 0, gap(8), 0)
            layoutParams = LinearLayout.LayoutParams(-2, ThemeUi.controlHeight(context)).apply {
                rightMargin = gap(4)
                topMargin = gap(2)
                bottomMargin = gap(2)
            }
        }

    /** 无边框文字按钮，用于列表头部，避免按钮外框额外占用高度。 */
    private fun textAction(label: String, action: () -> Unit): TextView =
        ThemeUi.text(context, label, ThemeUi.TEXT_META, p, role = ThemeUi.ROLE_ACCENT).apply {
            gravity = Gravity.CENTER
            setSingleLine()
            setPadding(gap(6), 0, gap(6), 0)
            includeFontPadding = false
            minHeight = dp(32)
            minWidth = dp(32)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    /**
     * 表头图标按钮：固定 32dp 触摸区域，图标按视觉大小居中绘制，
     * 不再依赖不同字形的字号去对齐。
     */
    private fun iconButton(glyph: HeaderGlyph, description: String, action: () -> Unit): ImageView =
        ImageView(context).apply {
            contentDescription = description
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(HeaderIconDrawable(glyph, p.accent, dp(16), dp(1.7f)))
            setPadding(0, 0, 0, 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun inlineButton(label: String, action: () -> Unit): Button =
        ThemeUi.button(context, p, label, ThemeUi.ROLE_CONTROL) { action() }.apply {
            textSize = ThemeUi.TEXT_META
            layoutParams = LinearLayout.LayoutParams(-2, ThemeUi.controlHeight(context)).apply { leftMargin = gap(6) }
        }

    private fun chip(label: String, selected: Boolean, action: () -> Unit) =
        ThemeUi.button(context, p, label,
            if (selected) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL) { action() }.apply {
            isSelected = selected
            textSize = ThemeUi.TEXT_META
            setPadding(gap(6), 0, gap(6), 0)
            layoutParams = LinearLayout.LayoutParams(-2, ThemeUi.controlHeight(context)).apply {
                leftMargin = gap(4)
                topMargin = gap(2)
                bottomMargin = gap(2)
            }
        }

    private fun dp(value: Int) = ThemeUi.dp(context, value.toFloat())
    private fun dp(value: Float): Float = ThemeUi.dp(context, value).toFloat()
    private fun gap(value: Int) = ThemeUi.space(context, value.toFloat())

    private fun hasAudioPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO
        else android.Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun clock(ms: Long) = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

    private fun fileSize(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
        bytes >= 1_000L -> "%.1f KB".format(bytes / 1_000.0)
        else -> "$bytes B"
    }
}

/** 表头自绘图标类型，统一用线段绘制以保证视觉尺寸一致。 */
private enum class HeaderGlyph { SCAN, LOCATE, ARROW_UP, ARROW_DOWN, CHEVRON_UP, CHEVRON_DOWN }

/**
 * 按控件边界居中的线段图标。绘制区域只由 sizePx 决定，与字号、字体无关。
 */
private class HeaderIconDrawable(
    private val glyph: HeaderGlyph,
    private val color: Int,
    private val sizePx: Int,
    private val strokePx: Float
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

    override fun draw(canvas: Canvas) {
        val side = minOf(bounds.width(), bounds.height()).toFloat()
        if (side <= 0f) return
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val u = side / 2f * 0.78f
        paint.color = color
        paint.strokeWidth = strokePx
        when (glyph) {
            HeaderGlyph.SCAN -> drawScan(canvas, cx, cy, u)
            HeaderGlyph.LOCATE -> drawLocate(canvas, cx, cy, u)
            HeaderGlyph.ARROW_UP -> drawArrow(canvas, cx, cy, u, up = true)
            HeaderGlyph.ARROW_DOWN -> drawArrow(canvas, cx, cy, u, up = false)
            HeaderGlyph.CHEVRON_UP -> drawChevron(canvas, cx, cy, u, up = true)
            HeaderGlyph.CHEVRON_DOWN -> drawChevron(canvas, cx, cy, u, up = false)
        }
    }

    private fun drawScan(canvas: Canvas, cx: Float, cy: Float, u: Float) {
        val r = u * 0.82f
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        val start = 55f
        val sweep = 270f
        canvas.drawArc(rect, start, sweep, false, paint)
        val end = Math.toRadians((start + sweep).toDouble())
        val tipX = cx + r * Math.cos(end).toFloat()
        val tipY = cy + r * Math.sin(end).toFloat()
        // 顺时针扫掠时，终点切线方向为 (-sin, cos)。
        arrowHead(canvas, tipX, tipY, -Math.sin(end).toFloat(), Math.cos(end).toFloat(), u * 0.46f)
    }

    private fun drawLocate(canvas: Canvas, cx: Float, cy: Float, u: Float) {
        val r = u * 0.56f
        canvas.drawCircle(cx, cy, r, paint)
        val inner = r + u * 0.16f
        canvas.drawLine(cx, cy - inner, cx, cy - u, paint)
        canvas.drawLine(cx, cy + inner, cx, cy + u, paint)
        canvas.drawLine(cx - inner, cy, cx - u, cy, paint)
        canvas.drawLine(cx + inner, cy, cx + u, cy, paint)
    }

    private fun drawArrow(canvas: Canvas, cx: Float, cy: Float, u: Float, up: Boolean) {
        val tipY = if (up) cy - u else cy + u
        val tailY = if (up) cy + u else cy - u
        val headY = if (up) cy - u * 0.36f else cy + u * 0.36f
        canvas.drawLine(cx, tipY, cx, tailY, paint)
        canvas.drawLine(cx, tipY, cx - u * 0.5f, headY, paint)
        canvas.drawLine(cx, tipY, cx + u * 0.5f, headY, paint)
    }

    private fun drawChevron(canvas: Canvas, cx: Float, cy: Float, u: Float, up: Boolean) {
        val edgeY = if (up) cy + u * 0.32f else cy - u * 0.32f
        val tipY = if (up) cy - u * 0.34f else cy + u * 0.34f
        canvas.drawLine(cx - u * 0.66f, edgeY, cx, tipY, paint)
        canvas.drawLine(cx, tipY, cx + u * 0.66f, edgeY, paint)
    }

    private fun arrowHead(canvas: Canvas, tipX: Float, tipY: Float, dirX: Float, dirY: Float, length: Float) {
        val base = Math.toDegrees(Math.atan2(dirY.toDouble(), dirX.toDouble()))
        for (offset in intArrayOf(-34, 34)) {
            val angle = Math.toRadians(base + 180.0 + offset)
            canvas.drawLine(
                tipX, tipY,
                tipX + length * Math.cos(angle).toFloat(),
                tipY + length * Math.sin(angle).toFloat(),
                paint
            )
        }
    }
}

interface PlaylistHost {
    fun songs(): List<MusicItem>
    fun scanMusic()
    fun addAudio()
    fun isLocalMusicPlaying(): Boolean = false
    fun isMicRecording(): Boolean = false
    fun toggleMicRecording() {}
    fun pruneOnlineReferences() {}
}

interface PlaylistMetadataHost { fun editMetadata(item: MusicItem) }

interface PlaylistLibraryHost {
    fun onLibraryChanged(items: List<MusicItem>)
    fun deleteLibrarySource(item: MusicItem, onResult: (Boolean) -> Unit)
    fun renameLibrarySource(item: MusicItem, name: String, onResult: (MusicItem?) -> Unit)
    fun shareLibrarySource(item: MusicItem)
    fun transferLibrarySource(item: MusicItem)
}
