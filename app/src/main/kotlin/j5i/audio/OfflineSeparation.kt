package j5i.spatial8d.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.ContentValues
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.os.SystemClock
import com.j5i.spatial8d.SeparationDsp
import com.j5i.spatial8d.Mp3Export
import j5i.spatial8d.core.PcmBuffer
import j5i.spatial8d.core.writeWavHeader
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.MusicStore
import j5i.spatial8d.feature.update.downloadReleaseModel
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.Locale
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

    data class Result(val name: String,
        val accompanimentUri: String, val accompanimentName: String, val accompanimentSize: Long,
        val vocalsUri: String, val vocalsName: String, val vocalsSize: Long,
        val sampleRate: Int, val frames: Int, val folder: String,
        val sourceKey: String = "") {
        fun item(context: Context, voice: Boolean): MusicItem {
            val uri = if (voice) vocalsUri else accompanimentUri
            val fileName = if (voice) vocalsName else accompanimentName
            val size = if (voice) vocalsSize else accompanimentSize
            val folder = if (uri.startsWith("content://")) "" else
                Uri.parse(uri).path.orEmpty().substringBeforeLast('/')
            return MusicItem(-1L - (uri.hashCode().toLong() and 0xffffffffL), fileName, uri,
                size, frames*1000L/sampleRate, album = "离线分离", folder = folder)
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
    @Volatile var stageDetail = ""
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
    fun restoreResult(value: Result) { result = value; progress = 100; message = ""; phase = Phase.IDLE }
    private fun checkActive() { check(!cancelled.get()) { "Cancelled" } }
    private fun reportProgress(detail: String, ratio: Double) {
        stageDetail = detail
        progress = ratio.coerceIn(0.0, 1.0).times(100).toInt()
    }
    internal fun root(context: Context) = File(context.filesDir, "separation").apply { mkdirs() }
    private fun preferences(context: Context) = context.getSharedPreferences("separation", 0)
    fun enabled(context: Context) = preferences(context).getBoolean("enabled", true)
    private fun modelPreferenceKey(kind: String) = "model.$kind"
    internal const val MODEL_QUALITY = "quality"
    internal const val MODEL_HQ5 = "hq5"
    internal const val MODEL_FAST = "fast"
    internal val MODEL_KINDS = listOf(MODEL_QUALITY, MODEL_HQ5, MODEL_FAST)
    private fun digestKey(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun resultKey(sourceKey: String) = "result.${digestKey(sourceKey)}"
    private fun separationAsset(kind: String): String = when (kind) {
        MODEL_QUALITY -> AudioModelPackage.SEPARATION_ASSET
        MODEL_HQ5 -> AudioModelPackage.SEPARATION_HQ5_ASSET
        MODEL_FAST -> AudioModelPackage.SEPARATION_FAST_ASSET
        else -> error("Unsupported separation model kind: $kind")
    }

    fun history(context: Context): List<Result> = preferences(context).all.keys
        .filter { it.startsWith("result.") }
        .mapNotNull { key ->
            runCatching {
                val row = JSONObject(preferences(context).getString(key, null) ?: return@runCatching null)
                Result(row.optString("name"), row.optString("accompanimentUri"),
                    row.optString("accompanimentName"), row.optLong("accompanimentSize"),
                    row.optString("vocalsUri"), row.optString("vocalsName"), row.optLong("vocalsSize"),
                    row.optInt("sampleRate", 44100), row.optInt("frames"), row.optString("folder"),
                    row.optString("sourceKey"))
            }.getOrNull()
        }
        .filter { result -> resultExists(context, result) }
        .sortedByDescending { result ->
            runCatching {
                JSONObject(preferences(context).getString(resultKey(
                    result.sourceKey.ifBlank { listOf(result.accompanimentUri, result.vocalsUri).joinToString("|") }
                ), null).orEmpty()).optLong("savedAt")
            }.getOrDefault(0L)
        }

    private fun resultExists(context: Context, result: Result): Boolean =
        uriExists(context, result.accompanimentUri) && uriExists(context, result.vocalsUri)

    private fun uriExists(context: Context, uri: String): Boolean = runCatching {
        if (uri.startsWith("content://")) {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } == true
        } else !uri.isBlank() && File(Uri.parse(uri).path.orEmpty()).isFile
    }.getOrDefault(false)

    private fun sourceIdentity(context: Context, item: MusicItem, sourceFile: File?): String {
        val readable = runCatching { MusicStore(context).readableUri(item).toString() }.getOrDefault("")
        return listOf(item.uri, readable.takeIf { it != item.uri }.orEmpty(),
            sourceStemName(sourceFile, item).lowercase(Locale.ROOT)).filter { it.isNotBlank() }.joinToString("|")
    }

    /** 分离产物元信息回退：应用内元数据为空时读原曲的 MediaStore 专辑/歌手。 */
    private fun sourceAlbum(context: Context, item: MusicItem): String? = runCatching {
        val uri = MusicStore(context).readableUri(item)
        if (uri.scheme != "content") return@runCatching null
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.ALBUM,
            MediaStore.MediaColumns.ARTIST), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val album = cursor.getString(0)
            val artist = cursor.getString(1)
            listOf(album, artist).firstOrNull { value -> !value.isNullOrBlank() && value != "<unknown>" }
        }
    }.getOrNull()?.takeIf { it.isNotBlank() && it != "未知专辑" }

    fun findExisting(context: Context, item: MusicItem, sourceFile: File? = directAudioFile(context, item)): Result? {
        val identity = sourceIdentity(context, item, sourceFile)
        history(context).firstOrNull { it.sourceKey == identity }?.let { return it }
        val sourceName = sourceStemName(sourceFile, item)
        val relativePath = sourceRelativePath(context, item, sourceFile)
        if (relativePath != null) {
            val instrumental = findPublicStem(context, relativePath, "${sourceName}_伴奏.mp3")
            val vocals = findPublicStem(context, relativePath, "${sourceName}_人声.mp3")
            if (instrumental != null && vocals != null) {
                return Result(item.name, instrumental.first.toString(), "${sourceName}_伴奏.mp3", instrumental.second,
                    vocals.first.toString(), "${sourceName}_人声.mp3", vocals.second, 44100, 0, relativePath, identity)
            }
        }
        root(context).listFiles { file -> file.name.startsWith("result-") && file.isDirectory }.orEmpty().forEach { folder ->
            val instrumental = File(folder, "${sourceName}_伴奏.mp3")
            val vocals = File(folder, "${sourceName}_人声.mp3")
            val metadata = File(folder, "result.json")
            if (instrumental.isFile && vocals.isFile && metadata.isFile) {
                runCatching {
                    val row = JSONObject(metadata.readText())
                    return fileResult(item.name, instrumental, vocals, row.optInt("sampleRate", 44100),
                        row.optInt("frames"), identity)
                }
            }
        }
        return null
    }

    @Synchronized fun setEnabled(context: Context, enabled: Boolean) {
        if (!busy && model(context) != null && InferenceRuntime.installed(context)) {
            preferences(context).edit().putBoolean("enabled", enabled).apply()
        }
    }
    fun model(context: Context, kind: String = MODEL_QUALITY): SeparationModel? = runCatching {
        val folder = preferences(context).getString(modelPreferenceKey(kind), null) ?: return null
        require(folder.matches(Regex("model-[a-f0-9-]+")))
        SeparationModel.read(File(root(context), folder))
    }.getOrNull()

    @Synchronized private fun launch(context: Context, initial: Phase, action: (Context) -> Unit): Boolean {
        if (busy) return false
        busy = true; progress = 0; message = ""; stageDetail = ""; cancelled.set(false); phase = initial
        startedAt = SystemClock.elapsedRealtime()
        val application = context.applicationContext
        Thread({
            try { action(application); progress = 100 }
            catch (error: Exception) {
                android.util.Log.e("OfflineSeparation", "Separation failed", error)
                message = error.message ?: error.javaClass.simpleName
            }
            catch (error: LinkageError) {
                android.util.Log.e("OfflineSeparation", "Separation failed", error)
                message = error.message ?: error.javaClass.simpleName
            }
            finally { runningOptions.clear(); stageDetail = ""; phase = Phase.IDLE; startedAt = 0; busy = false }
        }, "offline-separation").start()
        return true
    }

    fun importModel(context: Context, uri: Uri, kind: String = MODEL_QUALITY) = launch(context, Phase.MODEL) { app ->
        requireNotNull(app.contentResolver.openInputStream(uri)).use { installModel(app, it, kind) }
    }

    fun downloadModel(context: Context, kind: String = MODEL_QUALITY) = launch(context, Phase.MODEL) { app ->
        InferenceRuntime.ensureFromRelease(app, { !cancelled.get() }) { progress = it / 4 }
        val asset = separationAsset(kind)
        downloadReleaseModel(app, asset, { !cancelled.get() }, { progress = 25 + it * 3 / 4 }) { file ->
            file.inputStream().use { installModel(app, it, kind) }
        }
    }

    fun downloadAllModels(context: Context) = launch(context, Phase.MODEL) { app ->
        val kinds = MODEL_KINDS
        val downloaded = mutableMapOf<String, File>()
        try {
            InferenceRuntime.ensureFromRelease(app, { !cancelled.get() }) { progress = it / 4 }
            kinds.forEachIndexed { index, kind ->
                val asset = separationAsset(kind)
                downloadReleaseModel(app, asset, { !cancelled.get() }, { progress ->
                    this@OfflineSeparation.progress = 25 + (index * 100 + progress) * 3 / (kinds.size * 4)
                }) { file -> downloaded[kind] = file }
            }
            downloaded.forEach { (kind, file) -> installModel(app, file.inputStream(), kind) }
        } finally {
            downloaded.values.forEach { runCatching { it.delete() } }
        }
    }

    private fun installModel(app: Context, input: InputStream, kind: String) {
        val folder = File(root(app), "model-${UUID.randomUUID()}").apply { mkdirs() }
        var installed = false
        try {
            val model = SeparationModel.unpack(input, folder) { !cancelled.get() }
            require(model.target == "instrumental") { "Expected an instrumental separation model" }
            progress = 80
            model.session(app).use { model.validateSession(it) }
            checkActive()
            progress = 95
            check(preferences(app).edit().putString(modelPreferenceKey(kind), folder.name)
                .putBoolean("enabled", true).commit()) {
                "Cannot save model selection"
            }
            installed = true
            val retainedModels = MODEL_KINDS.mapNotNull { kind ->
                preferences(app).getString(modelPreferenceKey(kind), null)
            }.toSet()
            root(app).listFiles { file -> file.name.startsWith("model-") && file != folder &&
                file.name !in retainedModels }?.forEach { it.deleteRecursively() }
        } finally { if (!installed) folder.deleteRecursively() }
    }

    fun start(context: Context, item: MusicItem, kind: String): Boolean {
        if (busy) return false
        if (model(context, kind) == null) return false
        if (!launch(context, Phase.DECODING) { app ->
            check(enabled(app)) { "Separation is disabled" }
            val model = requireNotNull(model(app, kind)) { "Import a model package first" }
            startWithModel(app, item, model)
        }) return false
        return true
    }

    private fun startWithModel(app: Context, item: MusicItem, model: SeparationModel) {
        InferenceRuntime.ensureOnnxRuntime(app)
        val scratch = File.createTempFile("separation-", ".pcm", app.cacheDir)
        var modelScratch: File? = null
        var outputDirectory: File? = null
        try {
            val sourceFile = directAudioFile(app, item)
            val sourceIdentity = sourceIdentity(app, item, sourceFile)
            findExisting(app, item, sourceFile)?.let { existing ->
                result = existing
                scratch.delete()
                saveResult(app, existing, item)
                return
            }
            val decodeStarted = SystemClock.elapsedRealtime()
            val rate = decode(app, item, scratch)
            android.util.Log.i("OfflineSeparation", "decode ${SystemClock.elapsedRealtime()-decodeStarted}ms")
            val sourceName = sourceStemName(sourceFile, item)
            val instrumentalName = "${sourceName}_伴奏.mp3"
            val vocalName = "${sourceName}_人声.mp3"
            val sourceFrames = scratch.length()/8L
            require(sourceFrames in 1..Int.MAX_VALUE.toLong()*4) { "Audio is empty or too long" }
            val totalFrames = (sourceFrames.toDouble()*model.sampleRate/rate).toLong()
            require(totalFrames in 1..Int.MAX_VALUE.toLong()/4) { "Audio is empty or too long" }
            val frames = totalFrames.toInt()
            val relativePath = sourceRelativePath(app, item, sourceFile)
            modelScratch = File.createTempFile("separation-model-", ".pcm", app.cacheDir)
            stageDetail = "RESAMPLE"
            val resampleStarted = SystemClock.elapsedRealtime()
            SeparationDsp.resampleFile(scratch.absolutePath, modelScratch.absolutePath,
                rate, model.sampleRate, sourceFrames)
            android.util.Log.i("OfflineSeparation", "resample ${SystemClock.elapsedRealtime()-resampleStarted}ms")
            phase = Phase.SEPARATING
            checkActive()
            val digest = MessageDigest.getInstance("SHA-256")
            modelScratch.inputStream().use { input ->
                val buffer = ByteArray(1 shl 20)
                val total = modelScratch.length().coerceAtLeast(1L)
                var hashed = 0L
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                    hashed += count
                    stageDetail = "HASH ${hashed*100/total}%"
                }
            }
            digest.update(File(model.directory, "manifest.json").readBytes())
            digest.update(rate.toString().toByteArray())
            val key = digest.digest().joinToString("") { "%02x".format(it) }
            val destination = if (relativePath == null) File(root(app), "result-$key") else null
            val metadata = destination?.let { File(it, "result.json") }
            val cachedInstrumental = destination?.let { File(it, instrumentalName) }
            val cachedVocals = destination?.let { File(it, vocalName) }
            if (metadata?.isFile == true && cachedInstrumental?.isFile == true && cachedVocals?.isFile == true) {
                val json = JSONObject(metadata.readText())
                result = fileResult(item.name, cachedInstrumental, cachedVocals,
                    json.getInt("sampleRate"), json.getInt("frames"), sourceIdentity)
                saveResult(app, result!!, item)
                return
            }
            val stage = File(app.cacheDir, "separation-stage-${UUID.randomUUID()}").apply { mkdirs() }
            outputDirectory = stage
            val inferenceStarted = SystemClock.elapsedRealtime()
            separate(app, model, modelScratch, model.sampleRate, frames, stage)
            android.util.Log.i("OfflineSeparation", "separate ${SystemClock.elapsedRealtime()-inferenceStarted}ms")
            phase = Phase.SAVING
            progress = 99
            checkActive()
            val instrumentalWav = File(stage,"instrumental.wav")
            val vocalsWav = File(stage,"vocals.wav")
            stageDetail = "ENCODE 320kbps"
            val instrumentalMp3 = File(stage, instrumentalName)
            val vocalMp3 = File(stage, vocalName)
            val encodeStarted = SystemClock.elapsedRealtime()
            encodeStem(instrumentalWav, instrumentalMp3)
            encodeStem(vocalsWav, vocalMp3)
            // 分离产物继承原曲 ID3 元信息：文件信息里能看到真实歌手/专辑，而不是空值。
            runCatching {
                val store = MusicStore(app)
                val title = Lyrics.searchTitle(item.name, item.artist)
                val artist = item.artist.ifBlank { "未知歌手" }
                val album = item.album.takeUnless { it.isBlank() || it == "离线分离" }
                    ?: sourceAlbum(app, item) ?: ""
                store.writeMp3Metadata(instrumentalMp3.absolutePath, title, artist, album)
                store.writeMp3Metadata(vocalMp3.absolutePath, title, artist, album)
            }.onFailure {
                android.util.Log.w("OfflineSeparation", "Cannot write stem metadata", it)
            }
            android.util.Log.i("OfflineSeparation", "encode ${SystemClock.elapsedRealtime()-encodeStarted}ms")
            instrumentalWav.delete()
            vocalsWav.delete()
            val published = relativePath?.let { path ->
                runCatching {
                    val stemArtist = item.artist.ifBlank { "未知歌手" }
                    val stemAlbum = item.album.takeUnless { it.isBlank() || it == "离线分离" }
                        ?: sourceAlbum(app, item).orEmpty()
                    val instrumental = publishPublicStem(app, instrumentalMp3, instrumentalName, path, stemArtist, stemAlbum)
                    val vocals = publishPublicStem(app, vocalMp3, vocalName, path, stemArtist, stemAlbum)
                    instrumental to vocals
                }.onFailure {
                    android.util.Log.w("OfflineSeparation", "Cannot publish stems to $path", it)
                }.getOrNull()
            }
            if (published != null) {
                result = Result(item.name,
                    published.first.first.toString(), instrumentalName, published.first.second,
                    published.second.first.toString(), vocalName, published.second.second, model.sampleRate, frames,
                    relativePath, sourceIdentity)
            } else {
                val folder = destination ?: File(root(app), "result-$key")
                check(folder.isDirectory || folder.mkdirs() || folder.isDirectory) { "Cannot create output directory" }
                File(folder,"result.json").writeText(JSONObject().put("sampleRate",model.sampleRate).put("frames",frames).toString())
                stage.listFiles()?.forEach { file ->
                    val target = File(folder, file.name)
                    if (target.exists() && !target.delete()) throw IllegalStateException("Cannot replace ${target.name}")
                    file.copyTo(target, overwrite = true)
                }
                result = fileResult(item.name, File(folder, instrumentalMp3.name), File(folder, vocalMp3.name),
                    model.sampleRate, frames, sourceIdentity)
            }
            stage.deleteRecursively()
            outputDirectory = null
            saveResult(app, result!!, item)
        } finally {
            scratch.delete()
            modelScratch?.delete()
            outputDirectory?.deleteRecursively()
        }
    }

    private fun sourceStemName(sourceFile: File?, item: MusicItem): String {
        val base = sourceFile?.nameWithoutExtension ?: item.name.substringBeforeLast('.', item.name)
        return base.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "分离音频" }
    }

    private fun fileResult(name: String, instrumental: File, vocals: File, sampleRate: Int, frames: Int,
        sourceKey: String = "") = Result(
        name, Uri.fromFile(instrumental).toString(), instrumental.name, instrumental.length(),
        Uri.fromFile(vocals).toString(), vocals.name, vocals.length(), sampleRate, frames,
        instrumental.parentFile?.absolutePath.orEmpty(), sourceKey)

    private fun sourceRelativePath(context: Context, item: MusicItem, sourceFile: File?): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        sourceFile?.let { file ->
            runCatching {
                val root = Environment.getExternalStorageDirectory().canonicalFile
                val parent = file.parentFile?.canonicalFile ?: return@runCatching null
                if (!parent.path.startsWith("${root.path}${File.separator}")) return@runCatching null
                val relative = parent.relativeTo(root).invariantSeparatorsPath.trim('/')
                if (relative == "Music" || relative.startsWith("Music/")) "$relative/" else null
            }.getOrNull()?.let { return it }
        }
        return runCatching {
            val uri = MusicStore(context).readableUri(item)
            if (uri.scheme != "content") return@runCatching null
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
                null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                if (index < 0) return@use null
                val relative = cursor.getString(index)?.trim('/') ?: return@use null
                if (relative == "Music" || relative.startsWith("Music/")) "$relative/" else null
            }
        }.getOrNull()
    }

    private fun findPublicStem(context: Context, relativePath: String, name: String): Pair<Uri, Long>? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.SIZE),
                "${MediaStore.Audio.Media.DISPLAY_NAME}=? AND ${MediaStore.Audio.Media.RELATIVE_PATH}=? AND " +
                    "${MediaStore.Audio.Media.IS_PENDING}=0",
                arrayOf(name, relativePath), null)?.use { cursor ->
                if (!cursor.moveToFirst()) null
                else ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)) to
                    cursor.getLong(1)
            }
        }.getOrNull()
    }

    private fun publishPublicStem(context: Context, file: File, name: String, relativePath: String,
        artist: String = "", album: String = ""): Pair<Uri, Long> {
        val resolver = context.contentResolver
        findPublicStem(context, relativePath, name)?.first?.let { old ->
            runCatching { resolver.delete(old, null, null) }
        }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
            if (artist.isNotBlank()) put(MediaStore.Audio.Media.ARTIST, artist)
            if (album.isNotBlank()) put(MediaStore.Audio.Media.ALBUM, album)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot save $name")
        try {
            resolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: error("Cannot save $name")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            return uri to file.length()
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    private fun directAudioFile(context: Context, item: MusicItem): File? {
        val uri = MusicStore(context).readableUri(item)
        if (uri.scheme == "file") return uri.path?.let(::File)?.takeIf { it.isFile }
        if (uri.scheme != "content") return null
        return runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
                null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val dataIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val data = if (dataIndex >= 0) cursor.getString(dataIndex) else null
                if (data != null) return@use File(data).takeIf { it.isFile }
                val relativeIndex = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val nameIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val relative = if (relativeIndex >= 0) cursor.getString(relativeIndex) else null
                val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                if (relative != null && name != null) {
                    File(Environment.getExternalStorageDirectory(), "$relative$name").takeIf { it.isFile }
                } else null
            }
        }.getOrNull()
    }

    private fun saveResult(context: Context, result: Result, source: MusicItem? = null) {
        runCatching {
            val store = MusicStore(context)
            val items = listOf(result.item(context, false), result.item(context, true))
            store.rememberAll(items)
            store.saveLibrary((store.cached() + items).distinctBy { it.uri })
            val sourceKey = result.sourceKey.ifBlank { sourceIdentity(context, source ?: items.first(), null) }
            val row = JSONObject().apply {
                put("name", result.name)
                put("accompanimentUri", result.accompanimentUri)
                put("accompanimentName", result.accompanimentName)
                put("accompanimentSize", result.accompanimentSize)
                put("vocalsUri", result.vocalsUri)
                put("vocalsName", result.vocalsName)
                put("vocalsSize", result.vocalsSize)
                put("sampleRate", result.sampleRate)
                put("frames", result.frames)
                put("folder", result.folder)
                put("sourceKey", sourceKey)
                put("savedAt", System.currentTimeMillis())
            }
            val key = resultKey(sourceKey)
            preferences(context).edit().putString(key, row.toString()).apply()
            linkSongMetadata(context, source, result)
        }.onFailure {
            android.util.Log.w("OfflineSeparation", "Cannot remember separation result", it)
        }
    }

    private fun linkSongMetadata(context: Context, source: MusicItem?, result: Result) {
        if (source == null || source.uri.isBlank()) return
        val store = MusicStore(context)
        listOf(result.item(context, false), result.item(context, true)).forEach { stem ->
            store.copySongAssociations(source, stem)
            val sourceTitle = Lyrics.searchTitle(source.name, source.artist)
            val stemTitle = Lyrics.searchTitle(stem.name, source.artist)
            Lyrics(context).associate(sourceTitle, source.artist, source.duration / 1000.0,
                stemTitle, source.artist, stem.duration / 1000.0)
        }
    }

    private fun encodeStem(wav: File, mp3: File) {
        Mp3Export.nativeEncodeBitrate(wav.absolutePath, mp3.absolutePath, 320)
        check(mp3.length() > 1024L) { "MP3 encoding failed" }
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
                    val ratio = frame.toDouble() / pcm.sampleRate / pcm.estimatedDurationSec.coerceAtLeast(1.0)
                    reportProgress("DECODE ${(ratio*100).toInt()}%", ratio*0.15)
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

    private fun separate(app: Context, model: SeparationModel, scratch: File, sourceRate: Int, frames: Int, folder: File) {
        InferenceRuntime.ensureOnnxRuntime(app)
        val usable = model.usableFrames
        // 75% stride keeps one quarter of each segment as overlap, cutting inference
        // count by a third while overlap-add still normalizes the window sum.
        val stride = usable*3/4
        val sums = FloatArray(usable*2)
        val weights = FloatArray(usable)
        val window = FloatArray(usable) { index -> (.001 + .5 - .5*cos(2*PI*(index + .5)/usable)).toFloat() }
        val environment = OrtEnvironment.getEnvironment()
        val cores = Runtime.getRuntime().availableProcessors()
        val heapLimit = Runtime.getRuntime().maxMemory()
        val parallelism = when {
            cores >= 12 && heapLimit >= 384L*1024*1024 -> 3
            cores >= 4 && heapLimit >= 256L*1024*1024 -> 2
            else -> 1
        }
        // One session per worker: a shared OrtSession funnels concurrent runs through
        // the same intra-op pool, so two workers would still compete for four threads.
        val sessions = mutableListOf<OrtSession>()
        try {
            repeat(parallelism) {
                val session = model.session(app)
                model.validateSession(session)
                sessions += session
            }
        } catch (error: Throwable) {
            sessions.forEach { runCatching { it.close() } }
            sessions.clear()
            android.util.Log.w("OfflineSeparation", "Cannot open $parallelism sessions, fallback to one", error)
            val session = model.session(app)
            model.validateSession(session)
            sessions += session
        }
        val inputName = sessions.first().inputNames.single()
        val available = java.util.concurrent.LinkedBlockingQueue<OrtSession>(sessions)
        android.util.Log.i("OfflineSeparation",
            "parallel workers=${sessions.size} intraThreads=${cores.coerceIn(2,4)}")
        val lookahead = sessions.size + 1
        val workers = Executors.newFixedThreadPool(sessions.size) { runnable ->
            Thread(runnable, "separation-worker").apply { isDaemon = true }
        }
        val tensorSpec = longArrayOf(1, 4, model.bins.toLong(), model.timeFrames.toLong())
        try {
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
                            while (position < frames && pending.size < lookahead) {
                                checkActive()
                                val at = position
                                pending.addLast(workers.submit(Callable {
                                    val session = available.take()
                                    try {
                                        segment(model, session, environment, inputName, tensorSpec, scratch, sourceRate, at, frames, window, stride)
                                    } finally {
                                        available.put(session)
                                    }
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
                            val ratio = merged.toDouble() / frames
                            reportProgress("SEPARATE ${(ratio*100).toInt()}%", 0.15 + ratio*0.84)
                        }
                    } finally {
                        workers.shutdownNow()
                        workers.awaitTermination(10, TimeUnit.SECONDS)
                    }
                }
            }
        } finally {
            sessions.forEach { runCatching { it.close() } }
        }
    }

    private fun segment(model: SeparationModel, session: OrtSession, environment: OrtEnvironment, inputName: String,
        tensorSpec: LongArray, scratch: File, sourceRate: Int, position: Int, frames: Int, window: FloatArray,
        emitFrames: Int): Segment {
        checkActive()
        val input = SeparationDsp.readSegment(scratch.absolutePath,sourceRate,model.sampleRate,
            position.toLong() - model.fftSize/2,model.segmentFrames)
        val spectrum = SeparationDsp.stft(input,model.fftSize,model.hopLength,model.bins,model.timeFrames,false)
        OnnxTensor.createTensor(environment,FloatBuffer.wrap(spectrum),tensorSpec).use { tensor ->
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
        val emit = min(emitFrames, frames - position)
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
