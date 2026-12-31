package j5i.spatial8d.feature.ui

import android.content.res.ColorStateList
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
    val controlCount = if (preferences.getInt("miniPlayerLayout", 0) == 1) 8f else 7f
    val controlSize = ThemeUi.dp(this, minOf(44f, (resources.configuration.screenWidthDp - 36f) / controlCount))
    val rowHeight = ThemeUi.controlHeight(this, 48f)
    val lineHeight = rowHeight / 2
    val coverSize = ThemeUi.dp(this, 44f)
    val metaGap = ThemeUi.space(this, 8f)
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ThemeUi.surfaceDrawable(this@buildMiniPlayerBar, palette, ThemeUi.CARD_RADIUS,
            borderAlpha = ThemeUi.MINI_PLAYER_BORDER_ALPHA, homeModule = true)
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
        tag = "miniHeader"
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
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, rowHeight, 1f).apply {
            leftMargin = metaGap
            rightMargin = ThemeUi.dp(this@buildMiniPlayerBar, 4f)
        }
        // 整个信息区都可进入播放详情页；子 View 自带的点击/长按仍优先处理，加载态也不会失效。
        setOnClickListener { openPlayerPage() }
    }
    val metaText = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, rowHeight, 1f)
    }
    val titleRow = ThemeUi.row(this).apply {
        tag = "miniTitleRow"
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, lineHeight)
    }
    songTitle = ThemeUi.text(this, t("ui.audio.unloaded"), 14f, palette, bold = true).apply {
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
    titleRow.addView(songTitle, LinearLayout.LayoutParams(0, lineHeight, 1f))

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
    val statusTxt = ThemeUi.text(this, status.text.toString(), 11f, palette,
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
        setOnClickListener { openPlayerPage(restoreTab = true) }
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
    currentTime = ThemeUi.text(this, "00:00", 9f, palette, role = ThemeUi.ROLE_SUB).apply {
        includeFontPadding = false
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        maxLines = 1
        minLines = 1
        layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@buildMiniPlayerBar, 36f), lineHeight)
    }
    durationTime = ThemeUi.text(this, "", 9f, palette, role = ThemeUi.ROLE_SUB).apply {
        includeFontPadding = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        maxLines = 1
        minLines = 1
        layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this@buildMiniPlayerBar, 36f), lineHeight)
    }
    val dividerGap = ThemeUi.dp(this@buildMiniPlayerBar, 4f)
    timelineHost = ThemeUi.row(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(currentTime)
        addView(ThemeUi.text(this@buildMiniPlayerBar, "/", 9f, palette, role = ThemeUi.ROLE_SUB).apply {
            includeFontPadding = false
            gravity = Gravity.CENTER
            maxLines = 1
            minLines = 1
        }, LinearLayout.LayoutParams(-2, lineHeight).apply {
            marginStart = dividerGap
            marginEnd = dividerGap
        })
        addView(durationTime)
    }
    titleRow.addView(timelineHost, LinearLayout.LayoutParams(-2, lineHeight))
    metaText.addView(titleRow)
    metaText.addView(subtitleRow)
    meta.addView(metaText, LinearLayout.LayoutParams(0, -1, 1f))
    top.addView(meta)

    val actions = ThemeUi.row(this).apply {
        tag = "miniActions"
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2)
    }
    fun actionColumn(icon: ImageButton, description: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            0, -2, 1f
        )
        icon.setPadding(ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f),
            ThemeUi.dp(this@buildMiniPlayerBar, 9f), ThemeUi.dp(this@buildMiniPlayerBar, 9f))
        icon.contentDescription = description
        addView(icon, LinearLayout.LayoutParams(-1, controlSize))
        setOnClickListener { if (icon.isEnabled) icon.performClick() }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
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
    moreAction.tag = "miniMoreAction"

    val listIcon = ImageButton(this).apply {
        setImageResource(R.drawable.ic_list)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.controlText)
        background = null
        tag = "miniQueue"
        setOnClickListener { if (isLive || isRadioReplay) openCurrentRadioSchedule() else showPlaylist() }
    }
    val listAction = actionColumn(listIcon, t("player.song_list"))

    val commentIcon = ImageButton(this).apply {
        setImageResource(R.drawable.ic_comment)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.controlText)
        background = null
        tag = "homeNeutralIcon"
        setOnClickListener { showCurrentTrackComments() }
    }
    val commentAction = actionColumn(commentIcon, t("source.comments")).apply { tag = "miniCommentAction" }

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
    actions.addView(commentAction)
    actions.addView(listAction)
    actions.addView(moreAction)
    bar.addView(top)

    seek = SeekBar(this).apply {
        max = 1000
        contentDescription = t("seek.position")
        bindPlaybackSeek(this) { target -> currentTime.text = time(target) }
    }
    ThemeUi.configurePlaybackSeekBar(seek, palette)
    val timeline = FrameLayout(this).apply {
        tag = "miniTimeline"
        clipChildren = false
    }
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
    bar.addView(timeline)

    transportRow = ThemeUi.row(this).apply {
        tag = "miniTransport"
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(controlSize * 3, rowHeight)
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
            layoutParams = LinearLayout.LayoutParams(0, controlSize, 1f)
            setOnClickListener { action() }
        }
    transportRow.addView(transportButton(R.drawable.ic_prev, t("previous")) { previous() })
    playButton = ImageButton(this).apply {
        setImageResource(R.drawable.ic_play)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(palette.darkInk)
        tag = "miniPlayButton"
        background = ThemeUi.bgDrawable(this@buildMiniPlayerBar, palette.accent, 26f, palette)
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
    bar.addView(transportRow)
    bar.addView(actions)
    updateMiniPlayerLayout()

    // 旧接口仍会读取这些视图；保留为不挂载的轻量状态容器，避免改变播放逻辑。
    position = ThemeUi.text(this, "", 9f, palette, role = ThemeUi.ROLE_SUB).apply { visibility = View.GONE }
    liveTimeline = LinearLayout(this).apply { visibility = View.GONE }
    return bar
}

