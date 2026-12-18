package j5i.spatial8d.audio

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.PlaybackHistoryStore
import j5i.spatial8d.data.PlaybackHistoryTracker
import j5i.spatial8d.data.isOnlineAudio
import j5i.spatial8d.provider.ProviderCredentials
import j5i.spatial8d.data.MusicStore
import j5i.spatial8d.data.PlayMode
import com.j5i.spatial8d.HttpMediaDataSource
import com.j5i.spatial8d.TsAdtsMediaDataSource
import java.util.concurrent.Executors
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.audio.timbre.TimbreController
import j5i.spatial8d.core.PcmBuffer
import j5i.spatial8d.core.timbre.InstrumentCatalog

/** 音频链路的唯一持有者，同时把真实播放状态同步给锁屏与通知栏。 */
class PlaybackService : Service() {
    private fun t(key: String) = AppLanguage.text(this, key)
    inner class Binder : android.os.Binder() {
        val service: PlaybackService get() = this@PlaybackService
    }

    interface Controls {
        fun play()
        fun pause()
        fun previous()
        fun next()
    }

    val player = SpatialPlayer(this)
    @Volatile var stemTracks: Pair<MusicItem, MusicItem>? = null
        private set
    val isStemMix get() = stemTracks != null
    @Volatile var stemGains: Pair<Float, Float> = 1f to 0.65f
        private set
    fun setStemMixGains(instrumental: Float, vocals: Float) {
        stemGains = instrumental.coerceIn(0f, 2f) to vocals.coerceIn(0f, 2f)
        player.setStemMixGains(stemGains.first, stemGains.second)
    }
    fun setVocalBalance(instrumental: Float, vocals: Float) {
        player.setVocalBalance(instrumental, vocals)
    }
    private val timeline = PlaybackTimeline()
    val playbackPosition: Double get() = timeline.position(player.position)
    val playbackDuration: Double get() = timeline.duration(player.duration)
    var abLoop: AbLoopRange? = null
        private set
    val supportsAbLoop get() = currentItem?.let { !it.isOnlineAudio() && it.album != "FM 回听" } == true &&
        stemTracks == null && dualTracks == null && !player.reverse
    private val abTicker = object : Runnable {
        override fun run() {
            val range = abLoop ?: return
            if (!supportsAbLoop) { clearAbLoop(); return }
            if (!isLoading && player.isPlaying && playbackPosition >= range.end) seekPlayback(range.start, looping = true)
            main.postDelayed(this, if (player.isPlaying) 20 else 100)
        }
    }
    fun setAbLoop(range: AbLoopRange): Boolean {
        if (!supportsAbLoop || !range.validFor(playbackDuration)) return false
        abLoop = range
        main.removeCallbacks(abTicker)
        if (playbackPosition !in range.start..<range.end) seekPlayback(range.start, looping = true)
        main.post(abTicker)
        return true
    }
    fun clearAbLoop() { abLoop = null; main.removeCallbacks(abTicker) }
    val radio = RadioPlayer(this)
    var controls: Controls? = null
    var onTrackChanged: ((MusicItem) -> Unit)? = null
    var onPlaybackError: ((String) -> Unit)? = null
    var onPlaybackChanged: (() -> Unit)? = null
    var onReverseUnavailable: (() -> Unit)? = null
    val currentTrack: MusicItem? get() = currentItem
    val queueSnapshot: List<MusicItem> get() = queue
    /** 一次 load 从发起到首块 PCM/失败之间为 true，供界面展示加载态。 */
    @Volatile var isLoading = false
        private set
    private val binder = Binder()
    private val store by lazy { MusicStore(this) }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var timbreController: TimbreController? = null
    private var timbreActive = false
    private var timbreSeek: Double? = null
    private var timbreDuration = 0.0
    internal var timbreId = "original"
        private set
    internal var timbreStatus = ""
        private set
    internal var timbreProgress = 0
        private set
    internal val timbreCacheInUse get() = timbreId != "original" && currentItem != null

    internal fun selectTimbre(id: String) {
        if (id == timbreId) return
        if (InstrumentCatalog.find(id) == null) {
            restoreOriginal()
            return
        }
        val item = currentItem
        if (item != null && !supportsTimbre(item) || currentItem == null && radio.isPlaying) {
            restoreOriginal("timbre.unsupported")
            return
        }
        if (controlsReverse == true || player.reverse) {
            restoreOriginal("timbre.reverse")
            return
        }
        setTimbreSelection(id)
        timbreStatus = ""
        if (item != null && player.isPrepared && !isLoading) startTimbre(timbreSeek ?: playbackPosition)
    }

    internal fun setReversePlayback(enabled: Boolean) {
        controlsReverse = enabled
        if (enabled && timbreId != "original") restoreOriginal("timbre.reverse")
        if (!timbreActive) player.reverse = enabled
    }

