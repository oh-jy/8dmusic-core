package j5i.spatial8d.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.j5i.spatial8d.SeparationDsp
import j5i.spatial8d.core.PcmBuffer
import j5i.spatial8d.core.writeWavHeader
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.MusicStore
import j5i.spatial8d.feature.update.downloadReleaseModel
import j5i.spatial8d.ui.AppLanguage
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

internal object OfflineSeparation {
    enum class Phase { IDLE, MODEL, DECODING, SEPARATING, SAVING }

    data class Result(val name: String, val accompaniment: File, val vocals: File, val sampleRate: Int, val frames: Int) {
        fun item(context: Context, voice: Boolean): MusicItem {
            val file = if (voice) vocals else accompaniment
            val uri = Uri.fromFile(file).toString()
            val suffix = AppLanguage.text(context, if (voice) "practice.vocals" else "practice.instrumental")
            return MusicItem(-1L - (uri.hashCode().toLong() and 0xffffffffL), "$name · $suffix", uri,
                file.length(), frames*1000L/sampleRate, album = "离线分离", folder = file.parent.orEmpty())
        }
    }
    @Volatile var busy = false
        private set
    @Volatile var progress = 0
        private set
    @Volatile var message = ""
        private set
    @Volatile var result: Result? = null
        private set
    @Volatile var phase = Phase.IDLE
        private set
    private val cancelled = AtomicBoolean()
    @Volatile private var startedAt = 0L
    private val runningOptions = ConcurrentHashMap.newKeySet<OrtSession.RunOptions>()
    fun cancel() {
        cancelled.set(true)
        runningOptions.forEach { runCatching { it.setTerminate(true) } }
    }
    fun elapsedSeconds(): Int =
        if (busy && startedAt > 0) ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt() else 0
    private fun checkActive() { check(!cancelled.get()) { "Cancelled" } }
    private fun root(context: Context) = File(context.filesDir, "separation").apply { mkdirs() }
    private fun preferences(context: Context) = context.getSharedPreferences("separation", 0)
    fun enabled(context: Context) = preferences(context).getBoolean("enabled", true)
    @Synchronized fun setEnabled(context: Context, enabled: Boolean) {
        if (!busy && model(context) != null) preferences(context).edit().putBoolean("enabled", enabled).apply()
    }
    fun model(context: Context): SeparationModel? = runCatching {
        val folder = preferences(context).getString("model", null) ?: return null
        require(folder.matches(Regex("model-[a-f0-9-]+")))
        SeparationModel.read(File(root(context), folder))
    }.getOrNull()

    @Synchronized private fun launch(context: Context, initial: Phase, action: (Context) -> Unit): Boolean {
        if (busy) return false
        busy = true; progress = 0; message = ""; cancelled.set(false); phase = initial
        startedAt = SystemClock.elapsedRealtime()
        val application = context.applicationContext
        Thread({
            try { action(application); progress = 100 }
            catch (error: Exception) { message = error.message ?: error.javaClass.simpleName }
            catch (error: LinkageError) { message = error.message ?: error.javaClass.simpleName }
            finally { runningOptions.clear(); phase = Phase.IDLE; startedAt = 0; busy = false }
        }, "offline-separation").start()
        return true
    }

    fun importModel(context: Context, uri: Uri) = launch(context, Phase.MODEL) { app ->
        requireNotNull(app.contentResolver.openInputStream(uri)).use { installModel(app, it) }
    }

    fun downloadModel(context: Context) = launch(context, Phase.MODEL) { app ->
        downloadReleaseModel(app, AudioModelPackage.SEPARATION_ASSET, { !cancelled.get() }, { progress = it }) { file ->
            file.inputStream().use { installModel(app, it) }
        }
    }

    private fun installModel(app: Context, input: InputStream) {
        val folder = File(root(app), "model-${UUID.randomUUID()}").apply { mkdirs() }
        var installed = false
        try {
            val model = SeparationModel.unpack(input, folder) { !cancelled.get() }
            progress = 80
            model.session().use { model.validateSession(it) }
            checkActive()
            progress = 95
            check(preferences(app).edit().putString("model", folder.name).putBoolean("enabled", true).commit()) {
                "Cannot save model selection"
            }
            installed = true
            root(app).listFiles { file -> file.name.startsWith("model-") && file != folder }?.forEach { it.deleteRecursively() }
        } finally { if (!installed) folder.deleteRecursively() }
    }

