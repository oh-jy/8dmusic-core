package j5i.spatial8d.feature.ui

import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.data.PlayMode
import j5i.spatial8d.feature.playback.next
import j5i.spatial8d.feature.playback.previous
import j5i.spatial8d.feature.playback.showPlaylist
import j5i.spatial8d.feature.source.downloadOnlineFavorite
import j5i.spatial8d.feature.source.openCurrentRadioSchedule
import j5i.spatial8d.feature.source.showSourceSheet
import org.json.JSONArray
import j5i.spatial8d.ui.ThemeUi

/**
 * 首页底部迷你播放条：浮动卡片。
 */
internal fun MainActivity.buildMiniPlayerBar(): LinearLayout {
    val controlSize = ThemeUi.dp(this, 40f)
    val rowHeight = ThemeUi.controlHeight(this)
    val lineHeight = rowHeight / 2
    val coverSize = ThemeUi.dp(this, 36f)
    val metaGap = ThemeUi.space(this, 8f)
    val contentStartInset = coverSize + metaGap
    val actionWidth = controlSize * 3
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ThemeUi.bgDrawable(this@buildMiniPlayerBar, palette.surface, 16f)
        setPadding(
            ThemeUi.dp(this@buildMiniPlayerBar, 8f), ThemeUi.dp(this@buildMiniPlayerBar, 5f),
            ThemeUi.dp(this@buildMiniPlayerBar, 8f), ThemeUi.dp(this@buildMiniPlayerBar, 4f)
        )
        layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = ThemeUi.dp(this@buildMiniPlayerBar, 10f)
            rightMargin = ThemeUi.dp(this@buildMiniPlayerBar, 10f)
            bottomMargin = ThemeUi.dp(this@buildMiniPlayerBar, 8f)
        }
        tag = "miniPlayer"
    }
    playerBar = bar

    val top = ThemeUi.row(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, rowHeight)
    }
    disc = ImageView(this).apply {
        setImageResource(R.drawable.ic_app_round)
        imageTintList = null
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        background = null
        contentDescription = t("player.playback")
        setOnClickListener { openPlayerPage() }
        setOnLongClickListener { showCoverActions(); true }
        layoutParams = LinearLayout.LayoutParams(
            coverSize, coverSize
        )
    }
    top.addView(disc)

    val meta = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, rowHeight, 1f).apply {
            leftMargin = metaGap
            rightMargin = ThemeUi.dp(this@buildMiniPlayerBar, 4f)
        }
    }
    songTitle = ThemeUi.text(this, t("ui.audio.unloaded"), 12f, palette, bold = true).apply {
        isSingleLine = true
        includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(-1, lineHeight)
        gravity = Gravity.CENTER_VERTICAL
        ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
        marqueeRepeatLimit = -1
        setHorizontallyScrolling(true)
        isSelected = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK,
                    t("player.playback")
                ))
            }
        }
        setOnClickListener { openPlayerPage() }
        setOnLongClickListener {
            if (!isLive) showMetadataEditor()
            true
        }
    }
    meta.addView(songTitle)

    val subtitleRow = ThemeUi.row(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, lineHeight)
    }
    val artistView = ThemeUi.text(this, "", 9f, palette, role = ThemeUi.ROLE_SUB).apply {
        tag = "miniArtist"
        visibility = View.GONE
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
        maxLines = 1
    }
    subtitleRow.addView(artistView, LinearLayout.LayoutParams(-2, -2))
    val statusTxt = ThemeUi.text(this, status.text.toString(), 9f, palette,
        role = ThemeUi.ROLE_FAINT).apply {
        tag = "playerStatus"
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        maxLines = 1
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
        marqueeRepeatLimit = -1
        setHorizontallyScrolling(true)
        setPadding(0, 0, 0, 0)
        isSelected = true
        setOnClickListener { if (isLive) openPlayerPage() else openLyricsTab() }
    }
    subtitleRow.addView(statusTxt, LinearLayout.LayoutParams(
        0, lineHeight, 1f
    ))
    recordingLabel = ThemeUi.text(this, "", 9f, palette).apply {
        setTextColor(0xffff5d5d.toInt())
        visibility = View.GONE
        maxLines = 1
        includeFontPadding = false
        setPadding(ThemeUi.dp(this@buildMiniPlayerBar, 5f), 0, 0, 0)
    }
    subtitleRow.addView(recordingLabel, LinearLayout.LayoutParams(-2, -2))
    meta.addView(subtitleRow)
    top.addView(meta)

    val actions = ThemeUi.row(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(controlSize * 4, rowHeight)
    }
    fun actionColumn(icon: ImageButton, description: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            controlSize, controlSize
        )
        icon.setPadding(ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f),
            ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f))
        icon.contentDescription = description
        addView(icon, LinearLayout.LayoutParams(controlSize, controlSize))
    }

    favoriteButton = ImageButton(this).apply {
        setImageResource(R.drawable.ic_mini_heart)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.controlText)
        background = null
        setPadding(0, 0, 0, 0)
        contentDescription = t("ui.favorite.add")
        setOnClickListener {
            if (isLive) {
                if (currentStationId.isBlank()) return@setOnClickListener
                val stored = runCatching { JSONArray(preferences.getString("pinnedRadioStations", "[]")) }
                    .getOrDefault(JSONArray())
                val pinned = (0 until stored.length()).map { stored.optString(it) }.toMutableList()
                if (!pinned.remove(currentStationId)) pinned.add(0, currentStationId)
                preferences.edit().putString("pinnedRadioStations", JSONArray(pinned).toString()).apply()
                refreshPlayback()
                return@setOnClickListener
            }
            val item = currentItem ?: return@setOnClickListener
            if (item.uri.isBlank()) return@setOnClickListener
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
    val favoriteAction = actionColumn(favoriteButton, t("ui.favorite.add"))
    favoriteAction.tag = "favoriteAction"

    modeTextView = TextView(this).apply { visibility = View.GONE }

    val moreIcon = ImageButton(this).apply {
        setImageResource(R.drawable.ic_mini_more)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.controlText)
        background = null
        tag = "homeNeutralIcon"
        setPadding(0, 0, 0, 0)
        contentDescription = t("player.more")
        setOnClickListener { showMiniPlayerMoreSheet() }
    }
    val moreAction = actionColumn(moreIcon, t("player.more"))

    val listIcon = ImageButton(this).apply {
        setImageResource(R.drawable.ic_list)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.controlText)
        background = null
        tag = "miniQueue"
        setOnClickListener { if (isLive || isRadioReplay) openCurrentRadioSchedule() else showPlaylist() }
    }
    val listAction = actionColumn(listIcon, t("player.song_list"))

    miniLoopButton = ImageButton(this).apply {
        setImageResource(R.drawable.ic_mini_loop)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.controlText)
        background = null
        tag = "homeNeutralIcon"
        setPadding(0, 0, 0, 0)
        contentDescription = modeText()
        setOnClickListener {
            if (isLive) { showRadioStreamPicker(); return@setOnClickListener }
            val modes = PlayMode.entries
            val next = modes[(modes.indexOf(currentMode()) + 1) % modes.size]
            preferences.edit().putString("mode", next.name).apply()
            refreshPlayback()
        }
    }
    val loopAction = actionColumn(miniLoopButton!!, modeText())
    loopAction.tag = "loopAction"
    actions.addView(loopAction)
    actions.addView(favoriteAction)
    actions.addView(listAction)
    actions.addView(moreAction)
    top.addView(actions)
    bar.addView(top)

    val bottom = ThemeUi.row(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, rowHeight)
    }
    seek = SeekBar(this).apply {
        max = 1000
        contentDescription = t("seek.position")
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || isLive) return
                val target = (service?.player?.duration ?: 0.0) * progress / 1000.0
                if (isRadioReplay) pendingSeekTarget = target
                currentTime.text = time(target)
                if (!seeking && SystemClock.elapsedRealtime() >= seekGuardUntil &&
                    !isRadioReplay &&
                    kotlin.math.abs(target - (service?.player?.position ?: 0.0)) >= 0.8) {
                    service?.player?.seek(target, userInitiated = true)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) { seeking = true }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                if (isLive) { seeking = false; return }
                val target = (service?.player?.duration ?: 0.0) * seekBar.progress / 1000.0
                if (isRadioReplay) pendingSeekTarget = target
                if (isRadioReplay) {
                    service?.seekRadioReplay(target)
                    seeking = false
                    refreshPlayback()
                    return
                }
                if (SystemClock.elapsedRealtime() >= seekGuardUntil &&
                    kotlin.math.abs(target - (service?.player?.position ?: 0.0)) >= 0.8) {
                    service?.player?.seek(target, userInitiated = true)
                }
                seeking = false
                refreshPlayback()
            }
        })
    }
    ThemeUi.configureSeekBar(seek, palette, playback = true)
    val timeline = FrameLayout(this).apply { clipChildren = false }
    timeline.addView(seek, FrameLayout.LayoutParams(-1, ThemeUi.dp(this@buildMiniPlayerBar, 28f), Gravity.CENTER_VERTICAL).apply {
        leftMargin = -seek.paddingLeft
        rightMargin = -seek.paddingRight
    })
    timeline.addView(ThemeUi.text(this, t("ui.radio.live"), 10f, palette, role = ThemeUi.ROLE_SUB).apply {
        tag = "miniLiveStatus"
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
        setOnClickListener { openPlayerPage() }
    }, FrameLayout.LayoutParams(-1, -1))
    bottom.addView(timeline, LinearLayout.LayoutParams(0, rowHeight, 1f).apply {
        leftMargin = contentStartInset
        rightMargin = ThemeUi.dp(this@buildMiniPlayerBar, 4f)
    })

    transportRow = ThemeUi.row(this).apply {
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(actionWidth, rowHeight)
    }
    fun transportButton(icon: Int, description: String, action: () -> Unit): ImageButton =
        ImageButton(this).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(palette.controlText)
            background = null
            contentDescription = description
            setPadding(ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f),
                ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f))
            layoutParams = LinearLayout.LayoutParams(
                controlSize, controlSize
            )
            setOnClickListener { action() }
        }
    transportRow.addView(transportButton(R.drawable.ic_prev, t("previous")) { previous() })
    playButton = ImageButton(this).apply {
        setImageResource(R.drawable.ic_play)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.darkInk)
        tag = "miniPlayButton"
        setBackgroundResource(R.drawable.mini_player_play_background)
        backgroundTintList = ColorStateList.valueOf(palette.accent)
        setPadding(ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f),
            ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f))
        setOnClickListener { togglePlayback() }
        contentDescription = t("play")
        layoutParams = LinearLayout.LayoutParams(
            controlSize, controlSize
        )
    }
    transportRow.addView(playButton)
    transportRow.addView(transportButton(R.drawable.ic_next, t("next")) { next() })
    bottom.addView(transportRow)
    bar.addView(bottom)

    // 旧接口仍会读取这些视图；保留为不挂载的轻量状态容器，避免改变播放逻辑。
    position = ThemeUi.text(this, "", 9f, palette, role = ThemeUi.ROLE_SUB).apply { visibility = View.GONE }
    currentTime = ThemeUi.text(this, "00:00", 9f, palette, role = ThemeUi.ROLE_SUB).apply { visibility = View.GONE }
    durationTime = ThemeUi.text(this, "00:00", 9f, palette, role = ThemeUi.ROLE_SUB).apply { visibility = View.GONE }
    liveTimeline = LinearLayout(this).apply { visibility = View.GONE }
    return bar
}
