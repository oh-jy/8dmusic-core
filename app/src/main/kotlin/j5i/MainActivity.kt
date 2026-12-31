package j5i.spatial8d
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.feature.audio.EqualizerController
import j5i.spatial8d.feature.ui.AppPage
import j5i.spatial8d.feature.ui.AppPageHost
import j5i.spatial8d.feature.ui.HomeQueuePanel
import j5i.spatial8d.feature.ui.PlayerPage
import j5i.spatial8d.data.isOnlineAudio

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.app.Dialog
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.widget.FrameLayout
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.ImageButton
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import j5i.spatial8d.audio.PlaybackService
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.audio.LyricsResult
import j5i.spatial8d.audio.OfflineAsr
import j5i.spatial8d.audio.OfflineAsrModels
import j5i.spatial8d.audio.InferenceRuntime
import j5i.spatial8d.ui.LyricsView
import j5i.spatial8d.ui.VisualizerView
import com.j5i.spatial8d.MicWavRecorder
import j5i.spatial8d.core.SPACE_PRESETS
import j5i.spatial8d.core.SpacePreset
import j5i.spatial8d.core.TransformParams
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.MusicStore
import j5i.spatial8d.data.PresetStore
import j5i.spatial8d.data.PlaybackHistoryStore
import j5i.spatial8d.ui.CurveView
import j5i.spatial8d.ui.SpatialVisualization
import j5i.spatial8d.ui.PlaylistDialog
import j5i.spatial8d.ui.PlaylistHost
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.PlaybackProgressStyle
import j5i.spatial8d.ui.UiMetrics
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.DrivingView
import j5i.spatial8d.ui.PlaylistMetadataHost
import j5i.spatial8d.ui.PlaylistLibraryHost
import j5i.spatial8d.nfc.handleNfcShortcutIntent
import j5i.spatial8d.nfc.isNfcShortcutIntent
import j5i.spatial8d.nfc.cancelNfcWrite
import j5i.spatial8d.nfc.disableNfcForegroundDispatch
import j5i.spatial8d.nfc.enableNfcForegroundDispatch
import kotlin.reflect.KProperty0