    private fun supportsTimbre(item: MusicItem) = dualTracks == null && stemTracks == null && item.album != "FM 回听" &&
        (item.uri.startsWith("file:") || item.uri.startsWith("content:"))

    private fun setTimbreSelection(id: String) {
        timbreId = id
        getSharedPreferences("spatial8d", MODE_PRIVATE).edit().putString("timbreId", id).apply()
    }

    private fun resetTimbrePlayback() {
        timbreController?.cancel()
        timbreActive = false
        timbreSeek = null
        timbreDuration = 0.0
        timbreStatus = ""
        timbreProgress = 0
    }

    private fun disableTimbre(reason: String) {
        val wasSelected = timbreId != "original"
        resetTimbrePlayback()
        if (!wasSelected) return
        setTimbreSelection("original")
        timbreStatus = reason
        onPlaybackError?.invoke(t(reason))
    }

    private fun restoreOriginal(reason: String = "") {
        val item = currentItem
        val position = timbreSeek ?: playbackPosition
        val resume = (player.isPlaying || timbreSeek != null && desiredPlaying) && !pausedByFocus
        val reload = timbreActive && item != null
        setTimbreSelection("original")
        resetTimbrePlayback()
        if (reload && item != null) load(item, queue, resume, position)
        if (reason.isNotEmpty()) onPlaybackError?.invoke(t(reason))
        timbreStatus = reason
        savePlaybackSnapshot(force = true)
    }

    private fun startTimbre(position: Double) {
        val item = currentItem ?: return
        val preset = InstrumentCatalog.find(timbreId) ?: return
        if (!supportsTimbre(item) || controlsReverse == true || player.reverse) {
            restoreOriginal(if (controlsReverse == true || player.reverse) "timbre.reverse" else "timbre.unsupported")
            return
        }
        val duration = timbreDuration.takeIf { it > 0.0 } ?: playbackDuration
        val durationMs = (duration * 1000).toLong()
        if (durationMs !in 1..48_000_000L) {
            restoreOriginal("timbre.unsupported")
            return
        }
        timbreDuration = duration
        val uri = runCatching { store.readableUri(item) }.getOrElse { restoreOriginal("timbre.failed"); return }
        val controller = timbreController ?: TimbreController(this, main,
            positionMs = { (playbackPosition * 1000).toLong() },
            install = ::installTimbre,
            update = { status, progress -> timbreStatus = status; timbreProgress = progress },
            fail = ::restoreOriginal).also { timbreController = it }
        timbreStatus = "timbre.preparing"
        timbreProgress = 0
        controller.start(uri, "${item.uri}\n${item.size}\n${item.modifiedAt}", durationMs,
            (position * 1000).toLong().coerceIn(0, durationMs - 1), preset)
    }

    private fun installTimbre(buffer: PcmBuffer, complete: Boolean): Boolean {
        val item = currentItem ?: return false
        if (timbreId == "original" || !supportsTimbre(item)) return false
        val position = (timbreSeek ?: playbackPosition).coerceIn(0.0, buffer.estimatedDurationSec)
        val target = (position * buffer.sampleRate).toInt()
        if (!complete && (target < buffer.retainedStartFrame() || target > buffer.frames)) {
            startTimbre(position)
            return false
        }
        val resume = (player.isPlaying || timbreSeek != null && desiredPlaying) && !pausedByFocus
        ++loadGeneration
        player.prepare(buffer, buffer.estimatedDurationSec)
        player.seekRestartSupported = true
        player.seek(position)
        timbreActive = true
        timbreSeek = null
        timeline.finish()
        isLoading = false
        timbreStatus = if (complete) "timbre.complete" else "timbre.partial"
        if (resume && requestPlaybackFocus()) player.play()
        savePlaybackSnapshot(force = true)
        updateMedia(item.name, item.artist, player.isPlaying, playbackPosition, playbackDuration)
        onPlaybackChanged?.invoke()
        return true
    }

