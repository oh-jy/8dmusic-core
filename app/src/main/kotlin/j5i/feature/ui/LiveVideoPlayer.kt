package j5i.spatial8d.feature.ui

import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.VideoView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.R
import j5i.spatial8d.ui.ThemeUi

internal class LiveVideoPlayer(private val activity: MainActivity) : FrameLayout(activity) {
    private val player = VideoView(activity)
    private val titleView = TextView(activity)
    private val loadingPanel = LinearLayout(activity)
    private val loadingText = TextView(activity)
    private val playButton = ImageButton(activity)
    private val fullscreenButton = ImageButton(activity)
    private var streams = emptyList<String>()
    private var streamIndex = 0
    private var channelTitle = ""

    var onFullscreen: ((String, List<String>, Int) -> Unit)? = null

    init {
        setBackgroundColor(Color.BLACK)
        background = ThemeUi.bgDrawable(activity, Color.BLACK, 14f)
        clipToOutline = true
        addView(player, LayoutParams(-1, -1, Gravity.CENTER))

        titleView.apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(ThemeUi.dp(activity, 10f), ThemeUi.dp(activity, 8f), ThemeUi.dp(activity, 46f), ThemeUi.dp(activity, 8f))
            setBackgroundColor(0x66000000)
        }
        addView(titleView, LayoutParams(-1, -2, Gravity.TOP))

        fullscreenButton.apply {
            setImageResource(R.drawable.ic_fullscreen)
            setColorFilter(Color.WHITE)
            background = null
            contentDescription = activity.t("video.fullscreen")
            setOnClickListener {
                if (streams.isNotEmpty()) onFullscreen?.invoke(channelTitle, streams, streamIndex)
            }
        }
        addView(fullscreenButton, LayoutParams(ThemeUi.dp(activity, 40f), ThemeUi.dp(activity, 40f), Gravity.TOP or Gravity.END))

        playButton.apply {
            setImageResource(R.drawable.video_play)
            setColorFilter(Color.WHITE)
            background = null
            visibility = View.GONE
            setOnClickListener {
                if (player.isPlaying) player.pause() else player.start()
                updatePlayState()
            }
        }
        addView(playButton, LayoutParams(ThemeUi.dp(activity, 56f), ThemeUi.dp(activity, 56f), Gravity.CENTER))

        loadingPanel.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0x99000000.toInt())
            visibility = View.GONE
            addView(ProgressBar(activity).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            }, LinearLayout.LayoutParams(ThemeUi.dp(activity, 34f), ThemeUi.dp(activity, 34f)))
            loadingText.apply {
                setTextColor(Color.WHITE)
                textSize = 11f
                gravity = Gravity.CENTER
            }
            addView(loadingText)
        }
        addView(loadingPanel, LayoutParams(-1, -1))

        setOnClickListener {
            if (streams.isEmpty()) return@setOnClickListener
            if (player.isPlaying) player.pause() else player.start()
            updatePlayState()
        }

        player.setOnPreparedListener { mediaPlayer ->
            loadingPanel.visibility = View.GONE
            mediaPlayer.start()
            updatePlayState()
        }
        player.setOnInfoListener { _, what, _ ->
            when (what) {
                android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START -> showLoading(activity.t("live.buffering"))
                android.media.MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START,
                android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END -> loadingPanel.visibility = View.GONE
            }
            true
        }
        player.setOnErrorListener { _, _, _ ->
            if (streamIndex + 1 in streams.indices) {
                streamIndex++
                showLoading(activity.t("live.switching"))
                player.setVideoURI(Uri.parse(streams[streamIndex]))
            } else {
                showLoading(activity.t("video.play_failed"))
                activity.toast(activity.t("video.play_failed"))
            }
            true
        }
        addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) = pause()
        })
    }

    fun play(title: String, urls: List<String>) {
        val candidates = urls.distinct().filter {
            runCatching {
                Uri.parse(it).scheme in listOf("http", "https")
            }.getOrDefault(false)
        }
        if (candidates.isEmpty()) {
            activity.toast(activity.t("live.failed"))
            return
        }
        channelTitle = title
        streams = candidates
        streamIndex = 0
        titleView.text = title
        showLoading(activity.t("live.loading"))
        playButton.visibility = View.GONE
        player.stopPlayback()
        player.setVideoURI(Uri.parse(candidates.first()))
    }

    fun pause() {
        if (player.isPlaying) player.pause()
        updatePlayState()
    }

    fun release() = player.stopPlayback()

    private fun showLoading(text: String) {
        loadingText.text = text
        loadingPanel.visibility = View.VISIBLE
    }

    private fun updatePlayState() {
        playButton.visibility = if (player.isPlaying) View.GONE else View.VISIBLE
        playButton.setImageResource(if (player.isPlaying) R.drawable.video_pause else R.drawable.video_play)
    }
}
