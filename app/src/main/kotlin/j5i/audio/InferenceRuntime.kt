package j5i.spatial8d.audio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import j5i.spatial8d.feature.update.downloadReleaseModel
import j5i.spatial8d.ui.AppLanguage
import android.provider.MediaStore
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Native inference engines are distributed as an external package and loaded from app storage. */
internal object InferenceRuntime {
    private const val TAG = "InferenceRuntime"
    const val SHERPA_LIBRARY = "libsherpa-onnx-jni.so"
    const val ONNX_LIBRARY = "libonnxruntime.so"
    private const val LIBRARY_LIMIT = 64L * 1024 * 1024
    private val hashes = mapOf(
        SHERPA_LIBRARY to "b4a53d915c19cb6d09b1cdc9a8084be54419b647aab9097ffdfb46f30c3c4dd8",
        ONNX_LIBRARY to "52329b7c8e5fcd5c1aa88b01093215faaef362e3f3d0e374cb8b10d1e4704677",
    )
    private val limits = hashes.keys.associateWith { LIBRARY_LIMIT } +
        ("LICENSE.txt" to AudioModelPackage.TEXT_LIMIT)
    private val cancelled = AtomicBoolean()
    private val loadLock = Any()
    private val verified = ConcurrentHashMap.newKeySet<String>()
    private var sherpaLoaded = false
    private var onnxLoaded = false

    @Volatile var busy = false
        private set
    @Volatile var progress = 0
        private set
    @Volatile var message = ""
        private set

    private fun preferences(context: Context) = context.getSharedPreferences("inference-runtime", 0)
    private fun root(context: Context) = File(context.filesDir, "inference-runtime")

    fun directory(context: Context): File? = preferences(context).getString("directory", null)
        ?.takeIf { it.matches(Regex("runtime-[a-f0-9-]+")) }
        ?.let { File(root(context), it) }
        ?.takeIf { folder -> hashes.keys.all { File(folder, it).isFile } }

    fun installed(context: Context): Boolean = directory(context) != null

    fun cancel() {
        cancelled.set(true)
    }

    fun download(context: Context) = launch(context) { app ->
        downloadReleaseModel(app, AudioModelPackage.RUNTIME_ASSET, { !cancelled.get() }, { progress = it }) { file ->
            file.inputStream().use { install(app, it) { !cancelled.get() } }
        }
    }

