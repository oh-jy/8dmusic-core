package j5i.spatial8d.feature.ui

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import j5i.spatial8d.ui.updatePlaybackIcon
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
    private var showArtist = false
    private var artworkStyle = activity.preferences.getInt("playerArtworkStyle", 0).coerceIn(0, 6)
    private var mediaSwipeDownX = 0f
    private var mediaSwipeDownY = 0f
    private var mediaSwipeHandled = false
    private val topBar: LinearLayout
    private val tabHost: LinearLayout
    private lateinit var actionHost: LinearLayout
    private val footer: LinearLayout
    private val albumTab = TextView(activity)
    private val artworkControls = LinearLayout(activity)
    private val artworkPosition = TextView(activity)
    private val artworkStyleButton = TextView(activity)
    private val lyricsControls = LinearLayout(activity)
    private val visualTab = TextView(activity)
    private val lyricsTab = TextView(activity)
    private val mediaHost = object : FrameLayout(activity) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            val handled = super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (mediaTab == 0) showArtworkOverlay()
                else if (mediaTab == 2) showLyricsOverlay()
            }
            return handled
        }
    }
    private val albumFrame: ArtworkFrame
    private val artistFrame: ArtworkFrame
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
    private var playButtonLoading = false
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
    private var artworkIndex = 0
    private var artworkQueue = emptyList<String>()
    private val artworkHideTask = Runnable {
        fadeOutOverlay(artworkControls)
        fadeOutOverlay(artworkStyleButton)
    }
    private val lyricsHideTask = Runnable { fadeOutOverlay(lyricsControls) }
    private var artistCarouselScheduled = false
    private var artistLoadGeneration = 0
    private val albumMotion = PlayerImageMotion(albumImage)
    private val artistMotion = PlayerImageMotion(artistImage)
    private val artistNextMotion = PlayerImageMotion(artistImageNext)

    private val artistCarouselTick = object : Runnable {
        override fun run() {
            artistCarouselScheduled = false
            if (!canRunArtistCarousel()) return
            advanceArtwork(1)
            scheduleArtistCarousel()
        }
    }

    init {
        topBar = buildTopBar()
        tabHost = buildTabs()
        albumFrame = ArtworkFrame(activity)
        artistFrame = ArtworkFrame(activity)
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

        listOf(albumTab, visualTab, lyricsTab).forEachIndexed { index, tab ->
            tab.textSize = 9.5f
            tab.gravity = Gravity.CENTER
            tab.includeFontPadding = false
            tab.maxLines = 1
            tab.setOnClickListener { selectTab(index) }
            tabHost.addView(tab, LinearLayout.LayoutParams(0, ThemeUi.dp(activity, 28f), 1f).apply {
                if (index > 0) leftMargin = ThemeUi.dp(activity, 3f)
            })
        }
        albumTab.text = activity.t("player.tab.images")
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
        artworkControls.gravity = Gravity.CENTER_VERTICAL
        artworkControls.background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
        artworkControls.setPadding(ThemeUi.dp(activity, 6f), ThemeUi.dp(activity, 2f),
            ThemeUi.dp(activity, 6f), ThemeUi.dp(activity, 2f))
        artworkControls.alpha = 0f
        artworkControls.visibility = View.INVISIBLE
        artworkControls.isClickable = true
        artworkControls.addView(iconButton(R.drawable.ic_prev, activity.t("previous"),
            { advanceArtwork(-1) }, 36f))
        artworkPosition.apply {
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(activity.palette.sub)
            minWidth = ThemeUi.dp(activity, 42f)
        }
        artworkControls.addView(artworkPosition, LinearLayout.LayoutParams(ThemeUi.dp(activity, 42f), -2))
        artworkControls.addView(iconButton(R.drawable.ic_next, activity.t("next"),
            { advanceArtwork(1) }, 36f))
        artworkStyleButton.apply {
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(activity.palette.accent)
            setPadding(ThemeUi.dp(activity, 8f), 0, ThemeUi.dp(activity, 8f), 0)
            background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
            alpha = 0f
            visibility = View.INVISIBLE
            setOnClickListener {
                val names = artworkStyleNames()
                activity.pickOption(activity.t("player.artwork.style"), names, artworkStyle) { index ->
                    setArtworkStyle(index)
                }
            }
        }
        lyricsControls.gravity = Gravity.END
        lyricsControls.alpha = 0f
        lyricsControls.visibility = View.INVISIBLE
        lyricsControls.isClickable = true
        lyricsControls.addView(ThemeUi.button(activity, activity.palette,
            activity.t("lyrics.appearance"), ThemeUi.ROLE_CONTROL, 36f).apply {
            setOnClickListener { activity.showLyricsAppearance() }
        })

        mediaHost.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        albumFrame.background = null
        albumImage.scaleType = ImageView.ScaleType.CENTER_CROP
        albumImage.background = null
        albumFrame.addView(albumImage, FrameLayout.LayoutParams(-1, -1))
        albumFrame.addView(albumPlaceholder, FrameLayout.LayoutParams(-1, -1))
        albumFrame.contentDescription = activity.t("cover.search")
        albumFrame.isClickable = true
        albumFrame.setOnLongClickListener { if (!activity.isLive) activity.showCoverActions(); true }
        val albumParams = FrameLayout.LayoutParams(-1, -1)
        mediaHost.addView(albumFrame, albumParams)

        artistFrame.background = null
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
        mediaHost.addView(artistFrame, FrameLayout.LayoutParams(-1, -1))

        visualHost.background = null
        mediaHost.addView(visualHost, FrameLayout.LayoutParams(-1, -1))

        lyricsHost.background = null
        mediaHost.addView(lyricsHost, FrameLayout.LayoutParams(-1, -1))
        mediaHost.addView(lyricsControls, FrameLayout.LayoutParams(-2, -2,
            Gravity.TOP or Gravity.END).apply {
            topMargin = ThemeUi.dp(activity, 6f)
            rightMargin = ThemeUi.dp(activity, 6f)
        })
        mediaHost.addView(artworkControls, FrameLayout.LayoutParams(-2, -2,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = ThemeUi.dp(activity, 10f)
        })
        mediaHost.addView(artworkStyleButton, FrameLayout.LayoutParams(-2, ThemeUi.dp(activity, 36f),
            Gravity.TOP or Gravity.END).apply {
            topMargin = ThemeUi.dp(activity, 6f)
            rightMargin = ThemeUi.dp(activity, 6f)
        })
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
                val target = player.duration * progress / 1000.0
                if (activity.isRadioReplay) activity.pendingSeekTarget = target
                currentTime.text = activity.time(target)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                activity.seeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (activity.isLive) {
                    activity.seeking = false
                    return
                }
                val player = activity.service?.player ?: run {
                    activity.seeking = false
                    return
                }
                val target = player.duration * (seekBar?.progress ?: 0) / 1000.0
                if (activity.isRadioReplay) activity.pendingSeekTarget = target
                if (activity.isRadioReplay) {
                    activity.service?.seekRadioReplay(target)
                } else if (kotlin.math.abs(target - player.position) >= 0.8) {
                    player.seek(target, userInitiated = true)
                }
                activity.seeking = false
                activity.refreshPlayback()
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
        val tabs = listOf(albumTab, visualTab, lyricsTab)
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
        mediaTab = ((index % 3) + 3) % 3
        applyTabStyles()
        if (activity.isLive || mediaTab != 0) hideArtworkOverlay() else showArtworkOverlay()
        artworkStyleButton.text = artworkStyleNames()[artworkStyle] + " ↕"
        if (activity.isLive || mediaTab != 2) hideLyricsOverlay() else showLyricsOverlay()
        albumFrame.appearance = artworkStyle
        artistFrame.appearance = artworkStyle
        albumFrame.visibility = if (!activity.isLive && mediaTab == 0 && !showArtist) View.VISIBLE else View.GONE
        artistFrame.visibility = if (!activity.isLive && mediaTab == 0 && showArtist) View.VISIBLE else View.GONE
        visualHost.visibility = if (!activity.isLive && mediaTab == 1) View.VISIBLE else View.GONE
        lyricsHost.visibility = if (!activity.isLive && mediaTab == 2) View.VISIBLE else View.GONE
        if (!activity.isLive && mediaTab == 1) activity.attachVisualizerView(visualHost)
        else activity.detachVisualizer()
        if (!activity.isLive && mediaTab == 2) {
            activity.lyricsView.transparentBackground = true
            activity.attachLyricsView(lyricsHost)
            activity.lyricsView.applyVisualStyle(activity.visualizerView.creative.lyricLines,
                activity.visualizerView.creative.lyricEffect,
                activity.visualizerView.creative.lyricFontSize)
        }
        if (mediaTab == 0) scheduleArtistCarousel() else stopArtistCarousel()
        refreshImageMotion()
    }

    internal fun selectLyricsTab() = selectTab(2)

    private fun overlayPillColor(): Int = Color.argb(224,
        Color.red(activity.palette.surface), Color.green(activity.palette.surface),
        Color.blue(activity.palette.surface))

    private fun fadeInOverlay(view: View) {
        view.animate().cancel()
        view.visibility = View.VISIBLE
        view.animate().alpha(1f).setDuration(180).start()
    }

    private fun fadeOutOverlay(view: View) {
        if (view.visibility != View.VISIBLE) return
        view.fadePlayerControls()
    }

    private fun showArtworkOverlay() {
        if (activity.isLive || mediaTab != 0 || root.visibility != View.VISIBLE) return
        activity.main.removeCallbacks(artworkHideTask)
        fadeInOverlay(artworkControls)
        fadeInOverlay(artworkStyleButton)
        activity.main.postDelayed(artworkHideTask, OVERLAY_AUTO_HIDE_MS)
    }

    private fun hideArtworkOverlay() {
        activity.main.removeCallbacks(artworkHideTask)
        listOf(artworkControls, artworkStyleButton).forEach {
            it.animate().cancel()
            it.alpha = 0f
            it.visibility = View.INVISIBLE
        }
    }

    private fun showLyricsOverlay() {
        if (activity.isLive || mediaTab != 2 || root.visibility != View.VISIBLE) return
        activity.main.removeCallbacks(lyricsHideTask)
        fadeInOverlay(lyricsControls)
        activity.main.postDelayed(lyricsHideTask, OVERLAY_AUTO_HIDE_MS)
    }

    private fun hideLyricsOverlay() {
        activity.main.removeCallbacks(lyricsHideTask)
        lyricsControls.animate().cancel()
        lyricsControls.alpha = 0f
        lyricsControls.visibility = View.INVISIBLE
    }

    /** 播放页每次打开时短暂展示悬浮控件，随后自动淡化；触摸对应区域可再次唤出。 */
    internal fun onPageShown() {
        showArtworkOverlay()
        showLyricsOverlay()
    }

    internal fun hideOverlays() {
        hideArtworkOverlay()
        hideLyricsOverlay()
    }

    private fun artworkStyleNames() = (0..6).map { activity.t("player.artwork.style.$it") }

    private fun setArtworkStyle(index: Int) {
        artworkStyle = (index % 7 + 7) % 7
        activity.preferences.edit().putInt("playerArtworkStyle", artworkStyle).apply()
        albumFrame.appearance = artworkStyle
        artistFrame.appearance = artworkStyle
        artworkStyleButton.text = artworkStyleNames()[artworkStyle] + " ↕"
    }

    private fun advanceArtwork(direction: Int) {
        if (artworkQueue.isEmpty()) return
        artworkIndex = (artworkIndex + direction + artworkQueue.size) % artworkQueue.size
        showArtworkItem()
        stopArtistCarousel()
        scheduleArtistCarousel()
    }

    private fun showArtworkItem() {
        val path = artworkQueue.getOrNull(artworkIndex).orEmpty()
        showArtist = path.isNotEmpty()
        ++artistLoadGeneration
        if (showArtist) {
            artistIndex = artistPaths.indexOf(path)
            loadArtistBitmap(path) { bitmap -> setArtistBitmap(bitmap); refreshImageMotion() }
        }
        albumFrame.visibility = if (mediaTab == 0 && !showArtist) View.VISIBLE else View.GONE
        artistFrame.visibility = if (mediaTab == 0 && showArtist) View.VISIBLE else View.GONE
        artworkPosition.text = if (artworkQueue.isEmpty()) "1/1"
        else "${artworkIndex + 1}/${artworkQueue.size}"
        updateArtistFrameDescription()
        refreshImageMotion()
    }

    private fun installMediaSwipe(view: View) {
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mediaSwipeDownX = event.x
                    mediaSwipeDownY = event.y
                    mediaSwipeHandled = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - mediaSwipeDownX
                    val dy = event.y - mediaSwipeDownY
                    if (kotlin.math.abs(dx) > mediaTouchSlop || kotlin.math.abs(dy) > mediaTouchSlop) {
                        view.cancelLongPress()
                        view.isPressed = false
                    }
                    if (activity.isLive || mediaSwipeHandled) mediaSwipeHandled
                    else if (mediaTab == 0 && (view === albumFrame || view === artistFrame) &&
                        kotlin.math.abs(dy) > mediaTouchSlop * 2 && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f) {
                        mediaSwipeHandled = true
                        setArtworkStyle(artworkStyle + if (dy < 0) 1 else -1)
                        true
                    } else if (kotlin.math.abs(dx) > mediaTouchSlop &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f) {
                        mediaSwipeHandled = true
                        selectTab(mediaTab + if (dx < 0) 1 else -1)
                        true
                    } else false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mediaSwipeHandled
                else -> false
            }
        }
    }

    fun refresh() {
        val live = activity.isLive
        tabHost.visibility = if (live) View.GONE else View.VISIBLE
        if (live || mediaTab != 0) hideArtworkOverlay()
        if (live || mediaTab != 2) hideLyricsOverlay()
        albumFrame.visibility = if (live || mediaTab == 0 && !showArtist) View.VISIBLE else View.GONE
        artistFrame.visibility = if (!live && mediaTab == 0 && showArtist) View.VISIBLE else View.GONE
        visualHost.visibility = if (!live && mediaTab == 1) View.VISIBLE else View.GONE
        lyricsHost.visibility = if (!live && mediaTab == 2) View.VISIBLE else View.GONE
        liveCaption.visibility = if (live) View.VISIBLE else View.GONE
        dualButton.visibility = if (live) View.GONE else View.VISIBLE
        motionButton.visibility = if (live) View.GONE else View.VISIBLE
        if (live) {
            detachLyrics()
            activity.detachVisualizer()
            liveCaption.text = activity.asrTranscript.takeIf { it.isNotBlank() }
                ?: activity.t("ui.radio.processing")
        }
        if (!live && root.visibility == View.VISIBLE && mediaTab == 1) {
            activity.attachVisualizerView(visualHost)
        }
        if (!live && root.visibility == View.VISIBLE && mediaTab == 2 && activity.lyricsFullscreenDialog?.isShowing != true) {
            activity.lyricsView.transparentBackground = true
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
        val replayLoading = activity.isRadioReplayLoading
        val playbackLoading = activity.isPlaybackLoading
        val loadingPadding = ThemeUi.dp(activity, 8f)
        val normalPadding = ThemeUi.dp(activity, 12f)
        playButton.updatePlaybackIcon(playbackLoading, playButtonLoading, playing)
        val padding = if (playbackLoading) loadingPadding else normalPadding
        playButton.setPadding(padding, padding, padding, padding)
        playButtonLoading = playbackLoading
        playButton.background = ThemeUi.bgDrawable(activity, activity.palette.accent, 26f)
        playButton.imageTintList = ColorStateList.valueOf(activity.palette.darkInk)
        val rhythmFlashActive = activity.rhythmFlashEnabled()
        rhythmFlashButton.contentDescription = activity.t("visual.rhythm_flash.description")
        rhythmFlashButton.imageTintList = ColorStateList.valueOf(
            if (rhythmFlashActive) activity.palette.accent else activity.palette.sub)
        rhythmFlashButton.background = ThemeUi.bgDrawable(activity,
            if (rhythmFlashActive) activity.palette.control else android.graphics.Color.TRANSPARENT, 19f)
        currentTime.text = when {
            live -> "● LIVE · ${activity.t("ui.radio.live")}"
            activity.isRadioReplay && activity.pendingSeekTarget != null -> activity.time(activity.pendingSeekTarget!!)
            activity.seeking -> currentTime.text?.toString() ?: activity.time(player?.position ?: 0.0)
            else -> activity.time(player?.position ?: 0.0)
        }
        durationTime.text = if (live) activity.t("status.playing").takeIf { playing } ?: activity.playbackStatus
            else activity.time(player?.duration ?: 0.0)
        seek.isEnabled = !live
        seek.visibility = if (live) View.GONE else View.VISIBLE
        if (live || !activity.seeking) {
            val pending = activity.pendingSeekTarget
            if (!activity.seeking && activity.isRadioReplay && pending != null &&
                kotlin.math.abs((player?.position ?: 0.0) - pending) <= 8.0) activity.pendingSeekTarget = null
            val position = activity.pendingSeekTarget?.takeIf { activity.isRadioReplay } ?: player?.position ?: 0.0
            val effectiveDuration = (player?.duration ?: 0.0).takeIf { it > 0.0 } ?: activity.lastPlaybackDurationSec
            // 回听重载期间播放器已 stop（duration 归零），保留拖动位置，避免进度条先回到 0。
            if (!(replayLoading && (player?.duration ?: 0.0) <= 0.0)) {
                seek.progress = if (effectiveDuration > 0.0) {
                    (position / effectiveDuration * 1000).toInt()
                } else 0
            }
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
        val replay = activity.isRadioReplay
        val searchLabel = activity.t(if (live || replay) "source.radio.schedule" else "player.related_search")
        (searchButton.getChildAt(1) as TextView).text = searchLabel
        searchButton.contentDescription = searchLabel
        if (live || replay) searchButton.setOnClickListener { activity.openCurrentRadioSchedule() }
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
            activity.lyricsView.setArtwork(null)
            stopArtistCarousel()
            stopImageMotion()
            return
        }
        val currentAlbumKey = activity.currentItem?.let { "${it.id}:${activity.musicStore.coverFor(it)}" } ?: ""
        val albumChanged = currentAlbumKey != albumKey
        if (currentAlbumKey != albumKey) {
            albumKey = currentAlbumKey
            val bitmap = activity.coverBytesForDataset()?.let {
                BitmapFactory.decodeByteArray(it, 0, it.size)
            }
            resetImagePresentation(albumImage)
            albumImage.setImageBitmap(bitmap)
            activity.lyricsView.setArtwork(bitmap)
            albumPlaceholder.visibility = if (bitmap == null) View.VISIBLE else View.GONE
        }
        val artistName = activity.artistNameForImage(activity.currentItem)
        // 未知/乱码歌手没有可匹配的归属，绝不能回退到某张全局歌手图。
        val artistPaths = if (artistName.isBlank()) emptyList() else artistStore.images(artistName)
        val artistPath = if (artistName.isBlank()) null else artistStore.selected(artistName)
        val currentArtistKey = "$artistName|${artistPaths.joinToString("|")}|${artistPath.orEmpty()}"
        if (albumChanged || currentArtistKey != artistKey) {
            artistKey = currentArtistKey
            this.artistPaths = artistPaths
            artworkQueue = (if (albumImage.drawable != null) listOf("") else emptyList()) + artistPaths
            artworkIndex = 0
            showArtworkItem()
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
        artworkControls.background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
        ThemeUi.applyTheme(root, activity.palette)
        artworkStyleButton.background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
        artworkStyleButton.setTextColor(activity.palette.accent)
        activity.tintHomeControlIcons(root)
        applyTabStyles()
        refresh()
    }

    internal fun containsLyrics(view: View): Boolean = view.parent === lyricsHost
    internal fun containsVisualizer(view: View): Boolean = view.parent === visualHost

    private fun canRunArtistCarousel(): Boolean =
        !activity.isLive && root.visibility == View.VISIBLE && mediaTab == 0 && activity.pageActive && artworkQueue.size > 1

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
        if (mediaTab == 0 && !showArtist && albumImage.drawable != null) albumMotion.start() else albumMotion.stop()
        if (mediaTab == 0 && showArtist && artistPaths.isNotEmpty()) {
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
        artistImage.setImageBitmap(bitmap)
        artistImage.alpha = 1f
        artistImage.visibility = View.VISIBLE
        artistImageNext.setImageDrawable(null)
        artistImageNext.alpha = 0f
        artistImageNext.visibility = View.INVISIBLE
        artistPlaceholder.visibility = if (bitmap == null) View.VISIBLE else View.GONE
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
        view.transparentBackground = false
        activity.hiddenLyricsHost?.addView(view, FrameLayout.LayoutParams(-1, -1))
        view.visibility = View.GONE
    }

    private class ArtworkFrame(context: android.content.Context) :
        FrameLayout(context) {
        var appearance = 0
            set(value) { field = value; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun dispatchDraw(canvas: Canvas) {
            if (appearance == 0) return super.dispatchDraw(canvas)
            val side = min(width, height).toFloat()
            val offsetX = (width - side) / 2f
            val offsetY = (height - side) / 2f
            val inset = side * if (appearance == 5 || appearance == 6) .09f else .055f
            val area = RectF(inset, inset, side - inset, if (appearance == 5) side * .78f else side - inset)
            val path = Path().apply {
                if (appearance == 1 || appearance == 2) addOval(area, Path.Direction.CW)
                else addRoundRect(area, side * .025f, side * .025f, Path.Direction.CW)
            }
            canvas.save()
            canvas.translate(offsetX, offsetY)
            canvas.clipPath(path)
            canvas.translate(-offsetX, -offsetY)
            super.dispatchDraw(canvas)
            canvas.restore()
            canvas.save()
            canvas.translate(offsetX, offsetY)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side * .008f
            paint.color = Color.argb(160, 245, 248, 248)
            canvas.drawPath(path, paint)
            if (appearance == 1 || appearance == 2) {
                if (appearance == 2) {
                    for (ring in 1..4) canvas.drawCircle(side / 2f, side / 2f, side * (.17f + ring * .065f), paint)
                }
                paint.style = Paint.Style.FILL
                paint.color = 0xff202327.toInt()
                canvas.drawCircle(side / 2f, side / 2f, side * .048f, paint)
                paint.color = Color.LTGRAY
                canvas.drawCircle(side / 2f, side / 2f, side * .014f, paint)
            } else if (appearance == 3 || appearance == 4) {
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(210, 24, 25, 27)
                canvas.drawRoundRect(RectF(side * .10f, side * .60f, side * .90f, side * .85f), side * .025f, side * .025f, paint)
                for (x in listOf(.32f, .68f)) {
                    paint.color = Color.LTGRAY
                    canvas.drawCircle(side * x, side * .71f, side * .07f, paint)
                    paint.color = 0xff282828.toInt()
                    canvas.drawCircle(side * x, side * .71f, side * .026f, paint)
                }
            }
            paint.style = Paint.Style.FILL
            if (appearance == 6) {
                paint.color = Color.argb(180, 250, 250, 250)
                canvas.drawRect(0f, side * .88f, side, side, paint)
            }
            canvas.restore()
        }
    }

    private companion object {
        const val ARTIST_CAROUSEL_INTERVAL_MS = 5_000L
    }
}

internal const val OVERLAY_AUTO_HIDE_MS = 3_500L

internal fun View.fadePlayerControls() {
    animate().cancel()
    animate().alpha(0f).setDuration(220)
        .withEndAction { visibility = View.INVISIBLE }.start()
}
