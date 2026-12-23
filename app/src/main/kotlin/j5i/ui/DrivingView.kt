package j5i.spatial8d.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import j5i.spatial8d.R
import j5i.spatial8d.core.RadioStation
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.PlayMode

data class DrivingLibrary(
    val localSongs: List<MusicItem>,
    val favoriteSongs: List<MusicItem>,
    val favoriteStations: List<RadioStation>
)

private enum class DrivingTab { LOCAL, FAVORITES, STATIONS }

/** 驾驶模式全屏页：当前播放、三个内容 Tab、固定图标播控区。 */
class DrivingView(context: Context, private var library: DrivingLibrary) : FrameLayout(context) {
    var onClose: (() -> Unit)? = null
    var onPlayPause: (() -> Unit)? = null
    var onPrevious: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
    var onCycleMode: (() -> Unit)? = null
    var onShowList: (() -> Unit)? = null
    var onShowMore: (() -> Unit)? = null
    var onSeek: ((Double) -> Unit)? = null
    var onSongSelected: ((MusicItem, List<MusicItem>) -> Unit)? = null
    var onStationSelected: ((RadioStation) -> Unit)? = null

    private var palette = ThemeUi.palette(dark = false)
    private val currentTime = ThemeUi.text(context, "0:00", 11f, palette, role = ThemeUi.ROLE_SUB)
    private val durationTime = ThemeUi.text(context, "0:00", 11f, palette, role = ThemeUi.ROLE_SUB)
    private val seek = SeekBar(context).apply {
        max = 1000
        contentDescription = AppLanguage.text(context, "seek.position")
    }
    private val progressHost = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    private val play = iconButton(R.drawable.ic_play, AppLanguage.text(context, "play"), 76, 18, null,
        palette.darkInk).apply {
        setBackgroundResource(R.drawable.mini_player_play_background)
        backgroundTintList = ColorStateList.valueOf(palette.accent)
    }
    private val loopButton = iconButton(R.drawable.ic_mini_loop,
        AppLanguage.text(context, "player.loop"), 44, 10, null, palette.controlText)
    private val tabButtons = linkedMapOf<DrivingTab, TextView>()
    private val listHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scrollView = ScrollView(context).apply {
        isFillViewport = true
        addView(listHost)
    }
    private var currentSongId: Long? = null
    private var currentStationId: String? = null
    private var live = false
    private var lastSelectionKey = ""
    private var selectedTab = DrivingTab.LOCAL
    private var currentRow: View? = null
    private var durationSeconds = 0.0
    private var draggingSeek = false
    private val previousButton = iconButton(R.drawable.ic_prev, AppLanguage.text(context, "previous"), 72, 20) {
        onPrevious?.invoke()
    }
    private val nextButton = iconButton(R.drawable.ic_next, AppLanguage.text(context, "next"), 72, 20) {
        onNext?.invoke()
    }
    private val listButton = iconButton(R.drawable.ic_list, AppLanguage.text(context, "player.song_list"),
        44, 10, ThemeUi.bgDrawable(context, palette.surfaceAlt, 14f)) {
        onShowList?.invoke()
    }
    private val moreButton = iconButton(R.drawable.ic_mini_more, AppLanguage.text(context, "player.more"),
        44, 10, ThemeUi.bgDrawable(context, palette.surfaceAlt, 14f)) {
        onShowMore?.invoke()
    }
    private val closeButton = ThemeUi.button(context, palette, AppLanguage.text(context, "driving.close"),
        ThemeUi.ROLE_SURFACE_ALT, minHeightDp = 44f).apply {
        textSize = 15f
        setOnClickListener { onClose?.invoke() }
    }
    private val controlPanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = ThemeUi.bgDrawable(context, palette.surface, ThemeUi.SHEET_RADIUS)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    init {
        setBackgroundColor(palette.background)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        addView(content, LayoutParams(-1, -1))

        content.addView(ThemeUi.row(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            listOf(
                DrivingTab.LOCAL to "playlist.local",
                DrivingTab.FAVORITES to "driving.favorites",
                DrivingTab.STATIONS to "driving.favorite_fm"
            ).forEachIndexed { index, (tab, labelKey) ->
                val button = ThemeUi.button(context, palette, AppLanguage.text(context, labelKey),
                    ThemeUi.ROLE_SURFACE_ALT, minHeightDp = 48f).apply {
                    textSize = 16f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(4), 0, dp(4), 0)
                    setOnClickListener {
                        selectedTab = tab
                        renderTabs()
                        renderList()
                    }
                }
                tabButtons[tab] = button
                addView(button, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    if (index > 0) leftMargin = dp(8)
                })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
            bottomMargin = dp(4)
        })

        content.addView(scrollView, LinearLayout.LayoutParams(-1, 0, 1f))

