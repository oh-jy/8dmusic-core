package j5i.spatial8d.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.j5i.spatial8d.NativePreprocess
import com.j5i.spatial8d.NativeSpatialExport
import com.j5i.spatial8d.NativeSpatialPlayer
import com.j5i.spatial8d.PcmWavRecorder
import j5i.spatial8d.core.PcmBuffer
import j5i.spatial8d.core.DualAudio
import j5i.spatial8d.core.DualVolumeBalancer
import j5i.spatial8d.core.DualSwapTimeline
import j5i.spatial8d.core.DualSwapFader
import j5i.spatial8d.core.SpacePreset
import j5i.spatial8d.core.TransformParams
import j5i.spatial8d.visual.PerfTrace
import j5i.spatial8d.ui.AppLanguage
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 原生 Android 播放链路，对应 UTS 的 platform/android-player.uts。
 * 后台线程做 HRTF/混响预渲染，音频线程读取内存 PCM 并写 AudioTrack，
 * 避免音频回调同时承担重 DSP 导致欠载、咔哒声和播放拖慢。
 */
class SpatialPlayer(context: Context) {
    // 播放 PCM 全部保存在内存；这里只清理旧版本遗留的临时文件。
    private val cacheDir by lazy {
        context.cacheDir.also { dir ->
            dir.listFiles { file -> file.name.startsWith("spatial-render-") && file.name.endsWith(".pcm") }
                ?.forEach { it.delete() }
        }
    }
    var preset = j5i.spatial8d.core.DEFAULT_SPACE_PRESET
        set(value) {
            if (field == value) return
            field = value
            scheduleParams()
        }
    var transform = TransformParams()
        set(value) {
            val next = value.copy(speed = value.speed.coerceIn(0.5, 2.0),
                semi = value.semi.coerceIn(-12.0, 12.0).roundToInt().toDouble(), denoise = value.denoiseLevel,
                clarity = value.clarityLevel)
            if (field == next) return
            val anchor = position
            field = next
            invalidate(anchor)
        }
    var reverse = false
        set(value) {
            if (field == value) return
            if (value && decoded?.isDiskBacked == true) {
                main.post { onReverseUnavailable?.invoke() }
                return
            }
            field = value
            // 切换方向以当前声像位置为锚点：正向向前播到曲尾，反向向曲首播到开头。
            val source = decoded
            val target = if (value) {
                if (playPos <= 0) source?.frames ?: 0 else playPos
            } else {
                if (source != null && playPos >= source.frames) 0 else playPos
            }
            invalidate(target.toDouble() / sampleRate)
        }
    var onEnd: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onReverseUnavailable: (() -> Unit)? = null
    var onSeekOutsideWindow: ((Double) -> Unit)? = null
    var onPcm: ((ByteArray, Int) -> Unit)? = null
    val outputSampleRate: Int get() = sampleRate
    var seekRestartSupported = false