    fun start(context: Context, item: MusicItem) = launch(context, Phase.DECODING) { app ->
        check(enabled(app)) { "Separation is disabled" }
        val model = requireNotNull(model(app)) { "Import a model package first" }
        val scratch = File.createTempFile("separation-", ".pcm", app.cacheDir)
        var outputDirectory: File? = null
        try {
            val rate = decode(app, item, scratch)
            phase = Phase.SEPARATING
            checkActive()
            val digest = MessageDigest.getInstance("SHA-256")
            scratch.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) { checkActive(); val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            digest.update(File(model.directory, "manifest.json").readBytes())
            digest.update(rate.toString().toByteArray())
            val key = digest.digest().joinToString("") { "%02x".format(it) }
            val destination = File(root(app), "result-$key")
            val metadata = File(destination, "result.json")
            if (metadata.isFile) {
                val json = JSONObject(metadata.readText())
                result = Result(item.name, File(destination,"instrumental.wav"), File(destination,"vocals.wav"),
                    json.getInt("sampleRate"), json.getInt("frames"))
                if (result!!.accompaniment.length() == 44L + result!!.frames*4L &&
                    result!!.vocals.length() == 44L + result!!.frames*4L) {
                    saveResult(app, result!!)
                    return@launch
                }
                result = null
            }
            val stage = File(root(app), "partial-${UUID.randomUUID()}").apply { mkdirs() }
            outputDirectory = stage
            val totalFrames = (scratch.length()/8.0*model.sampleRate/rate).toLong()
            require(totalFrames in 1..Int.MAX_VALUE.toLong()/4) { "Audio is empty or too long" }
            val frames = totalFrames.toInt()
            val requiredSpace = frames*8L + 32L*1024*1024
            require(stage.usableSpace > requiredSpace) { "Not enough storage for stems" }
            model.session().use { session ->
                model.validateSession(session)
                separate(model, session, scratch, rate, frames, stage)
            }
            phase = Phase.SAVING
            progress = 99
            checkActive()
            File(stage,"result.json").writeText(JSONObject().put("sampleRate",model.sampleRate).put("frames",frames).toString())
            if (destination.exists()) destination.deleteRecursively()
            check(stage.renameTo(destination)) { "Cannot save separated stems" }
            outputDirectory = null
            result = Result(item.name,File(destination,"instrumental.wav"),File(destination,"vocals.wav"),model.sampleRate,frames)
            saveResult(app, result!!)
        } finally { scratch.delete(); outputDirectory?.deleteRecursively() }
    }

    private fun saveResult(context: Context, result: Result) {
        val store = MusicStore(context)
        val items = listOf(result.item(context, false), result.item(context, true))
        store.rememberAll(items)
        store.saveLibrary((store.cached() + items).distinctBy { it.uri })
    }

    private fun decode(context: Context, item: MusicItem, file: File): Int {
        val source = AtomicReference<PcmBuffer?>()
        val failure = AtomicReference<Exception?>()
        val done = AtomicBoolean()
        val decoder = Thread({
            try { source.set(AudioDecoder(context).decode(MusicStore(context).readableUri(item), {},
                { !cancelled.get() }, onFormat = { source.set(it) })) }
            catch (error: Exception) { failure.set(error) }
            finally { done.set(true) }
        }, "separation-decode").apply { start() }
        try {
            var frame = 0
            file.outputStream().buffered().use { output ->
                while (true) {
                    checkActive(); failure.get()?.let { throw it }
                    val pcm = source.get()
                    if (pcm == null) { if (done.get()) error("No decoded audio"); Thread.sleep(8); continue }
                    val count = min(8192, pcm.frames - frame)
                    if (count <= 0) { if (done.get()) break; Thread.sleep(8); continue }
                    require(file.usableSpace > count*8L + 16*1024*1024L) { "Not enough storage for decoded audio" }
                    val bytes = requireNotNull(pcm.copyFrames(frame,count))
                    val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    val buffer = ByteBuffer.allocate(count*8).order(ByteOrder.LITTLE_ENDIAN)
                    for (index in 0 until count) {
                        var left = 0f; var right = 0f
                        for (channel in 0 until pcm.channels) {
                            val value = if (pcm.floatingPoint) input.float else input.short/32768f
                            val sample = if (value.isFinite()) value else 0f
                            if (channel == 0) left = sample
                            if (channel == 1) right = sample
                        }
                        buffer.putFloat(left); buffer.putFloat(if (pcm.channels == 1) left else right)
                    }
                    output.write(buffer.array()); frame += count; pcm.releaseBefore(frame)
                    progress = (frame/pcm.sampleRate.toDouble()/pcm.estimatedDurationSec.coerceAtLeast(1.0)*15).toInt().coerceIn(0,15)
                }
            }
            failure.get()?.let { throw it }
            return requireNotNull(source.get()).sampleRate
        } finally {
            if (!done.get()) cancelled.set(true)
            decoder.join()
            source.get()?.close()
        }
    }

    private class Segment(val weighted: FloatArray, val original: FloatArray, val count: Int, val emit: Int)

