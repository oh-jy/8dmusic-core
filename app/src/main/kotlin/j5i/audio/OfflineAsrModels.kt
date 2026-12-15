package j5i.spatial8d.audio

import android.content.Context
import android.net.Uri
import j5i.spatial8d.feature.update.downloadReleaseModel
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal object OfflineAsrModels {
    private val hashes = mapOf(
        "model.int8.onnx" to "68c9c943840f7d9cf3e8a4970ba50f404feb5277f611fa82b7e72267786fa84a",
        "tokens.txt" to "6fed8c6c248516f38e7faa19404b57413e8ce259f1cbc1fa4aebc86eac32fdfd",
        "bbpe.model" to "503204e0690eff065e30d0e01898c9ab06d0e6dc376a741eb6846198f95b2f82",
    )
    private val cancelled = AtomicBoolean()
    @Volatile var busy = false
        private set
    @Volatile var progress = 0
        private set
    @Volatile var message = ""
        private set

    private fun preferences(context: Context) = context.getSharedPreferences("offline-asr", 0)
    private fun root(context: Context) = File(context.filesDir, "offline-asr")
    fun directory(context: Context): File? = preferences(context).getString("model", null)
        ?.takeIf { it.matches(Regex("model-[a-f0-9-]+")) }
        ?.let { File(root(context), it) }
        ?.takeIf { folder -> hashes.keys.all { File(folder, it).isFile } }

    fun cancel() { cancelled.set(true) }

    fun import(context: Context, uri: Uri) = launch(context) { app ->
        requireNotNull(app.contentResolver.openInputStream(uri)).use { install(app, it) }
    }

    fun download(context: Context) = launch(context) { app ->
        InferenceRuntime.ensureFromRelease(app, { !cancelled.get() }) { progress = it / 4 }
        downloadReleaseModel(app, AudioModelPackage.ASR_ASSET, { !cancelled.get() },
            { progress = 25 + it * 3 / 4 }) { file ->
            file.inputStream().use { install(app, it) }
        }
    }

    @Synchronized private fun launch(context: Context, action: (Context) -> Unit) {
        if (busy) return
        val app = context.applicationContext
        busy = true
        cancelled.set(false)
        progress = 0
        message = ""
        thread(name = "asr-model-install") {
            try { action(app); progress = 100 }
            catch (error: Exception) { message = error.message.orEmpty() }
            finally { busy = false }
        }
    }

    private fun install(app: Context, input: InputStream) {
        val folder = File(root(app), "model-${UUID.randomUUID()}")
        check(folder.mkdirs()) { "Cannot create model directory" }
        var installed = false
        try {
            AudioModelPackage.unpack(input, folder, mapOf(
                "model.int8.onnx" to AudioModelPackage.MODEL_LIMIT, "bbpe.model" to 4L * 1024 * 1024,
                "tokens.txt" to AudioModelPackage.TEXT_LIMIT, "LICENSE.txt" to AudioModelPackage.TEXT_LIMIT,
            )) { !cancelled.get() }
            hashes.forEach { (name, hash) -> AudioModelPackage.verify(File(folder, name), hash) { !cancelled.get() } }
            check(!cancelled.get()) { "Cancelled" }
            check(preferences(app).edit().putString("model", folder.name).commit()) { "Cannot save model selection" }
            installed = true
            root(app).listFiles { file -> file.name.startsWith("model-") && file != folder }?.forEach { it.deleteRecursively() }
        } finally { if (!installed) folder.deleteRecursively() }
    }
}