/** 页面只持有一份空间参数和队列状态；实际解码、DSP、播放统一交给 SpatialPlayer。 */
class MainActivity : AppCompatActivity(), PlaylistHost, PlaylistMetadataHost, PlaylistLibraryHost {
    internal lateinit var musicStore: MusicStore
    internal lateinit var presetStore: PresetStore
    internal var service: PlaybackService? = null
    internal var bound = false
    internal var pendingExternalIntent: Intent? = null
    internal var pendingNfcShortcutIntent: Intent? = null
    internal var nfcWriteDialog: Dialog? = null
    @Volatile internal var pendingNfcWriteUri: String? = null
    internal var nfcReaderEnabled = false
    internal val nfcHardwareSupported: Boolean by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)
    }
    internal var externalVideoDialog: Dialog? = null
    internal var externalVideo: android.widget.VideoView? = null
    internal var previewVideo: ((Int) -> Unit)? = null
    internal var liveVideoPlayer: j5i.spatial8d.feature.ui.LiveVideoPlayer? = null
    internal var externalVideoPreviousOrientation: Int? = null
    internal var songs = mutableListOf<MusicItem>()
    internal var queue = listOf<MusicItem>()
    private val transferRescan = Runnable { scanMusic() }
    internal var currentIndex = -1
    internal var currentQueue = listOf<MusicItem>()
    /** 调用 load 时显式指定本次播放的队列，优先于本地库全量队列。 */
    internal var pendingQueue: List<MusicItem>? = null
    /** 合集/在线结果的暂存队列，独立于本地库，切列表、重建页面后仍可上下首切换。 */
    internal var onlineQueue = listOf<MusicItem>()
    internal var onlineQueueProvider = ""
    internal var preset = SPACE_PRESETS[0]
    internal var customPresets = mutableListOf<SpacePreset>()
    internal var loading = false
    internal var rescanAfterLoad = false
    internal var loadGeneration = 0
    internal var autoplayRequests = 0
    internal var currentUri: String? = null
    internal var restoreUri: String? = null
    internal var restorePosition = 0.0
    internal var pendingRestore: j5i.spatial8d.feature.playback.PendingPlaybackRestore? = null
    internal var currentItem: MusicItem? = null
    internal var displayedDualTracks: Pair<MusicItem, MusicItem>? = null
    internal val favoriteDownloads = mutableSetOf<Long>()
    internal var pageActive = true
    internal var updateNetworkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    internal var exporting = false
    internal var onlineDownloading = false
    internal var exportProgressDialog: android.app.Dialog? = null
    internal var exportProgressText: android.widget.TextView? = null
    internal var exportStartedAt = 0L
    internal var dark = true
    /** 0=深色 1=浅色 2=跟随系统。dark 字段始终是"当前生效"的结果，由 themeMode 派生。 */
    internal var themeMode = 0
    private var displayedLanguage = ""
    private var displayedSystemFontScale = 1f
    internal var playbackStatus = ""
    internal var transform = TransformParams()
    internal var reverse = false
    internal val main = Handler(Looper.getMainLooper())
    internal val preferences by lazy { getSharedPreferences("spatial8d", Context.MODE_PRIVATE) }
    internal val playbackHistory by lazy {
        PlaybackHistoryStore(getSharedPreferences("spatial8d", Context.MODE_PRIVATE))
    }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(UiMetrics.wrap(newBase)))
    internal fun t(key: String): String = AppLanguage.text(this, key)

    internal lateinit var root: LinearLayout
    internal var appPages: AppPageHost? = null
    internal var homeQueuePanel: HomeQueuePanel? = null
    internal var playerPage: PlayerPage? = null
    internal var playerPageTransition: android.animation.Animator? = null
    internal var homeTransition: android.animation.Animator? = null
    internal var playerPageClosing = false
    internal var playerBarHeight = 0
    internal val equalizer by lazy { EqualizerController(this) }
    internal lateinit var status: TextView
    internal lateinit var songTitle: TextView
    internal lateinit var position: TextView
    internal lateinit var seek: SeekBar
    internal lateinit var visualization: SpatialVisualization
    internal var homeVisualLabel: TextView? = null
    internal var homeVisualHideTask: Runnable? = null
    internal var hiddenLyricsHost: FrameLayout? = null
    internal lateinit var curve: CurveView
    internal lateinit var lyricsView: LyricsView
    internal lateinit var visualizerView: VisualizerView
    internal lateinit var curveTabs: LinearLayout
    internal lateinit var curveContent: FrameLayout
    internal lateinit var homeVisualHost: FrameLayout
    internal val lyrics by lazy { Lyrics(this) }
    internal var lyricsGeneration = 0
    internal var currentLyrics: LyricsResult? = null
    internal lateinit var homePresetButton: LinearLayout
    internal lateinit var homePitchButton: LinearLayout
    internal lateinit var homeEqualizerQuick: LinearLayout
    internal lateinit var playButton: View
    internal lateinit var parameterPanel: LinearLayout
    internal lateinit var palette: ThemeUi.Palette
    internal var parameterOpen = false
    internal var transformOpen = false
    internal lateinit var transformBody: LinearLayout
    internal lateinit var timbreButton: android.widget.Button
    internal lateinit var favoriteButton: ImageButton
    internal lateinit var presetNote: TextView
    internal lateinit var speedSlider: SeekBar
    internal lateinit var pitchSlider: SeekBar
    internal lateinit var speedLabel: TextView
    internal lateinit var pitchLabel: TextView
    internal lateinit var reverseSwitch: SwitchCompat
    internal lateinit var tapeSwitch: SwitchCompat
    internal lateinit var denoiseLabel: TextView
    internal lateinit var denoiseSlider: SeekBar
    internal lateinit var clarityLabel: TextView
    internal lateinit var claritySlider: SeekBar
    internal var dirButtons = listOf<Button>()
    internal var speedChipButtons = listOf<Button>()
    internal var pitchTicks = listOf<Button>()
    internal val sliderValues = mutableMapOf<String, TextView>()
    internal val sliderControls = mutableMapOf<String, SeekBar>()
    internal var updatingControls = false
    internal var draggingControl = false
    internal lateinit var durationHint: TextView
    internal var infoDialog: Dialog? = null
    internal var settingsDialog: Dialog? = null
    internal var exportDialog: Dialog? = null
    internal var visualizerDialog: Dialog? = null
    internal var lyricsFullscreenDialog: Dialog? = null
    internal var drivingDialog: Dialog? = null
    internal var drivingView: DrivingView? = null
    internal var drivingEnteredByCarMode = false
    internal var drivingAutoDismissed = false
    internal var lastCarMode = false
    private var carModeReceiverRegistered = false
    private val carModeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            syncCarMode()
        }
    }
    internal var popupVisualizer: j5i.spatial8d.ui.VisualizerView? = null
    internal val commentDanmaku by lazy { CommentDanmakuController(this) }
    internal lateinit var transportRow: LinearLayout
    internal lateinit var playerBar: LinearLayout
    internal lateinit var exportButton: ImageButton
    internal var miniLoopButton: ImageButton? = null
    internal var presetSheetSave: TextView? = null
    internal var trackInfoUri: String? = null
    internal var trackTechnicalInfo = ""
    internal lateinit var disc: ImageView
    internal var coverLoadedUri: String? = null
    internal var coverGeneration = 0
    internal var coverHasImage = false
    internal val autoCoverAttempts = mutableSetOf<String>()
    internal lateinit var modeTextView: TextView
    internal var artistImageSheetRefresh: (() -> Unit)? = null
    internal lateinit var currentTime: TextView
    internal lateinit var durationTime: TextView
    internal var timelineHost: LinearLayout? = null
    internal var seeking = false
    internal var playButtonLoading = false
    /** 在线解析、MV 缓存等服务加载前阶段的加载提示；随 loadGeneration 推进自动失效。 */
    internal var playbackLoadingHintGeneration = -1
    /** 播放按钮共用的加载态：在线解析、解码缓冲、电台连接与 FM 回听重载。 */
    internal val isPlaybackLoading: Boolean
        get() = playbackLoadingHintGeneration == loadGeneration ||
            if (isLive) service?.radio?.isLoading == true
            else service?.isLoading == true
    internal var isLive = false
    internal val isRadioReplay: Boolean get() = currentItem?.album == "FM 回听"
    internal var stationIndex = -1
    internal var currentStationId = ""
    internal var radioSources = listOf<j5i.spatial8d.core.RadioSource>()
    internal var radioSourceIndex = -1
    internal var radioReplayTarget: String? = null
    internal var radioAllowHttp = false
    internal var radioGeneration = 0
    internal var radioProbes = listOf<j5i.spatial8d.audio.RadioPlayer>()
    internal var sourceRegion = "全部"
    internal var sourceCity = "全部"
    internal var sourceType = "全部"
    internal var stationListBody: LinearLayout? = null
    internal var onlineProvider = 0
    /** 0=音频分析，1=空间曲线，2=图谱，3=声谱，4=歌词。 */
    internal var curvePanel = 2
    internal var onlinePage = 1
    internal var onlineQuery = ""
    internal var onlineCategory: String? = null
    internal var onlineGenre: String? = null
    internal var onlineCatalogPlaylist: String? = null
    internal var onlineResourceFilter = OnlineResourceFilter.ALL
    internal var pendingNfcOnlineSearch: String? = null
    internal var onlineAutoSource: String? = null
    internal var providerSelection: String? = null
    internal var providerResults = listOf<Pair<String, j5i.spatial8d.provider.ProviderSearch.Track>>()
    internal var pluginResults = listOf<Pair<String, org.json.JSONObject>>()
    internal var jianpuPanel: j5i.spatial8d.feature.ui.JianpuPanel? = null
    internal var staffAutoKey: String? = null
    internal var staffAutoSince = 0L
    internal var providerRequest = 0
    internal var onlinePlayingUri: String? = null
    internal var onlineCommentReference: MusicItem? = null
    internal var onlinePlayingId: String? = null
    internal var onlineSelectedId: String? = null
    internal var onlinePlayingProvider = 0
    internal var onlinePlayingQuery = ""
    internal var onlinePlayingPage = 1
    internal var sourceSheetBody: LinearLayout? = null
    internal var onlineBody: LinearLayout? = null
    internal var onlineStatusView: TextView? = null
    internal var onlineSearchSeq = 0
    internal var sourceSearchSeq = 0
    internal var pendingDeleteResult: ((Boolean) -> Unit)? = null
    internal var pendingRenameResult: ((Boolean) -> Unit)? = null
    internal var recordingKind = ""
    internal var recordingPath = ""
    internal var recordingStartedAt = 0L
    internal var fmDialog: Dialog? = null
    internal var onlineDialog: Dialog? = null
    internal var providerLoginDialog: Dialog? = null
    internal var fmUnlocked = false
    internal var onlineUnlocked = false
    /** FM 列表滚动到正在播放电台的入口，切换到 FM 页时调用。 */
    internal var fmScrollToPlaying: (() -> Unit)? = null
    internal var sourceTapCount = 0
    internal var sourceTapAt = 0L
    internal var exitDialog: Dialog? = null
    internal var lyricsDialog: Dialog? = null
    internal var sourceStatusView: TextView? = null
    internal var playlistDialog: PlaylistDialog? = null
    internal var separationSheet: android.app.Dialog? = null
    internal var pendingSeparationModelKind: String = ""
    internal var vocalBalanceSheet: android.app.Dialog? = null
    internal var seekGuardUntil = 0L
    internal var sleepTimerTask: Runnable? = null
    internal var sleepTimerDeadline = 0L
    internal var micRecorder: MicWavRecorder? = null
    internal val offlineAsrLazy = lazy {
        OfflineAsr(this,
            onText = { text -> main.post { if (offlineAsrEnabled) {
                val current = text.trim()
                if (current.isBlank()) return@post
                val committed = asrHistory.joinToString("\n")
                asrCurrentResult = current
                asrTranscript = if (committed.isBlank()) current else "$committed\n$current"
                if (asrHistory.size > 200) asrHistory.removeAt(0)
                refreshPlayback()
            } } },
            onError = { error -> main.post {
                if (offlineAsrEnabled) {
                    setOfflineAsrPreference(false)
                    toast("${t("main.asr.failed")}: $error")
                }
            } },
            onEndpoint = {
                main.post {
                    if (offlineAsrEnabled && asrCurrentResult.isNotBlank()) {
                        asrHistory.add(asrCurrentResult)
                        if (asrHistory.size > 200) asrHistory.removeAt(0)
                        asrCurrentResult = ""
                        asrTranscript = asrHistory.joinToString("\n")
                        refreshPlayback()
                    }
                }
            },
        )
    }
    internal val offlineAsr get() = offlineAsrLazy.value
    internal var asrTranscript = ""
    internal val latestAsrText: String?
        get() = if (offlineAsrEnabled && asrTranscript.isNotEmpty())
            asrCurrentResult.ifBlank { asrHistory.lastOrNull().orEmpty() }.takeIf { it.isNotBlank() }
        else null
    internal val asrHistory = mutableListOf<String>()
    private var asrCurrentResult = ""
    @Volatile internal var offlineAsrEnabled = false
    internal val offlineAsrConfigured get() = preferences.getBoolean("offlineAsrEnabled", false)
    private var rhythmFlashCameraId: String? = null
    private var rhythmFlashEnabled = false
    private var rhythmFlashNextAt = 0L
    private var rhythmFlashTorchOn = false
    private val rhythmFlashOff = Runnable { setDeviceTorch(false) }
    private val cameraManager by lazy { getSystemService(Context.CAMERA_SERVICE) as CameraManager }
    internal var rhythmFlashSwitch: SwitchCompat? = null

    internal fun setOfflineAsrPreference(enabled: Boolean) {
        if (enabled && (OfflineAsrModels.busy || OfflineAsrModels.directory(this) == null ||
                !InferenceRuntime.installed(this))) return
        preferences.edit().putBoolean("offlineAsrEnabled", enabled).apply()
        syncOfflineAsr()
        refreshPlayback()
    }

    internal fun syncOfflineAsr() {
        offlineAsrEnabled = isLive && offlineAsrConfigured && OfflineAsrModels.directory(this) != null &&
            InferenceRuntime.installed(this)
        asrTranscript = ""
        asrCurrentResult = ""
        asrHistory.clear()
        if (offlineAsrEnabled) offlineAsr.start() else if (offlineAsrLazy.isInitialized()) offlineAsr.stop()
    }
    internal lateinit var liveTimeline: LinearLayout
    internal lateinit var recordingLabel: TextView
    internal lateinit var transformCardRoot: LinearLayout
    internal var lastStateSavedAt = 0L
    internal var providerSearchThread: Thread? = null
    internal var lastTickerPlaybackState: String? = null

    // 扩展模块通过属性引用查询初始化状态，不直接访问 lateinit backing field。
    internal fun isViewReady(view: KProperty0<*>): Boolean = runCatching { view.get(); true }.getOrDefault(false)

    internal val ticker = object : Runnable {
        override fun run() {
            if (!pageActive) return
            val track = service?.currentTrack
            val tickerState = listOf(
                track?.uri ?: currentUri.orEmpty(),
                track?.name.orEmpty(),
                isLive,
                service?.player?.isPlaying == true || service?.radio?.isPlaying == true,
                isPlaybackLoading,
                playbackStatus,
                service?.dualTracks?.first?.uri.orEmpty(),
                service?.dualTracks?.second?.uri.orEmpty()
            ).joinToString("|")
            if (tickerState != lastTickerPlaybackState) {
                lastTickerPlaybackState = tickerState
                refreshPlayback()
            } else {
                refreshPlaybackProgress()
            }
            val playbackPosition = (if (isLive) service?.radio?.position else service?.player?.position) ?: 0.0
            visualization.position = playbackPosition
            curve.position = playbackPosition
            if (SystemClock.uptimeMillis() - lastStateSavedAt >= 5000) savePlaybackState()
            main.postDelayed(this, 200)
        }
    }

    internal val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as PlaybackService.Binder).service
            service?.controls = object : PlaybackService.Controls {
                override fun play() { main.post { if (!isPlaying()) togglePlayback() } }
                override fun pause() { main.post { if (isPlaying()) togglePlayback() } }
                override fun previous() { main.post { service?.previous() } }
                override fun next() { main.post { service?.next() } }
            }
            service?.onPlaybackError = { main.post {
                toast(it)
            } }
            service?.onPlaybackChanged = { main.post { refreshPlayback() } }
            service?.onTrackChanged = { item -> main.post { adoptServiceTrack(item) } }
            service?.onReverseUnavailable = { main.post {
                reverse = false
                if (::reverseSwitch.isInitialized) reverseSwitch.isChecked = false
                toast(t("main.reverse.too_long"))
            } }
            installPcmRenderer()
            service?.radio?.onReady = { main.post {
                playbackStatus = t("main.radio.playing").format(currentItem?.name ?: t("main.radio.custom"))
                refreshPlayback()
            } }
            service?.radio?.onEnd = { main.post { playbackStatus = t("main.radio.disconnected"); refreshPlayback() } }
            service?.radio?.onError = { main.post { playbackStatus = it; refreshPlayback() } }
            bound = true
            when {
                pendingNfcShortcutIntent != null -> pendingNfcShortcutIntent?.let {
                    pendingNfcShortcutIntent = null
                    handleNfcShortcutIntent(it)
                }
                pendingExternalIntent == null -> adoptOrRestorePlayback()
                else -> pendingExternalIntent?.let { pendingExternalIntent = null; openExternalMedia(it) }
            }
            refreshAll()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            bound = false
            service = null
        }
    }

    internal val openAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        addAndPlay(uri)
        vocalBalanceSheet?.takeIf { it.isShowing }?.dismiss()
        separationSheet?.let { dialog ->
            if (dialog.isShowing) dialog.dismiss()
            separationSheet = null
            currentItem?.takeUnless { it.isOnlineAudio() || isLive }?.let(::showSeparationSheet)
        }
    }
    internal val openSeparationModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val kind = pendingSeparationModelKind
            pendingSeparationModelKind = ""
            j5i.spatial8d.audio.OfflineSeparation.importModel(this, uri, kind)
            showSeparationModelSheet()
        }
    }
    internal val openAsrModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !offlineAsrConfigured) {
            OfflineAsrModels.import(this, uri)
            showAsrModelSheet()
        }
    }
    internal val openInferenceRuntime = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            InferenceRuntime.import(this, uri)
            showInferenceRuntimeSheet()
        }
    }
    internal val openVisualImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess { visualizerView.setCreativeBackground(uri.toString()) }
                .onFailure { toast(t("main.image.permission")) }
        }
    }
    internal val openSandImages = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty() && ::visualizerView.isInitialized) visualizerView.setSandImages(uris)
    }
    internal val openArtistImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        val artist = artistNameForImage(currentItem)
        if (artist.isBlank()) {
            toast(t("artist.image.no_artist"))
            return@registerForActivityResult
        }
        val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        val store = ArtistImageStore(this)
        val path = bytes?.let { store.add(artist, it) }
        if (path != null) {
            store.select(artist, path)
            artistImageSheetRefresh?.invoke()
            playerPage?.refresh()
        } else {
            toast(t("artist.image.failed"))
        }
    }
    internal val saveWav = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) exportWav(uri)
    }
    internal val saveMp3 = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/mpeg")) { uri ->
        if (uri != null) exportMp3(uri)
    }
    internal var pendingMvAudio: Uri? = null
    internal val saveMvAudio = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/mp4")) { uri ->
        val source = pendingMvAudio
        pendingMvAudio = null
        if (uri != null && source != null) exportMvAudio(source, uri, false)
    }
    internal var exportVideoLandscape = false
    internal var exportVideoResolution = 720
    internal var exportVideoStart = 0.0
    internal var exportVideoDuration = 0.0
    internal var exportVideoSmoothGifLoop = false
    internal val saveMp4 = registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        if (uri != null) exportMp4(uri, exportVideoLandscape, exportVideoResolution, exportVideoStart, exportVideoDuration)
    }
    internal val saveGif = registerForActivityResult(ActivityResultContracts.CreateDocument("image/gif")) { uri ->
        if (uri != null) exportMp4(uri, exportVideoLandscape, exportVideoResolution, exportVideoStart, exportVideoDuration,
            gif = true, smoothGifLoop = exportVideoSmoothGifLoop)
    }
    internal val requestAudio = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) scanMusic() else toast(t("main.audio.permission"))
    }
    internal val requestMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMicRecording() else toast(t("main.mic.permission"))
    }
    internal val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            rhythmFlashEnabled = true
            if (isViewReady(this@MainActivity::visualizerView)) {
                visualizerView.setCreative(visualizerView.creative.copy(rhythmFlash = true))
            }
            rhythmFlashSwitch?.isChecked = true
        } else if (isViewReady(this@MainActivity::visualizerView)) {
            visualizerView.setCreative(visualizerView.creative.copy(rhythmFlash = false))
            rhythmFlashSwitch?.isChecked = false
            toast(t("visual.rhythm_flash.permission"))
        }
    }
    internal val providerStore by lazy { j5i.spatial8d.provider.ProviderStore(this) }
    internal val pluginStore by lazy { j5i.spatial8d.provider.ProviderPluginStore(this) }
    internal var loginPluginId = ""
    internal val openLoginFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPluginLogin(loginPluginId, uri)
    }
    internal val openProviderFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importProviderFile(uri)
    }
    internal val openJianpuPlugin = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) jianpuPanel?.onPluginPicked(uri)
    }
    internal val scanProvider = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { result ->
        result.contents?.let { importProviderQr(it) }
    }
    internal val scanTransfer = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { result ->
        result.contents?.let {
            val address = it.trim()
            pendingTransferAddress = address
            onTransferAddressScanned?.invoke(address)
        }
    }
    internal val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        showPendingFeatureGuide()
    }
    internal val openTransferFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingTransferUris = uris
        onTransferFilesPicked?.invoke(uris)
    }
    internal val requestTransferPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        transferPermissionGranted = results.values.all { it }
        if (transferPermissionGranted) onTransferPermissionsGranted?.invoke()
    }
    internal var pendingTransferUris: List<android.net.Uri> = emptyList()
    internal var pendingTransferAddress: String = ""
    internal var transferPermissionGranted = false
    internal var onTransferFilesPicked: ((List<android.net.Uri>) -> Unit)? = null
    internal var onTransferAddressScanned: ((String) -> Unit)? = null
    internal var onTransferPermissionsGranted: (() -> Unit)? = null
    internal val transferHistory = mutableListOf<j5i.spatial8d.feature.transfer.TransferRecord>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        j5i.spatial8d.ui.StaffScoreStore.cleanupLegacy(applicationContext)
        displayedLanguage = AppLanguage.resolved(this)
        displayedSystemFontScale = android.content.res.Resources.getSystem().configuration.fontScale
        ThemeUi.metrics = UiMetrics.load(this)
        j5i.spatial8d.provider.ProviderMigration.run(this)
        musicStore = MusicStore(this)
        musicStore.readOnlineQueue()?.let { snapshot ->
            onlineQueue = snapshot.items
            onlineQueueProvider = snapshot.providerId
        }
        presetStore = PresetStore(this)
        customPresets = presetStore.load().toMutableList()
        // 首屏只读缓存；MediaStore 查询统一走后台，避免冷启动阻塞所有点击。
        songs = musicStore.cached().toMutableList()
        queue = musicStore.view(songs)
        // 主题三态：0 深色 / 1 浅色 / 2 跟随系统。首次启动沿用旧 dark 偏好迁移。
        themeMode = if (preferences.contains("themeMode")) preferences.getInt("themeMode", 0)
        else if (preferences.getBoolean("dark", true)) 0 else 1
        dark = resolveDark()
        // 配色列表精简过一次：旧索引统一迁移到 colorThemeV2，避免已选主题错位。
        ThemeUi.colorTheme = if (preferences.contains("colorThemeV2"))
            preferences.getInt("colorThemeV2", 0)
        else ThemeUi.migrateLegacyTheme(preferences.getInt("colorTheme", 0))
        ThemeUi.colorTheme = ThemeUi.colorTheme.coerceIn(0, ThemeUi.themeCount() - 1)
        if (!preferences.contains("colorThemeV2"))
            preferences.edit().putInt("colorThemeV2", ThemeUi.colorTheme).apply()
        ThemeUi.themeElementsEnabled = preferences.getBoolean(ThemeUi.PREF_THEME_ELEMENTS_ENABLED, true)
        ThemeUi.homeModuleBordersEnabled = preferences.getBoolean(ThemeUi.PREF_HOME_MODULE_BORDERS_ENABLED, true)
        ThemeUi.playbackProgressStyle = PlaybackProgressStyle.fromKey(
            preferences.getString(ThemeUi.PREF_PLAYBACK_PROGRESS_STYLE, null))
        playbackStatus = t("ready")
        restorePlaybackState()
        transform = transform.copy(clarity = preferences.getInt("soundClarity", 50).coerceIn(0, 100))
        palette = ThemeUi.palette(dark)
        buildUi()
        if (savedInstanceState == null && intent != null && isNfcShortcutIntent(intent)) {
            pendingNfcShortcutIntent = intent
        } else if (savedInstanceState == null && intent?.action == Intent.ACTION_VIEW) {
            pendingExternalIntent = intent
        }
        visualization.pcmClock = visualizerView.pcmClock
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (exitDialog?.isShowing == true) { exitDialog?.dismiss(); return }
                var dismissed = false
                if (isPlayerPageVisible() && externalVideoDialog?.isShowing != true) {
                    closePlayerPage()
                    return
                }
                listOf(fmDialog, onlineDialog, infoDialog, exportDialog, visualizerDialog, lyricsFullscreenDialog, lyricsDialog).forEach { dialog ->
                    if (dialog?.isShowing == true) { dialog.dismiss(); dismissed = true }
                }
                if (playlistDialog?.isShowing() == true) { playlistDialog?.dismiss(); dismissed = true }
                if (dismissed) return
                if (appPages?.currentPage != AppPage.HOME) {
                    appPages?.switchTo(AppPage.HOME)
                    return
                }
                showExitDialog()
            }
        })
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                val playerLayout = playerBar.layoutParams as FrameLayout.LayoutParams
                val bottomMargin = bars.bottom + ThemeUi.dp(this, 8f)
                if (playerLayout.bottomMargin != bottomMargin) {
                    playerLayout.bottomMargin = bottomMargin
                    playerBar.layoutParams = playerLayout
                }
                val barHeight = playerBar.height.takeIf { it > 0 }
                    ?: playerBarHeight.takeIf { it > 0 }
                    ?: ThemeUi.dp(this, 176f)
                view.setPadding(0, bars.top, 0, barHeight + bottomMargin + ThemeUi.dp(this, 6f))
                insets
            }
        }
        startService(Intent(this, PlaybackService::class.java))
        bindService(Intent(this, PlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
        savedInstanceState?.getLong("sleepTimerDeadline", 0L)?.takeIf { it > 0L }?.let { deadline ->
            setSleepTimer(preferences.getInt("sleepTimer", 0),
                (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        }
        if (hasAudioPermission()) scanMusic()
        scheduleLyricsPrefetch()
        main.post(ticker)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !preferences.getBoolean("guideConfirmed.notification", false)) {
            showUsageGuide("notification") { requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
        } else {
            showPendingFeatureGuide()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("sleepTimerDeadline", sleepTimerDeadline)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        commentDanmaku.cancel()
        commentDanmaku.onChanged = null
        rhythmFlashEnabled = false
        main.removeCallbacks(rhythmFlashOff)
        setDeviceTorch(false)
        if (isChangingConfigurations) sleepTimerTask?.let(main::removeCallbacks)
        externalVideoDialog?.dismiss()
        liveVideoPlayer?.release()
        nfcWriteDialog?.dismiss()
        cancelNfcWrite()
        lyricsFullscreenDialog?.dismiss()
        providerLoginDialog?.dismiss()
        providerLoginDialog = null
        main.removeCallbacks(prefetchLyrics)
        service?.player?.stopRecording()
        service?.radio?.stopRecording()
        micRecorder?.stop()
        micRecorder?.setListener(null)
        if (offlineAsrLazy.isInitialized()) offlineAsrLazy.value.release()
        homeVisualHideTask?.let(main::removeCallbacks)
        main.removeCallbacks(ticker)
        providerSearchThread?.interrupt()
        providerSearchThread = null
        service?.controls = null
        service?.onTrackChanged = null
        service?.onPlaybackError = null
        service?.onPlaybackChanged = null
        service?.onReverseUnavailable = null
        service?.player?.onPcm = null
        service?.radio?.onPcm = null
        radioProbes.forEach { it.stop() }
        radioProbes = emptyList()
        if (bound) unbindService(connection)
        super.onDestroy()
    }

    /** 将可视化节拍转换为设备相机闪光灯的短脉冲；设备不支持时静默降级。 */
    internal fun setRhythmFlashEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            rhythmFlashEnabled = false
            main.removeCallbacks(rhythmFlashOff)
            setDeviceTorch(false)
            return true
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestCamera.launch(Manifest.permission.CAMERA)
            return false
        }
        rhythmFlashEnabled = true
        return true
    }

    internal fun onRhythmFlashPulse(level: Float) {
        if (!rhythmFlashEnabled || !pageActive) return
        val now = SystemClock.uptimeMillis()
        if (now < rhythmFlashNextAt) return
        val duration = (45L + level.coerceIn(0f, 1f) * 180L).toLong()
        rhythmFlashNextAt = now + duration + 70L
        android.util.Log.i("8DRhythmFlash", "beat level=$level duration=$duration")
        if (!setDeviceTorch(true, level)) {
            android.util.Log.w("8DRhythmFlash", "torch unavailable")
            return
        }
        main.removeCallbacks(rhythmFlashOff)
        main.postDelayed(rhythmFlashOff, duration)
    }

    internal fun rhythmFlashEnabled(): Boolean = rhythmFlashEnabled

    internal fun toggleRhythmFlash() {
        val visualizerEnabled = isViewReady(this@MainActivity::visualizerView) &&
            visualizerView.creative.rhythmFlash
        val enabled = !(rhythmFlashEnabled || visualizerEnabled)
        if (!enabled) {
            setRhythmFlashEnabled(false)
            if (isViewReady(this@MainActivity::visualizerView)) {
                visualizerView.setCreative(visualizerView.creative.copy(rhythmFlash = false))
            }
            rhythmFlashSwitch?.isChecked = false
            refreshPlayback()
            return
        }
        if (setRhythmFlashEnabled(true) && isViewReady(this@MainActivity::visualizerView)) {
            visualizerView.setCreative(visualizerView.creative.copy(rhythmFlash = true))
            rhythmFlashSwitch?.isChecked = true
        }
        refreshPlayback()
    }

    private fun setDeviceTorch(on: Boolean, level: Float = 1f): Boolean {
        val id = runCatching {
            rhythmFlashCameraId ?: cameraManager.cameraIdList.firstOrNull { cameraId ->
                cameraManager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }?.also { rhythmFlashCameraId = it }
        }.getOrNull() ?: return false
        runCatching {
            if (on) {
                if (Build.VERSION.SDK_INT >= 33) {
                    val max = cameraManager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                    cameraManager.turnOnTorchWithStrengthLevel(id, (1 + level.coerceIn(0f, 1f) * (max - 1)).toInt().coerceIn(1, max))
                } else {
                    cameraManager.setTorchMode(id, true)
                }
            } else {
                cameraManager.setTorchMode(id, false)
            }
            rhythmFlashTorchOn = on
        }.onFailure {
            rhythmFlashTorchOn = false
            if (on) rhythmFlashEnabled = false
        }
        return rhythmFlashTorchOn == on
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 8144) {
            pendingDeleteResult?.invoke(resultCode == RESULT_OK)
            pendingDeleteResult = null
            return
        }
        if (requestCode == 8145) {
            val callback = pendingRenameResult
            pendingRenameResult = null
            callback?.invoke(resultCode == RESULT_OK)
            return
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (android.content.res.Resources.getSystem().configuration.fontScale != displayedSystemFontScale) {
            recreate()
            return
        }
        window.decorView.post { playlistDialog?.relayout() }
        if (AppLanguage.current(this) == AppLanguage.SYSTEM && AppLanguage.resolved(this) != displayedLanguage) {
            recreate()
            return
        }
        syncCarMode()
        if (themeMode == 2) {
            val newDark = resolveDark()
            if (newDark != dark) { dark = newDark; refreshTheme() }
        }
    }

    override fun isLocalMusicPlaying(): Boolean = !isLive && service?.player?.isPlaying == true

    override fun isMicRecording(): Boolean = recordingKind == "mic"

    override fun toggleMicRecording() {
        if (recordingKind == "mic") {
            micRecorder ?: return
            val statusView = android.widget.TextView(this)
            finishMicRecording(statusView)
            playlistDialog?.refreshContent()
            return
        }
        if (recordingKind.isNotEmpty()) { toast(t("record.stop_current")); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startMicRecording()
        } else {
            withUsageGuide("microphone") { requestMic.launch(Manifest.permission.RECORD_AUDIO) }
        }
    }

    override fun pruneOnlineReferences() {
        val leftovers = songs.filter { it.uri.startsWith("online://") }
        if (leftovers.isEmpty()) { toast(t("main.online.none")); return }
        android.app.AlertDialog.Builder(this).setTitle(t("main.online.clean.title"))
            .setMessage(t("main.online.clean.confirm").format(leftovers.size))
            .setNegativeButton(t("cancel"), null)
            .setPositiveButton(t("main.online.clean")) { _, _ ->
                leftovers.forEach { musicStore.removePermanently(it) }
                songs = musicStore.cached().toMutableList()
                queue = musicStore.view(songs)
                currentQueue = queue
                service?.syncQueue(queue, currentUri)
                playlistDialog?.refreshContent()
                toast(t("main.online.cleaned").format(leftovers.size))
            }.show()
    }

    override fun scanMusic() {
        if (loading) {
            rescanAfterLoad = true
            return
        }
        if (!hasAudioPermission()) {
            // 仅在用户主动扫描时申请，冷启动静默扫描不能突然弹权限框。
            withUsageGuide("audio") { requestAudio.launch(audioPermission()) }
            return
        }
        playbackStatus = t("main.library.scanning")
        loading = true
        Thread {
            val result = musicStore.mergeScan(musicStore.scan())
            musicStore.saveLibrary(result)
            main.post {
                loading = false
                songs = result.toMutableList()
                queue = musicStore.view(songs)
                playbackStatus = t("main.library.count").format(songs.size)
                refreshDrivingLibrary()
                scheduleLyricsPrefetch()
                refreshPlayback()
                if (rescanAfterLoad) {
                    rescanAfterLoad = false
                    scanMusic()
                }
            }
        }.start()
    }

    internal fun scheduleTransferRescan() {
        window.decorView.removeCallbacks(transferRescan)
        window.decorView.postDelayed(transferRescan, 1500)
    }

    internal val prefetchLyrics = Runnable {
        preferences.edit().putLong("lyricsPrefetchLastAt", System.currentTimeMillis()).apply()
        lyrics.prefetch(songs.toList(), maxSongs = 10)
    }

    override fun songs(): List<MusicItem> = songs

    override fun onPause() {
        // 视频允许在后台继续播放：仅切页或退到后台不主动暂停，只有用户改播音频时才停止视频。
        // 取消而不是只 return，避免后台保留无意义的 UI 任务。
        pageActive = false
        if (isViewReady(this::visualizerView)) commentDanmaku.pause()
        main.removeCallbacks(rhythmFlashOff)
        setDeviceTorch(false)
        playerPage?.stopImageMotion()
        playerPage?.stopArtistCarousel()
        disableNfcForegroundDispatch()
        stopUpdateNetworkMonitor()
        service?.appInForeground = false
        // 后台播放时立刻补一条通知，保持服务存活。
        service?.let { s ->
            val playing = s.player.isPlaying || s.radio.isPlaying
            if (playing) publishNowPlaying(true)
        }
        main.removeCallbacks(ticker)
        main.removeCallbacks(prefetchLyrics)
        lyrics.cancelPrefetch()
        homeVisualHideTask?.let(main::removeCallbacks)
        savePlaybackState()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        pageActive = true
        restoreHomeVisualizer()
        if (isViewReady(this@MainActivity::visualizerView) && visualizerView.creative.rhythmFlash) {
            setRhythmFlashEnabled(true)
        }
        startUpdateNetworkMonitor()
        installPcmRenderer()
        service?.appInForeground = true
        // 回到前台立即撤掉播放通知，不打扰使用。
        service?.let { s ->
            val playing = s.player.isPlaying || s.radio.isPlaying
            publishNowPlaying(playing)
        }
        tint(root, palette.text)
        refreshPlayback()
        playerPage?.restartArtistCarouselIfNeeded()
        showHomeVisualControls(2600L)
        // onPause 已取消 ticker；每次回到前台都必须重新建立唯一刷新循环。
        main.removeCallbacks(ticker)
        main.post(ticker)
        scheduleLyricsPrefetch()
        main.postDelayed({ if (!isFinishing && !isDestroyed && pageActive) checkAppUpdateAutomatically() }, 4000)
        enableNfcForegroundDispatch()
        syncCarMode()
    }

    override fun onStart() {
        super.onStart()
        if (!carModeReceiverRegistered) {
            val filter = android.content.IntentFilter().apply {
                addAction(android.app.UiModeManager.ACTION_ENTER_CAR_MODE)
                addAction(android.app.UiModeManager.ACTION_EXIT_CAR_MODE)
            }
            ContextCompat.registerReceiver(this, carModeReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            carModeReceiverRegistered = true
        }
    }

    override fun onStop() {
        if (carModeReceiverRegistered) {
            unregisterReceiver(carModeReceiver)
            carModeReceiverRegistered = false
        }
        savePlaybackState()
        super.onStop()
    }

    /** 系统车机模式与 Activity 配置可能不同步，启动、恢复和广播都统一走这里。 */
    internal fun syncCarMode() {
        val configCar = resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_TYPE_MASK ==
            android.content.res.Configuration.UI_MODE_TYPE_CAR
        val manager = getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
        val carMode = configCar || manager?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR
        val wasCarMode = lastCarMode
        lastCarMode = carMode
        if (!carMode) {
            if (drivingEnteredByCarMode && drivingDialog?.isShowing == true) drivingDialog?.dismiss()
            drivingAutoDismissed = false
            return
        }
        if (!wasCarMode) {
            drivingAutoDismissed = false
            if (!isFinishing && !isDestroyed) showDrivingMode(autoEntered = true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isNfcShortcutIntent(intent)) {
            if (bound) handleNfcShortcutIntent(intent) else pendingNfcShortcutIntent = intent
            return
        }
        if (intent.action != Intent.ACTION_VIEW) return
        if (bound) openExternalMedia(intent) else pendingExternalIntent = intent
    }

    /** 音频/FM 起播时停止任何正在播放的视频，保证同一时刻只有一类媒体发声。 */
    internal fun stopVideoForAudioPlayback() {
        if (externalVideoDialog?.isShowing == true) externalVideoDialog?.dismiss()
        liveVideoPlayer?.pause()
    }

    internal fun togglePlayback() {
        if (isPlaybackLoading) return
        if (isLive) {
            val radio = service?.radio ?: return
            if (radio.isPlaying) { radio.pause(); playbackStatus = t("main.radio.paused") }
            else if (radioSources.isNotEmpty()) {
                // FM 暂停后点播放即重新连接当前线路，兼作原来的刷新按钮。
                stopVideoForAudioPlayback()
                tryRadioSource(radioSourceIndex.coerceAtLeast(0))
                playbackStatus = t("main.radio.reconnecting")
            } else playbackStatus = t("main.radio.unavailable")
            refreshPlayback()
            return
        }
        val player = service?.player ?: return
        if (player.duration == 0.0) {
            currentItem?.let { load(it) } ?: showPlaylist()
            return
        }
        if (player.isPlaying) {
            service?.pause()
        } else {
            stopVideoForAudioPlayback()
            if (service?.play() != true) {
                songs.getOrNull(currentIndex)?.let { load(it) }
            }
        }
        refreshPlayback()
    }

    override fun onLibraryChanged(items: List<MusicItem>) {
        songs = items.toMutableList()
        queue = musicStore.view(songs)
        currentQueue = queue
        service?.syncQueue(queue, currentUri)
        refreshPlayback()
    }

    override fun deleteLibrarySource(item: MusicItem, onResult: (Boolean) -> Unit) {
        val uri = Uri.parse(item.uri)
        // 原文件已被外部删除时，直接允许清理失效的曲库记录。
        if (isSourceMissing(uri)) {
            onResult(true)
            return
        }
        if (uri.scheme == "file" || item.uri.startsWith("file://")) {
            onResult(runCatching { java.io.File(item.uri.removePrefix("file://")).delete() }.getOrDefault(false))
            return
        }
        if (uri.scheme != "content") {
            onResult(false)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val request = MediaStore.createDeleteRequest(contentResolver, listOf(uri))
                pendingDeleteResult = onResult
                startIntentSenderForResult(request.intentSender, 8144, null, 0, 0, 0)
                return
            } catch (_: Exception) {
                pendingDeleteResult = null
            }
        }
        onResult(runCatching { contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false))
    }

    override fun renameLibrarySource(item: MusicItem, name: String, onResult: (MusicItem?) -> Unit) {
        val uri = Uri.parse(item.uri)
        fun finish(newUri: Uri?) {
            if (newUri == null) { onResult(null); return }
            val renamed = item.copy(name = name, uri = newUri.toString())
            musicStore.updateRenamed(item, renamed)
            if (currentItem?.id == item.id && currentItem?.uri == item.uri) {
                currentItem = renamed
                currentUri = renamed.uri
            }
            onResult(renamed)
        }
        if (uri.scheme == "file") {
            val source = java.io.File(uri.path ?: return onResult(null))
            if (runCatching { source.canonicalFile.parentFile == java.io.File(filesDir, "provider-audio").canonicalFile }.getOrDefault(true)) {
                onResult(null)
                return
            }
            val target = java.io.File(source.parentFile, name)
            finish(if (source == target || !target.exists() && source.renameTo(target)) Uri.fromFile(target) else null)
            return
        }
        if (uri.scheme != "content") { onResult(null); return }
        fun update(): Uri? = if (android.provider.DocumentsContract.isDocumentUri(this, uri)) {
            android.provider.DocumentsContract.renameDocument(contentResolver, uri, name)
        } else {
            val values = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
            if (contentResolver.update(uri, values, null, null) > 0) uri else null
        }
        try {
            finish(update())
        } catch (error: SecurityException) {
            val sender = when {
                Build.VERSION.SDK_INT >= 30 && uri.authority == "media" -> runCatching {
                    MediaStore.createWriteRequest(contentResolver, listOf(uri)).intentSender
                }.getOrNull()
                Build.VERSION.SDK_INT >= 29 && error is android.app.RecoverableSecurityException -> error.userAction.actionIntent.intentSender
                else -> null
            }
            if (sender == null) { onResult(null); return }
            pendingRenameResult = { granted -> finish(if (granted) runCatching { update() }.getOrNull() else null) }
            try { startIntentSenderForResult(sender, 8145, null, 0, 0, 0) }
            catch (_: Exception) { pendingRenameResult = null; onResult(null) }
        } catch (_: Exception) { onResult(null) }
    }

    override fun shareLibrarySource(item: MusicItem) {
        val source = runCatching { Uri.parse(item.uri) }.getOrNull() ?: return
        val shareUri = when (source.scheme) {
            "content" -> source
            "file" -> runCatching {
                FileProvider.getUriForFile(this, "$packageName.share", java.io.File(source.path.orEmpty()))
            }.getOrNull()
            else -> null
        }
        if (shareUri == null) {
            toast(t("export.no_share"))
            return
        }
        val mime = contentResolver.getType(shareUri) ?: when (item.name.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a", "aac", "mp4" -> "audio/mp4"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            else -> "application/octet-stream"
        }
        val intent = Intent(Intent.ACTION_SEND).setType(mime)
            .putExtra(Intent.EXTRA_STREAM, shareUri)
            .putExtra(Intent.EXTRA_SUBJECT, t("share.song.title"))
            .putExtra(Intent.EXTRA_TEXT, Lyrics.displayTitleWithArtist(item.name, item.artist))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = android.content.ClipData.newRawUri(item.name, shareUri)
        runCatching { startActivity(Intent.createChooser(intent, t("share.song.title"))) }
            .onFailure { toast(t("export.no_share")) }
    }

    override fun transferLibrarySource(item: MusicItem) {
        showTransferSheet(item)
    }

    override fun addAudio() = openAudio.launch(arrayOf("audio/*"))

    override fun editMetadata(item: MusicItem) {
        showMetadataEditor(item)
    }

}