    private val lock = Any()
    // AudioTrack 的写、flush、play 和 release 必须互斥，代际标记本身不能保护 native 调用。
    private val trackLock = Any()
    private val main = Handler(Looper.getMainLooper())
    // Service 构造期间尚未 attach，直接保存传入 Context，不能提前读 applicationContext。
    private val appContext = context
    private fun t(key: String) = AppLanguage.text(appContext, key)
    private val wakeLock by lazy {
        appContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spatial8d:AudioTrack").apply {
                setReferenceCounted(false)
            }
    }
    private var decoded: PcmBuffer? = null
    private var dualRight: PcmBuffer? = null
    private var stemRight: PcmBuffer? = null
    private var dualRightDuration = 0.0
    val isDual get() = dualRight != null
    val isStemMix get() = stemRight != null
    @Volatile private var stemInstrumentalGain = 1f
    @Volatile private var stemVocalGain = 0.65f
    @Volatile private var vocalBalance = 0.5f
    fun setStemMixGains(instrumental: Float, vocals: Float) {
        stemInstrumentalGain = instrumental.coerceIn(0f, 2f)
        stemVocalGain = vocals.coerceIn(0f, 2f)
    }
    val dualLeftDuration get() = decoded?.let { if (it.decodeDone) it.durationSec else maxOf(it.estimatedDurationSec, remoteDurationSec) } ?: 0.0
    val dualOtherDuration get() = dualRight?.let { if (it.decodeDone) it.durationSec else maxOf(it.estimatedDurationSec, dualRightDuration) } ?: 0.0
    @Volatile private var dualManualSwap = false
    @Volatile var dualRandomMinSeconds = 3
        set(value) { field = value.coerceAtLeast(1); updateDualTimeline() }
    @Volatile var dualRandomMaxSeconds = 0
        set(value) { field = value.coerceAtLeast(0); updateDualTimeline() }
    @Volatile private var dualSeed = 0x43f6a888L
    @Volatile private var dualTimeline = DualSwapTimeline(3, 0, 44100)
    @Volatile var dualSwapped = false
        private set
    var onDualSwapChanged: ((Boolean) -> Unit)? = null
    private fun updateDualTimeline() {
        dualTimeline = DualSwapTimeline(dualRandomMinSeconds, dualRandomMaxSeconds, sampleRate, dualSeed)
    }
    fun dualSwappedAt(seconds: Double): Boolean = dualManualSwap xor
        dualTimeline.swappedAt((seconds.coerceAtLeast(0.0) * sampleRate).toLong())
    fun snapshotDualSwap(): (Double) -> Boolean {
        val manual = dualManualSwap
        val timeline = dualTimeline
        val rate = sampleRate
        return { seconds -> manual xor timeline.swappedAt((seconds.coerceAtLeast(0.0) * rate).toLong()) }
    }
    fun swapDual() { dualManualSwap = !dualManualSwap; publishDualSwap(dualSwappedAt(position)) }
    private fun publishDualSwap(value: Boolean) {
        if (dualSwapped == value) return
        dualSwapped = value
        main.post { onDualSwapChanged?.invoke(value) }
    }

    fun setVocalBalance(instrumental: Float, vocals: Float) {
        val total = instrumental.coerceAtLeast(0f) + vocals.coerceAtLeast(0f)
        vocalBalance = if (total > 0f) vocals / total else 0.5f
    }

    private fun applyVocalBalance(buffer: ByteArray, count: Int) {
        val balance = vocalBalance
        if (balance in 0.49f..0.51f) return
        val instrumentalGain = 2f * (1f - balance)
        val vocalGain = 2f * balance
        var index = 0
        while (index < count) {
            val offset = index * 4
            val left = ((buffer[offset].toInt() and 255) or (buffer[offset + 1].toInt() shl 8)).toShort().toInt()
            val right = ((buffer[offset + 2].toInt() and 255) or (buffer[offset + 3].toInt() shl 8)).toShort().toInt()
            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f
            val outLeft = (mid * vocalGain + side * instrumentalGain).roundToInt().coerceIn(-32768, 32767)
            val outRight = (mid * vocalGain - side * instrumentalGain).roundToInt().coerceIn(-32768, 32767)
            buffer[offset] = outLeft.toByte(); buffer[offset + 1] = (outLeft shr 8).toByte()
            buffer[offset + 2] = outRight.toByte(); buffer[offset + 3] = (outRight shr 8).toByte()
            index++
        }
    }
    private var remoteDurationSec = 0.0
    @Volatile private var sampleRate = 44100
    private var track: AudioTrack? = null
    internal val audioSessionId: Int get() = track?.audioSessionId ?: -1
    @Volatile private var equalizerGains = IntArray(5)
    internal fun setEqualizerGains(gains: IntArray) {
        val next = gains.copyOf(5)
        if (next.contentEquals(equalizerGains)) return
        equalizerGains = next
        Log.i("8DEqualizer", "apply gains=${next.joinToString(",")}")
    }
    @Volatile private var cache: RenderCache? = null
    private var prepared = false
    private var paused = true
    private var playPos = 0
    // 已写入不等于已听到；进度、暂停和播完判定以 AudioTrack 播放头为准。
    private var headBase = 0
    private var headSpeed = 1.0
    private var headReverse = false
    private var pausedHead = 0
    @Volatile private var trackStarted = false
    @Volatile private var outputThread: Thread? = null
    private var playedOnce = false
    private var endMarkerArmed = false
    private var drainStartedAt = 0L
    private var recorder: PcmWavRecorder? = null
    // 每次 seek/切歌/缓存失效递增代号，旧线程和旧回调立即作废。
    @Volatile private var generation = 0
    private val cacheEpoch = AtomicLong()
    private val cacheStart = AtomicLong()
    private val params = Runnable { invalidate(position) }

    @SuppressLint("WakelockTimeout")
    private fun syncWakeLock() {
        // 播放期间持续持有；暂停、自然播完和停止均立即释放。
        if (prepared && !paused) {
            if (!wakeLock.isHeld) wakeLock.acquire()
        } else if (wakeLock.isHeld) wakeLock.release()
    }

    val duration get() = decoded?.let {
        if (it.decodeDone) it.durationSec else maxOf(it.estimatedDurationSec, remoteDurationSec)
    }?.let { left -> maxOf(left, listOfNotNull(dualRight, stemRight).maxOfOrNull {
        if (it.decodeDone) it.durationSec else maxOf(it.estimatedDurationSec, dualRightDuration)
    } ?: 0.0) } ?: 0.0
    val isPrepared get() = prepared
    val isPlaying get() = prepared && !paused
    val isDecodeDone get() = decoded?.decodeDone == true && (dualRight?.decodeDone != false) && (stemRight?.decodeDone != false)
    val hasCompleteExportPcm get() = decoded?.let { it.decodeDone && it.retainedStartFrame() == 0 } == true
    val position: Double
        get() {
            if (!paused && trackStarted) {
                val heard = sourceHead(track?.playbackHeadPosition ?: 0).toDouble() / sampleRate
                // 切歌/换轨的瞬时旧播放头不能把时间钳到新曲末尾。
                if (heard >= 0.0 && heard <= duration + 0.2) return heard
            }
            return ((if (paused) pausedHead else playPos).toDouble() / sampleRate).coerceIn(0.0, duration)
        }

    fun prepare(source: PcmBuffer, knownDurationSec: Double = 0.0) {
        stop()
        // 切歌保持同一个 AudioTrack，避免 PCM 尚未到达时 mixer 停轨/起轨爆音。
        if (track != null && sampleRate != source.sampleRate) releaseTrack()
        decoded = source
        remoteDurationSec = knownDurationSec.coerceAtLeast(0.0)
        sampleRate = source.sampleRate
        playPos = if (reverse) source.frames else source.retainedStartFrame()
        cacheStart.set(playPos.toLong())
        headBase = playPos
        pausedHead = playPos
        trackStarted = false
        endMarkerArmed = false
        drainStartedAt = 0L
        prepared = true
        playedOnce = false
        syncWakeLock()
    }

    fun prepareDual(left: PcmBuffer, right: PcmBuffer, leftDurationSec: Double = 0.0, rightDurationSec: Double = 0.0,
        preserveSwap: Boolean = false) {
        prepare(left, leftDurationSec)
        reverse = false
        dualRight = right
        dualRightDuration = rightDurationSec.coerceAtLeast(0.0)
        playPos = maxOf(left.retainedStartFrame(), (right.retainedStartFrame().toLong() * sampleRate / right.sampleRate).toInt())
        pausedHead = playPos
        headBase = playPos
        cacheStart.set(playPos.toLong())
        if (!preserveSwap) {
            dualManualSwap = false
            dualSeed = java.util.concurrent.ThreadLocalRandom.current().nextLong()
        }
        updateDualTimeline()
        publishDualSwap(dualSwappedAt(playPos.toDouble() / sampleRate))
    }

    fun prepareStemMix(instrumental: PcmBuffer, vocals: PcmBuffer, instrumentalDurationSec: Double = 0.0,
        vocalDurationSec: Double = 0.0) {
        prepare(instrumental, instrumentalDurationSec)
        reverse = false
        stemRight = vocals
        dualRight = null
        playPos = maxOf(instrumental.retainedStartFrame(),
            (vocals.retainedStartFrame().toLong() * sampleRate / vocals.sampleRate).toInt())
        pausedHead = playPos
        headBase = playPos
        cacheStart.set(playPos.toLong())
    }

    fun play(): Boolean = synchronized(lock) {
        if (!prepared || !paused) return@synchronized prepared
        val source = decoded ?: return@synchronized false
        if (isDecodeDone && (if (reverse) playPos <= 0 else playPos >= (duration * sampleRate).toInt())) {
            playPos = if (reverse) source.frames else source.retainedStartFrame()
            headBase = playPos
        }
        try {
            paused = false
            playedOnce = true
            if (track == null) synchronized(trackLock) { buildTrack() }
            synchronized(trackLock) { applyPlaybackParams() }
            if (trackStarted) synchronized(trackLock) { track?.play() }
            startWorkers()
            syncWakeLock()
            true
        } catch (e: Exception) {
            paused = true
            syncWakeLock()
            report("${t("audio.play.failed")}: ${e.message}")
            false
        }
    }

    fun pause() = synchronized(lock) {
        if (paused) return@synchronized
        val heard = if (trackStarted) synchronized(trackLock) {
            // 先取硬件播放头再 pause；pause 后部分 ROM 会立即把 head 清零。
            sourceHead(track?.playbackHeadPosition ?: 0)
        } else playPos
        if (heard > 0 || playPos <= 0) pausedHead = heard
        paused = true
        try { synchronized(trackLock) { track?.pause() } } catch (_: Exception) {}
        endMarkerArmed = false
        drainStartedAt = 0L
        syncWakeLock()
    }

    fun toggle() = if (paused) play() else pause().let { true }
    fun seek(seconds: Double, userInitiated: Boolean = false) {
        val source = decoded ?: return
        val targetFrame = (seconds.coerceIn(0.0, duration) * sampleRate).toInt()
        val right = if (stemRight == null) dualRight else null
        val rightTarget = right?.let { (seconds * it.sampleRate).toInt() }
        val outsideWindow = seekRestartSupported &&
            (targetFrame < source.retainedStartFrame() || targetFrame > source.frames && !source.decodeDone ||
                source.isDiskBacked && !source.isCompleteFile && targetFrame < position * sampleRate ||
                right != null && rightTarget != null && (rightTarget < right.retainedStartFrame() ||
                    rightTarget > right.frames && !right.decodeDone || right.isDiskBacked && seconds < position))
        if (outsideWindow) {
            onSeekOutsideWindow?.invoke(targetFrame.toDouble() / sampleRate)
            return
        }
        invalidate(seconds, userInitiated)
    }
    fun replay(forcePlay: Boolean = false): Boolean {
        // 自然播完会先清 playedOnce；自动续播必须显式要求重新起播。
        val resume = playedOnce || forcePlay
        val source = decoded ?: return false
        if (source.retainedStartFrame() > 0 && seekRestartSupported) {
            onSeekOutsideWindow?.invoke(0.0)
            return true
        }
        invalidate(0.0)
        return if (resume) play() else true
    }

    fun stop() {
        main.removeCallbacks(params)
        synchronized(lock) {
            generation++
            cacheEpoch.incrementAndGet()
            prepared = false
            paused = true
            playedOnce = false
            closeCache()
            synchronized(trackLock) {
                track?.let {
                    try { it.pause(); it.flush(); it.setVolume(1f) } catch (_: Exception) {}
                }
            }
            trackStarted = false
            endMarkerArmed = false
            drainStartedAt = 0L
            decoded?.close()
            decoded = null
            dualRight?.close()
            dualRight = null
            stemRight?.close()
            stemRight = null
            dualRightDuration = 0.0
            playPos = 0
            headBase = 0
            pausedHead = 0
            syncWakeLock()
        }
    }

    /** 服务真正销毁时才释放输出轨道；普通切歌和 stop 保持轨道复用。 */
    fun close() {
        stop()
        releaseTrack()
    }

    private fun scheduleParams() {
        // 合并连续滑块事件，避免每个像素都重建 JNI 渲染器和缓存。
        main.removeCallbacks(params)
        main.postDelayed(params, 48)
    }

    private fun invalidate(seconds: Double, restartTrack: Boolean = false) {
        main.removeCallbacks(params)
        synchronized(lock) {
            if (!prepared) return
            val resume = !paused
            // 流式解码尚未到达目标时保留 seek 位置，等待 PCM 到位而不是跳回开头。
            playPos = (seconds.coerceIn(0.0, duration) * sampleRate).toInt().coerceAtLeast(0)
            pausedHead = playPos
            headBase = playPos
            cacheStart.set(playPos.toLong())
            cacheEpoch.incrementAndGet()
            val own = ++generation
            closeCache()
            if (resume && restartTrack) {
                // OPPO 的 seek flush 后需要一次真实的暂停/恢复切换；只建轨道并立即 play 不够。
                // 短延迟可取消，连续 seek 只恢复最后一代，也不会覆盖随后发生的手动暂停。
                paused = true
                syncWakeLock()
                releaseTrack()
                buildTrack()
                main.postDelayed({
                    synchronized(lock) {
                        if (own == generation && prepared && paused) play()
                    }
                }, SEEK_RESUME_DELAY_MS)
            } else synchronized(trackLock) { track?.let {
                try {
                    // flush 清掉旧参数/旧位置的缓冲，否则切换后还会残留旧声音。
                    it.pause(); it.flush()
                    // 新缓存达到 START_FRAMES 后由输出线程统一起播，避免空轨欠载。
                    trackStarted = false
                    endMarkerArmed = false
                    drainStartedAt = 0L
                } catch (_: Exception) {}
            } }
            if (resume && !restartTrack) startWorkers()
        }
    }

    private fun buildTrack() {
        try { track?.setVolume(1f) } catch (_: Exception) {}
        val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0) { t("audio.track.rate").format(sampleRate) }
        track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(min * 2, OUTPUT_CHUNK * 16))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        check(track?.state == AudioTrack.STATE_INITIALIZED) { t("audio.track.init") }
        trackStarted = false
        endMarkerArmed = false
        drainStartedAt = 0L
        synchronized(trackLock) { applyPlaybackParams() }
    }

    private fun applyPlaybackParams() {
        // 某些机型在暂停状态设置 PlaybackParams 会意外起播，恢复时再统一应用。
        if (paused || !trackStarted) return
        try { track?.playbackParams = PlaybackParams().setSpeed(1f).setPitch(1f) }
        catch (e: Exception) { report("${t("audio.params.failed")}: ${e.message}") }
    }

    private fun startWorkers() = synchronized(lock) {
        if (!prepared || paused || outputThread?.isAlive == true) return
        // 旧线程退出后只接管最新代，不能让两个线程同时写一个 AudioTrack。
        val own = generation
        // 同代暂停恢复复用缓存和混响状态；seek/切参已先关闭缓存，仍会新建渲染器。
        outputThread = Thread({ renderLoop(own, cache != null) }, "spatial-output").also { it.start() }
    }

    private fun renderLoop(own: Int, resumeCache: Boolean) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            val output = ByteArray(OUTPUT_CHUNK * 4)
            val swapFader = DualSwapFader(sampleRate, fadeMillis = 40)
            val softwareEqualizer = SoftwareEqualizer()
            while (own == generation && prepared) {
                if (paused) { Thread.sleep(12); continue }
                if (reverse && decoded?.isDiskBacked == true) {
                    disableDiskBackedReverse()
                    Thread.sleep(16)
                    continue
                }
                // 倒放必须知道真实曲尾，流式解码阶段不能拿当前水位当最后一帧。
                if (reverse && decoded?.decodeDone != true) { Thread.sleep(30); continue }
                val epoch = cacheEpoch.get()
                if (cache?.epoch != epoch && !resumeCache) {
                    closeCache()
                    cache = createCache(own, epoch) ?: run { Thread.sleep(6); continue }
                    val created = cache ?: continue
                    Thread({ prerollLoop(own, created) }, "spatial-preroll").start()
                    // 切换缓存只换数据源，不清空本代已经写入轨道的播放头。
                }
                val current = cache ?: break
                val audio = track ?: break
                if (own == generation && track === audio && !paused && trackStarted && audioIsStopped()) {
                    // 缓存切换可能让 ROM 把轨道留在 STOPPED，write 不写错但也不出声。
                    recoverStoppedTrack(own, audio, current)
                }
                val produced = current.produced.get()
                if (produced <= current.consumed) {
                    if (current.done.get() && drainAndFinish(own, current)) break
                    PerfTrace.bump("local.underrun")
                    Thread.sleep(4)
                    continue
                }
                val count = min(OUTPUT_CHUNK, produced - current.consumed)
                if (!current.read(output, count * 4)) { Thread.sleep(4); continue }
                val stem = stemRight
                val right = if (stem == null) dualRight else null
                if (stem != null) {
                    val source = decoded ?: break
                    val instrumentalGain = stemInstrumentalGain
                    val vocalGain = stemVocalGain
                    val firstFrame = current.startFrame + current.consumed
                    fun sample(bytes: ByteArray?, channel: Int): Int {
                        if (bytes == null || bytes.size < (channel + 1) * 2) return 0
                        val offset = channel * 2
                        return ((bytes[offset].toInt() and 255) or (bytes[offset + 1].toInt() shl 8)).toShort().toInt()
                    }
                    fun stereo(bytes: ByteArray?, channels: Int): Pair<Int, Int> {
                        val first = sample(bytes, 0)
                        return if (channels <= 1) first to first else first to sample(bytes, 1)
                    }
                    var index = 0
                    while (index < count) {
                        val frame = firstFrame + index
                        val instrumentalFrame = (frame.toLong() * source.sampleRate / sampleRate).toInt()
                        val vocalFrame = (frame.toLong() * stem.sampleRate / sampleRate).toInt()
                        val instrumental = if (instrumentalFrame < source.frames) source.copyFrames(instrumentalFrame, 1) else null
                        val vocal = if (vocalFrame < stem.frames) stem.copyFrames(vocalFrame, 1) else null
                        val instrumentalStereo = stereo(instrumental, source.channels)
                        val vocalStereo = stereo(vocal, stem.channels)
                        val left = ((instrumentalStereo.first * instrumentalGain +
                            vocalStereo.first * vocalGain) / 2f).roundToInt().coerceIn(-32768, 32767)
                        val rightSample = ((instrumentalStereo.second * instrumentalGain +
                            vocalStereo.second * vocalGain) / 2f).roundToInt().coerceIn(-32768, 32767)
                        val offset = index * 4
                        output[offset] = left.toByte(); output[offset + 1] = (left shr 8).toByte()
                        output[offset + 2] = rightSample.toByte(); output[offset + 3] = (rightSample shr 8).toByte()
                        index++
                    }
                }
                if (right != null) {
                    val firstFrame = current.startFrame + current.consumed
                    val left = decoded ?: break
                    val leftEnd = if (left.decodeDone) left.frames else Int.MAX_VALUE
                    val rightEnd = if (right.decodeDone) (right.frames.toLong() * sampleRate / right.sampleRate).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else Int.MAX_VALUE
                    val timeline = dualTimeline
                    val manual = dualManualSwap
                    DualAudio.swap(output, firstFrame, count, min(leftEnd, rightEnd), swapFader) { frame ->
                        manual xor timeline.swappedAt(frame.toLong())
                    }
                    publishDualSwap(manual xor timeline.swappedAt(firstFrame.toLong()))
                }
                if (stem == null && right == null && !reverse) applyVocalBalance(output, count)
                val gains = equalizerGains
                softwareEqualizer.process(output, count, sampleRate, gains)
                var written = 0
                while (written < count * 4 && own == generation && prepared) {
                    if (paused) { Thread.sleep(12); continue }
                    val n = synchronized(trackLock) {
                        if (own != generation || track !== audio || paused) -1
                        else audio.write(output, written, count * 4 - written)
                    }
                    if (n < 0 && (own != generation || track !== audio)) break
                    if (n < 0 && paused) continue
                    if (n < 0) error(t("audio.track.write").format(n))
                    written += n
                    if (n == 0) Thread.sleep(4)
                }
                if (own != generation || !prepared) continue
                PerfTrace.interval("local.pcmGap")
                PerfTrace.timed("local.onPcmNs") { onPcm?.invoke(output, count * 4) }
                // 在最终 8D PCM 写出后 tee 一份，录音与耳机听到的效果完全一致。
                recorder?.write(output, 0, count * 4)
                current.consumed += count
                current.signalSpace()
                playPos = current.sourceFrame(current.consumed)
                // 只能回收硬件播放头之前的 PCM；已写入但尚未听到的预滚仍可能用于轨道恢复。
                if (!reverse) decoded?.releaseBefore(lastHeardFrame())
                if (!reverse && right != null) right.releaseBefore((lastHeardFrame().toLong() * right.sampleRate / sampleRate).toInt())
                // 先写入短预滚再 play，兼顾起播延迟和 AudioTrack 不欠载。
                if (!trackStarted && current.consumed >= min(START_FRAMES, current.produced.get())) {
                    // AudioTrack 从首次 play 才计数；此前预写帧已经进入轨道，不能漏算播放头。
                    // 预写帧仍包含在 playbackHeadPosition 中，不能重复计入。
                    headBase = current.startFrame
                    headSpeed = current.speed
                    headReverse = current.reversed
                    trackStarted = true
                    applyPlaybackParams()
                    synchronized(trackLock) {
                        if (own == generation && track === audio && !paused) audio.play()
                    }
                }
                if (current.done.get() && current.consumed >= current.produced.get() && drainAndFinish(own, current)) break
            }
        } catch (e: Exception) {
            if (own == generation) {
                generation++
                report("${t("audio.render.failed")}: ${e.message}")
            }
        } finally {
            // 旧线程退出时不能清掉已经启动的新一代输出线程。
            val restart = synchronized(lock) {
                if (outputThread === Thread.currentThread()) outputThread = null
                shouldRestartOutput(own, generation, prepared, paused, outputThread?.isAlive == true)
            }
            // 连续切参时旧线程可能活着挡住 startWorkers；退出后必须接管最新代际。
            if (restart) startWorkers()
        }
    }

    private fun recoverStoppedTrack(own: Int, audio: AudioTrack, current: RenderCache) {
        // STOPPED 后 playbackHeadPosition 已清零；先回到真实已听位置，再重建缓存。
        // 已写但未听到的 PCM 必须丢弃，不能把写入进度冒充听到位置。
        synchronized(lock) {
            if (own != generation || track !== audio || paused) return
            val heard = synchronized(trackLock) { sourceHead(audio.playbackHeadPosition) }
                .coerceIn(0, (duration * sampleRate).toInt())
            generation++
            cacheEpoch.incrementAndGet()
            playPos = heard
            pausedHead = heard
            headBase = heard
            cacheStart.set(heard.toLong())
            closeCache()
            synchronized(trackLock) {
                if (track !== audio) return
                try { audio.pause(); audio.flush() } catch (_: Exception) {}
            }
            trackStarted = false
            endMarkerArmed = false
            drainStartedAt = 0L
            startWorkers()
        }
    }

    private fun createCache(own: Int, epoch: Long): RenderCache? {
        val source = decoded ?: return null
        val start = cacheStart.get().toInt().coerceIn(0,
            if (isDual || isStemMix) (duration * sampleRate).toInt() else source.frames)
        if (isDual || isStemMix) {
            return RenderCache(epoch, start, 0L)
        }
        if ((!reverse && start >= source.frames || reverse && start <= 0) && !source.decodeDone) return null
        val p = preset
        val native = NativeSpatialPlayer.create(sampleRate.toDouble(), p.raw, p.period, p.elev,
            p.depth, p.phase, p.direction, p.width, p.room, p.rt60, p.wet, transform.denoiseLevel, transform.clarityLevel, p.trajectory, p.sourceDistance)
        if (native == 0L) return null
        return RenderCache(epoch, start, native, speed = transform.speed, reversed = reverse,
            pitch = transform)
    }

    private fun prerollLoop(own: Int, current: RenderCache) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val dualBalancer = DualVolumeBalancer(sampleRate)
        var pitchHandle = 0L
        var inputFrames = 0
        try {
            if (current.native != 0L) pitchHandle = NativePreprocess.create(sampleRate,
                current.pitch.speed, current.pitch.semi, current.pitch.tape)
            while (own == generation && cache === current && !current.done.get()) {
                val source = decoded ?: break
                val start = current.startFrame + if (current.reversed) -inputFrames else inputFrames
                val stem = stemRight
                val right = if (stem == null) dualRight else null
                if (stem != null) {
                    val end = maxOf(source.frames.toLong() * sampleRate / source.sampleRate,
                        stem.frames.toLong() * sampleRate / stem.sampleRate).toInt()
                    if (start >= end) {
                        if (source.decodeDone && stem.decodeDone) current.finish() else Thread.sleep(8)
                        continue
                    }
                    val count = min(CHUNK, end - start)
                    if (!current.writeSilenceAwait(count * 4) { own == generation && cache === current }) break
                    if (own != generation || cache !== current) break
                    inputFrames += count
                    val lead = current.produced.get() - current.consumed
                    if (lead > sampleRate * PREROLL_SECONDS) Thread.sleep((count * 800L / sampleRate).coerceIn(8, 250))
                    continue
                }
                if (right != null) {
                    val end = maxOf(source.frames.toLong() * sampleRate / source.sampleRate,
                        right.frames.toLong() * sampleRate / right.sampleRate).toInt()
                    if (start >= end) {
                        if (source.decodeDone && right.decodeDone) current.finish() else Thread.sleep(8)
                        continue
                    }
                    val count = min(CHUNK, end - start)
                    val rendered = DualAudio.render(source, right, sampleRate, start, count)
                    if (rendered == null) { Thread.sleep(8); continue }
                    val leftEnd = if (source.decodeDone) (source.frames.toLong() * sampleRate / source.sampleRate).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else Int.MAX_VALUE
                    val rightEnd = if (right.decodeDone) (right.frames.toLong() * sampleRate / right.sampleRate).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else Int.MAX_VALUE
                    dualBalancer.process(rendered, start, count, min(leftEnd, rightEnd))
                    if (!current.writeAwait(rendered) { own == generation && cache === current }) break
                    if (own != generation || cache !== current) break
                    inputFrames += count
                    val lead = current.produced.get() - current.consumed
                    if (lead > sampleRate * PREROLL_SECONDS) Thread.sleep((count * 800L / sampleRate).coerceIn(8, 250))
                    continue
                }
                if ((!current.reversed && start >= source.frames) || (current.reversed && start <= 0)) {
                    if (source.decodeDone) {
                        val tail = NativePreprocess.process(pitchHandle, ByteArray(0), 4, 2, false, 0, true)
                        if (tail.isNotEmpty()) {
                            val rendered = current.render { NativeSpatialPlayer.render(current.native, tail,
                                4, 2, false, 0, tail.size / 4, false, source.frames.toLong(),
                                (current.startFrame / current.speed).toLong(), current.produced.get()) }
                            if (!current.writeAwait(rendered) { own == generation && cache === current }) break
                        }
                        current.finish()
                    } else Thread.sleep(8)
                    continue
                }
                val count = min(CHUNK, if (current.reversed) start else source.frames - start)
                val input = source.copyFrames(if (current.reversed) start - count else start, count)
                if (input == null) {
                    // 固定窗口不保留旧 PCM；本地歌曲由 Service 从目标时间重新建解码器。
                    onSeekOutsideWindow?.invoke(current.startFrame.toDouble() / sampleRate)
                    pause()
                    current.finish()
                    break
                }
                if (current.reversed) {
                    val stride = source.bytesPerFrame
                    for (frame in 0 until count / 2) for (byte in 0 until stride) {
                        val left = frame * stride + byte
                        val right = (count - 1 - frame) * stride + byte
                        val saved = input[left]; input[left] = input[right]; input[right] = saved
                    }
                }
                val shifted = NativePreprocess.process(pitchHandle, input, source.bytesPerFrame,
                    source.channels, source.floatingPoint, count, false)
                inputFrames += count
                if (shifted.isEmpty()) continue
                val rendered = current.render {
                    NativeSpatialPlayer.render(current.native, shifted,
                        4, 2, false, 0, shifted.size / 4, false,
                        source.frames.toLong(), (current.startFrame / current.speed).toLong(), current.produced.get())
                }
                if (!current.writeAwait(rendered) { own == generation && cache === current }) break
                val lead = current.produced.get() - current.consumed
                // 保持约 8 秒预滚；环形缓存写满后由背压暂停渲染。
                if (lead > sampleRate * PREROLL_SECONDS) Thread.sleep((count * 800L / sampleRate).coerceIn(8, 250))
            }
        } catch (e: Exception) {
            if (own == generation) report("${t("audio.render.background_failed")}: ${e.message}")
        } finally {
            if (pitchHandle != 0L) NativePreprocess.release(pitchHandle)
            current.writerFinished()
        }
    }

    private fun drainAndFinish(own: Int, current: RenderCache): Boolean {
        val source = decoded ?: return false
        val stem = stemRight
        val right = if (stem == null) dualRight else null
        if (!source.decodeDone || right?.decodeDone == false || stem?.decodeDone == false) return false
        if (!current.done.get() || current.consumed < current.produced.get()) return false
        if (own != generation) return true
        if (!trackStarted) return false
        val marker = current.produced.get()
        if (marker <= 0) return false
        val audio = track ?: return false
        if (endMarkerArmed) {
            // 部分 ROM 在标记设置前已越过曲尾时不再回调，输出线程必须补检一次。
            if (hasReachedEndMarker(trackStarted, marker, audio.playbackHeadPosition)) {
                Log.i("8DEnd", "head reached end marker, completing generation=$own")
                finishTrack(own)
                return true
            }
            // 播放头与 marker 同时失效时不能永久卡住；只在所有 PCM 已写出后按真实时间兜底。
            if (drainStartedAt > 0 && endDrainTimedOut(SystemClock.elapsedRealtime() - drainStartedAt,
                marker * 1000L / sampleRate, 1.0)) {
                Log.i("8DEnd", "drain timeout, completing generation=$own")
                finishTrack(own)
                return true
            }
            return false
        }
        // 系统通知负责正常曲尾，播放头补检只处理同一曲尾的丢失回调。
        endMarkerArmed = true
        audio.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack) {
                Log.i("8DEnd", "marker reached generation=$own")
                finishTrack(own)
            }
            override fun onPeriodicNotification(track: AudioTrack) = Unit
        }, main)
        audio.notificationMarkerPosition = marker
        drainStartedAt = SystemClock.elapsedRealtime()
        if (hasReachedEndMarker(trackStarted, marker, audio.playbackHeadPosition)) {
            finishTrack(own)
            return true
        }
        return false
    }

    private fun disableDiskBackedReverse() {
        if (!reverse || decoded?.isDiskBacked != true) return
        reverse = false
        main.post { onReverseUnavailable?.invoke() }
    }

    private fun finishTrack(own: Int) {
        if (own != generation || !prepared || paused) return
        paused = true
        playedOnce = false
        endMarkerArmed = false
        drainStartedAt = 0L
        syncWakeLock()
        main.post { if (own == generation) onEnd?.invoke() }
    }

    private fun sourceHead(outputFrames: Int) = (headBase +
        (outputFrames * headSpeed).roundToInt() * (if (headReverse) -1 else 1)).coerceAtLeast(0)

    private fun lastHeardFrame() = if (trackStarted) synchronized(trackLock) {
        sourceHead(track?.playbackHeadPosition ?: 0)
    } else playPos

    private fun audioIsStopped() = track?.playState == AudioTrack.PLAYSTATE_STOPPED

    private fun closeCache() {
        val old = cache ?: return
        cache = null
        // 释放旧代内存；native 仍由当前渲染块结束后安全回收。
        old.discardWhenIdle()
    }

    private fun releaseTrack() {
        synchronized(trackLock) {
            val old = track ?: return
            track = null
            // 直接销毁仍在发声的轨道会把波形硬截断。先用短斜坡落到静音再停轨。
            if (trackStarted && old.playState == AudioTrack.PLAYSTATE_PLAYING) {
                try {
                    repeat(8) { step ->
                        old.setVolume(1f - (step + 1) / 8f)
                        Thread.sleep(2)
                    }
                } catch (_: Exception) {}
            }
            try { old.pause(); old.flush(); old.stop() } catch (_: Exception) {}
            old.release()
            trackStarted = false
            endMarkerArmed = false
            drainStartedAt = 0L
        }
    }

    private fun report(message: String) = main.post { onError?.invoke(message) }

    fun startRecording(path: String): Boolean {
        if (!isPlaying || recorder?.isRecording == true) return false
        val writer = PcmWavRecorder()
        if (!writer.start(path, sampleRate, 2, 16)) return false
        recorder = writer
        return true
    }

    fun stopRecording() {
        val writer = recorder
        recorder = null
        writer?.stop()
    }

    fun export(stream: OutputStream, mp3: Boolean = false, wavPath: String? = null,
        mp3Path: String? = null, mp3Metadata: ((String) -> Unit)? = null,
        onProgress: (Int) -> Unit, onDone: (Boolean, String) -> Unit, sourceOverride: PcmBuffer? = null,
        traceId: String = java.util.UUID.randomUUID().toString().take(8)) {
        val source = sourceOverride ?: decoded
        if (source == null) {
            Log.e("8DExport", "task=$traceId event=source.failed reason=no_pcm")
            stream.close(); onDone(false, t("audio.export.no_audio")); return
        }
        val right = dualRight
        if (right != null && sourceOverride == null) {
            exportDual(source, right, stream, mp3, mp3Path, mp3Metadata, onProgress, onDone, traceId)
            return
        }
        // 立即回报失败并关闭 SAF 输出流，避免界面只留下一个空文档。
        fun fail(message: String) {
            try { stream.close() } catch (_: Exception) {}
            main.post { onDone(false, message) }
        }
        // 参数和 PCM 在任务启动时快照，导出与用户后续切参、播放互不影响。
        val p = preset
        val tr = transform
        val rev = reverse
        val sr = sampleRate
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val taskStarted = SystemClock.elapsedRealtime()
            var stage = "wait_pcm"
            var temp: File? = null
            try {
                val decodeStarted = SystemClock.elapsedRealtime()
                while (!source.decodeDone) {
                    if (sourceOverride == null && decoded !== source) {
                        fail(t("audio.export.changed"))
                        return@Thread
                    }
                    if (SystemClock.elapsedRealtime() - decodeStarted > 10 * 60_000L) {
                        fail(t("audio.export.timeout"))
                        return@Thread
                    }
                    // QQ 等在线音频先起播、后解码；必须等完整 PCM，不能导出当前水位。
                    Thread.sleep(200)
                }
                if (source.frames <= 0) {
                    fail(t("audio.export.incomplete"))
                    return@Thread
                }
                Log.i("8DExport", "task=$traceId event=pcm.ready waitMs=${SystemClock.elapsedRealtime() - decodeStarted} " +
                    "frames=${source.frames} sampleRate=${source.sampleRate} channels=${source.channels} independent=${sourceOverride != null}")
                onProgress(45)
                stage = "pcm_copy"
                val copyStarted = SystemClock.elapsedRealtime()
                var pcm = source.toByteArray()
                var bpf = source.bytesPerFrame
                var channels = source.channels
                var floating = source.floatingPoint
                var frames = source.frames
                Log.i("8DExport", "task=$traceId event=pcm.copy.done elapsedMs=${SystemClock.elapsedRealtime() - copyStarted} bytes=${pcm.size}")
                Log.i("8DExport", "task=$traceId event=render.start speed=${tr.speed} semi=${tr.semi} tape=${tr.tape} " +
                    "sourceFrames=$frames sourceBytes=${pcm.size} bpf=$bpf channels=$channels sr=$sr")
                if (tr.active) {
                    stage = "audio_transform"
                    val transformStarted = SystemClock.elapsedRealtime()
                    pcm = NativePreprocess.run(pcm, bpf, channels, floating, frames.toLong(), sr, tr.speed, tr.semi, tr.tape)
                    bpf = 4; channels = 2; floating = false; frames = pcm.size / 4
                    Log.i("8DExport", "task=$traceId event=transform.done elapsedMs=${SystemClock.elapsedRealtime() - transformStarted} frames=$frames bytes=${pcm.size}")
                }
                onProgress(65)
                temp = File.createTempFile("8d-render-", ".wav", cacheDir)
                stage = "spatial_render"
                val renderStarted = SystemClock.elapsedRealtime()
                Log.i("8DExport", "task=$traceId event=spatial.start workers=up_to_4 frames=$frames")
                NativeSpatialExport.render(pcm, bpf, channels, floating, frames.toLong(), sr.toDouble(), rev,
                    p.raw, p.period, p.elev, p.depth, p.phase, p.direction, p.width, p.room,
                    p.rt60, p.wet, tr.denoiseLevel, tr.clarityLevel, p.trajectory, p.sourceDistance, temp.absolutePath)
                // 仅检查 RIFF 不够：44 字节空 WAV 也曾被当成导出成功。
                if (!temp.isFile || temp.length() <= 44L || temp.length() < frames * 4L + 44L) {
                    error(t("audio.export.render_incomplete"))
                }
                Log.i("8DExport", "task=$traceId event=spatial.done elapsedMs=${SystemClock.elapsedRealtime() - renderStarted} renderedFrames=$frames wavBytes=${temp.length()}")
                onProgress(80)
                if (mp3) {
                    val target = mp3Path ?: error(t("audio.export.mp3_path"))
                    stage = "mp3_encode"
                    val encodeStarted = SystemClock.elapsedRealtime()
                    Log.i("8DExport", "task=$traceId event=mp3.start")
                    com.j5i.spatial8d.Mp3Export.nativeEncode(temp.absolutePath, target)
                    if (!File(target).isFile || File(target).length() <= 1024L) error(t("audio.export.mp3_invalid"))
                    onProgress(90)
                    Log.i("8DExport", "task=$traceId event=mp3.encoded elapsedMs=${SystemClock.elapsedRealtime() - encodeStarted} bytes=${File(target).length()}")
                    stage = "metadata"
                    val metadataStarted = SystemClock.elapsedRealtime()
                    mp3Metadata?.invoke(target)
                    onProgress(94)
                    Log.i("8DExport", "task=$traceId event=metadata.done elapsedMs=${SystemClock.elapsedRealtime() - metadataStarted}")
                    stage = "save"
                    val saveStarted = SystemClock.elapsedRealtime()
                    File(target).inputStream().use { it.copyTo(stream) }
                    onProgress(98)
                    Log.i("8DExport", "task=$traceId event=save.done elapsedMs=${SystemClock.elapsedRealtime() - saveStarted} bytes=${File(target).length()}")
                } else {
                    stage = "save"
                    val saveStarted = SystemClock.elapsedRealtime()
                    temp.inputStream().use { it.copyTo(stream) }
                    onProgress(98)
                    Log.i("8DExport", "task=$traceId event=save.done elapsedMs=${SystemClock.elapsedRealtime() - saveStarted} bytes=${temp.length()}")
                }
                stream.use { it.flush() }
                Log.i("8DExport", "task=$traceId event=complete totalMs=${SystemClock.elapsedRealtime() - taskStarted} format=${if (mp3) "mp3" else "wav"}")
                main.post { onDone(true, t("export.complete.format").format(if (mp3) "MP3" else "WAV")) }
            } catch (e: Exception) {
                try { stream.close() } catch (_: Exception) {}
                Log.e("8DExport", "task=$traceId event=failed stage=$stage totalMs=${SystemClock.elapsedRealtime() - taskStarted} error=${e.javaClass.simpleName}", e)
                main.post { onDone(false, "${t("export.failed")}: ${e.message}") }
            } finally { temp?.delete(); sourceOverride?.close() }
        }.start()
    }

    private fun exportDual(left: PcmBuffer, right: PcmBuffer, stream: OutputStream, mp3: Boolean,
        mp3Path: String?, mp3Metadata: ((String) -> Unit)?, onProgress: (Int) -> Unit, onDone: (Boolean, String) -> Unit,
        traceId: String) {
        val rate = sampleRate
        val swap = snapshotDualSwap()
        val swapFader = DualSwapFader(rate, fadeMillis = 40)
        val dualBalancer = DualVolumeBalancer(rate)
        Thread {
            val taskStarted = SystemClock.elapsedRealtime()
            var temp: File? = null
            try {
                Log.i("8DExport", "task=$traceId event=dual.start leftFrames=${left.frames} rightFrames=${right.frames}")
                temp = File.createTempFile("8d-dual-", ".wav", cacheDir)
                var frame = 0
                val started = SystemClock.elapsedRealtime()
                java.io.RandomAccessFile(temp, "rw").use { output ->
                    output.write(ByteArray(44))
                    while (true) {
                        if (decoded !== left || dualRight !== right) error(t("audio.export.changed"))
                        if (left.retainedStartFrame() > 0 || right.retainedStartFrame() > 0)
                            error("双曲缓冲已回收，请重新加载后导出")
                        val available = maxOf(left.frames.toLong() * rate / left.sampleRate,
                            right.frames.toLong() * rate / right.sampleRate).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        if (left.decodeDone && right.decodeDone && frame >= available) break
                        if (SystemClock.elapsedRealtime() - started > 10 * 60_000L) error(t("audio.export.timeout"))
                        val count = min(CHUNK, available - frame)
                        if (count <= 0) { Thread.sleep(50); continue }
                        val pcm = DualAudio.render(left, right, rate, frame, count)
                        if (pcm == null) { Thread.sleep(50); continue }
                        val leftEnd = if (left.decodeDone) (left.frames.toLong() * rate / left.sampleRate).toInt() else Int.MAX_VALUE
                        val rightEnd = if (right.decodeDone) (right.frames.toLong() * rate / right.sampleRate).toInt() else Int.MAX_VALUE
                        dualBalancer.process(pcm, frame, count, min(leftEnd, rightEnd))
                        DualAudio.swap(pcm, frame, count, min(leftEnd, rightEnd), swapFader) { swap(it.toDouble() / rate) }
                        output.write(pcm)
                        frame += count
                        val expected = (maxOf(left.estimatedDurationSec, right.estimatedDurationSec) * rate).toInt()
                        onProgress((frame.toLong() * 90 / expected.coerceAtLeast(1)).toInt().coerceIn(0, 90))
                    }
                    check(frame > 0) { t("audio.export.incomplete") }
                    output.seek(0)
                    val header = java.nio.ByteBuffer.allocate(44)
                    j5i.spatial8d.core.writeWavHeader(header, frame, rate)
                    output.write(header.array())
                }
                if (mp3) {
                    val target = mp3Path ?: error(t("audio.export.mp3_path"))
                    val encodeStarted = SystemClock.elapsedRealtime()
                    Log.i("8DExport", "task=$traceId event=dual.mp3.start")
                    com.j5i.spatial8d.Mp3Export.nativeEncode(temp.absolutePath, target)
                    Log.i("8DExport", "task=$traceId event=dual.mp3.done elapsedMs=${SystemClock.elapsedRealtime() - encodeStarted} bytes=${File(target).length()}")
                    check(File(target).length() > 1024) { t("audio.export.mp3_invalid") }
                    mp3Metadata?.invoke(target)
                    File(target).inputStream().use { it.copyTo(stream) }
                } else temp.inputStream().use { it.copyTo(stream) }
                stream.use { it.flush() }
                Log.i("8DExport", "task=$traceId event=dual.complete totalMs=${SystemClock.elapsedRealtime() - taskStarted} format=${if (mp3) "mp3" else "wav"}")
                main.post { onDone(true, t("export.complete.format").format(if (mp3) "MP3" else "WAV")) }
            } catch (exception: Exception) {
                try { stream.close() } catch (_: Exception) {}
                Log.e("8DExport", "task=$traceId event=dual.failed totalMs=${SystemClock.elapsedRealtime() - taskStarted} error=${exception.javaClass.simpleName}", exception)
                main.post { onDone(false, "${t("export.failed")}: ${exception.message}") }
            } finally { temp?.delete() }
        }.start()
    }

    internal class RenderCache(val epoch: Long, @Volatile var startFrame: Int, val native: Long,
        capacityBytes: Int = RENDER_CACHE_BYTES, val speed: Double = 1.0,
        val reversed: Boolean = false, val pitch: TransformParams = TransformParams()) {
        fun sourceFrame(outputFrames: Int) = (startFrame + (outputFrames * speed).roundToInt() *
            (if (reversed) -1 else 1)).coerceAtLeast(0)
        // produced/consumed 均以帧计，环形布局固定为 16bit 立体声交错。
        private var buffer: ByteArray? = ByteArray(capacityBytes / 4 * 4)
        private var readPosition = 0
        private var writePosition = 0
        private val nativeLock = Any()
        @Volatile private var released = false
        private var writerActive = true
        val produced = AtomicInteger()
        val done = java.util.concurrent.atomic.AtomicBoolean()
        @Volatile var consumed = 0
        private val bufferLock = java.lang.Object()
        fun finish() { done.set(true); closeOutput() }
        fun closeOutput() {
            synchronized(bufferLock) {
                if (!writerActive && released) return@synchronized
                releaseNative()
                writerActive = false
                bufferLock.notifyAll()
            }
        }
        fun writerFinished() = closeOutput()
        @Synchronized fun discardWhenIdle() = synchronized(bufferLock) {
            buffer = null
            if (!writerActive) releaseNative()
        }
        fun write(bytes: ByteArray): Boolean = synchronized(bufferLock) {
            val data = buffer ?: return false
            if ((produced.get() - consumed) * 4L + bytes.size > data.size) return false
            var offset = 0
            while (offset < bytes.size) {
                val count = min(bytes.size - offset, data.size - writePosition)
                bytes.copyInto(data, writePosition, offset, offset + count)
                writePosition = (writePosition + count) % data.size
                offset += count
            }
            // 写完环形缓冲区再发布水位，输出线程绝不会读到尚未生成的 PCM。
            produced.addAndGet(bytes.size / 4)
            true
        }
        fun writeAwait(bytes: ByteArray, active: () -> Boolean): Boolean = synchronized(bufferLock) {
            while (active()) {
                val data = buffer ?: return false
                if ((produced.get() - consumed) * 4L + bytes.size <= data.size) {
                    var offset = 0
                    while (offset < bytes.size) {
                        val count = min(bytes.size - offset, data.size - writePosition)
                        bytes.copyInto(data, writePosition, offset, offset + count)
                        writePosition = (writePosition + count) % data.size
                        offset += count
                    }
                    produced.addAndGet(bytes.size / 4)
                    return true
                }
                try { bufferLock.wait(32L) } catch (_: InterruptedException) { return false }
            }
            false
        }
        fun writeSilenceAwait(bytes: Int, active: () -> Boolean): Boolean = synchronized(bufferLock) {
            while (active()) {
                val data = buffer ?: return false
                if ((produced.get() - consumed) * 4L + bytes <= data.size) {
                    var remaining = bytes
                    while (remaining > 0) {
                        val count = min(remaining, data.size - writePosition)
                        data.fill(0, writePosition, writePosition + count)
                        writePosition = (writePosition + count) % data.size
                        remaining -= count
                    }
                    produced.addAndGet(bytes / 4)
                    return true
                }
                try { bufferLock.wait(32L) } catch (_: InterruptedException) { return false }
            }
            false
        }
        fun signalSpace() { synchronized(bufferLock) { bufferLock.notifyAll() } }
        fun read(dst: ByteArray, bytes: Int): Boolean = synchronized(bufferLock) {
            val data = buffer ?: return false
            if (bytes < 0 || bytes > dst.size || bytes > data.size || (produced.get() - consumed) * 4L < bytes) return false
            var offset = 0
            while (offset < bytes) {
                val count = min(bytes - offset, data.size - readPosition)
                data.copyInto(dst, offset, readPosition, readPosition + count)
                readPosition = (readPosition + count) % data.size
                offset += count
            }
            true
        }
        fun render(block: () -> ByteArray): ByteArray = synchronized(nativeLock) {
            if (released) error("渲染缓存已关闭")
            block()
        }
        fun releaseNative() = synchronized(nativeLock) {
            // JNI 渲染器只在当前 render 返回后释放，防止并发 use-after-free。
            if (!released) { if (native != 0L) NativeSpatialPlayer.release(native); released = true }
        }
    }

    internal companion object {
        const val CHUNK = 4096
        const val OUTPUT_CHUNK = 1024
        const val SEEK_RESUME_DELAY_MS = 120L
        // 与 UTS 一致：三个输出块约 70ms，避免首个缓冲未填满就起播造成欠载。
        const val START_FRAMES = 3072
        // 48 MiB 在 48kHz 双声道下约 256 秒；写满暂停预渲染，消费后复用环形空间。
        internal const val RENDER_CACHE_BYTES = 48 * 1024 * 1024
        internal const val PREROLL_SECONDS = 8
        internal fun hasReachedEndMarker(trackStarted: Boolean, marker: Int, heardFrames: Int) =
            trackStarted && marker > 0 && heardFrames >= marker
        internal fun endDrainTimedOut(elapsedMs: Long, remainingMs: Long, speed: Double) =
            elapsedMs >= remainingMs / speed.coerceIn(0.5, 2.0) + 2_000L
        internal fun reverseSourceStart(startFrame: Int, produced: Int) = startFrame - produced
        internal fun shouldRestartOutput(own: Int, currentGeneration: Int, prepared: Boolean,
            paused: Boolean, hasLiveOutput: Boolean) =
            own <= currentGeneration && prepared && !paused && !hasLiveOutput
    }
}
