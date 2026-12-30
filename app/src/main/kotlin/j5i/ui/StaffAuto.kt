package j5i.spatial8d.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import j5i.jianpu.JianpuPluginRunner
import j5i.jianpu.JianpuPluginStore
import j5i.spatial8d.audio.InferenceRuntime
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.MusicStore
import org.json.JSONObject
import java.io.File

/** 距预览已分析覆盖终点还剩多少毫秒时触发前沿续跑。 */
internal const val STAFF_PREVIEW_EXTEND_LEAD_MS = 6_000L

internal fun staffPreviewNeedsExtension(positionMs: Long, previewEndMs: Long): Boolean =
    previewEndMs > 0L && positionMs >= previewEndMs - STAFF_PREVIEW_EXTEND_LEAD_MS

internal fun staffPreviewExtensionAnchor(previewEndMs: Long, positionMs: Long): Long =
    maxOf(previewEndMs, positionMs)

/**
 * 进入五线谱可视化后自动识别当前歌曲。识别结果只保存在内存（见 StaffScoreStore），
 * 插件写入 cacheDir 的临时文件在解析后立即删除。
 * 先识别播放点附近片段；快播到片段末尾且全曲尚未补全时，自动再向前续跑 10 秒。
 */
internal object StaffAutoRecognizer {
    enum class Phase { IDLE, RUNNING, DONE, UNAVAILABLE, FAILED }

    data class State(
        val trackKey: String? = null,
        val phase: Phase = Phase.IDLE,
        val progress: Int = 0,
        val message: String = "",
        val preview: Boolean = false,
    )

    private const val EXTEND_RETRY_MS = 2_000L

    @Volatile var state: State = State()
        private set

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val attempted = HashSet<String>()
    private var running = false

    /** 预览已分析覆盖到的绝对播放时间终点。 */
    private var previewEndMs = 0L
    /** 正在进行的续跑所属歌曲，保证同一时刻只跑一段续跑。 */
    private var extensionKey: String? = null
    private var extensionFailures = 0
    private var lastExtensionAt = 0L
    private var coverageExhausted = false

    fun ensure(context: Context, item: MusicItem, positionMs: Long, onUpdate: () -> Unit) {
        val key = item.uri
        val existing = StaffScoreStore.load(key)
        if (existing?.complete == true) {
            val current = state
            if (current.trackKey != key || current.phase != Phase.DONE) {
                synchronized(lock) { state = State(key, Phase.DONE, 100) }
                main.post(onUpdate)
            }
            return
        }
        maybeExtend(context, item, key, positionMs, existing, onUpdate)
        val hasPreview = existing != null && !existing.complete
        synchronized(lock) {
            if (running) return
            if (key in attempted) return
            val current = state
            if (current.trackKey == key && current.phase == Phase.UNAVAILABLE) return
            running = true
            previewEndMs = 0L
            extensionKey = null
            extensionFailures = 0
            lastExtensionAt = 0L
            coverageExhausted = false
            state = State(key, Phase.RUNNING, 0, preview = hasPreview)
        }
        main.post(onUpdate)
        Log.i("8DStaff", "auto queued track=${key.take(120)} positionMs=$positionMs preview=$hasPreview")
        val appContext = context.applicationContext
        Thread({
            val startedAt = SystemClock.elapsedRealtime()
            var phase = Phase.DONE
            var message = ""
            var previewReady = false
            val output = File(appContext.cacheDir, "jianpu-auto/${System.currentTimeMillis()}")
            try {
                Log.i("8DStaff", "auto plugin lookup track=${key.take(120)}")
                val entry = JianpuPluginStore(appContext).current()
                if (entry == null) {
                    phase = Phase.UNAVAILABLE
                    message = "plugin"
                } else if (!InferenceRuntime.installed(appContext)) {
                    phase = Phase.UNAVAILABLE
                    message = "runtime"
                } else {
                    Log.i("8DStaff", "auto plugin ready version=${entry.descriptor.versionName} track=${key.take(120)}")
                    val readable = MusicStore(appContext).readableUri(item)
                    Log.i("8DStaff", "auto start track=${key.take(120)} positionMs=$positionMs preview=$hasPreview")
                    var lastLoggedProgress = -10
                    val raw = JianpuPluginRunner.analyzeWithPreview(
                        context = appContext,
                        entry = entry,
                        audioUri = readable,
                        outputDirectory = output,
                        bpm = 0,
                        positionMs = positionMs,
                        progress = { value ->
                            val progress = value.coerceIn(0, 100)
                            if (progress / 10 > lastLoggedProgress / 10) {
                                lastLoggedProgress = progress
                                Log.i("8DStaff", "auto progress=$progress track=${key.take(120)} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}")
                            }
                            val current = state
                            if (current.trackKey == key && current.phase == Phase.RUNNING) {
                                state = current.copy(progress = progress)
                                main.post(onUpdate)
                            }
                        },
                        preview = { payload ->
                            runCatching {
                                val previewResult = JSONObject(payload)
                                if (previewResult.optInt("noteCount", 0) > 0) {
                                    val xml = File(previewResult.getString("musicXmlPath")).readText(Charsets.UTF_8)
                                    val preview = StaffScoreStore.put(
                                        trackKey = key,
                                        xml = xml,
                                        startOffsetMs = previewResult.optLong("startOffsetMs", 0L),
                                        complete = false,
                                    )
                                    synchronized(lock) {
                                        val reportedEnd = previewResult.optLong("windowEndMs", 0L)
                                        previewEndMs = if (reportedEnd > 0L) reportedEnd
                                            else (preview.startOffsetMs + preview.totalSteps * preview.stepMs).toLong()
                                        coverageExhausted = false
                                    }
                                    previewReady = true
                                    val current = state
                                    if (current.trackKey == key && current.phase == Phase.RUNNING) {
                                        state = current.copy(preview = true, progress = maxOf(current.progress, 21))
                                        main.post(onUpdate)
                                    }
                                }
                            }.onFailure {
                                Log.w("8DStaff", "preview callback failed track=${key.take(120)}", it)
                            }
                        },
                    )
                    Log.i("8DStaff", "auto plugin returned track=${key.take(120)} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}")
                    val result = JSONObject(raw)
                    if (result.optInt("noteCount", 0) <= 0) {
                        phase = Phase.FAILED
                        message = "empty"
                    } else {
                        val xml = File(result.getString("musicXmlPath")).readText(Charsets.UTF_8)
                        StaffScoreStore.put(key, xml)
                    }
                }
            } catch (error: Throwable) {
                phase = Phase.FAILED
                message = error.message ?: error.javaClass.simpleName
                runCatching { Log.w("8DStaff", "auto failed track=${key.take(120)}", error) }
            } finally {
                runCatching { output.deleteRecursively() }
                synchronized(lock) {
                    running = false
                    if (phase == Phase.FAILED) attempted += key
                    state = State(
                        trackKey = key,
                        phase = phase,
                        progress = if (phase == Phase.DONE) 100 else 0,
                        message = message,
                        preview = phase == Phase.FAILED && previewReady,
                    )
                    if (phase != Phase.FAILED) previewEndMs = 0L
                }
                main.post(onUpdate)
            }
        }, "8DStaffAuto").start()
    }

