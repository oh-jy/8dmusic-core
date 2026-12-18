package j5i.jianpu

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Private, content-addressed storage for the optional standalone jianpu plugin. */
internal class JianpuPluginStore(private val context: Context) {
    private val directory = File(context.filesDir, "jianpu-plugins").apply { check(isDirectory || mkdirs()) }
    private val prefs = context.getSharedPreferences("jianpu_plugin_v1", Context.MODE_PRIVATE)

    data class Entry(val descriptor: JianpuPluginJar.Descriptor, val file: File, val model: File)

    @Synchronized fun current(): Entry? {
        val raw = prefs.getString("plugin", null) ?: return null
        val item = JSONObject(raw)
        val digest = item.getString("digest")
        val signer = item.getString("signer")
        require(digest.matches(Regex("[0-9a-f]{64}"))) { "插件记录无效" }
        val file = File(directory, "$digest.jar")
        if (!file.isFile) {
            prefs.edit().remove("plugin").commit()
            return null
        }
        val descriptor = JianpuPluginJar.inspect(file)
        require(descriptor.fileSha256 == digest && descriptor.signerSha256 == signer) { "插件文件或签名已变更" }
        return Entry(descriptor, file, ensureModel(file, descriptor))
    }

    @Synchronized fun install(candidate: File, approved: JianpuPluginJar.Descriptor) {
        val actual = JianpuPluginJar.inspect(candidate)
        require(actual == approved) { "插件在确认后发生变化" }
        val target = File(directory, "${actual.fileSha256}.jar")
        if (!target.exists()) {
            val temporary = File.createTempFile("jianpu-", ".tmp", directory)
            try {
                candidate.inputStream().use { input -> temporary.outputStream().use { input.copyTo(it) } }
                check(JianpuPluginJar.inspect(temporary) == actual) { "插件副本校验失败" }
                check(temporary.setReadOnly()) { "无法保护插件文件" }
                check(temporary.renameTo(target)) { "无法保存插件文件" }
            } finally {
                if (temporary.exists()) temporary.delete()
            }
        } else {
            check(JianpuPluginJar.inspect(target) == actual) { "插件文件校验失败" }
        }
        val oldDigest = prefs.getString("plugin", null)?.let {
            runCatching { JSONObject(it).getString("digest") }.getOrNull()
        }
        check(prefs.edit().putString("plugin", JSONObject()
            .put("digest", actual.fileSha256).put("signer", actual.signerSha256).toString()).commit()) {
            "无法保存插件信息"
        }
        if (oldDigest != null && oldDigest != actual.fileSha256) deleteArtifacts(oldDigest)
        ensureModel(target, actual)
    }

    @Synchronized fun remove() {
        val oldDigest = prefs.getString("plugin", null)?.let {
            runCatching { JSONObject(it).getString("digest") }.getOrNull()
        }
        prefs.edit().remove("plugin").commit()
        if (oldDigest != null && oldDigest.matches(Regex("[0-9a-f]{64}"))) deleteArtifacts(oldDigest)
    }

    private fun deleteArtifacts(digest: String) {
        File(directory, "$digest.jar").delete()
        File(directory, "model-$digest.onnx").delete()
        File(context.codeCacheDir, "jianpu-plugins/$digest.dex").delete()
    }

    private fun ensureModel(jar: File, descriptor: JianpuPluginJar.Descriptor): File {
        val model = File(directory, "model-${descriptor.fileSha256}.onnx")
        if (!model.isFile || JianpuPluginJar.sha256(model) != descriptor.modelSha256) {
            val bytes = JianpuPluginJar.readEntry(jar, "assets/nmp.onnx", 16 * 1024 * 1024)
            require(JianpuPluginJar.sha256(bytes) == descriptor.modelSha256) { "Basic Pitch 模型校验失败" }
            val temporary = File.createTempFile("model-", ".tmp", directory)
            try {
                temporary.writeBytes(bytes)
                if (!temporary.renameTo(model)) {
                    temporary.copyTo(model, overwrite = true)
                    temporary.delete()
                }
            } finally {
                if (temporary.exists()) temporary.delete()
            }
        }
        return model
    }
}