internal fun MainActivity.updateMiniPlayerLayout() {
    val focus = preferences.getInt("miniPlayerLayout", 0) == 1
    val header = playerBar.findViewWithTag<LinearLayout>("miniHeader")
    val timeline = playerBar.findViewWithTag<FrameLayout>("miniTimeline")
    val actions = playerBar.findViewWithTag<LinearLayout>("miniActions")
    val more = playerBar.findViewWithTag<LinearLayout>("miniMoreAction")
    val comments = playerBar.findViewWithTag<LinearLayout>("miniCommentAction")
    listOf(header, timeline, actions, more, comments, transportRow).forEach {
        (it.parent as? android.view.ViewGroup)?.removeView(it)
    }
    playerBar.removeAllViews()
    playerBar.addView(header)
    actions.background = null
    val controlSize = ThemeUi.dp(this, minOf(44f, (resources.configuration.screenWidthDp - 36f) / if (focus) 8f else 7f))
    val actionHeight = if (focus) minOf(controlSize, ThemeUi.dp(this, 40f)) else controlSize
    val commentIcon = comments.getChildAt(0)
    val commentPadding = ThemeUi.dp(this, if (focus) 9f else 3f)
    commentIcon.setPadding(commentPadding, commentPadding, commentPadding, commentPadding)
    val commentHeight = if (focus) actionHeight else header.layoutParams.height / 2
    commentIcon.layoutParams.height = commentHeight
    for (index in 0 until actions.childCount) {
        val column = actions.getChildAt(index) as? LinearLayout ?: continue
        val icon = column.getChildAt(0) as? ImageButton ?: continue
        icon.layoutParams.height = actionHeight
    }
    if (focus) {
        actions.addView(comments, 2, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(more, LinearLayout.LayoutParams(controlSize, -2))
        val playback = ThemeUi.row(this).apply { gravity = Gravity.CENTER_VERTICAL }
        playback.addView(timeline, LinearLayout.LayoutParams(0, ThemeUi.dp(this, 32f), 1f))
        playButton.layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(this, 48f), ThemeUi.dp(this, 48f))
        playback.addView(transportRow, LinearLayout.LayoutParams(controlSize * 2 + ThemeUi.dp(this, 48f), -2))
        playerBar.addView(playback)
        playerBar.addView(actions)
    } else {
        header.findViewWithTag<LinearLayout>("miniTitleRow").addView(comments,
            LinearLayout.LayoutParams(ThemeUi.dp(this, 30f), commentHeight).apply { marginStart = ThemeUi.dp(this@updateMiniPlayerLayout, 4f) })
        playerBar.addView(timeline, LinearLayout.LayoutParams(-1, ThemeUi.dp(this, 28f)))
        playButton.layoutParams = LinearLayout.LayoutParams(0, controlSize, 1f)
        actions.addView(transportRow, 2, LinearLayout.LayoutParams(0, -2, 3f))
        actions.addView(more, LinearLayout.LayoutParams(0, -2, 1f))
        playerBar.addView(actions)
    }
}
