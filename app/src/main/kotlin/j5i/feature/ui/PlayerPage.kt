package j5i.spatial8d.feature.ui

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.core.RadioStation
import j5i.spatial8d.data.PlayMode
import j5i.spatial8d.feature.playback.next
import j5i.spatial8d.feature.playback.previous
import j5i.spatial8d.feature.playback.showPlaylist
import j5i.spatial8d.feature.playback.togglePlaybackRecording
import j5i.spatial8d.feature.source.openCurrentRadioSchedule
import j5i.spatial8d.feature.source.ensureRadioArt
import j5i.spatial8d.feature.source.importedStations
import j5i.spatial8d.ui.ThemeUi
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 独立播放页：媒体区（专辑/歌手/歌词）、快捷入口、标题进度、播放控制与底部四项固定功能。
 */
internal class PlayerPage(private val activity: MainActivity) {
    private val artistStore = ArtistImageStore(activity)
    private val mediaTouchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    internal val root: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        ThemeUi.applyBackground(this, activity.palette)
        isClickable = true
    }

    private var mediaTab = 0
    private var mediaSwipeDownX = 0f
    private var mediaSwipeDownY = 0f
    private var mediaSwipeHandled = false
    private val topBar: LinearLayout
    private val tabHost: LinearLayout
    private lateinit var actionHost: LinearLayout
    private val footer: LinearLayout
    private val albumTab = TextView(activity)
    private val artistTab = TextView(activity)
    private val visualTab = TextView(activity)
    private val lyricsTab = TextView(activity)
    private val mediaHost = FrameLayout(activity)
    private val albumFrame: SquareFrame
    private val artistFrame: SquareFrame
    private val albumImage = ImageView(activity)
    private val artistImage = ImageView(activity)
    private val artistImageNext = ImageView(activity)
    private val albumPlaceholder: LinearLayout
    private val artistPlaceholder: LinearLayout
    private val visualHost = FrameLayout(activity)
    private val lyricsHost = FrameLayout(activity)
    private val liveCaption = ThemeUi.text(activity, "", 16f, activity.palette).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        maxLines = 4
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(ThemeUi.dp(activity, 16f), ThemeUi.dp(activity, 16f),
            ThemeUi.dp(activity, 16f), ThemeUi.dp(activity, 16f))
        setTextColor(android.graphics.Color.WHITE)
        // 不用铺满整图的黑色渐变遮罩（会让封面四周出现黑影），仅给字幕文字加阴影保证可读。
        background = null
        setShadowLayer(ThemeUi.dp(activity, 3f).toFloat(), 0f, ThemeUi.dp(activity, 1f).toFloat(), 0xCC000000.toInt())
        visibility = View.GONE
    }
    private val titleView = TextView(activity)
    private val subtitleView = TextView(activity)
    private val seek = SeekBar(activity)
    private val currentTime = TextView(activity)
    private val durationTime = TextView(activity)
    private val playButton = ImageButton(activity)
    private lateinit var rhythmFlashButton: ImageButton
    private val loopButton: LinearLayout
    private val timerButton: LinearLayout
    private val searchButton: LinearLayout
    private val listButton: LinearLayout
    private val recordButton: LinearLayout
    private val recordIcon: ImageView
    private val recordLabel: TextView
    private val loopLabel: TextView
    private val styleButton: LinearLayout
    private val transformButton: LinearLayout
    private val equalizerButton: LinearLayout
    private val spaceQuick: TextView
    private val transformQuick: TextView
    private val equalizerQuick: TextView
    private val motionButton: LinearLayout
    private val dualButton: LinearLayout
    private val exportButton: LinearLayout
    private val exportIcon: ImageView
    private val exportLabel: TextView
    private val equalizerLabel: TextView
    private var albumKey: String? = null
    private var artistKey: String? = null
    private var liveStationId = ""
    private var liveStation: RadioStation? = null
    private var artistPaths = listOf<String>()
    private var artistIndex = 0
    private var artistFront = true
    private var artistCarouselScheduled = false
    private var artistLoadGeneration = 0
    private val albumMotion = PlayerImageMotion(albumImage)
    private val artistMotion = PlayerImageMotion(artistImage)
    private val artistNextMotion = PlayerImageMotion(artistImageNext)

    private val artistCarouselTick = object : Runnable {
        override fun run() {
            artistCarouselScheduled = false
            if (!canRunArtistCarousel()) return
            val paths = artistPaths
            if (paths.size < 2) return
            artistIndex = (artistIndex + 1) % paths.size
            updateArtistFrameDescription()
            loadArtistBitmap(paths[artistIndex]) { bitmap ->
                if (bitmap != null) crossfadeArtistImage(bitmap)
            }
            scheduleArtistCarousel()
        }
    }

    init {
        topBar = buildTopBar()
        tabHost = buildTabs()
        albumFrame = SquareFrame(activity, ThemeUi.dp(activity, 300f))
        artistFrame = SquareFrame(activity, ThemeUi.dp(activity, 300f))
        albumPlaceholder = placeholder(R.drawable.ic_list_music, activity.t("player.album.empty"))
        artistPlaceholder = placeholder(R.drawable.ic_headphones, activity.t("player.artist.empty"))
        loopButton = bottomAction(R.drawable.ic_loop, activity.t("player.loop")) {
            cyclePlayMode()
        }
        loopLabel = loopButton.getChildAt(1) as TextView
        timerButton = bottomAction(R.drawable.ic_timer, activity.t("player.sleep_timer")) {
            activity.showSleepTimerSheet()
        }
        searchButton = bottomAction(R.drawable.ic_search, activity.t("player.related_search")) {
            activity.showLyricsSearch()
        }
        listButton = bottomAction(R.drawable.ic_list_music, activity.t("player.song_list")) {
            if (activity.isLive) activity.openFmListPage() else activity.showPlaylist()
        }
        recordButton = bottomAction(R.drawable.ic_record, activity.t("playlist.record")) {
            if (activity.isLive) activity.togglePlaybackRecording(subtitleView) else activity.toggleMicRecording()
            refresh()
        }
        recordIcon = recordButton.getChildAt(0) as ImageView
        recordLabel = recordButton.getChildAt(1) as TextView
        styleButton = shortcut(R.drawable.ic_orbit, activity.t("space.style")) {
            activity.appPages?.view(AppPage.HOME)?.findViewWithTag<View>("homeSpaceMain")?.performClick()
        }
        transformButton = shortcut(R.drawable.ic_audio_lines, activity.t("transform")) {
            activity.appPages?.view(AppPage.HOME)?.findViewWithTag<View>("homeTransformMain")?.performClick()
        }
        equalizerButton = shortcut(R.drawable.ic_equalizer, activity.t("player.equalizer")) {
            activity.showEqualizerSheet()
        }
        spaceQuick = quickChoice { activity.homePresetButton.performClick() }
        transformQuick = quickChoice { activity.homePitchButton.performClick() }
        equalizerQuick = quickChoice { activity.showEqualizerPresetPicker() }
        motionButton = shortcut(R.drawable.ic_orbit, activity.t("player.image.motion")) {
            val enabled = !activity.preferences.getBoolean("playerImageMotion", false)
            activity.preferences.edit().putBoolean("playerImageMotion", enabled).apply()
            refresh()
        }
        dualButton = shortcut(R.drawable.ic_headphones, activity.t("dual.title")) {
            if (!activity.isLive) activity.showDualMode()
        }
        exportButton = shortcut(R.drawable.ic_export, activity.t("home.mini.export")) {
            if (activity.isLive) activity.togglePlaybackRecording(subtitleView)
            else activity.showExportSheet()
        }
        exportIcon = exportButton.getChildAt(0) as ImageView
        exportLabel = exportButton.getChildAt(1) as TextView
        equalizerLabel = equalizerButton.getChildAt(1) as TextView
        footer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ThemeUi.bgDrawable(activity, activity.palette.surface, 0f)
        }
        build()
    }

    private fun buildTopBar(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(
            ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 4f),
            ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 2f)
        )
        background = ThemeUi.bgDrawable(activity, activity.palette.surface, 0f)
        layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(activity, 46f))
    }

    private fun buildTabs(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        background = ThemeUi.bgDrawable(activity, activity.palette.control, 9f)
        setPadding(
            ThemeUi.dp(activity, 2f), ThemeUi.dp(activity, 2f),
            ThemeUi.dp(activity, 2f), ThemeUi.dp(activity, 2f)
        )
    }

    private fun iconButton(icon: Int, description: String, action: () -> Unit,
                           sizeDp: Float = 36f, background: Int? = activity.palette.control,
                           tint: Int = activity.palette.controlText): ImageButton =
        ImageButton(activity).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = description
            if (background != null) this.background = ThemeUi.bgDrawable(activity, background, sizeDp / 2f)
            else this.background = null
            imageTintList = ColorStateList.valueOf(tint)
            tag = "homeNeutralIcon"
            setPadding(ThemeUi.dp(activity, 8f), ThemeUi.dp(activity, 8f),
                ThemeUi.dp(activity, 8f), ThemeUi.dp(activity, 8f))
            layoutParams = LinearLayout.LayoutParams(
                ThemeUi.dp(activity, sizeDp), ThemeUi.dp(activity, sizeDp)
            )
            setOnClickListener { action() }
        }

    private fun placeholder(icon: Int, text: String): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = false
        addView(ImageView(activity).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(activity.palette.faint)
            layoutParams = LinearLayout.LayoutParams(
                ThemeUi.dp(activity, 34f), ThemeUi.dp(activity, 34f)
            )
        })
        addView(ThemeUi.text(activity, text, 10f, activity.palette,
            role = ThemeUi.ROLE_SUB).apply {
            gravity = Gravity.CENTER
            setPadding(0, ThemeUi.dp(activity, 6f), 0, 0)
        })
    }

    private fun shortcut(icon: Int, label: String, action: () -> Unit): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = ThemeUi.bgDrawable(activity, activity.softAccent(38), 9f)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { action() }
            addView(ImageView(activity).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(activity.palette.accent)
                tag = "homeAccentIcon"
                layoutParams = LinearLayout.LayoutParams(
                    ThemeUi.dp(activity, 13f), ThemeUi.dp(activity, 13f)
                )
            })
            addView(TextView(activity).apply {
                text = label
                textSize = 9.5f
                includeFontPadding = false
                setTextColor(activity.palette.accent)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(ThemeUi.dp(activity, 5f), 0, 0, 0)
            })
        }

    private fun bottomAction(icon: Int, label: String, action: () -> Unit): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = ThemeUi.bgDrawable(activity, activity.palette.control, 10f)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { action() }
            addView(ImageView(activity).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(activity.palette.accent)
                tag = "homeAccentIcon"
                layoutParams = LinearLayout.LayoutParams(
                    ThemeUi.dp(activity, 14f), ThemeUi.dp(activity, 14f)
                )
            })
            addView(TextView(activity).apply {
                text = label
                textSize = 8f
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(activity.palette.text)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, ThemeUi.dp(activity, 3f), 0, 0)
            })
        }

    private fun quickChoice(action: () -> Unit): TextView =
        ThemeUi.text(activity, "", 9f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            background = ThemeUi.bgDrawable(activity, activity.palette.surfaceAlt, 8f)
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun build() {
        val close = iconButton(R.drawable.ic_chevron_down, activity.t("close"), action = {
            activity.closePlayerPage()
        })
        topBar.addView(close)
        topBar.addView(ThemeUi.text(activity, activity.t("player.now_playing"), ThemeUi.TEXT_TITLE,
            activity.palette, bold = true).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        // 右侧留出与关闭按钮等宽的占位，保证标题仍在整行居中。
        topBar.addView(View(activity), LinearLayout.LayoutParams(
            ThemeUi.dp(activity, 38f), 1
        ))
        root.addView(topBar)

        listOf(albumTab, artistTab, visualTab, lyricsTab).forEachIndexed { index, tab ->
            tab.textSize = 9.5f
            tab.gravity = Gravity.CENTER
            tab.includeFontPadding = false
            tab.maxLines = 1
            tab.setOnClickListener { selectTab(index) }
            tabHost.addView(tab, LinearLayout.LayoutParams(0, ThemeUi.dp(activity, 28f), 1f).apply {
                if (index > 0) leftMargin = ThemeUi.dp(activity, 3f)
            })
        }
        albumTab.text = activity.t("player.tab.album")
        artistTab.text = activity.t("player.tab.artist")
        visualTab.text = activity.t("visualizer")
        lyricsTab.text = activity.t("lyrics")

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                ThemeUi.space(activity, 9f), ThemeUi.space(activity, 8f),
                ThemeUi.space(activity, 9f), 0
            )
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        content.addView(tabHost)

        mediaHost.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        albumFrame.background = ThemeUi.bgDrawable(activity, activity.palette.surfaceAlt, 18f)
        albumFrame.clipToOutline = true
        albumImage.scaleType = ImageView.ScaleType.CENTER_CROP
        albumImage.background = null
        albumFrame.addView(albumImage, FrameLayout.LayoutParams(-1, -1))
        albumFrame.addView(albumPlaceholder, FrameLayout.LayoutParams(-1, -1))
        albumFrame.contentDescription = activity.t("cover.search")
        albumFrame.isClickable = true
        albumFrame.setOnLongClickListener { if (!activity.isLive) activity.showCoverActions(); true }
        val albumParams = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        mediaHost.addView(albumFrame, albumParams)

        artistFrame.background = ThemeUi.bgDrawable(activity, activity.palette.surfaceAlt, 18f)
        artistFrame.clipToOutline = true
        artistImage.scaleType = ImageView.ScaleType.CENTER_CROP
        artistImage.background = null
        artistFrame.addView(artistImage, FrameLayout.LayoutParams(-1, -1))
        artistImageNext.scaleType = ImageView.ScaleType.CENTER_CROP
        artistImageNext.background = null
        artistImageNext.alpha = 0f
        artistImageNext.visibility = View.INVISIBLE
        artistFrame.addView(artistImageNext, FrameLayout.LayoutParams(-1, -1))
        artistFrame.addView(artistPlaceholder, FrameLayout.LayoutParams(-1, -1))
        artistFrame.isClickable = true
        artistFrame.setOnLongClickListener {
            if (activity.isLive) false else { activity.showArtistImageSheet(); true }
        }
        mediaHost.addView(artistFrame, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        visualHost.background = ThemeUi.bgDrawable(activity, activity.palette.surfaceAlt, 16f)
        visualHost.clipToOutline = true
        mediaHost.addView(visualHost, FrameLayout.LayoutParams(-1, -1))

        lyricsHost.background = ThemeUi.bgDrawable(activity, activity.palette.surfaceAlt, 16f)
        lyricsHost.clipToOutline = true
        lyricsHost.setPadding(
            ThemeUi.dp(activity, 8f), ThemeUi.dp(activity, 8f),
            ThemeUi.dp(activity, 8f), ThemeUi.dp(activity, 8f)
        )
        mediaHost.addView(lyricsHost, FrameLayout.LayoutParams(-1, -1))
        mediaHost.addView(liveCaption, FrameLayout.LayoutParams(-1, -1))
        listOf(albumFrame, artistFrame, lyricsHost).forEach(::installMediaSwipe)
        liveCaption.setOnClickListener {
            if (activity.isLive) {
                activity.lyricsView.setLiveCaption(activity.asrTranscript)
                activity.showLyricsFullScreen()
            }
        }
        content.addView(mediaHost)

        val shortcuts = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ThemeUi.space(activity, 8f), 0, 0)
        }
        listOf(styleButton to spaceQuick, transformButton to transformQuick,
            equalizerButton to equalizerQuick).forEachIndexed { index, (button, quick) ->
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(button, LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(activity, 34f)))
                addView(quick, LinearLayout.LayoutParams(-1, ThemeUi.controlHeight(activity, 30f)).apply {
                    topMargin = ThemeUi.space(activity, 3f)
                })
            }
            shortcuts.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) leftMargin = ThemeUi.space(activity, 4f)
            })
        }
        content.addView(shortcuts)
        val secondary = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ThemeUi.dp(activity, 5f), 0, 0)
        }
        listOf(dualButton, motionButton, exportButton).forEachIndexed { index, view ->
            secondary.addView(view, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(activity, 32f), 1f).apply {
                if (index > 0) leftMargin = ThemeUi.space(activity, 4f)
            })
        }
        content.addView(secondary)

        titleView.apply {
            textSize = ThemeUi.TEXT_TITLE
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(activity.palette.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener {
                if (activity.isLive) {
                    activity.openFmListPage()
                }
            }
            setOnLongClickListener {
                if (activity.isLive) false else { activity.showMetadataEditor(); true }
            }
        }
        subtitleView.apply {
            textSize = 9.5f
            gravity = Gravity.CENTER
            setTextColor(activity.palette.sub)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener {
                if (activity.isLive) {
                    activity.openFmListPage()
                }
            }
        }
        installMediaSwipe(titleView)
        installMediaSwipe(subtitleView)
        content.addView(titleView, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = ThemeUi.dp(activity, 5f)
        })
        content.addView(subtitleView, LinearLayout.LayoutParams(-1, -2))

        currentTime.apply {
            textSize = 9f
            setTextColor(activity.palette.sub)
            text = "00:00"
        }
        durationTime.apply {
            textSize = 9f
            setTextColor(activity.palette.sub)
            gravity = Gravity.END
            text = "00:00"
        }
        val labels = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ThemeUi.dp(activity, 6f), 0, 0)
        }
        labels.addView(currentTime, LinearLayout.LayoutParams(0, -2, 1f))
        labels.addView(durationTime, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(labels)
        seek.max = 1000
        seek.contentDescription = activity.t("seek.position")
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || activity.isLive) return
                val player = activity.service?.player ?: return
                currentTime.text = activity.time(player.duration * progress / 1000.0)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (activity.isLive) return
                val player = activity.service?.player ?: return
                val target = player.duration * (seekBar?.progress ?: 0) / 1000.0
                if (kotlin.math.abs(target - player.position) >= 0.8) {
                    player.seek(target, userInitiated = true)
                }
            }
        })
        ThemeUi.configureSeekBar(seek, activity.palette, playback = true)
        content.addView(seek, LinearLayout.LayoutParams(-1, ThemeUi.dp(activity, 28f)).apply {
            topMargin = ThemeUi.dp(activity, 1f)
        })

        val transport = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            // 上下留出等距空间，避免播放键与底部操作栏贴在一起。
            setPadding(0, ThemeUi.space(activity, 8f), 0, ThemeUi.space(activity, 10f))
        }
        transport.addView(iconButton(R.drawable.ic_prev, activity.t("previous"),
            { activity.previous() }, 38f, null).apply {
            setPadding(ThemeUi.dp(activity, 10f), ThemeUi.dp(activity, 10f),
                ThemeUi.dp(activity, 10f), ThemeUi.dp(activity, 10f))
        })
        playButton.apply {
            setImageResource(R.drawable.ic_play)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = activity.t("play")
            setPadding(ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 12f),
                ThemeUi.dp(activity, 12f), ThemeUi.dp(activity, 12f))
            setOnClickListener { activity.togglePlayback() }
        }
        transport.addView(playButton, LinearLayout.LayoutParams(
            ThemeUi.dp(activity, 48f), ThemeUi.dp(activity, 48f)
        ).apply {
            leftMargin = ThemeUi.dp(activity, 18f)
            rightMargin = ThemeUi.dp(activity, 18f)
        })
        transport.addView(iconButton(R.drawable.ic_next, activity.t("next"),
            { activity.next() }, 38f, null).apply {
            setPadding(ThemeUi.dp(activity, 10f), ThemeUi.dp(activity, 10f),
                ThemeUi.dp(activity, 10f), ThemeUi.dp(activity, 10f))
        })

        val rhythmFlashControl = iconButton(R.drawable.ic_rhythm_flash,
            activity.t("visual.rhythm_flash.description"),
            { activity.toggleRhythmFlash() }, 38f, null).also { rhythmFlashButton = it }

        // 更多按钮并入播放控制行，中心与底部歌曲列表按钮对齐。
        val moreButton = iconButton(R.drawable.ic_more_vertical, activity.t("player.more"),
            action = { activity.showMiniPlayerMoreSheet() }, background = null).apply { rotation = 90f }
        val transportHost = FrameLayout(activity).apply {
            // 播放控制始终整组居中；更多按钮独立叠加在右侧，不参与居中排版。
            addView(transport, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            addView(rhythmFlashControl, FrameLayout.LayoutParams(
                ThemeUi.dp(activity, 38f), ThemeUi.dp(activity, 38f),
                Gravity.START or Gravity.CENTER_VERTICAL
            ))
            addView(moreButton, FrameLayout.LayoutParams(
                ThemeUi.dp(activity, 38f), ThemeUi.dp(activity, 38f),
                Gravity.END or Gravity.CENTER_VERTICAL
            ))
            addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                val inset = ThemeUi.space(activity, 9f)
                val gap = ThemeUi.space(activity, 4f)
                val cell = (view.width - 2 * inset - 4 * gap) / 5f
                val margin = (inset + cell / 2f - ThemeUi.dp(activity, 19f))
                    .roundToInt().coerceAtLeast(0)
                val lp = moreButton.layoutParams as FrameLayout.LayoutParams
                if (lp.rightMargin != margin) {
                    lp.rightMargin = margin
                    moreButton.requestLayout()
                }
                val flashLp = rhythmFlashButton.layoutParams as FrameLayout.LayoutParams
                if (flashLp.leftMargin != margin) {
                    flashLp.leftMargin = margin
                    rhythmFlashControl.requestLayout()
                }
            }
        }
        content.addView(transportHost)
        root.addView(content)

        footer.addView(View(activity).apply { setBackgroundColor(activity.palette.divider) },
            LinearLayout.LayoutParams(-1, ThemeUi.dp(activity, 1f)))
        actionHost = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(
                ThemeUi.space(activity, 9f), ThemeUi.space(activity, 6f),
                ThemeUi.space(activity, 9f), ThemeUi.space(activity, 8f)
            )
        }
        listOf(recordButton, loopButton, timerButton, searchButton, listButton).forEachIndexed { index, action ->
            actionHost.addView(action, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(activity, 48f), 1f).apply {
                if (index > 0) leftMargin = ThemeUi.space(activity, 4f)
            })
        }
        footer.addView(actionHost)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            footer.setOnApplyWindowInsetsListener { view, insets ->
                val inset = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                view.setPadding(0, 0, 0, inset)
                insets
            }
        }
        root.addView(footer, LinearLayout.LayoutParams(-1, -2))

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                view.setPadding(0, insets.getInsets(android.view.WindowInsets.Type.statusBars()).top, 0, 0)
                insets
            }
        }
        selectTab(0)
    }

    private fun cyclePlayMode() {
        if (activity.isLive) {
            activity.showRadioStreamPicker()
            return
        }
        val modes = PlayMode.entries
        val next = modes[(modes.indexOf(activity.currentMode()) + 1) % modes.size]
        activity.preferences.edit().putString("mode", next.name).apply()
        activity.refreshPlayback()
    }

    private fun applyTabStyles() {
        val tabs = listOf(albumTab, artistTab, visualTab, lyricsTab)
        tabs.forEachIndexed { index, tab ->
            val active = index == mediaTab
            tab.background = if (active) {
                ThemeUi.bgDrawable(activity, activity.palette.accent, 7f)
            } else null
            tab.setTextColor(if (active) activity.palette.darkInk else activity.palette.sub)
            tab.typeface = if (active) android.graphics.Typeface.DEFAULT_BOLD
                else android.graphics.Typeface.DEFAULT
            tab.contentDescription = tab.text.toString()
        }
    }

    private fun selectTab(index: Int) {
        mediaTab = ((index % 4) + 4) % 4
        applyTabStyles()
        albumFrame.visibility = if (!activity.isLive && mediaTab == 0) View.VISIBLE else View.GONE
        artistFrame.visibility = if (!activity.isLive && mediaTab == 1) View.VISIBLE else View.GONE
        visualHost.visibility = if (!activity.isLive && mediaTab == 2) View.VISIBLE else View.GONE
        lyricsHost.visibility = if (!activity.isLive && mediaTab == 3) View.VISIBLE else View.GONE
        if (!activity.isLive && mediaTab == 2) activity.attachVisualizerView(visualHost)
        else activity.detachVisualizer()
        if (!activity.isLive && mediaTab == 3) activity.attachLyricsView(lyricsHost)
        if (mediaTab == 1) scheduleArtistCarousel() else stopArtistCarousel()
        refreshImageMotion()
    }

    internal fun selectLyricsTab() = selectTab(3)

    private fun installMediaSwipe(view: View) {
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mediaSwipeDownX = event.x
                    mediaSwipeDownY = event.y
                    mediaSwipeHandled = false
                    false
                }
                MotionEvent.ACTION_MOVE -> if (!activity.isLive && !mediaSwipeHandled &&
                    kotlin.math.abs(event.x - mediaSwipeDownX) > mediaTouchSlop &&
                    kotlin.math.abs(event.x - mediaSwipeDownX) > kotlin.math.abs(event.y - mediaSwipeDownY) * 1.2f) {
                    mediaSwipeHandled = true
                    selectTab(mediaTab + if (event.x < mediaSwipeDownX) 1 else -1)
                    true
                } else false
                else -> false
            }
        }
    }

    fun refresh() {
        val live = activity.isLive
        tabHost.visibility = if (live) View.GONE else View.VISIBLE
        albumFrame.visibility = if (live || mediaTab == 0) View.VISIBLE else View.GONE
        artistFrame.visibility = if (!live && mediaTab == 1) View.VISIBLE else View.GONE
        visualHost.visibility = if (!live && mediaTab == 2) View.VISIBLE else View.GONE
        lyricsHost.visibility = if (!live && mediaTab == 3) View.VISIBLE else View.GONE
        liveCaption.visibility = if (live) View.VISIBLE else View.GONE
        dualButton.visibility = if (live) View.GONE else View.VISIBLE
        motionButton.visibility = if (live) View.GONE else View.VISIBLE
        if (live) {
            detachLyrics()
            activity.detachVisualizer()
            liveCaption.text = activity.asrTranscript.takeIf { it.isNotBlank() }
                ?: activity.t("ui.radio.processing")
        }
        if (!live && root.visibility == View.VISIBLE && mediaTab == 2) {
            activity.attachVisualizerView(visualHost)
        }
        if (!live && root.visibility == View.VISIBLE && mediaTab == 3 && activity.lyricsFullscreenDialog?.isShowing != true) {
            activity.attachLyricsView(lyricsHost)
        }
        val player = activity.service?.player?.takeUnless { live }
        val playing = if (live) activity.service?.radio?.isPlaying == true else player?.isPlaying == true
        val station = if (live) {
            if (liveStationId != activity.currentStationId) {
                liveStationId = activity.currentStationId
                liveStation = activity.importedStations().firstOrNull { it.id == liveStationId }
            }
            liveStation
        } else null
        titleView.text = if (live) station?.name ?: activity.t("radio.name")
            else activity.currentItem?.name
                ?.let { j5i.spatial8d.audio.Lyrics.displayTitle(it) } ?: activity.t("no.song")
        val artist = activity.currentItem?.artist.orEmpty()
        subtitleView.text = if (live) listOfNotNull(station?.region, station?.city, station?.note)
            .filter { it.isNotBlank() }.distinct().joinToString(" · ").ifBlank { activity.t("ui.radio.live") }
            else artist
        playButton.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playButton.contentDescription = activity.t(if (playing) "pause" else "play")
        playButton.background = ThemeUi.bgDrawable(activity, activity.palette.accent, 26f)
        playButton.imageTintList = ColorStateList.valueOf(activity.palette.darkInk)
        val rhythmFlashActive = activity.rhythmFlashEnabled()
        rhythmFlashButton.contentDescription = activity.t("visual.rhythm_flash.description")
        rhythmFlashButton.imageTintList = ColorStateList.valueOf(
            if (rhythmFlashActive) activity.palette.accent else activity.palette.sub)
        rhythmFlashButton.background = ThemeUi.bgDrawable(activity,
            if (rhythmFlashActive) activity.palette.control else android.graphics.Color.TRANSPARENT, 19f)
        currentTime.text = if (live) "● LIVE · ${activity.t("ui.radio.live")}" else activity.time(player?.position ?: 0.0)
        durationTime.text = if (live) activity.t("status.playing").takeIf { playing } ?: activity.playbackStatus
            else activity.time(player?.duration ?: 0.0)
        seek.isEnabled = !live
        seek.visibility = if (live) View.GONE else View.VISIBLE
        if (live || !activity.seeking) {
            seek.progress = if ((player?.duration ?: 0.0) > 0) {
                (player!!.position / player.duration * 1000).toInt()
            } else 0
        }
        loopLabel.text = if (live) activity.t("live.lines") else activity.modeText()
        loopButton.contentDescription = loopLabel.text
        (loopButton.getChildAt(0) as ImageView).setImageResource(if (live) R.drawable.ic_list_music else when (activity.currentMode()) {
            PlayMode.LOOP_LIST -> R.drawable.ic_mini_loop
            PlayMode.LOOP_ONE -> R.drawable.ic_mini_loop1
            PlayMode.SHUFFLE -> R.drawable.ic_mini_shuffle
        })
        val listLabel = activity.t(if (live) "fm" else "player.song_list")
        (listButton.getChildAt(1) as TextView).text = listLabel
        listButton.contentDescription = listLabel
        val searchLabel = activity.t(if (live) "source.radio.schedule" else "player.related_search")
        (searchButton.getChildAt(1) as TextView).text = searchLabel
        searchButton.contentDescription = searchLabel
        if (live) searchButton.setOnClickListener { activity.openCurrentRadioSchedule() }
        else searchButton.setOnClickListener { activity.showLyricsSearch() }
        val timerActive = activity.sleepTimerTask != null
        val remainingMinutes = ((activity.sleepTimerDeadline - android.os.SystemClock.elapsedRealtime() + 59_999L)
            / 60_000L).coerceAtLeast(0)
        (timerButton.getChildAt(1) as TextView).text = if (timerActive)
            activity.t("player.sleep_timer.remaining").format(remainingMinutes) else activity.t("player.sleep_timer")
        timerButton.isSelected = timerActive
        (timerButton.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(
            if (timerActive) activity.palette.accent else activity.palette.sub)
        timerButton.contentDescription = if (timerActive)
            "${activity.t("player.sleep_timer")} · ${activity.t("player.sleep_timer.remaining").format(remainingMinutes)}"
            else activity.t("player.sleep_timer")
        val recording = if (live) activity.recordingKind == "playback" else activity.isMicRecording()
        recordLabel.text = activity.t(if (recording) "playlist.record.stop" else if (live) "ui.record.radio" else "playlist.record")
        recordIcon.setImageResource(if (recording) R.drawable.ic_record_stop else R.drawable.ic_record)
        recordButton.contentDescription = recordLabel.text
        equalizerLabel.text = activity.t("player.equalizer")
        spaceQuick.text = activity.homePresetButton.text
        transformQuick.text = activity.homePitchButton.text
        equalizerQuick.text = "${activity.equalizer.presetName} ▾"
        styleButton.contentDescription = "${activity.t("space.style")} · ${spaceQuick.text}"
        transformButton.contentDescription = "${activity.t("transform")} · ${transformQuick.text}"
        equalizerButton.contentDescription = activity.equalizer.presetName
            .takeIf { it.isNotEmpty() } ?: activity.t("player.equalizer")
        val liveRecording = activity.isLive && activity.recordingKind == "playback"
        val exportState = activity.isLive to liveRecording
        exportLabel.text = activity.t(if (liveRecording) "playlist.record.stop" else "home.mini.export")
        exportButton.visibility = if (live) View.GONE else View.VISIBLE
        if (exportButton.tag != exportState) {
            exportButton.tag = exportState
            exportIcon.setImageResource(
                if (!activity.isLive) R.drawable.ic_export
                else if (liveRecording) R.drawable.ic_record_stop else R.drawable.ic_record
            )
            exportIcon.imageTintList = ColorStateList.valueOf(
                if (liveRecording) 0xffff5d5d.toInt() else activity.palette.accent
            )
            exportButton.contentDescription = activity.t(
                if (!activity.isLive) "ui.export.description"
                else if (liveRecording) "playlist.record.stop" else "ui.record.radio"
            )
        }
        dualButton.contentDescription = activity.dualText(
            if (activity.service?.dualTracks == null) "title" else "active"
        )

        if (live) {
            val stationId = activity.currentStationId
            val liveArtKey = "live:$stationId"
            if (albumKey != liveArtKey) {
                albumKey = liveArtKey
                albumImage.setImageDrawable(null)
                albumPlaceholder.visibility = View.VISIBLE
                val target = liveStation
                if (target != null) {
                    activity.ensureRadioArt(target) { path ->
                        activity.main.post {
                            if (!activity.isLive || activity.currentStationId != stationId) return@post
                            val bitmap = path?.let { BitmapFactory.decodeFile(it) }
                            resetImagePresentation(albumImage)
                            albumImage.setImageBitmap(bitmap)
                            albumPlaceholder.visibility = if (bitmap == null) View.VISIBLE else View.GONE
                        }
                    }
                }
            }
            artistKey = null
            artistPaths = emptyList()
            ++artistLoadGeneration
            setArtistBitmap(null)
            stopArtistCarousel()
            stopImageMotion()
            return
        }
        val currentAlbumKey = activity.currentItem?.let { "${it.id}:${activity.musicStore.coverFor(it)}" } ?: ""
        if (currentAlbumKey != albumKey) {
            albumKey = currentAlbumKey
            val bitmap = activity.coverBytesForDataset()?.let {
                BitmapFactory.decodeByteArray(it, 0, it.size)
            }
            resetImagePresentation(albumImage)
            albumImage.setImageBitmap(bitmap)
            albumPlaceholder.visibility = if (bitmap == null) View.VISIBLE else View.GONE
        }
        val artistName = activity.artistNameForImage(activity.currentItem)
        // 未知/乱码歌手没有可匹配的归属，绝不能回退到某张全局歌手图。
        val artistPaths = if (artistName.isBlank()) emptyList() else artistStore.images(artistName)
        val artistPath = if (artistName.isBlank()) null else artistStore.selected(artistName)
        val currentArtistKey = "$artistName|${artistPaths.joinToString("|")}|${artistPath.orEmpty()}"
        if (currentArtistKey != artistKey) {
            artistKey = currentArtistKey
            this.artistPaths = artistPaths
            artistIndex = artistPaths.indexOf(artistPath.orEmpty()).takeIf { it >= 0 } ?: 0
            updateArtistFrameDescription()
            if (artistPath.isNullOrBlank()) {
                setArtistBitmap(null)
            } else {
                loadArtistBitmap(artistPath) { bitmap -> setArtistBitmap(bitmap) }
            }
            stopArtistCarousel()
            scheduleArtistCarousel()
        }
        if (canRunArtistCarousel()) scheduleArtistCarousel() else stopArtistCarousel()
        refreshImageMotion()
    }

    fun refreshTheme() {
        ThemeUi.applyBackground(root, activity.palette)
        topBar.background = ThemeUi.bgDrawable(activity, activity.palette.surface, 0f)
        footer.background = ThemeUi.bgDrawable(activity, activity.palette.surface, 0f)
        ThemeUi.applyTheme(root, activity.palette)
        activity.tintHomeControlIcons(root)
        applyTabStyles()
        refresh()
    }

    internal fun containsLyrics(view: View): Boolean = view.parent === lyricsHost
    internal fun containsVisualizer(view: View): Boolean = view.parent === visualHost

    private fun canRunArtistCarousel(): Boolean =
        !activity.isLive && root.visibility == View.VISIBLE && mediaTab == 1 && activity.pageActive && artistPaths.size > 1

    private fun updateArtistFrameDescription() {
        val title = activity.t("artist.image.title")
        artistFrame.contentDescription = if (artistPaths.size > 1)
            "$title ${artistIndex + 1}/${artistPaths.size}" else title
    }

    private fun scheduleArtistCarousel() {
        if (!canRunArtistCarousel() || artistCarouselScheduled) return
        artistCarouselScheduled = true
        activity.main.postDelayed(artistCarouselTick, ARTIST_CAROUSEL_INTERVAL_MS)
    }

    internal fun stopArtistCarousel() {
        artistCarouselScheduled = false
        activity.main.removeCallbacks(artistCarouselTick)
    }

    internal fun stopImageMotion() {
        albumMotion.stop()
        artistMotion.stop()
        artistNextMotion.stop()
    }

    private fun refreshImageMotion() {
        val enabled = activity.preferences.getBoolean("playerImageMotion", false)
        motionButton.isSelected = enabled
        (motionButton.getChildAt(1) as TextView).text = activity.t(
            if (enabled) "player.image.motion.on" else "player.image.motion.off")
        motionButton.contentDescription = activity.t("player.image.motion") + " · " + activity.t(
            if (enabled) "player.image.motion.on" else "player.image.motion.off")
        if (activity.isLive || !enabled || root.visibility != View.VISIBLE || !activity.pageActive) {
            stopImageMotion()
            return
        }
        if (mediaTab == 0 && albumImage.drawable != null) albumMotion.start() else albumMotion.stop()
        if (mediaTab == 1 && artistPaths.isNotEmpty()) {
            artistMotion.start()
            artistNextMotion.start()
        } else {
            artistMotion.stop()
            artistNextMotion.stop()
        }
    }

    private fun loadArtistBitmap(path: String, onLoaded: (Bitmap?) -> Unit) {
        val generation = ++artistLoadGeneration
        val stationId = activity.currentStationId
        Thread {
            val bitmap = runCatching {
                if (path.startsWith("content://"))
                    activity.contentResolver.openInputStream(Uri.parse(path))?.use { BitmapFactory.decodeStream(it) }
                else BitmapFactory.decodeFile(path)
            }.getOrNull()
            activity.main.post {
                if (!activity.isLive && activity.currentStationId == stationId && generation == artistLoadGeneration) onLoaded(bitmap)
            }
        }.start()
    }

    private fun setArtistBitmap(bitmap: Bitmap?) {
        artistImage.animate().cancel()
        artistImageNext.animate().cancel()
        resetImagePresentation(artistImage)
        resetImagePresentation(artistImageNext)
        artistFront = true
        artistImage.setImageBitmap(bitmap)
        artistImage.alpha = 1f
        artistImage.visibility = View.VISIBLE
        artistImageNext.setImageDrawable(null)
        artistImageNext.alpha = 0f
        artistImageNext.visibility = View.INVISIBLE
        artistPlaceholder.visibility = if (bitmap == null) View.VISIBLE else View.GONE
    }

    private fun crossfadeArtistImage(bitmap: Bitmap) {
        val front = if (artistFront) artistImage else artistImageNext
        val back = if (artistFront) artistImageNext else artistImage
        resetImagePresentation(back)
        back.setImageBitmap(bitmap)
        back.alpha = 0f
        back.visibility = View.VISIBLE
        front.animate().alpha(0f).setDuration(ARTIST_FADE_MS).start()
        back.animate().alpha(1f).setDuration(ARTIST_FADE_MS).start()
        artistFront = !artistFront
        artistPlaceholder.visibility = View.GONE
    }

    private fun resetImagePresentation(image: ImageView) {
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        image.scaleX = 1f
        image.scaleY = 1f
        image.translationX = 0f
        image.translationY = 0f
    }

    fun detachLyrics() {
        val view = activity.lyricsView
        if (view.parent !== lyricsHost) return
        lyricsHost.removeView(view)
        activity.hiddenLyricsHost?.addView(view, FrameLayout.LayoutParams(-1, -1))
        view.visibility = View.GONE
    }

    /** 媒体区按可用宽高取正方形并限制最大边长，避免在手机上再次变成全屏大图。 */
    private class SquareFrame(context: android.content.Context, private val maxSize: Int) :
        FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = View.MeasureSpec.getSize(widthMeasureSpec)
            val height = View.MeasureSpec.getSize(heightMeasureSpec)
            val size = min(min(width, height), maxSize).coerceAtLeast(1)
            super.onMeasure(
                View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
            )
        }
    }

    private companion object {
        const val ARTIST_CAROUSEL_INTERVAL_MS = 5_000L
        const val ARTIST_FADE_MS = 500L
    }
}
