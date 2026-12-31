package j5i.spatial8d.feature.ui

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.palette.graphics.Palette
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.children
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.core.RadioStation
import j5i.spatial8d.data.PlayMode
import j5i.spatial8d.feature.playback.next
import j5i.spatial8d.feature.playback.previous
import j5i.spatial8d.feature.playback.showPlaylist
import j5i.spatial8d.feature.playback.togglePlaybackRecording
import j5i.spatial8d.feature.source.downloadOnlineFavorite
import j5i.spatial8d.feature.source.openCurrentRadioSchedule
import j5i.spatial8d.feature.source.ensureRadioArt
import j5i.spatial8d.feature.source.importedStations
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.updatePlaybackIcon
import kotlin.math.min
import kotlin.math.roundToInt

internal fun sleepCountdownSeconds(deadlineMillis: Long, nowMillis: Long): Long =
    ((deadlineMillis - nowMillis).coerceAtLeast(0L) + 999L) / 1000L

/**
 * 独立播放页：媒体区（专辑/歌手/歌词）、快捷入口、标题进度、播放控制与底部四项固定功能。
 */
internal class PlayerPage(private val activity: MainActivity) {
    private val artistStore = ArtistImageStore(activity)
    private val mediaTouchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val edgeLight = PlayerEdgeLight(activity).apply { loadSettings() }
    private var edgeLightPlaying = false
    internal val root: LinearLayout = object : LinearLayout(activity) {
        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (edgeLight.draw(canvas, width, height,
                    edgeLightPlaying && activity.pageActive && isShown && windowVisibility == View.VISIBLE)) {
                postInvalidateOnAnimation()
            }
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        clipToPadding = false
        clipToOutline = activity.preferences.getBoolean(EDGE_LIGHT_ENABLED, false)
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, edgeLight.cornerRadius)
            }
        }
        ThemeUi.applyBackground(this, activity.palette)
        isClickable = true
    }

    private var mediaTab = activity.preferences.getInt("playerLastTab", 0).coerceIn(0, 3)
    private var showArtist = false
    private var artworkStyle = activity.preferences.getInt("playerArtworkStyle", 0)
        .coerceIn(0, ArtworkFrame.ARTWORK_STYLE_COUNT - 1)
    private var mediaSwipeDownX = 0f
    private var mediaSwipeDownY = 0f
    private var mediaSwipeHandled = false
    private val topBar: LinearLayout
    private val topTitleView = TextView(activity)
    private val tabHost: LinearLayout
    private lateinit var actionHost: LinearLayout
    private val footer: LinearLayout
    private val albumTab = TextView(activity)
    private val artworkControls = LinearLayout(activity)
    private val artworkPosition = TextView(activity)
    private val artworkStyleButton = TextView(activity)
    private val artworkMotionButton = ImageButton(activity)
    private val lyricsControls = LinearLayout(activity)
    private val visualTab = TextView(activity)
    private val lyricsTab = TextView(activity)
    private val captionTab = TextView(activity)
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
    private val captionScroll = android.widget.ScrollView(activity).apply {
        background = null
        visibility = View.GONE
    }
    private val captionTextSize = 15f
    private val captionHost = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = null
    }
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
    private val favoriteButton: LinearLayout
    private val timerButton: LinearLayout
    private val commentButton: LinearLayout
    private var shownSleepCountdown: Long? = null
    private val searchButton: LinearLayout
    private val listButton: LinearLayout
    private val recordButton: LinearLayout
    private val recordIcon: ImageView
    private val recordLabel: TextView
    private val favoriteIcon: ImageView
    private val favoriteLabel: TextView
    private val loopLabel: TextView
    private val styleButton: LinearLayout
    private val transformButton: LinearLayout
    private val equalizerButton: LinearLayout
    private val stemMixButton: LinearLayout
    private val dualButton: LinearLayout
    private val exportButton: LinearLayout
    private val exportIcon: ImageView
    private val exportLabel: TextView
    private var albumKey: String? = null
    private var artistKey: String? = null
    private var liveStationId = ""
    private var liveStation: RadioStation? = null
    private var artistPaths = listOf<String>()
    private var refreshedLyricsArtwork = false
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
            if (!canRunMediaCarousel()) return
            advanceMediaArtwork(1)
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
        favoriteButton = bottomAction(R.drawable.ic_mini_heart, activity.t("ui.favorite.add")) {
            activity.toggleCurrentFavorite()
        }
        favoriteIcon = favoriteButton.getChildAt(0) as ImageView
        favoriteLabel = favoriteButton.getChildAt(1) as TextView
        timerButton = bottomAction(R.drawable.ic_timer, activity.t("player.sleep_timer")) {
            activity.showSleepTimerSheet()
        }
        commentButton = bottomAction(R.drawable.ic_comment, activity.t("source.comments")) {
            activity.showCurrentTrackComments()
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
        styleButton = activity.audioControlDropdown(R.drawable.ic_orbit, activity.t("space.style")) {
            activity.homePresetButton.performClick()
        }
        transformButton = activity.audioControlDropdown(R.drawable.ic_audio_lines, activity.t("transform")) {
            activity.homePitchButton.performClick()
        }
        equalizerButton = activity.audioControlDropdown(R.drawable.ic_equalizer, activity.t("player.equalizer")) {
            activity.showEqualizerPresetPicker()
        }
        stemMixButton = shortcut(R.drawable.ic_audio_lines, activity.t("player.stem_mix")) {
            activity.showVocalBalanceSheet()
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
        footer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ThemeUi.surfaceDrawable(activity, activity.palette, 0f)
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
        background = ThemeUi.surfaceDrawable(activity, activity.palette, 0f)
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
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeUi.bgDrawable(activity, activity.palette.control, 11f)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { action() }
            setPadding(ThemeUi.dp(activity, 6f), 0, ThemeUi.dp(activity, 6f), 0)
            addView(ImageView(activity).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(activity.palette.accent)
                tag = "homeAccentIcon"
                layoutParams = LinearLayout.LayoutParams(
                    ThemeUi.dp(activity, 15f), ThemeUi.dp(activity, 15f)
                )
            })
            addView(TextView(activity).apply {
                text = label
                textSize = ThemeUi.TEXT_META
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(activity.palette.text)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(ThemeUi.dp(activity, 5f), 0, 0, 0)
                tag = "homeMenuLabel"
            }, LinearLayout.LayoutParams(0, -2, 1f))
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

    private fun build() {
        val close = iconButton(R.drawable.ic_chevron_down, activity.t("close"), action = {
            activity.closePlayerPage()
        })
        topBar.addView(close)
        topBar.addView(topTitleView.apply {
            textSize = ThemeUi.TEXT_TITLE
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(activity.palette.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(0, -2, 1f))
        // 右侧留出与关闭按钮等宽的占位，保证标题仍在整行居中。
        topBar.addView(View(activity), LinearLayout.LayoutParams(
            ThemeUi.dp(activity, 38f), 1
        ))
        root.addView(topBar)

        listOf(albumTab, visualTab, lyricsTab, captionTab).forEachIndexed { index, tab ->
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
        captionTab.text = activity.t("player.tab.caption")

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
        artworkMotionButton.apply {
            setImageResource(R.drawable.ic_orbit)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = activity.t("player.image.motion")
            background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
            imageTintList = ColorStateList.valueOf(activity.palette.accent)
            tag = "homeAccentIcon"
            setPadding(ThemeUi.dp(activity, 8f), ThemeUi.dp(activity, 8f),
                ThemeUi.dp(activity, 8f), ThemeUi.dp(activity, 8f))
            alpha = 0f
            visibility = View.INVISIBLE
            setOnClickListener {
                val enabled = !activity.preferences.getBoolean("playerImageMotion", true)
                activity.preferences.edit().putBoolean("playerImageMotion", enabled).apply()
                refresh()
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
        captionScroll.addView(captionHost, FrameLayout.LayoutParams(-1, -2))
        mediaHost.addView(captionScroll, FrameLayout.LayoutParams(-1, -1))
        mediaHost.addView(liveCaption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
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
        mediaHost.addView(artworkMotionButton, FrameLayout.LayoutParams(ThemeUi.dp(activity, 36f),
            ThemeUi.dp(activity, 36f), Gravity.TOP or Gravity.START).apply {
            topMargin = ThemeUi.dp(activity, 6f)
            leftMargin = ThemeUi.dp(activity, 6f)
        })
        listOf(albumFrame, artistFrame, lyricsHost, captionScroll).forEach(::installMediaSwipe)
        content.addView(mediaHost)

        val shortcuts = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ThemeUi.space(activity, 8f), 0, 0)
        }
        listOf(styleButton, transformButton, equalizerButton).forEachIndexed { index, button ->
            shortcuts.addView(button, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(activity, 34f), 1f).apply {
                if (index > 0) leftMargin = ThemeUi.space(activity, 4f)
            })
        }
        content.addView(shortcuts)
        val secondary = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ThemeUi.dp(activity, 5f), 0, 0)
        }
        listOf(dualButton, stemMixButton, exportButton).forEachIndexed { index, view ->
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
        titleView.visibility = View.GONE
        subtitleView.visibility = View.GONE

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
        activity.bindPlaybackSeek(seek) { target -> currentTime.text = activity.time(target) }
        ThemeUi.configurePlaybackSeekBar(seek, activity.palette)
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
                val actionCount = actionHost.children.count { it.visibility != View.GONE }.coerceAtLeast(1)
                val cell = (view.width - 2 * inset - (actionCount - 1) * gap) / actionCount.toFloat()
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
        listOf(loopButton, favoriteButton, timerButton, commentButton, searchButton, listButton).forEachIndexed { index, action ->
            actionHost.addView(action, LinearLayout.LayoutParams(0, ThemeUi.controlHeight(activity, 48f), 1f).apply {
                if (index > 0) leftMargin = ThemeUi.space(activity, 4f)
            })
        }
        footer.addView(actionHost)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(footer) { view, insets ->
            val inset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(0, 0, 0, inset)
            insets
        }
        root.addView(footer, LinearLayout.LayoutParams(-1, -2))

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            edgeLight.updateCornerRadius(insets.toWindowInsets())
            view.invalidateOutline()
            view.invalidate()
            val safe = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, 0)
            insets
        }
        selectTab(mediaTab)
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
        val tabs = listOf(albumTab, visualTab, lyricsTab, captionTab)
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

    private fun selectTab(index: Int, remember: Boolean = true) {
        updateTabVisibility()
        val tabCount = if (captionAvailable()) 4 else 3
        mediaTab = ((index % tabCount) + tabCount) % tabCount
        if (remember) activity.preferences.edit().putInt("playerLastTab", mediaTab).apply()
        applyTabStyles()
        hideArtworkOverlay()
        artworkStyleButton.text = artworkStyleNames()[artworkStyle] + " ↕"
        hideLyricsOverlay()
        albumFrame.appearance = artworkStyle
        artistFrame.appearance = artworkStyle
        albumFrame.visibility = if (mediaTab == 0 && !showArtist) View.VISIBLE else View.GONE
        artistFrame.visibility = if (!activity.isLive && mediaTab == 0 && showArtist) View.VISIBLE else View.GONE
        visualHost.visibility = if (!activity.isLive && mediaTab == 1) View.VISIBLE else View.GONE
        lyricsHost.visibility = if (!activity.isLive && mediaTab == 2) View.VISIBLE else View.GONE
        val showCaption = captionAvailable() && mediaTab == 3
        captionScroll.visibility = if (showCaption) View.VISIBLE else View.GONE
        if (!activity.isLive && mediaTab == 1) activity.attachVisualizerView(visualHost)
        else activity.detachVisualizer()
        if (!activity.isLive && mediaTab == 2) {
            applyLyricsAppearance()
            activity.attachLyricsView(lyricsHost)
        }
        if (canRunMediaCarousel()) scheduleArtistCarousel() else stopArtistCarousel()
        refreshImageMotion()
    }

    private fun applyLyricsAppearance() {
        val creative = activity.visualizerView.creative
        val lyrics = activity.lyricsView
        lyrics.dark = activity.dark
        lyrics.transparentBackground = true
        lyrics.backgroundAlpha = creative.lyricBackgroundAlpha
        lyrics.backgroundBlur = creative.lyricBackgroundBlur.toFloat()
        lyrics.applyVisualStyle(activity.detailLyricLines(), creative.lyricEffect, creative.lyricFontSize)
    }

    private fun captionAvailable(): Boolean = activity.isLive && activity.offlineAsrEnabled &&
        j5i.spatial8d.audio.OfflineAsrModels.directory(activity) != null

    private fun updateTabVisibility() {
        val live = activity.isLive
        tabHost.visibility = if (live && !captionAvailable()) View.GONE else View.VISIBLE
        albumTab.visibility = View.VISIBLE
        visualTab.visibility = if (live) View.GONE else View.VISIBLE
        lyricsTab.visibility = if (live) View.GONE else View.VISIBLE
        captionTab.visibility = if (captionAvailable()) View.VISIBLE else View.GONE
    }

    internal fun updateLiveCaption(text: String) {
        val pending = text.trim()
        if (pending.isBlank()) {
            captionHost.removeAllViews()
            return
        }
        val lines = pending.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return
        val existing = (0 until captionHost.childCount).mapNotNull {
            captionHost.getChildAt(it) as? TextView
        }.map { it.text.toString() }
        if (existing == lines) return
        captionHost.removeAllViews()
        lines.forEach { line ->
            captionHost.addView(ThemeUi.text(activity, line, captionTextSize, activity.palette).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(ThemeUi.dp(activity, 16f), ThemeUi.dp(activity, 5f),
                    ThemeUi.dp(activity, 16f), ThemeUi.dp(activity, 5f))
                maxLines = Int.MAX_VALUE
                ellipsize = null
                setTextColor(activity.palette.accent)
            })
        }
        captionScroll.post { captionScroll.fullScroll(View.FOCUS_DOWN) }
    }

    internal fun appendLiveCaption(text: String) {
        val pending = text.trim()
        if (pending.isBlank()) return
        if (captionHost.childCount > 0) {
            val previous = captionHost.getChildAt(captionHost.childCount - 1) as? TextView
            if (previous?.text?.toString() == pending) return
        }
        val caption = ThemeUi.text(activity, pending, captionTextSize, activity.palette).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ThemeUi.dp(activity, 16f), ThemeUi.dp(activity, 5f),
                ThemeUi.dp(activity, 16f), ThemeUi.dp(activity, 5f))
            maxLines = Int.MAX_VALUE
            ellipsize = null
        }
        caption.setTextColor(activity.palette.accent)
        captionHost.addView(caption)
        while (captionHost.childCount > 200) captionHost.removeViewAt(0)
        captionScroll.post { captionScroll.fullScroll(View.FOCUS_DOWN) }
    }

    internal fun selectLyricsTab(remember: Boolean = true) = selectTab(2, remember)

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
        if (mediaTab != 0 || root.visibility != View.VISIBLE) return
        activity.main.removeCallbacks(artworkHideTask)
        if (!activity.isLive) fadeInOverlay(artworkControls)
        fadeInOverlay(artworkStyleButton)
        fadeInOverlay(artworkMotionButton)
        activity.main.postDelayed(artworkHideTask, OVERLAY_AUTO_HIDE_MS)
    }

    private fun hideArtworkOverlay() {
        activity.main.removeCallbacks(artworkHideTask)
        listOf(artworkControls, artworkStyleButton, artworkMotionButton).forEach {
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

    /** 进入播放页默认隐藏悬浮控件，保持封面干净；触摸媒体区域后才短暂唤出并自动淡化。 */
    internal fun onPageShown() {
        hideArtworkOverlay()
        hideLyricsOverlay()
    }

    internal fun refreshEdgeLightSettings() {
        edgeLight.loadSettings()
        root.clipToOutline = activity.preferences.getBoolean(EDGE_LIGHT_ENABLED, false)
        activity.updatePlayerSystemBars()
        androidx.core.view.ViewCompat.requestApplyInsets(root)
        root.invalidate()
    }

    internal fun hideOverlays() {
        hideArtworkOverlay()
        hideLyricsOverlay()
    }

    private fun artworkStyleNames() =
        (0 until ArtworkFrame.ARTWORK_STYLE_COUNT).map { activity.t("player.artwork.style.$it") }

    private fun setArtworkStyle(index: Int) {
        artworkStyle = (index % ArtworkFrame.ARTWORK_STYLE_COUNT +
            ArtworkFrame.ARTWORK_STYLE_COUNT) % ArtworkFrame.ARTWORK_STYLE_COUNT
        activity.preferences.edit().putInt("playerArtworkStyle", artworkStyle).apply()
        albumFrame.appearance = artworkStyle
        artistFrame.appearance = artworkStyle
        artworkStyleButton.text = artworkStyleNames()[artworkStyle] + " ↕"
    }

    private fun advanceArtwork(direction: Int) {
        advanceMediaArtwork(direction)
        stopArtistCarousel()
        scheduleArtistCarousel()
    }

    private fun advanceMediaArtwork(direction: Int) {
        if (artworkQueue.isEmpty()) return
        artworkIndex = (artworkIndex + direction + artworkQueue.size) % artworkQueue.size
        showArtworkItem()
    }

    private fun showArtworkItem() {
        val path = artworkQueue.getOrNull(artworkIndex).orEmpty()
        showArtist = path.isNotEmpty()
        if (showArtist) {
            val selected = artistIndex.takeIf { artistPaths.getOrNull(it) == path }
                ?: artistPaths.indexOf(path)
            if (selected >= 0) artistIndex = selected
            loadArtistBitmap(path) { bitmap ->
                setArtistBitmap(bitmap)
                if (!refreshedLyricsArtwork) activity.lyricsView.setArtwork(bitmap)
                refreshImageMotion()
            }
        } else {
            ++artistLoadGeneration
        }
        val showArtistOnTab = mediaTab == 0 && showArtist && !activity.isLive
        albumFrame.visibility = if (mediaTab == 0 && !showArtistOnTab) View.VISIBLE else View.GONE
        artistFrame.visibility = if (showArtistOnTab) View.VISIBLE else View.GONE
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
                    if (mediaSwipeHandled) true
                    else if (mediaTab == 0 && (view === albumFrame || view === artistFrame) &&
                        kotlin.math.abs(dy) > mediaTouchSlop * 2 && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f) {
                        mediaSwipeHandled = true
                        setArtworkStyle(artworkStyle + if (dy < 0) 1 else -1)
                        true
                    } else if (!activity.isLive && kotlin.math.abs(dx) > mediaTouchSlop &&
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
        if (live && mediaTab != 0 && !(captionAvailable() && mediaTab == 3)) selectTab(0)
        if (!live && mediaTab == 3) selectTab(0)
        updateTabVisibility()
        if (mediaTab != 0) hideArtworkOverlay()
        if (live) artworkControls.visibility = View.INVISIBLE
        if (live || mediaTab != 2) hideLyricsOverlay()
        val artworkTab = mediaTab == 0
        val showArtistOnTab = artworkTab && showArtist && !live
        albumFrame.visibility = if (artworkTab && !showArtistOnTab) View.VISIBLE else View.GONE
        artistFrame.visibility = if (showArtistOnTab) View.VISIBLE else View.GONE
        visualHost.visibility = if (!live && mediaTab == 1) View.VISIBLE else View.GONE
        lyricsHost.visibility = if (!live && mediaTab == 2) View.VISIBLE else View.GONE
        liveCaption.visibility = if (live && mediaTab == 0) View.VISIBLE else View.GONE
        dualButton.visibility = if (live) View.GONE else View.VISIBLE
        stemMixButton.visibility = if (live) View.GONE else View.VISIBLE
        if (live) {
            detachLyrics()
            activity.detachVisualizer()
            liveCaption.text = activity.t("ui.radio.processing")
        }
        if (!live && root.visibility == View.VISIBLE && mediaTab == 1) {
            activity.attachVisualizerView(visualHost)
        }
        if (!live && root.visibility == View.VISIBLE && mediaTab == 2 && activity.lyricsFullscreenDialog?.isShowing != true) {
            applyLyricsAppearance()
            activity.attachLyricsView(lyricsHost)
        }
        val player = activity.service?.player?.takeUnless { live }
        val playing = if (live) activity.service?.radio?.isPlaying == true else player?.isPlaying == true
        edgeLightPlaying = playing
        if (root.isShown) root.invalidate()
        albumFrame.setSpinning(playing)
        artistFrame.setSpinning(playing)
        val station = if (live) {
            if (liveStationId != activity.currentStationId) {
                liveStationId = activity.currentStationId
                liveStation = activity.importedStations().firstOrNull { it.id == liveStationId }
            }
            liveStation
        } else null
        val displayedTitle = if (live) station?.name ?: activity.t("radio.name")
            else activity.currentItem?.let { item ->
                j5i.spatial8d.audio.Lyrics.displayTitleWithArtist(item.name, item.artist)
            } ?: activity.t("no.song")
        topTitleView.text = displayedTitle
        titleView.text = displayedTitle
        val artist = activity.currentItem?.artist.orEmpty()
        subtitleView.text = if (live) listOfNotNull(station?.region, station?.city, station?.note)
            .filter { it.isNotBlank() }.distinct().joinToString(" · ").ifBlank { activity.t("ui.radio.live") }
            else artist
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
            activity.seeking -> currentTime.text?.toString() ?: activity.time(player?.position ?: 0.0)
            else -> activity.time(activity.service?.playbackPosition ?: 0.0)
        }
        durationTime.text = if (live) activity.t("status.playing").takeIf { playing } ?: activity.playbackStatus
            else activity.time(activity.service?.playbackDuration ?: 0.0)
        seek.isEnabled = !live
        ThemeUi.setPlaybackSeekBarPlaying(seek, playing && !live && activity.pageActive)
        seek.visibility = if (live) View.GONE else View.VISIBLE
        if (live || !activity.seeking) {
            val position = activity.service?.playbackPosition ?: 0.0
            val effectiveDuration = activity.service?.playbackDuration ?: 0.0
            seek.progress = if (effectiveDuration > 0.0) {
                (position / effectiveDuration * 1000).toInt()
            } else 0
        }
        loopLabel.text = if (live) activity.t("live.lines") else activity.modeText()
        loopButton.contentDescription = loopLabel.text
        (loopButton.getChildAt(0) as ImageView).setImageResource(if (live) R.drawable.ic_list_music else when (activity.currentMode()) {
            PlayMode.LOOP_LIST -> R.drawable.ic_mini_loop
            PlayMode.LOOP_ONE -> R.drawable.ic_mini_loop1
            PlayMode.SHUFFLE -> R.drawable.ic_mini_shuffle
        })
        val favorite = if (live) {
            val stationId = activity.currentStationId
            stationId.isNotBlank() && runCatching {
                org.json.JSONArray(activity.preferences.getString("pinnedRadioStations", "[]"))
            }.getOrDefault(org.json.JSONArray()).let { pinned ->
                (0 until pinned.length()).any { pinned.optString(it) == stationId }
            }
        } else activity.currentItem?.let { activity.musicStore.isFavorite(it.id) } == true
        val favoriteKey = if (favorite) "ui.favorite.remove" else "ui.favorite.add"
        favoriteLabel.text = activity.t(favoriteKey)
        favoriteIcon.setImageResource(if (favorite) R.drawable.ic_mini_heart_filled else R.drawable.ic_mini_heart)
        favoriteIcon.imageTintList = ColorStateList.valueOf(
            if (favorite) activity.palette.accent else activity.palette.sub)
        favoriteButton.contentDescription = favoriteLabel.text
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
        commentButton.visibility = if (live) View.GONE else View.VISIBLE
        commentButton.isEnabled = activity.currentItem != null
        commentButton.alpha = if (commentButton.isEnabled) 1f else .4f
        refreshSleepTimerLabel(force = true)
        timerButton.isSelected = timerActive
        (timerButton.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(
            if (timerActive) activity.palette.accent else activity.palette.sub)
        val recording = if (live) activity.recordingKind == "playback" else activity.isMicRecording()
        recordLabel.text = activity.t(if (recording) "playlist.record.stop" else if (live) "ui.record.radio" else "playlist.record")
        recordIcon.setImageResource(if (recording) R.drawable.ic_record_stop else R.drawable.ic_record)
        recordButton.contentDescription = recordLabel.text
        activity.setMenuLabel(styleButton, activity.spaceStyleLabel())
        activity.setMenuLabel(transformButton, activity.pitchStyleLabel())
        activity.setMenuLabel(equalizerButton, activity.equalizerStyleLabel())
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
                            refreshImageMotion()
                        }
                    }
                }
            }
            artistKey = null
            artistPaths = emptyList()
            showArtist = false
            ++artistLoadGeneration
            setArtistBitmap(null)
            activity.lyricsView.setArtwork(null)
            stopArtistCarousel()
            refreshImageMotion()
            return
        }
        val currentAlbumKey = activity.currentItem?.let { "${it.id}:${activity.musicStore.coverFor(it)}" } ?: ""
        val albumChanged = currentAlbumKey != albumKey
        refreshedLyricsArtwork = false
        if (currentAlbumKey != albumKey) {
            albumKey = currentAlbumKey
            val bitmap = activity.coverBytesForDataset()?.let {
                BitmapFactory.decodeByteArray(it, 0, it.size)
            }
            resetImagePresentation(albumImage)
            albumImage.setImageBitmap(bitmap)
            ThemeUi.playbackAccent = bitmap?.let { dominantCoverColor(it, activity.dark) } ?: activity.palette.accent
            ThemeUi.configurePlaybackSeekBar(activity.seek, activity.palette)
            ThemeUi.configurePlaybackSeekBar(seek, activity.palette)
            activity.lyricsView.setArtwork(bitmap)
            refreshedLyricsArtwork = true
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
        if (canRunMediaCarousel()) scheduleArtistCarousel() else stopArtistCarousel()
        refreshImageMotion()
    }

    private fun refreshSleepTimerLabel(force: Boolean = false) {
        val remaining = if (activity.sleepTimerTask != null) {
            sleepCountdownSeconds(activity.sleepTimerDeadline, SystemClock.elapsedRealtime())
        } else null
        if (!force && remaining == shownSleepCountdown) return
        shownSleepCountdown = remaining
        val title = activity.t("player.sleep_timer")
        val countdown = remaining?.let { activity.time(it.toDouble()) }
        (timerButton.getChildAt(1) as TextView).text = countdown ?: title
        timerButton.contentDescription = if (countdown == null) title
            else "$title · ${activity.t("player.sleep_timer.remaining").format(countdown)}"
    }

    fun refreshProgress() {
        if (root.visibility == View.VISIBLE) refreshSleepTimerLabel()
        val live = activity.isLive
        val player = activity.service?.player
        val playing = if (live) activity.service?.radio?.isPlaying == true else player?.isPlaying == true
        currentTime.text = when {
            live -> "● LIVE · ${activity.t("ui.radio.live")}"
            activity.seeking -> currentTime.text?.toString() ?: activity.time(player?.position ?: 0.0)
            else -> activity.time(activity.service?.playbackPosition ?: 0.0)
        }
        durationTime.text = if (live) activity.t("status.playing").takeIf { playing } ?: activity.playbackStatus
            else activity.time(activity.service?.playbackDuration ?: 0.0)
        seek.isEnabled = !live
        ThemeUi.setPlaybackSeekBarPlaying(seek, playing && !live && activity.pageActive)
        if (live || !activity.seeking) {
            val position = activity.service?.playbackPosition ?: 0.0
            val duration = activity.service?.playbackDuration ?: 0.0
            seek.progress = if (duration > 0.0) (position / duration * 1000.0).toInt() else 0
        }
    }

    private fun dominantCoverColor(bitmap: Bitmap, darkBackground: Boolean): Int {
        val swatches = Palette.from(bitmap).maximumColorCount(24).generate().swatches
        val dominant = swatches.maxByOrNull { it.population }
        val dominantColor = dominant?.rgb ?: activity.palette.accent
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(dominantColor, hsv)
        if (darkBackground && hsv[2] < .22f) hsv[2] = .52f.coerceAtLeast(hsv[2] + .30f)
        if (!darkBackground && (hsv[1] < .12f || hsv[2] > .82f)) {
            hsv[1] = maxOf(hsv[1], .30f)
            hsv[2] = hsv[2].coerceAtMost(.58f)
        }
        return android.graphics.Color.HSVToColor(hsv)
    }

    fun refreshTheme() {
        ThemeUi.configurePlaybackSeekBar(seek, activity.palette)
        ThemeUi.applyBackground(root, activity.palette)
        topBar.background = ThemeUi.surfaceDrawable(activity, activity.palette, 0f)
        footer.background = ThemeUi.surfaceDrawable(activity, activity.palette, 0f)
        artworkControls.background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
        ThemeUi.applyTheme(root, activity.palette)
        artworkStyleButton.background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
        artworkStyleButton.setTextColor(activity.palette.accent)
        artworkMotionButton.background = ThemeUi.bgDrawable(activity, overlayPillColor(), 18f)
        artworkMotionButton.imageTintList = ColorStateList.valueOf(activity.palette.accent)
        activity.tintHomeControlIcons(root)
        applyTabStyles()
        refresh()
    }

    internal fun containsLyrics(view: View): Boolean = view.parent === lyricsHost
    internal fun containsVisualizer(view: View): Boolean = view.parent === visualHost

    private fun canRunMediaCarousel(): Boolean =
        !activity.isLive && root.visibility == View.VISIBLE &&
            (mediaTab == 0 || mediaTab == 2) && activity.pageActive && artworkQueue.size > 1

    private fun updateArtistFrameDescription() {
        val title = activity.t("artist.image.title")
        artistFrame.contentDescription = if (artistPaths.size > 1)
            "$title ${artistIndex + 1}/${artistPaths.size}" else title
    }

    private fun scheduleArtistCarousel() {
        if (!canRunMediaCarousel() || artistCarouselScheduled) return
        artistCarouselScheduled = true
        activity.main.postDelayed(artistCarouselTick, ARTIST_CAROUSEL_INTERVAL_MS)
    }

    internal fun stopArtistCarousel() {
        artistCarouselScheduled = false
        activity.main.removeCallbacks(artistCarouselTick)
    }

    internal fun restartArtistCarouselIfNeeded() {
        if (canRunMediaCarousel()) scheduleArtistCarousel()
    }

    internal fun stopImageMotion() {
        albumMotion.stop()
        artistMotion.stop()
        artistNextMotion.stop()
    }

    private fun refreshImageMotion() {
        val enabled = activity.preferences.getBoolean("playerImageMotion", true)
        artworkMotionButton.isSelected = enabled
        artworkMotionButton.imageTintList = ColorStateList.valueOf(
            if (enabled) activity.palette.accent else activity.palette.faint)
        artworkMotionButton.contentDescription = activity.t("player.image.motion") + " · " + activity.t(
            if (enabled) "player.image.motion.on" else "player.image.motion.off")
        if (!enabled || root.visibility != View.VISIBLE || !activity.pageActive) {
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
        val previous = (artistImage.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        if (previous != null && previous.sameAs(bitmap)) return
        if (previous != null && bitmap != null && artistImage.isShown) {
            artistImageNext.setImageBitmap(bitmap)
            animatePlayerImageChange(artistImage, artistImageNext, nextPlayerImageTransition()) {
                artistImage.setImageBitmap(bitmap)
                artistImage.alpha = 1f
                artistImage.visibility = View.VISIBLE
                artistImageNext.setImageDrawable(null)
                artistImageNext.visibility = View.INVISIBLE
            }
        } else {
            resetImagePresentation(artistImage)
            resetImagePresentation(artistImageNext)
            artistImage.setImageBitmap(bitmap)
            artistImage.alpha = 1f
            artistImage.visibility = View.VISIBLE
            artistImageNext.setImageDrawable(null)
            artistImageNext.alpha = 0f
            artistImageNext.visibility = View.INVISIBLE
        }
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
            set(value) {
                field = value
                updateSpin()
                invalidate()
            }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var spinning = false
        private var spinAngle = 0f
        private var spinAnimator: ValueAnimator? = null

        /** 播放状态由外部同步：CD/黑胶旋转封面，磁带/盘带旋转卷轴。 */
        fun setSpinning(value: Boolean) {
            spinning = value
            updateSpin()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            updateSpin()
        }

        override fun onVisibilityChanged(changedView: View, visibility: Int) {
            super.onVisibilityChanged(changedView, visibility)
            updateSpin()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            stopSpin()
        }

        private fun updateSpin() {
            val shouldSpin = spinning && isAttachedToWindow && isShown &&
                appearance in SPINNING_STYLES && animationsEnabled()
            if (shouldSpin) {
                if (spinAnimator != null) return
                spinAnimator = ValueAnimator.ofFloat(spinAngle, spinAngle + 360f).apply {
                    duration = SPIN_PERIOD_MS
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener { animation ->
                        spinAngle = (animation.animatedValue as Float) % 360f
                        invalidate()
                    }
                    start()
                }
            } else {
                stopSpin()
            }
        }

        private fun stopSpin() {
            spinAnimator?.cancel()
            spinAnimator = null
        }

        private fun animationsEnabled(): Boolean =
            if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
            else Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f

        override fun dispatchDraw(canvas: Canvas) {
            if (appearance == 0) return super.dispatchDraw(canvas)
            val side = min(width, height).toFloat()
            if (side <= 0f) return super.dispatchDraw(canvas)
            val offsetX = (width - side) / 2f
            val offsetY = (height - side) / 2f
            canvas.save()
            canvas.translate(offsetX, offsetY)
            when (appearance) {
                1, 2 -> drawDisc(canvas, side, offsetX, offsetY)
                3 -> drawCassette(canvas, side, offsetX, offsetY)
                4 -> drawReelDeck(canvas, side, offsetX, offsetY)
                5 -> drawPolaroid(canvas, side, offsetX, offsetY)
                6 -> drawSleeve(canvas, side, offsetX, offsetY)
                7 -> drawFilm(canvas, side, offsetX, offsetY)
                8 -> drawHexagon(canvas, side, offsetX, offsetY)
            }
            canvas.restore()
        }

        /** 裁剪并绘制子视图（封面）；rotateCover 为 true 时围绕中心旋转。 */
        private fun drawClippedContent(
            canvas: Canvas,
            path: Path,
            side: Float,
            offsetX: Float,
            offsetY: Float,
            rotateCover: Boolean
        ) {
            canvas.save()
            canvas.clipPath(path)
            if (rotateCover) canvas.rotate(spinAngle, side / 2f, side / 2f)
            canvas.translate(-offsetX, -offsetY)
            super.dispatchDraw(canvas)
            canvas.restore()
        }

        private fun strokePath(canvas: Canvas, path: Path, side: Float) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side * .008f
            paint.color = Color.argb(160, 245, 248, 248)
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }

        private fun drawDisc(canvas: Canvas, side: Float, offsetX: Float, offsetY: Float) {
            val inset = side * .055f
            val area = RectF(inset, inset, side - inset, side - inset)
            val path = Path().apply { addOval(area, Path.Direction.CW) }
            drawClippedContent(canvas, path, side, offsetX, offsetY, rotateCover = true)
            strokePath(canvas, path, side)
            if (appearance == 2) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = side * .004f
                paint.color = Color.argb(120, 245, 248, 248)
                for (ring in 1..4) {
                    canvas.drawCircle(side / 2f, side / 2f, side * (.17f + ring * .065f), paint)
                }
                paint.style = Paint.Style.FILL
            }
            paint.color = 0xff202327.toInt()
            canvas.drawCircle(side / 2f, side / 2f, side * .048f, paint)
            paint.color = Color.LTGRAY
            canvas.drawCircle(side / 2f, side / 2f, side * .014f, paint)
        }

        /** 磁带机：封闭卡带壳，中央小窗内两个小卷轴。 */
        private fun drawCassette(canvas: Canvas, side: Float, offsetX: Float, offsetY: Float) {
            val inset = side * .06f
            val labelArea = RectF(inset, inset, side - inset, side * .70f)
            val labelPath = Path().apply {
                addRoundRect(labelArea, side * .025f, side * .025f, Path.Direction.CW)
            }
            drawClippedContent(canvas, labelPath, side, offsetX, offsetY, rotateCover = false)
            strokePath(canvas, labelPath, side)
            paint.color = Color.argb(235, 24, 25, 27)
            canvas.drawRoundRect(RectF(side * .10f, side * .62f, side * .90f, side * .90f),
                side * .03f, side * .03f, paint)
            paint.color = Color.argb(255, 12, 12, 14)
            canvas.drawRoundRect(RectF(side * .16f, side * .66f, side * .84f, side * .82f),
                side * .02f, side * .02f, paint)
            paint.color = Color.argb(120, 200, 200, 200)
            canvas.drawRect(side * .34f, side * .737f, side * .66f, side * .749f, paint)
            drawReel(canvas, side * .34f, side * .74f, side * .062f, spokes = 4)
            drawReel(canvas, side * .66f, side * .74f, side * .062f, spokes = 4)
            paint.color = Color.argb(140, 180, 180, 180)
            for (point in listOf(.13f to .65f, .87f to .65f, .13f to .87f, .87f to .87f)) {
                canvas.drawCircle(side * point.first, side * point.second, side * .011f, paint)
            }
        }

        /** 盘带机：外露的两个大卷轴，带旋转辐条与连接磁带。 */
        private fun drawReelDeck(canvas: Canvas, side: Float, offsetX: Float, offsetY: Float) {
            val inset = side * .06f
            val coverArea = RectF(inset, inset, side - inset, side * .50f)
            val coverPath = Path().apply {
                addRoundRect(coverArea, side * .025f, side * .025f, Path.Direction.CW)
            }
            drawClippedContent(canvas, coverPath, side, offsetX, offsetY, rotateCover = false)
            strokePath(canvas, coverPath, side)
            paint.color = Color.argb(235, 20, 22, 26)
            canvas.drawRoundRect(RectF(side * .04f, side * .56f, side * .96f, side * .92f),
                side * .03f, side * .03f, paint)
            paint.color = Color.argb(120, 200, 200, 200)
            canvas.drawRect(side * .28f, side * .795f, side * .72f, side * .807f, paint)
            drawReel(canvas, side * .28f, side * .64f, side * .145f, spokes = 6)
            drawReel(canvas, side * .72f, side * .64f, side * .145f, spokes = 6)
        }

        private fun drawReel(canvas: Canvas, cx: Float, cy: Float, radius: Float, spokes: Int) {
            paint.style = Paint.Style.FILL
            paint.color = Color.LTGRAY
            canvas.drawCircle(cx, cy, radius, paint)
            paint.color = 0xff282828.toInt()
            canvas.drawCircle(cx, cy, radius * .74f, paint)
            canvas.save()
            canvas.rotate(spinAngle, cx, cy)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = radius * .13f
            paint.color = Color.LTGRAY
            for (index in 0 until spokes) {
                canvas.drawLine(cx - radius * .55f, cy, cx + radius * .55f, cy, paint)
                canvas.rotate(360f / spokes, cx, cy)
            }
            canvas.restore()
            paint.style = Paint.Style.FILL
            paint.color = Color.LTGRAY
            canvas.drawCircle(cx, cy, radius * .20f, paint)
            paint.color = 0xff282828.toInt()
            canvas.drawCircle(cx, cy, radius * .08f, paint)
        }

        private fun drawPolaroid(canvas: Canvas, side: Float, offsetX: Float, offsetY: Float) {
            val inset = side * .09f
            paint.color = Color.argb(240, 250, 250, 250)
            canvas.drawRoundRect(RectF(inset * .55f, inset * .55f, side - inset * .55f,
                side - inset * .55f), side * .025f, side * .025f, paint)
            val area = RectF(inset, inset, side - inset, side * .78f)
            val path = Path().apply {
                addRoundRect(area, side * .02f, side * .02f, Path.Direction.CW)
            }
            drawClippedContent(canvas, path, side, offsetX, offsetY, rotateCover = false)
            strokePath(canvas, path, side)
        }

        private fun drawSleeve(canvas: Canvas, side: Float, offsetX: Float, offsetY: Float) {
            val inset = side * .09f
            val area = RectF(inset, inset, side - inset, side - inset)
            val path = Path().apply {
                addRoundRect(area, side * .025f, side * .025f, Path.Direction.CW)
            }
            drawClippedContent(canvas, path, side, offsetX, offsetY, rotateCover = false)
            strokePath(canvas, path, side)
            paint.color = Color.argb(180, 250, 250, 250)
            canvas.drawRect(0f, side * .88f, side, side, paint)
        }

        /** 胶片：黑边胶卷，上下两排齿孔，封面位于中部画格。 */
        private fun drawFilm(canvas: Canvas, side: Float, offsetX: Float, offsetY: Float) {
            val margin = side * .045f
            paint.color = Color.argb(235, 18, 18, 20)
            canvas.drawRoundRect(RectF(margin, margin, side - margin, side - margin),
                side * .02f, side * .02f, paint)
            val area = RectF(margin, side * .16f, side - margin, side * .84f)
            val path = Path().apply {
                addRoundRect(area, side * .012f, side * .012f, Path.Direction.CW)
            }
            drawClippedContent(canvas, path, side, offsetX, offsetY, rotateCover = false)
            val hole = side * .045f
            val step = (side * .80f) / (FILM_HOLES - 1)
            paint.color = Color.argb(235, 235, 235, 235)
            for (index in 0 until FILM_HOLES) {
                val x = side * .10f + step * index - hole / 2f
                canvas.drawRoundRect(RectF(x, side * .0775f, x + hole, side * .1225f),
                    hole * .2f, hole * .2f, paint)
                canvas.drawRoundRect(RectF(x, side * .8775f, x + hole, side * .9225f),
                    hole * .2f, hole * .2f, paint)
            }
        }

        private fun drawHexagon(canvas: Canvas, side: Float, offsetX: Float, offsetY: Float) {
            val radius = side / 2f - side * .04f
            val center = side / 2f
            val path = Path().apply {
                for (index in 0..6) {
                    val angle = Math.toRadians(-90.0 + index * 60.0)
                    val x = center + (radius * Math.cos(angle)).toFloat()
                    val y = center + (radius * Math.sin(angle)).toFloat()
                    if (index == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            drawClippedContent(canvas, path, side, offsetX, offsetY, rotateCover = false)
            strokePath(canvas, path, side)
        }

        companion object {
            const val ARTWORK_STYLE_COUNT = 9
            private const val SPIN_PERIOD_MS = 14_000L
            private const val FILM_HOLES = 8
            private val SPINNING_STYLES = setOf(1, 2, 3, 4)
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