    private fun seekTimbre(position: Double) {
        desiredPlaying = (player.isPlaying || desiredPlaying) && !pausedByFocus
        player.pause()
        timbreSeek = position.coerceIn(0.0, timbreDuration)
        timeline.begin(position, timbreDuration)
        startTimbre(position)
    }
    private val decodeExecutor = Executors.newSingleThreadExecutor()
    private val dualDecodeExecutor = Executors.newFixedThreadPool(2)
    @Volatile var dualTracks: Pair<MusicItem, MusicItem>? = null
        private set
    @Volatile private var queue = listOf<MusicItem>()
    @Volatile private var currentItem: MusicItem? = null
    @Volatile private var loadGeneration = 0
    private var foreground = false
    private var lastAppInForeground = true
    /** Activity 是否在前台。前台播放时不发通知，后台播放才显示以保持服务存活。 */
    @Volatile var appInForeground = true
    private var transitioning = false
    private var autoplayFailures = 0
    private var pausedByHeadset = false
    private var pausedByFocus = false
    private lateinit var session: MediaSession
    private var title = ""
    private var subtitle = ""
    @Volatile private var artworkBitmap: Bitmap? = null
    private var playing = false
    private var positionMs = 0L
    private var durationMs = 0L
    private var mediaInitialized = false
    private var lastPlaybackStateUpdateMs = 0L
    private var lastSnapshotAtMs = 0L
    private var desiredPlaying = false
    private val historyStore by lazy {
        PlaybackHistoryStore(getSharedPreferences("spatial8d", MODE_PRIVATE))
    }
    private val historyTracker by lazy { PlaybackHistoryTracker(this, historyStore) }
    private var historyTrackKey: String? = null
    private var historyWasPlaying = false
    private val historyTicker = object : Runnable {
        override fun run() {
            syncHistory(System.currentTimeMillis(), player.isPlaying || radio.isPlaying)
            main.postDelayed(this, 1000)
        }
    }
    private val mediaTicker = object : Runnable {
        override fun run() {
            val item = currentItem
            val active = player.isPlaying || radio.isPlaying
            if (item != null && active) updateMedia(item.name, item.artist, true, player.position, player.duration)
            if (active) main.postDelayed(this, 1000)
        }
    }
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            // 短暂降低音量（如通知音）不应中断正在播放的 FM/歌曲，保持播放即可。
            return@OnAudioFocusChangeListener
        }
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            main.post {
                player.pause()
                radio.pause()
                pausedByFocus = !transitioning
                updateMedia(title, subtitle, false, player.position, player.duration)
                onPlaybackChanged?.invoke()
            }
        }
    }
    private val focusRequest by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) createFocusRequest()
        else error("AudioFocusRequest requires Android 8 or later")
    }
    @RequiresApi(Build.VERSION_CODES.O)
    private fun createFocusRequest(): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focusListener, main).build()
    private val headsetReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val unplugged = intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY ||
                (intent?.action == Intent.ACTION_HEADSET_PLUG && intent.getIntExtra("state", 0) == 0)
            val plugged = intent?.action == Intent.ACTION_HEADSET_PLUG && intent.getIntExtra("state", 0) == 1
            if (unplugged && (player.isPlaying || radio.isPlaying)) {
                pausedByHeadset = true
                pause()
            } else if (plugged && pausedByHeadset) {
                pausedByHeadset = false
                play()
            }
        }
    }

    override fun onCreate() {
        j5i.spatial8d.provider.ProviderMigration.run(this)
        super.onCreate()
        timbreId = getSharedPreferences("spatial8d", MODE_PRIVATE).getString("timbreId", null)
            ?.takeIf { InstrumentCatalog.find(it) != null } ?: "original"
        title = t("app.name")
        // 上次进程异常退出可能留下整轨 PCM；本进程尚未创建新缓冲。
        File(cacheDir, "decoded-pcm").listFiles()?.forEach { it.delete() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, t("playback.controls"), NotificationManager.IMPORTANCE_LOW)
            )
        }
        main.post(historyTicker)
        session = MediaSession(this, "Spatial8D").apply {
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { play() }
                override fun onPause() { pause() }
                override fun onSkipToPrevious() { previous() }
                override fun onSkipToNext() { next() }
                override fun onSeekTo(position: Long) {
                    seekPlayback(position / 1000.0)
                }
            })
            isActive = true
        }
        player.onEnd = {
            val range = abLoop
            if (range != null && supportsAbLoop) {
                seekPlayback(range.start, looping = true)
                if (!isLoading) player.play()
            } else if (dualTracks != null) {
                desiredPlaying = false
                updateMedia(title, subtitle, false, player.position, player.duration)
                onPlaybackChanged?.invoke()
            } else if (!pausedByFocus) continueQueue()
        }
        player.onError = { message -> main.post { onPlaybackError?.invoke(message) } }
        player.onReverseUnavailable = {
            controlsReverse = false
            onReverseUnavailable?.invoke()
        }
        player.onSeekOutsideWindow = { position ->
            val own = loadGeneration
            if (android.os.Looper.myLooper() == main.looper) timeline.begin(position, playbackDuration)
            main.post {
                if (own != loadGeneration) return@post
                if (timbreActive && timbreId != "original") {
                    seekTimbre(position)
                    return@post
                }
                val pair = dualTracks
                if (pair != null) {
                    loadDual(pair.first, pair.second, position, desiredPlaying || player.isPlaying, preserveSwap = true)
                    return@post
                }
                val stems = stemTracks
                if (stems != null) {
                    loadStemMix(stems.first, stems.second, position, desiredPlaying || player.isPlaying,
                        stemGains.first, stemGains.second)
                    return@post
                }
                val item = currentItem ?: return@post
                controlsPreset?.let { player.preset = it }
                controlsTransform?.let { player.transform = it }
                load(item, queue, autoplay = desiredPlaying || player.isPlaying, resumePosition = position)
            }
        }
        ContextCompat.registerReceiver(this, headsetReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** 解码、队列和播放都在服务；页面销毁不影响自然续播。 */
    fun load(item: MusicItem, queue: List<MusicItem> = this.queue, autoplay: Boolean = true,
        resumePosition: Double = 0.0) {
        resetTimbrePlayback()
        if (currentItem?.uri != item.uri) clearAbLoop()
        timeline.begin(resumePosition, if (currentItem?.uri == item.uri) playbackDuration else item.duration / 1000.0)
        isLoading = true
        if (j5i.spatial8d.provider.ProviderTrackRef.isOnline(item)) {
            val resolving = ++loadGeneration
            decodeExecutor.execute {
                val resolved = runCatching { j5i.spatial8d.provider.ProviderTrackRef.resolve(this, item) }
                main.post {
                    if (resolving != loadGeneration) return@post
                    resolved.onSuccess { load(it, queue, autoplay, resumePosition) }
                        .onFailure {
                            isLoading = false
                            timeline.finish()
                            onPlaybackError?.invoke("${t("playback.online.failed")}: ${it.message}")
                        }
                }
            }
            return
        }
        if (item.album.startsWith("plugin:https:")) {
            val id = item.album.substringAfter("plugin:https:")
            val active = runCatching { j5i.spatial8d.provider.ProviderPluginStore(this).list().any { it.enabled && it.descriptor.id == id } }.getOrDefault(false)
            if (!active) { isLoading = false; timeline.finish(); onPlaybackError?.invoke(t("playback.plugin.missing")); return }
        }
        if (item.album.startsWith("provider:")) {
            val id = item.album.substringAfter(':').substringAfter(':', "")
            val active = runCatching { j5i.spatial8d.provider.ProviderStore(this).list().any { it.enabled && it.definition.id == id } }.getOrDefault(false)
            if (!active) { isLoading = false; timeline.finish(); onPlaybackError?.invoke(t("playback.source.missing")); return }
        }
        val own = ++loadGeneration
        dualTracks = null
        stemTracks = null
        desiredPlaying = autoplay
        pausedByFocus = false
        if (!autoplay || currentItem?.uri != item.uri) autoplayFailures = 0
        val keepForeground = transitioning
        transitioning = false
        this.queue = queue.ifEmpty { listOf(item) }
        currentItem = item
        player.stop()
        val radioReplay = item.album == "FM 回听"
        player.seekRestartSupported = radioReplay ||
            !item.uri.startsWith("http://", ignoreCase = true) &&
            !item.uri.startsWith("https://", ignoreCase = true)
        updateMedia(item.name, item.artist, keepForeground, playbackPosition, playbackDuration)
        decodeExecutor.execute {
            var stream: android.media.MediaDataSource? = null
            try {
            val remote = item.uri.startsWith("https://") || item.uri.startsWith("http://")
            stream = if (remote) {
                val safe = item.album.startsWith("provider:http:") || item.album.startsWith("provider:https:") || item.album.startsWith("plugin:https:")
                val plugin = if (item.album.startsWith("plugin:https:"))
                    j5i.spatial8d.provider.ProviderPluginStore(this).list().first { it.enabled && it.descriptor.id == item.album.substringAfter("plugin:https:") } else null
                val allowHttp = item.album.startsWith("provider:http:") || plugin != null
                if (item.uri.substringBefore('?').endsWith(".m3u8", ignoreCase = true))
                    TsAdtsMediaDataSource(item.uri, safe, allowHttp,
                        if (radioReplay) resumePosition else 0.0) else if (item.album.startsWith("plugin:https:")) {
                    val id = item.album.substringAfter("plugin:https:")
                    val entry = requireNotNull(plugin)
                    val referer = if ("referer" in entry.descriptor.capabilities) "https://www.bilibili.com/" else ""
                    val cookie = ProviderCredentials(this).get(id)
                    HttpMediaDataSource(item.uri, true, allowHttp, referer, cookie)
                } else HttpMediaDataSource(item.uri, safe, allowHttp)
            } else null
                val decoder = AudioDecoder(this)
                val source = if (stream != null) null else store.readableUri(item)
                val onHead: (PcmBuffer, Long) -> Unit = { head, durationUs ->
                    main.post {
                        if (own != loadGeneration) { head.close(); return@post }
                        isLoading = false
                        player.prepare(head, item.duration / 1000.0)
                        player.preset = controlsPreset ?: player.preset
                        controlsTransform?.let { player.transform = it }
                        controlsReverse?.let { player.reverse = it }
                        if (!radioReplay && resumePosition > 0.0) player.seek(resumePosition)
                        timeline.finish()
                        if (desiredPlaying && !pausedByFocus && requestPlaybackFocus()) player.play()
                        transitioning = false
                        savePlaybackSnapshot(force = true)
                        onTrackChanged?.invoke(item)
                        updateMedia(item.name, item.artist, player.isPlaying, playbackPosition, playbackDuration)
                        if (own == loadGeneration) {
                            timbreDuration = durationUs / 1_000_000.0
                            if (timbreId != "original") startTimbre(playbackPosition)
                        }
                    }
                }
                if (stream != null) decoder.decode(stream, {}, { own == loadGeneration }, onHead = onHead,
                    startPositionSec = if (radioReplay) resumePosition else 0.0)
                else decoder.decode(source!!, {}, { own == loadGeneration }, onHead = onHead,
                    startPositionSec = resumePosition)
            } catch (e: Exception) {
                main.post {
                    if (own == loadGeneration) {
                        isLoading = false
                        timeline.finish()
                        Log.w("8DQueue", "load failed: ${item.name}", e)
                        onPlaybackError?.invoke(e.message ?: t("playback.load_failed"))
                        if (autoplay && queue.isNotEmpty() && ++autoplayFailures <= 3) continueQueue()
                        else transitioning = false
                    }
                }
            } finally { stream?.close() }
        }
    }

    fun loadStemMix(instrumental: MusicItem, vocals: MusicItem, resumePosition: Double = 0.0,
        autoplay: Boolean = true, instrumentalGain: Float = 1f, vocalGain: Float = 0.65f) {
        disableTimbre("timbre.unsupported")
        clearAbLoop()
        require(!instrumental.isOnlineAudio() && !vocals.isOnlineAudio())
        controlsPreset?.let { player.preset = it }
        controlsTransform?.let { player.transform = it }
        controlsReverse?.let { player.reverse = it }
        timeline.begin(resumePosition, maxOf(instrumental.duration, vocals.duration) / 1000.0)
        isLoading = true
        val own = ++loadGeneration
        dualTracks = null
        stemTracks = instrumental to vocals
        setStemMixGains(instrumentalGain, vocalGain)
        currentItem = instrumental
        queue = listOf(instrumental, vocals)
        desiredPlaying = autoplay
        pausedByFocus = false
        transitioning = false
        radio.stop()
        player.stop()
        player.seekRestartSupported = true
        updateMedia("${instrumental.name} + ${vocals.name}", "", false, playbackPosition, playbackDuration)
        val heads = arrayOfNulls<j5i.spatial8d.core.PcmBuffer>(2)
        fun prepareIfReady() {
            val first = heads[0]
            val second = heads[1]
            if (first != null && second != null) {
                player.prepareStemMix(first, second, instrumental.duration / 1000.0, vocals.duration / 1000.0)
                setStemMixGains(stemGains.first, stemGains.second)
                timeline.finish()
                isLoading = false
                if (desiredPlaying && requestPlaybackFocus()) player.play()
                updateMedia("${instrumental.name} + ${vocals.name}", "", player.isPlaying, player.position, player.duration)
                onPlaybackChanged?.invoke()
            }
        }
        listOf(instrumental, vocals).forEachIndexed { index, item ->
            dualDecodeExecutor.execute {
                try {
                    var published = false
                    val result = AudioDecoder(this).decode(store.readableUri(item), {}, { own == loadGeneration }, onHead = { head, _ ->
                        published = true
                        main.post {
                            if (own != loadGeneration) return@post
                            heads[index] = head
                            prepareIfReady()
                        }
                    }, startPositionSec = resumePosition)
                    if (!published) {
                        result.close()
                        check(resumePosition > 0) { t("playback.load_failed") }
                    }
                } catch (exception: Exception) {
                    main.post {
                        if (own == loadGeneration) {
                            player.stop()
                            timeline.finish()
                            isLoading = false
                            stemTracks = null
                            desiredPlaying = false
                            onPlaybackError?.invoke(exception.message ?: t("playback.load_failed"))
                            onPlaybackChanged?.invoke()
                        }
                    }
                }
            }
        }
    }

    fun seekRadioReplay(position: Double) {
        val item = currentItem?.takeIf { it.album == "FM 回听" } ?: return
        load(item, queue, autoplay = desiredPlaying || player.isPlaying, resumePosition = position)
    }

    fun seekPlayback(position: Double, looping: Boolean = false) {
        if (!looping && abLoop?.let { position < it.start || position >= it.end } == true) clearAbLoop()
        val item = currentItem
        val pair = dualTracks
        val stemPair = stemTracks
        val autoplay = desiredPlaying || player.isPlaying
        when {
            timbreSeek != null -> seekTimbre(position)
            item?.album == "FM 回听" -> seekRadioReplay(position)
            isLoading && stemPair != null -> loadStemMix(stemPair.first, stemPair.second, position, autoplay,
                stemGains.first, stemGains.second)
            isLoading && pair != null -> loadDual(pair.first, pair.second, position, autoplay, preserveSwap = true)
            isLoading && item != null && !item.isOnlineAudio() -> load(item, queue, autoplay, position)
            else -> player.seek(position, userInitiated = true)
        }
    }

    fun loadDual(left: MusicItem, right: MusicItem, resumePosition: Double = 0.0, autoplay: Boolean = true,
        preserveSwap: Boolean = false) {
        disableTimbre("timbre.unsupported")
        clearAbLoop()
        require(!left.isOnlineAudio() && !right.isOnlineAudio())
        timeline.begin(resumePosition, maxOf(left.duration, right.duration) / 1000.0)
        isLoading = true
        val own = ++loadGeneration
        dualTracks = left to right
        stemTracks = null
        currentItem = left
        queue = listOf(left, right)
        desiredPlaying = autoplay
        pausedByFocus = false
        transitioning = false
        radio.stop()
        player.stop()
        player.seekRestartSupported = true
        updateMedia(left.name, right.name, false, playbackPosition, playbackDuration)
        val heads = arrayOfNulls<j5i.spatial8d.core.PcmBuffer>(2)
        fun prepareIfReady() {
            val first = heads[0]
            val second = heads[1]
            if (first != null && second != null) {
                player.prepareDual(first, second, left.duration / 1000.0, right.duration / 1000.0,
                    preserveSwap = preserveSwap)
                timeline.finish()
                isLoading = false
                if (desiredPlaying && requestPlaybackFocus()) player.play()
                updateMedia(left.name, right.name, player.isPlaying, player.position, player.duration)
                onPlaybackChanged?.invoke()
            }
        }
        listOf(left, right).forEachIndexed { index, item ->
            dualDecodeExecutor.execute {
                try {
                    if (resumePosition > 0 && item.duration > 0 && resumePosition >= item.duration / 1000.0) {
                        main.post {
                            if (own == loadGeneration) {
                                heads[index] = j5i.spatial8d.core.PcmBuffer(44100, 1, false).apply { decodeDone = true }
                                prepareIfReady()
                            }
                        }
                        return@execute
                    }
                    var published = false
                    val result = AudioDecoder(this).decode(store.readableUri(item), {}, { own == loadGeneration }, onHead = { head, _ ->
                        published = true
                        main.post {
                            if (own != loadGeneration) return@post
                            heads[index] = head
                            prepareIfReady()
                        }
                    }, startPositionSec = resumePosition)
                    if (!published) {
                        result.close()
                        check(resumePosition > 0) { t("playback.load_failed") }
                        main.post {
                            if (own == loadGeneration) {
                                heads[index] = j5i.spatial8d.core.PcmBuffer(44100, 1, false).apply { decodeDone = true }
                                prepareIfReady()
                            }
                        }
                    }
                } catch (exception: Exception) {
                    main.post {
                        if (own == loadGeneration) {
                            ++loadGeneration
                            player.stop()
                            timeline.finish()
                            isLoading = false
                            dualTracks = null
                            desiredPlaying = false
                            onPlaybackError?.invoke(exception.message ?: t("playback.load_failed"))
                            onPlaybackChanged?.invoke()
                        }
                    }
                }
            }
        }
    }

    fun play(): Boolean {
        pausedByHeadset = false
        pausedByFocus = false
        val pair = dualTracks
        if (pair != null && player.isPrepared && player.duration > 0 && player.position >= player.duration - 0.05) {
            loadDual(pair.first, pair.second)
            return true
        }
        if (!requestPlaybackFocus()) return false
        if (timbreSeek != null) { desiredPlaying = true; return true }
        if (dualTracks != null && !player.isPrepared) { desiredPlaying = true; return true }
        val resumed = if (currentItem == null) radio.play() else player.play()
        if (currentItem != null) desiredPlaying = resumed
        updateMedia(title, subtitle, resumed, player.position, player.duration)
        return resumed
    }

    fun pause() {
        transitioning = false
        desiredPlaying = false
        pausedByHeadset = false
        player.pause()
        radio.pause()
        updateMedia(title, subtitle, false, player.position, player.duration)
    }

    fun next() { if (dualTracks == null) continueQueue(auto = false) }

    fun previous() {
        if (dualTracks != null) return
        val item = currentItem ?: return
        PlaybackQueue(queue, playbackMode()).previous(item.uri, item.id)?.let { load(it) }
    }

    /** 切到电台也使尚未完成的本地解码失效，避免后台迟到回调重新起播。 */
    fun stopLocal() {
        disableTimbre("timbre.unsupported")
        clearAbLoop()
        loadGeneration++
        isLoading = false
        timeline.finish()
        dualTracks = null
        stemTracks = null
        transitioning = false
        player.stop()
        currentItem = null
        desiredPlaying = false
    }

    @Suppress("DEPRECATION")
    fun requestPlaybackFocus(): Boolean {
        val manager = getSystemService(AudioManager::class.java)
        val result = if (Build.VERSION.SDK_INT >= 26) manager.requestAudioFocus(focusRequest)
        else manager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun syncQueue(items: List<MusicItem>, currentUri: String?) {
        queue = items
        store.cached().firstOrNull { it.uri == currentUri }?.let { currentItem = it }
    }

    // 播放参数仍由页面统一编辑，服务在续播时沿用最后一套参数。
    var controlsPreset: j5i.spatial8d.core.SpacePreset? = null
    var controlsTransform: j5i.spatial8d.core.TransformParams? = null
    var controlsReverse: Boolean? = null

    private fun continueQueue(auto: Boolean = true) {
        val item = currentItem ?: return
        val mode = playbackMode()
        if (auto && mode == PlayMode.LOOP_ONE) {
            ensureContinuousForeground(item)
            player.replay(forcePlay = true)
            return
        }
        val next = PlaybackQueue(queue, mode).next(item.uri, auto, item.id)
        if (next == null) {
            if (auto && queue.isNotEmpty()) {
                ensureContinuousForeground(item)
                player.replay(forcePlay = true)
            }
            return
        }
        Log.i("8DQueue", "service auto next: ${next.name}")
        ensureContinuousForeground(item)
        load(next)
    }

    private fun ensureContinuousForeground(item: MusicItem) {
        if (!autoContinuationAllowed()) return
        // 曲尾到下一首 PCM 到达前也保持媒体前台，厂商不能把这个间隙当成可冻结后台。
        transitioning = true
        updateMedia(item.name, item.artist, true, player.position, player.duration)
    }

    private fun autoContinuationAllowed() = desiredPlaying || player.isPlaying || transitioning

    private fun syncHistory(now: Long, playing: Boolean) {
        val item = currentItem
        val key = when {
            radio.isPlaying -> "radio:${title.ifBlank { t("app.name") }}|${radio.currentUrl}"
            item != null -> item.uri
            else -> null
        }
        if (key != historyTrackKey) {
            historyTrackKey?.let { historyTracker.flush(now, historyWasPlaying) }
            historyTrackKey = key
            if (key != null) {
                val track = item?.let {
                    if (radio.isPlaying) it.copy(uri = radio.currentUrl) else it
                } ?: MusicItem(-1, title.ifBlank { t("app.name") }, radio.currentUrl,
                    artist = subtitle)
                val source = when {
                    radio.isPlaying -> "radio"
                    track.album == "FM 回听" -> "radio"
                    track.isOnlineAudio() -> "online"
                    else -> "local"
                }
                historyTracker.onTrackChanged(key, track, source, now, playing)
            }
        } else {
            historyTracker.tick(now, playing)
            if (historyWasPlaying && !playing) historyTracker.checkpoint()
        }
        historyWasPlaying = playing
    }

    private fun playbackMode() = try {
        PlayMode.valueOf(getSharedPreferences("spatial8d", MODE_PRIVATE)
            .getString("mode", PlayMode.LOOP_LIST.name) ?: PlayMode.LOOP_LIST.name)
    } catch (_: Exception) { PlayMode.LOOP_LIST }

    /** 每次页面刷新都复用此方法，确保电台与本地歌曲使用同一套系统控制。 */
    fun updateMedia(title: String, subtitle: String, playing: Boolean, position: Double = 0.0, duration: Double = 0.0) {
        val pair = dualTracks
        val displayArtist = MediaMetadataText.artist(if (dualTracks == null) subtitle else null)
        val newTitle = (pair?.let { "${Lyrics.displayTitle(it.first.name)} / ${Lyrics.displayTitle(it.second.name)}" }
            ?: MediaMetadataText.title(title, subtitle)).ifBlank { t("app.name") }
        val actualSubtitle = if (pair != null) t("dual.title") else displayArtist
        val newPositionMs = (position * 1000).toLong().coerceAtLeast(0)
        val newDurationMs = (duration * 1000).toLong().coerceAtLeast(0)
        val mediaChanged = !mediaInitialized || newTitle != this.title || actualSubtitle != this.subtitle ||
            playing != this.playing || newDurationMs != durationMs || appInForeground != lastAppInForeground
        lastAppInForeground = appInForeground
        val now = SystemClock.elapsedRealtime()
        val positionChanged = newDurationMs > 0 && now - lastPlaybackStateUpdateMs >= 1000 &&
            abs(newPositionMs - positionMs) >= 500
        if (!mediaChanged && !positionChanged) return

        this.title = newTitle
        this.subtitle = actualSubtitle
        this.playing = playing
        positionMs = newPositionMs
        durationMs = newDurationMs
        mediaInitialized = true
        if (mediaChanged || playing && now - lastSnapshotAtMs >= 5000) savePlaybackSnapshot(force = true)
        if (mediaChanged) {
            session.setMetadata(buildMetadata(durationMs))
        }
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(PlaybackState.Builder().setActions(
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SEEK_TO
        ).setState(state, if (durationMs > 0) positionMs else PlaybackState.PLAYBACK_POSITION_UNKNOWN,
            if (playing) 1f else 0f).build())
        lastPlaybackStateUpdateMs = now
        if (mediaChanged) {
            val notification = buildNotification()
            val notificationManager = getSystemService(NotificationManager::class.java)
            if (playing) {
                if (!appInForeground) {
                    // 只在后台播放时进入前台服务并展示通知，避免前台时打扰。
                    if (Build.VERSION.SDK_INT >= 29) {
                        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                    } else startForeground(NOTIFICATION_ID, notification)
                    foreground = true
                }
            } else {
                if (foreground) stopForeground(true)
                foreground = false
                // 前台暂停也不弹通知；后台暂停保留现有通知以便用户回到播放。
                if (!appInForeground) notificationManager.notify(NOTIFICATION_ID, notification)
            }
        }
        if (playing) {
            main.removeCallbacks(mediaTicker)
            main.postDelayed(mediaTicker, 1000)
        } else main.removeCallbacks(mediaTicker)
    }

    private fun buildMetadata(durationMs: Long): MediaMetadata =
        MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadataText.artist(subtitle))
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            .apply { artworkBitmap?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
            .build()

    /** 由页面推送当前封面（歌曲封面或电台封面），同步到锁屏元数据与通知大图标。 */
    fun setArtwork(bitmap: Bitmap?) {
        if (artworkBitmap === bitmap) return
        artworkBitmap = bitmap
        if (!mediaInitialized) return
        main.post {
            runCatching {
                session.setMetadata(buildMetadata(durationMs))
                if (foreground || !appInForeground) {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
                }
            }
        }
    }

    private fun buildNotification(): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val content = PendingIntent.getActivity(this, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val style = Notification.MediaStyle().setMediaSession(session.sessionToken)
        style.setShowActionsInCompactView(0, 1, 2)
        // Notification channels are only available on Android 8 and later.
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title).setContentText(subtitle).setContentIntent(content)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setOngoing(playing)
            .setShowWhen(false)
            .addAction(android.R.drawable.ic_media_previous, t("previous"), action("previous"))
            .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) t("pause") else t("play"), action(if (playing) "pause" else "play"))
            .addAction(android.R.drawable.ic_media_next, t("next"), action("next"))
            .setStyle(style)
        artworkBitmap?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun action(command: String): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(command)
        return if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(this, command.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getService(this, command.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (currentItem == null && (intent == null || intent.action == "play")) restorePlayback()
        dispatchControl(intent?.action)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 滑出任务不等于暂停；播放时保留媒体前台服务，系统回收后允许重建服务。
        if (!playing && !player.isPlaying && !radio.isPlaying) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun dispatchControl(action: String?) {
        when (action) {
            "play" -> controls?.play() ?: play()
            "pause" -> controls?.pause() ?: pause()
            "previous" -> controls?.previous() ?: previous()
            "next" -> controls?.next() ?: next()
        }
    }

    override fun onBind(intent: Intent): IBinder = binder

    /** START_STICKY 重建的不应只是空服务；系统或通知恢复播放时继续原有队列。 */
    private fun restorePlayback() {
        if (currentItem != null || player.isPrepared) return
        val preferences = getSharedPreferences("spatial8d", MODE_PRIVATE)
        val state = try { JSONObject(preferences.getString("servicePlayback", null) ?: return) }
        catch (_: Exception) { return }
        if (!state.optBoolean("playing")) return
        val items = MusicStore.jsonSongs(state.optJSONArray("queue")?.toString())
        val uri = state.optString("uri")
        val item = items.firstOrNull { it.uri == uri } ?: store.cached().firstOrNull { it.uri == uri } ?: return
        load(item, items.ifEmpty { store.cached().ifEmpty { listOf(item) } },
            resumePosition = state.optDouble("position"))
    }

    private fun savePlaybackSnapshot(force: Boolean = false) {
        if (dualTracks != null) return
        val item = currentItem ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastSnapshotAtMs < 5000) return
        lastSnapshotAtMs = now
        getSharedPreferences("spatial8d", MODE_PRIVATE).edit()
            .putString("servicePlayback", JSONObject().apply {
                put("uri", item.uri)
                put("position", playbackPosition)
                put("playing", desiredPlaying && (player.isPlaying || transitioning || timbreSeek != null))
                put("timbreId", timbreId)
                put("queue", JSONArray().apply { queue.forEach { put(MusicStore.songJson(it)) } })
            }.toString()).apply()
    }

    override fun onDestroy() {
        timbreController?.close()
        clearAbLoop()
        stopForeground(true)
        main.removeCallbacks(mediaTicker)
        main.removeCallbacks(historyTicker)
        historyTracker.flush(System.currentTimeMillis(), historyWasPlaying)
        historyTrackKey = null
        try { unregisterReceiver(headsetReceiver) } catch (_: Exception) {}
        session.isActive = false
        session.release()
        decodeExecutor.shutdownNow()
        dualDecodeExecutor.shutdownNow()
        player.close()
        radio.stop()
        radio.stopRecording()
        val manager = getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.abandonAudioFocusRequest(focusRequest)
        else @Suppress("DEPRECATION") manager.abandonAudioFocus(focusListener)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1
    }
}
