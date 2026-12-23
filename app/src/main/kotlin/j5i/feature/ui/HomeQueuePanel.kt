package j5i.spatial8d.feature.ui

import android.graphics.Color
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.core.RadioStation
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.estimatedKbps
import j5i.spatial8d.feature.playback.load
import j5i.spatial8d.feature.playback.showPlaylist
import j5i.spatial8d.feature.source.importedStations
import j5i.spatial8d.feature.source.openOnlineSearch
import j5i.spatial8d.feature.source.playRadio
import j5i.spatial8d.feature.ui.hasAudioPermission
import j5i.spatial8d.ui.PlaylistDialog
import j5i.spatial8d.ui.ThemeUi

/**
 * 首页歌曲区：播放队列、收藏和本地歌曲三个页签。
 * 本地歌曲直接复用 PlaylistDialog 的完整列表能力，并使用首页字号。
 */
internal class HomeQueuePanel(private val activity: MainActivity) {
    internal val root: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = ThemeUi.surfaceDrawable(activity, activity.palette, ThemeUi.CARD_RADIUS, homeModule = true)
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            setMargins(
                ThemeUi.space(activity, 10f), ThemeUi.space(activity, 8f),
                ThemeUi.space(activity, 10f), 0
            )
        }
        setPadding(
            ThemeUi.space(activity, 6f), ThemeUi.space(activity, 6f),
            ThemeUi.space(activity, 6f), ThemeUi.space(activity, 3f)
        )
        tag = "card"
    }

    private var tab = 0
    private var lastSignature = ""
    private var currentRow: View? = null
    private var lastCenteredId: Long? = null
    private var lastCenteredStation = ""
    private var visibleSongs: List<MusicItem> = emptyList()
    private val tabHost = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        background = ThemeUi.bgDrawable(activity, activity.palette.control, 10f)
        setPadding(
            ThemeUi.space(activity, 3f), ThemeUi.space(activity, 3f),
            ThemeUi.space(activity, 3f), ThemeUi.space(activity, 3f)
        )
    }
    private val tabLabels = listOf(
        activity.t("home.queue"),
        activity.t("playlist.favorites"),
        activity.t("playlist.local")
    )
    private val tabViews = tabLabels.mapIndexed { index, label ->
        TextView(activity).apply {
            text = label
            textSize = ThemeUi.TEXT_META
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { select(index) }
            layoutParams = LinearLayout.LayoutParams(0, ThemeUi.controlHeight(activity, 26f), 1f).apply {
                if (index > 0) leftMargin = ThemeUi.space(activity, 3f)
            }
        }
    }
    private val listScroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = ThemeUi.space(activity, 5f)
        }
        clipToPadding = false
        addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) post { centerCurrent() }
        }
    }
    private val listBody = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val localHost = FrameLayout(activity).apply {
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = ThemeUi.space(activity, 5f)
        }
        visibility = View.GONE
    }
    private val localSongs = PlaylistDialog(
        activity,
        activity.musicStore,
        activity.dark,
        activity.currentItem?.id ?: -1L,
        onPlay = { item -> playLocal(item) },
        onChanged = {},
        source = activity.songs,
        onSearchOnline = { query, mvOnly -> activity.openOnlineSearch(query, mvOnly) },
        embedded = true
    )

    init {
        tabViews.forEach { tabHost.addView(it) }
        root.addView(tabHost)
        listScroll.addView(listBody, LinearLayout.LayoutParams(-1, -2))
        root.addView(listScroll)
        localHost.addView(localSongs.content(), FrameLayout.LayoutParams(-1, -1))
        root.addView(localHost)
        select(0)
    }

    private fun select(index: Int) {
        tab = index
        lastSignature = ""
        lastCenteredId = null
        lastCenteredStation = ""
        tabViews.forEachIndexed { i, view ->
            view.background = if (i == tab) {
                ThemeUi.bgDrawable(activity, activity.palette.accent, 8f)
            } else null
            view.setTextColor(if (i == tab) activity.palette.darkInk else activity.palette.sub)
            view.typeface = if (i == tab) android.graphics.Typeface.DEFAULT_BOLD
                else android.graphics.Typeface.DEFAULT
            view.contentDescription = tabLabels[i]
        }
        val local = tab == 2
        listScroll.visibility = if (local) View.GONE else View.VISIBLE
        localHost.visibility = if (local) View.VISIBLE else View.GONE
        refresh()
        if (local) localSongs.scrollToCurrent(quiet = true)
    }

    fun scrollToTop() {
        if (tab == 2) {
            localSongs.scrollToCurrent(quiet = true)
            return
        }
        scrollToCurrent()
    }

    fun scrollToCurrent() {
        if (tab == 2) {
            localSongs.scrollToCurrent(quiet = true)
            return
        }
        listBody.post { centerCurrent() }
    }

    private fun centerCurrent() {
        val row = currentRow ?: return
        if (row.height <= 0 || listScroll.height <= 0) {
            listBody.post { centerCurrent() }
            return
        }
        val target = row.top + row.height / 2 - listScroll.height / 2
        listScroll.scrollTo(0, target.coerceIn(0, maxOf(0, listBody.height - listScroll.height)))
    }

    fun refresh() {
        if (tab == 0 && activity.isLive) {
            refreshStationQueue()
            return
        }
        val sourceSongs = when (tab) {
            0 -> activity.currentQueue.ifEmpty { activity.queue }
            1 -> activity.songs.filter { activity.musicStore.isFavorite(it.id) }
            else -> activity.songs
        }
        visibleSongs = sourceSongs
        val signature = buildString {
            append(tab).append('|').append(activity.palette.hashCode()).append('|')
            append(activity.currentItem?.id).append('|')
            sourceSongs.forEach {
                append(it.id).append(':').append(it.name).append(':').append(it.artist)
                    .append(':').append(it.size).append(':').append(it.duration).append(';')
            }
        }
        if (signature == lastSignature) return
        lastSignature = signature
        if (tab == 2) {
            localSongs.updateLibrary(activity.songs, activity.currentItem?.id ?: -1L, activity.dark)
            return
        }
        listBody.removeAllViews()
        currentRow = null
        if (sourceSongs.isEmpty()) {
            val noPermission = !activity.hasAudioPermission()
            listBody.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(
                    ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 24f),
                    ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 24f)
                )
                addView(ThemeUi.text(activity,
                    activity.t(if (noPermission) "playlist.permission" else "playlist.empty.library"),
                    11f, activity.palette, bold = noPermission, role = ThemeUi.ROLE_SUB).apply {
                    gravity = Gravity.CENTER
                })
                if (noPermission) {
                    addView(ThemeUi.text(activity, activity.t("playlist.permission.hint"),
                        10f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, ThemeUi.dp(activity, 6f), 0, 0)
                    })
                    addView(ThemeUi.row(activity, Gravity.CENTER).apply {
                        addView(ThemeUi.button(activity, activity.palette,
                            activity.t("playlist.permission.retry"), ThemeUi.ROLE_ACCENT, 36f).apply {
                            setOnClickListener { activity.scanMusic() }
                        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ThemeUi.dp(activity, 8f) })
                        addView(ThemeUi.button(activity, activity.palette,
                            activity.t("playlist.permission.settings"), ThemeUi.ROLE_CONTROL, 36f).apply {
                            setOnClickListener {
                                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${activity.packageName}")))
                            }
                        }, LinearLayout.LayoutParams(-2, -2).apply {
                            topMargin = ThemeUi.dp(activity, 8f)
                            leftMargin = ThemeUi.dp(activity, 6f)
                        })
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2))
            return
        }
        sourceSongs.forEachIndexed { index, item ->
            val view = row(item, index)
            if (activity.currentItem?.id == item.id) currentRow = view
            listBody.addView(view)
        }
        val currentId = activity.currentItem?.id
        if (currentId != null && currentId != lastCenteredId) {
            lastCenteredId = currentId
            scrollToCurrent()
        }
    }

    private fun playLocal(item: MusicItem) {
        activity.onlinePlayingUri = null
        if (activity.onlineQueue.none { it.id == item.id }) {
            val visible = localSongs.currentSongs()
            if (visible.isNotEmpty()) {
                activity.pendingQueue = visible
                activity.queue = visible
                activity.currentQueue = visible
            }
        }
        activity.load(item)
    }

    /** FM 直播时把“播放队列”替换为电台列表；只有一个电台时仅展示当前播放的那一条。 */
    private fun refreshStationQueue() {
        val allStations = activity.importedStations()
        val stations = if (allStations.size <= 1)
            allStations.filter { it.id == activity.currentStationId }.ifEmpty { allStations.take(1) }
        else allStations
        val signature = buildString {
            append("live|").append(activity.palette.hashCode()).append('|')
            append(activity.currentStationId).append('|').append(allStations.size).append('|')
            stations.forEach { append(it.id).append(':').append(it.name).append(';') }
        }
        if (signature == lastSignature) return
        lastSignature = signature
        listBody.removeAllViews()
        currentRow = null
        if (stations.isEmpty()) {
            listBody.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(
                    ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 24f),
                    ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 24f)
                )
                addView(ThemeUi.text(activity, activity.t("source.radio.empty"),
                    11f, activity.palette, bold = true, role = ThemeUi.ROLE_SUB).apply {
                    gravity = Gravity.CENTER
                })
            }, LinearLayout.LayoutParams(-1, -2))
            return
        }
        stations.forEachIndexed { index, station ->
            val view = stationRow(station, index)
            if (station.id == activity.currentStationId) currentRow = view
            listBody.addView(view)
        }
        val currentId = activity.currentStationId
        if (currentId.isNotBlank() && currentId != lastCenteredStation) {
            lastCenteredStation = currentId
            scrollToCurrent()
        }
    }

    private fun stationRow(station: RadioStation, index: Int): View = LinearLayout(activity).apply {
        val current = station.id == activity.currentStationId
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ThemeUi.space(activity, 4f), 0, ThemeUi.space(activity, 4f), 0)
        background = if (current) {
            ThemeUi.bgDrawable(activity, softAccentRow(activity, 34), 8f)
        } else if (index % 2 == 1) {
            ThemeUi.bgDrawable(activity, Color.argb(14,
                Color.red(activity.palette.text), Color.green(activity.palette.text),
                Color.blue(activity.palette.text)), 8f)
        } else null
        layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(activity))
        addView(TextView(activity).apply {
            text = if (current) "▶" else String.format(java.util.Locale.US, "%02d", index + 1)
            textSize = 9f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(if (current) activity.palette.accent else activity.palette.faint)
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(activity, 22f), -2)
        })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ThemeUi.text(activity, station.name, ThemeUi.TEXT_BODY, activity.palette,
                bold = current, role = if (current) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_TEXT).apply {
                ThemeUi.hideOverflow(this)
            })
            val subtitle = listOf(station.region, station.city, station.type, station.note)
                .filter { it.isNotBlank() }.distinct().joinToString(" · ")
            addView(ThemeUi.text(activity, subtitle, ThemeUi.TEXT_CAPTION, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                ThemeUi.hideOverflow(this)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = ThemeUi.space(activity, 2f)
            rightMargin = ThemeUi.space(activity, 6f)
        })
        addView(ThemeUi.text(activity,
            if (current) "● LIVE" else activity.t("source.radio.streams").format(station.sources.size),
            9f, activity.palette,
            role = if (current) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_FAINT).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
        })
        setOnClickListener { if (!current) activity.playRadio(station) }
        ThemeUi.pressFeedback(this)
        isClickable = true
    }

    private fun row(item: MusicItem, index: Int): View = LinearLayout(activity).apply {
        val current = activity.currentItem?.id == item.id
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ThemeUi.space(activity, 4f), 0, ThemeUi.space(activity, 4f), 0)
        background = if (current) {
            ThemeUi.bgDrawable(activity, softAccentRow(activity, 34), 8f)
        } else if (index % 2 == 1) {
            ThemeUi.bgDrawable(activity, Color.argb(14,
                Color.red(activity.palette.text), Color.green(activity.palette.text),
                Color.blue(activity.palette.text)), 8f)
        } else null
        layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(activity))
        addView(TextView(activity).apply {
            text = if (current) "▶" else String.format(java.util.Locale.US, "%02d", index + 1)
            textSize = 9f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(if (current) activity.palette.accent else activity.palette.faint)
            layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(activity, 22f), -2)
        })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ThemeUi.text(activity, j5i.spatial8d.audio.Lyrics.displayTitleWithArtist(item.name, item.artist),
                ThemeUi.TEXT_BODY, activity.palette,
                bold = current, role = if (current) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_TEXT).apply {
                ThemeUi.hideOverflow(this)
            })
            addView(ThemeUi.text(activity, listOfNotNull(item.artist,
                item.estimatedKbps()).joinToString(" · "), ThemeUi.TEXT_CAPTION, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                ThemeUi.hideOverflow(this)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = ThemeUi.space(activity, 2f)
            rightMargin = ThemeUi.space(activity, 6f)
        })
        addView(ThemeUi.text(activity, activity.time(item.duration / 1000.0), 9f,
            activity.palette, role = ThemeUi.ROLE_FAINT).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
        })
        setOnClickListener {
            activity.onlinePlayingUri = null
            if (activity.onlineQueue.none { it.id == item.id }) {
                val visible = visibleSongs.ifEmpty { activity.queue }
                activity.pendingQueue = visible
                activity.queue = visible
                activity.currentQueue = visible
            }
            activity.load(item)
        }
        setOnLongClickListener {
            activity.showPlaylist()
            true
        }
        ThemeUi.pressFeedback(this)
        isClickable = true
    }

    private fun softAccentRow(activity: MainActivity, alpha: Int): Int =
        Color.argb(alpha, Color.red(activity.palette.accent),
            Color.green(activity.palette.accent), Color.blue(activity.palette.accent))
}