    private fun separate(model: SeparationModel, session: OrtSession, scratch: File, sourceRate: Int, frames: Int, folder: File) {
        val usable = model.usableFrames
        val stride = usable/2
        val sums = FloatArray(usable*2)
        val weights = FloatArray(usable)
        val window = FloatArray(usable) { index -> (.001 + .5 - .5*cos(2*PI*(index + .5)/usable)).toFloat() }
        val inputName = session.inputNames.single()
        val environment = OrtEnvironment.getEnvironment()
        val parallelism = if (Runtime.getRuntime().availableProcessors() >= 4) 2 else 1
        val workers = Executors.newFixedThreadPool(parallelism) { runnable ->
            Thread(runnable, "separation-worker").apply { isDaemon = true }
        }
        RandomAccessFile(File(folder,"instrumental.wav"),"rw").use { instrumental ->
            RandomAccessFile(File(folder,"vocals.wav"),"rw").use { vocals ->
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                writeWavHeader(header,frames,model.sampleRate)
                instrumental.write(header.array()); vocals.write(header.array())
                val pending = ArrayDeque<Future<Segment>>()
                var position = 0
                var merged = 0
                try {
                    while (position < frames || pending.isNotEmpty()) {
                        while (position < frames && pending.size < parallelism) {
                            checkActive()
                            val at = position
                            pending.addLast(workers.submit(Callable {
                                segment(model, session, environment, inputName, scratch, sourceRate, at, frames, window)
                            }))
                            position += min(stride, frames - at)
                        }
                        val next = try { pending.removeFirst().get() } catch (error: ExecutionException) {
                            throw (error.cause as? Exception ?: error)
                        }
                        for (index in 0 until next.count) {
                            weights[index] += window[index]
                            for (channel in 0..1) sums[index*2 + channel] += next.weighted[index*2 + channel]
                        }
                        val first = ByteBuffer.allocate(next.emit*4).order(ByteOrder.LITTLE_ENDIAN)
                        val second = ByteBuffer.allocate(next.emit*4).order(ByteOrder.LITTLE_ENDIAN)
                        for (index in 0 until next.emit) for (channel in 0..1) {
                            val stem = sums[index*2 + channel]/weights[index].coerceAtLeast(1e-8f)
                            val other = next.original[index*2 + channel] - stem
                            require(stem.isFinite() && other.isFinite()) { "Model produced invalid audio" }
                            val accompaniment = if (model.target == "instrumental") stem else other
                            val voice = if (model.target == "vocals") stem else other
                            first.putShort((accompaniment*32768).roundToInt().coerceIn(-32768,32767).toShort())
                            second.putShort((voice*32768).roundToInt().coerceIn(-32768,32767).toShort())
                        }
                        instrumental.write(first.array()); vocals.write(second.array())
                        sums.copyInto(sums,0,next.emit*2); sums.fill(0f,(usable - next.emit)*2)
                        weights.copyInto(weights,0,next.emit); weights.fill(0f,usable - next.emit)
                        merged += next.emit
                        progress = 15 + (merged*84L/frames).toInt()
                    }
                } finally {
                    workers.shutdownNow()
                    workers.awaitTermination(10, TimeUnit.SECONDS)
                }
            }
        }
    }

    private fun segment(model: SeparationModel, session: OrtSession, environment: OrtEnvironment, inputName: String,
        scratch: File, sourceRate: Int, position: Int, frames: Int, window: FloatArray): Segment {
        checkActive()
        val input = SeparationDsp.readSegment(scratch.absolutePath,sourceRate,model.sampleRate,
            position.toLong() - model.fftSize/2,model.segmentFrames)
        val spectrum = SeparationDsp.stft(input,model.fftSize,model.hopLength,model.bins,model.timeFrames,false)
        OnnxTensor.createTensor(environment,FloatBuffer.wrap(spectrum),model.shape).use { tensor ->
            OrtSession.RunOptions().use { options ->
                runningOptions.add(options)
                try {
                    session.run(mapOf(inputName to tensor),options).use { output ->
                        val estimated = (output[0] as OnnxTensor).floatBuffer
                        require(estimated.remaining() == spectrum.size) { "Unexpected model output" }
                        estimated.get(spectrum)
                    }
                } finally { runningOptions.remove(options) }
            }
        }
        checkActive()
        require(spectrum.all { it.isFinite() }) { "Model produced invalid samples" }
        val estimated = SeparationDsp.stft(spectrum,model.fftSize,model.hopLength,model.bins,model.timeFrames,true)
        val count = min(model.usableFrames, frames - position)
        val emit = min(model.usableFrames/2, frames - position)
        val weighted = FloatArray(count*2)
        for (index in 0 until count) {
            val weight = window[index]
            for (channel in 0..1) weighted[index*2 + channel] =
                estimated[(index + model.fftSize/2)*2 + channel]*model.compensation*weight
        }
        val original = FloatArray(emit*2)
        for (index in 0 until emit) for (channel in 0..1) {
            original[index*2 + channel] = input[(index + model.fftSize/2)*2 + channel]
        }
        return Segment(weighted, original, count, emit)
    }
}