    fun import(context: Context, uri: Uri) = launch(context) { app ->
        val metadata = uriMetadata(app, uri)
        Log.i(TAG, "import runtime from SAF uri: $metadata")
        requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
            try {
                install(app, input) { !cancelled.get() }
            } catch (error: Exception) {
                throw IllegalStateException("$metadata; ${error.message ?: error.javaClass.simpleName}", error)
            }
        }
    }

    fun importFromDownloads(context: Context) = launch(context) { app ->
        val externalFile = findDownloadedRuntimeFile(app)
        if (externalFile != null) {
            val metadata = "selected=${externalFile.name} size=${externalFile.length()}"
            Log.i(TAG, "import runtime from app external files: $metadata")
            externalFile.inputStream().use { input ->
                try {
                    install(app, input) { !cancelled.get() }
                } catch (error: Exception) {
                    throw IllegalStateException("$metadata; ${error.message ?: error.javaClass.simpleName}", error)
                }
            }
            return@launch
        }
        val uri = findDownloadedRuntime(app) ?: error(AppLanguage.text(app, "runtime.download_missing"))
        val metadata = uriMetadata(app, uri)
        Log.i(TAG, "import runtime from MediaStore download: $metadata")
        requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
            try {
                install(app, input) { !cancelled.get() }
            } catch (error: Exception) {
                throw IllegalStateException("$metadata; ${error.message ?: error.javaClass.simpleName}", error)
            }
        }
    }

    internal fun ensureFromRelease(context: Context, active: () -> Boolean, progress: (Int) -> Unit) {
        if (installed(context)) {
            progress(100)
            return
        }
        downloadReleaseModel(context, AudioModelPackage.RUNTIME_ASSET, active, progress) { file ->
            file.inputStream().use { install(context, it, active) }
        }
    }

    private fun launch(context: Context, action: (Context) -> Unit) {
        if (busy) return
        val app = context.applicationContext
        busy = true
        cancelled.set(false)
        progress = 0
        message = ""
        thread(name = "inference-runtime") {
            try {
                Log.i(TAG, "runtime task started")
                action(app)
                progress = 100
                Log.i(TAG, "runtime task finished; installed=${installed(app)} dir=${directory(app)?.absolutePath}")
            } catch (error: Exception) {
                Log.e(TAG, "runtime task failed", error)
                message = "${AppLanguage.text(app, "runtime.invalid_package")}: ${error.message ?: error.javaClass.simpleName}"
            } catch (error: LinkageError) {
                Log.e(TAG, "runtime native linkage failed", error)
                message = "${AppLanguage.text(app, "runtime.load_failed")}: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    private fun install(app: Context, input: InputStream, active: () -> Boolean) {
        val folder = File(root(app), "runtime-${UUID.randomUUID()}").apply { mkdirs() }
        var installed = false
        try {
            Log.i(TAG, "unpack runtime package into ${folder.absolutePath}")
            AudioModelPackage.unpack(input, folder, limits, active)
            hashes.forEach { (name, hash) -> AudioModelPackage.verify(File(folder, name), hash, active) }
            check(active()) { "Cancelled" }
            check(preferences(app).edit().putString("directory", folder.name).commit()) {
                "Cannot save runtime selection"
            }
            installed = true
            Log.i(TAG, "runtime verified and saved as ${folder.name}")
            root(app).listFiles { file -> file.name.startsWith("runtime-") && file != folder }
                ?.forEach { it.deleteRecursively() }
        } finally {
            if (!installed) folder.deleteRecursively()
        }
    }

    private fun uriMetadata(context: Context, uri: Uri): String {
        var name = uri.lastPathSegment.orEmpty()
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0) ?: name
                    size = cursor.getLong(1)
                }
            }
        }
        return "selected=$name size=$size"
    }

    private fun findDownloadedRuntime(context: Context): Uri? {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%inference-runtime%.zip")
        val candidates = mutableListOf<Triple<String, String, Long>>()
        runCatching {
            context.contentResolver.query(collection, projection, selection, args,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                while (cursor.moveToNext()) {
                    candidates += Triple(cursor.getLong(idColumn).toString(),
                        cursor.getString(nameColumn), cursor.getLong(sizeColumn))
                }
            }
        }
        return candidates.firstOrNull { it.third > 0 }
            ?.let { Uri.withAppendedPath(collection, it.first) }
    }

    private fun findDownloadedRuntimeFile(context: Context): File? =
        context.getExternalFilesDir(null)?.walkTopDown()
            ?.filter { it.isFile && it.name.startsWith("inference-runtime", ignoreCase = true) &&
                it.name.endsWith(".zip", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?.firstOrNull()

    fun ensureSherpa(context: Context) {
        synchronized(loadLock) {
            if (sherpaLoaded) return
            load(context, SHERPA_LIBRARY)
            sherpaLoaded = true
        }
    }

    fun ensureOnnxRuntime(context: Context) {
        synchronized(loadLock) {
            if (onnxLoaded) return
            load(context, ONNX_LIBRARY)
            onnxLoaded = true
        }
    }

    private fun load(context: Context, name: String) {
        val folder = requireNotNull(directory(context)) { AppLanguage.text(context, "runtime.missing") }
        val file = File(folder, name)
        val hash = requireNotNull(hashes[name])
        check(file.isFile && file.canRead()) {
            "Runtime library missing or unreadable: ${file.absolutePath} (exists=${file.exists()}, size=${file.length()})"
        }
        if (file.absolutePath !in verified) {
            AudioModelPackage.verify(file, hash) { true }
            verified += file.absolutePath
        }
        Log.i(TAG, "System.load $name from ${file.absolutePath} (${file.length()} bytes)")
        try {
            System.load(file.absolutePath)
            Log.i(TAG, "native library loaded: $name")
        } catch (error: UnsatisfiedLinkError) {
            Log.e(TAG, "System.load failed for ${file.absolutePath}: ${error.message}")
            throw IllegalStateException(
                "${AppLanguage.text(context, "runtime.load_failed")}: ${error.message}", error,
            )
        }
    }
}