    private fun maybeExtend(
        context: Context,
        item: MusicItem,
        key: String,
        positionMs: Long,
        score: StaffScore?,
        onUpdate: () -> Unit,
    ) {
        if (score == null || score.complete) return
        val anchorMs: Long
        synchronized(lock) {
            val current = state
            if (current.trackKey != key) return
            val active = current.phase == Phase.RUNNING || (current.phase == Phase.FAILED && current.preview)
            if (!active || extensionKey != null || coverageExhausted) return
            val endMs = previewEndMs
            if (!staffPreviewNeedsExtension(positionMs, endMs)) return
            val now = SystemClock.uptimeMillis()
            if (extensionFailures > 0 && now - lastExtensionAt < EXTEND_RETRY_MS * extensionFailures.coerceAtMost(4)) return
            extensionKey = key
            lastExtensionAt = now
            anchorMs = staffPreviewExtensionAnchor(endMs, positionMs)
        }
        val appContext = context.applicationContext
        Thread({
            var nextEndMs = 0L
            var failure: Throwable? = null
            var merged = false
            val output = File(appContext.cacheDir, "jianpu-auto-ext/${System.currentTimeMillis()}")
            try {
                val entry = JianpuPluginStore(appContext).current() ?: throw IllegalStateException("plugin")
                if (!InferenceRuntime.installed(appContext)) throw IllegalStateException("runtime")
                val readable = MusicStore(appContext).readableUri(item)
                val raw = JianpuPluginRunner.analyzeSegment(
                    context = appContext,
                    entry = entry,
                    audioUri = readable,
                    outputDirectory = output,
                    bpm = score.bpm,
                    keyTonic = keyTonicPitchClass(score.keyFifths),
                    positionMs = anchorMs,
                    progress = {},
                ) ?: throw UnsupportedOperationException("old-plugin")
                val result = JSONObject(raw)
                val noteCount = result.optInt("noteCount", 0)
                val reportedEnd = result.optLong("windowEndMs", 0L)
                nextEndMs = if (reportedEnd > 0L) reportedEnd else anchorMs + 10_000L
                if (noteCount > 0) {
                    val xml = File(result.getString("musicXmlPath")).readText(Charsets.UTF_8)
                    merged = StaffScoreStore.merge(key, xml, result.optLong("startOffsetMs", 0L)) != null
                }
                Log.i("8DStaff", "extend anchor=$anchorMs end=$nextEndMs notes=$noteCount merged=$merged")
            } catch (error: Throwable) {
                failure = error
                Log.w("8DStaff", "extend failed anchor=$anchorMs track=${key.take(120)}", error)
            } finally {
                runCatching { output.deleteRecursively() }
                var refresh = false
                synchronized(lock) {
                    if (extensionKey == key) extensionKey = null
                    val current = state
                    val active = current.trackKey == key &&
                        (current.phase == Phase.RUNNING || (current.phase == Phase.FAILED && current.preview))
                    if (active) {
                        if (failure == null) {
                            extensionFailures = 0
                            if (nextEndMs > previewEndMs + 250L) {
                                previewEndMs = nextEndMs
                                refresh = merged
                            } else {
                                coverageExhausted = true
                            }
                        } else {
                            extensionFailures++
                            if (failure is UnsupportedOperationException) coverageExhausted = true
                        }
                    }
                }
                if (refresh) main.post(onUpdate)
            }
        }, "8DStaffExtend").start()
    }

    /** 离开五线谱后允许重新检查插件或推理运行库是否已安装。 */
    fun onStaffHidden() {
        synchronized(lock) {
            if (!running && state.phase == Phase.UNAVAILABLE) state = State()
        }
    }
}