        content.addView(controlPanel.apply {
            addView(ThemeUi.row(context).apply {
                gravity = Gravity.CENTER
                addView(previousButton, LinearLayout.LayoutParams(dp(72), dp(72)))
                addView(play.apply {
                    contentDescription = AppLanguage.text(context, "play")
                    setOnClickListener { onPlayPause?.invoke() }
                }, LinearLayout.LayoutParams(dp(76), dp(76)).apply {
                    leftMargin = dp(24)
                    rightMargin = dp(24)
                })
                addView(nextButton, LinearLayout.LayoutParams(dp(72), dp(72)))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(progressHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            addView(ThemeUi.row(context).apply {
                gravity = Gravity.CENTER
                loopButton.background = ThemeUi.bgDrawable(context, palette.surfaceAlt, 14f)
                loopButton.setOnClickListener { onCycleMode?.invoke() }
                addView(loopButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(6) })
                addView(listButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    leftMargin = dp(6)
                    rightMargin = dp(6)
                })
                addView(moreButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(6) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(closeButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(6) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) currentTime.text = time(durationSeconds * progress / 1000.0)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                draggingSeek = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                draggingSeek = false
                val target = durationSeconds * bar.progress / 1000.0
                currentTime.text = time(target)
                onSeek?.invoke(target)
            }
        })
        ThemeUi.configurePlaybackSeekBar(seek, palette)
        progressHost.addView(currentTime, LinearLayout.LayoutParams(-2, dp(28)).apply {
            gravity = Gravity.CENTER_VERTICAL
        })
        progressHost.addView(seek, LinearLayout.LayoutParams(0, dp(28), 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        progressHost.addView(durationTime, LinearLayout.LayoutParams(-2, dp(28)).apply {
            gravity = Gravity.CENTER_VERTICAL
        })

        renderTabs()
        renderList()
    }

    fun applyTheme(dark: Boolean) {
        palette = ThemeUi.palette(dark)
        setBackgroundColor(palette.background)
        controlPanel.background = ThemeUi.bgDrawable(context, palette.surface, ThemeUi.SHEET_RADIUS)
        currentTime.setTextColor(palette.sub)
        durationTime.setTextColor(palette.sub)
        ThemeUi.configurePlaybackSeekBar(seek, palette)
        listButton.background = ThemeUi.bgDrawable(context, palette.surfaceAlt, 14f)
        moreButton.background = ThemeUi.bgDrawable(context, palette.surfaceAlt, 14f)
        previousButton.imageTintList = ColorStateList.valueOf(palette.controlText)
        nextButton.imageTintList = ColorStateList.valueOf(palette.controlText)
        listButton.imageTintList = ColorStateList.valueOf(palette.controlText)
        moreButton.imageTintList = ColorStateList.valueOf(palette.controlText)
        ThemeUi.applyTheme(closeButton, palette)
        play.backgroundTintList = ColorStateList.valueOf(palette.accent)
        play.imageTintList = ColorStateList.valueOf(palette.darkInk)
        loopButton.background = ThemeUi.bgDrawable(context, palette.surfaceAlt, 14f)
        renderTabs()
        renderList()
    }

    fun update(item: MusicItem?, stationId: String?, isLive: Boolean,
               playing: Boolean, mode: PlayMode, liveLabel: String,
               positionSeconds: Double, durationSeconds: Double) {
        live = isLive
        currentSongId = if (isLive) null else item?.id
        currentStationId = if (isLive) stationId else null
        this.durationSeconds = durationSeconds.coerceAtLeast(0.0)
        progressHost.visibility = if (isLive) View.GONE else View.VISIBLE
        seek.isEnabled = !isLive && this.durationSeconds > 0.0
        ThemeUi.setPlaybackSeekBarPlaying(seek, playing && !isLive)
        if (!draggingSeek) {
            seek.progress = if (this.durationSeconds > 0.0)
                (positionSeconds / this.durationSeconds * 1000.0).toInt().coerceIn(0, 1000) else 0
            currentTime.text = time(positionSeconds)
            durationTime.text = time(this.durationSeconds)
        }
        play.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        play.contentDescription = AppLanguage.text(context, if (playing) "pause" else "play")
        loopButton.setImageResource(if (isLive) R.drawable.ic_mini_loop else when (mode) {
            PlayMode.LOOP_LIST -> R.drawable.ic_mini_loop
            PlayMode.LOOP_ONE -> R.drawable.ic_mini_loop1
            PlayMode.SHUFFLE -> R.drawable.ic_mini_shuffle
        })
        loopButton.contentDescription = if (isLive) liveLabel else when (mode) {
            PlayMode.LOOP_LIST -> AppLanguage.text(context, "mode.list")
            PlayMode.LOOP_ONE -> AppLanguage.text(context, "mode.one")
            PlayMode.SHUFFLE -> AppLanguage.text(context, "mode.shuffle")
        }
        val key = "$isLive:${currentSongId ?: -1}:${currentStationId.orEmpty()}"
        if (key != lastSelectionKey) {
            lastSelectionKey = key
            selectedTab = when {
                isLive -> DrivingTab.STATIONS
                item != null && library.favoriteSongs.any { it.id == item.id && it.uri == item.uri } -> DrivingTab.FAVORITES
                else -> DrivingTab.LOCAL
            }
            renderTabs()
            renderList()
        }
    }

    fun updateLibrary(next: DrivingLibrary) {
        if (next == library) return
        library = next
        lastSelectionKey = ""
        renderTabs()
        renderList()
    }

    private fun renderTabs() {
        tabButtons.forEach { (tab, button) ->
            val isSelected = tab == selectedTab
            button.background = ThemeUi.bgDrawable(context,
                if (isSelected) palette.accent else palette.surfaceAlt, 12f)
            button.setTextColor(if (isSelected) palette.darkInk else palette.sub)
            button.typeface = if (isSelected) android.graphics.Typeface.DEFAULT_BOLD
            else android.graphics.Typeface.DEFAULT
            button.isSelected = isSelected
        }
    }

    private fun renderList() {
        listHost.removeAllViews()
        currentRow = null
        when (selectedTab) {
            DrivingTab.LOCAL -> renderSongs(library.localSongs)
            DrivingTab.FAVORITES -> renderSongs(library.favoriteSongs)
            DrivingTab.STATIONS -> renderStations(library.favoriteStations)
        }
        if (listHost.childCount == 0) {
            listHost.addView(ThemeUi.text(context, AppLanguage.text(context, "driving.empty"),
                18f, palette, role = ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(36), 0, dp(36))
            }, LinearLayout.LayoutParams(-1, -2))
        } else {
            scrollView.post {
                val row = currentRow ?: return@post
                scrollView.smoothScrollTo(0, (row.top - scrollView.height / 3).coerceAtLeast(0))
            }
        }
    }

    private fun renderSongs(songs: List<MusicItem>) {
        songs.forEachIndexed { index, item ->
            val selected = !live && currentSongId == item.id
            val row = addRow(
                title = item.name.substringBeforeLast('.'),
                meta = "${item.artist} · ${duration(item.duration)}",
                selected = selected,
                alternate = index % 2 == 1,
                trailing = if (selected) "▸" else ""
            ) { onSongSelected?.invoke(item, songs) }
            if (selected) currentRow = row
        }
    }

    private fun renderStations(stations: List<RadioStation>) {
        stations.forEachIndexed { index, station ->
            val selected = live && currentStationId == station.id
            val row = addRow(
                title = station.name,
                meta = listOf(station.region, station.city, station.type).filter { it.isNotBlank() }.joinToString(" · "),
                selected = selected,
                alternate = index % 2 == 1,
                trailing = if (selected) "LIVE" else ""
            ) { onStationSelected?.invoke(station) }
            if (selected) currentRow = row
        }
    }

    private fun addRow(title: String, meta: String, selected: Boolean, alternate: Boolean,
                       trailing: String, action: () -> Unit): View {
        val row = ThemeUi.row(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = if (selected) ThemeUi.bgDrawable(context, palette.control, 12f)
            else ThemeUi.bgDrawable(context, if (alternate) palette.surfaceAlt else palette.surface, 12f)
            isFocusable = true
            isClickable = true
            setOnClickListener { action() }
        }
        val textHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(ThemeUi.text(context, title, 18f, palette, bold = selected,
                role = if (selected) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_TEXT).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (meta.isNotBlank()) addView(ThemeUi.text(context, meta, 14f, palette,
                role = ThemeUi.ROLE_SUB).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        row.addView(textHost, LinearLayout.LayoutParams(0, -2, 1f))
        if (trailing.isNotBlank()) {
            row.addView(ThemeUi.text(context, trailing, 14f, palette, bold = true,
                role = ThemeUi.ROLE_ACCENT).apply {
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, 0, 0)
            }, LinearLayout.LayoutParams(-2, -2))
        }
        listHost.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        return row
    }

    private fun iconButton(iconRes: Int, description: String, sizeDp: Int, paddingDp: Int,
                           background: Drawable? = null,
                           tint: Int = palette.controlText,
                           action: (() -> Unit)? = null): ImageButton =
        ImageButton(context).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(tint)
            this.background = background
            contentDescription = description
            setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
            action?.let { setOnClickListener { it() } }
        }

    private fun duration(ms: Long): String {
        return time(ms / 1000.0)
    }

    private fun time(seconds: Double): String {
        val value = seconds.toInt().coerceAtLeast(0)
        return "%d:%02d".format(value / 60, value % 60)
    }

    private fun dp(value: Int) = ThemeUi.dp(context, value.toFloat())
}
