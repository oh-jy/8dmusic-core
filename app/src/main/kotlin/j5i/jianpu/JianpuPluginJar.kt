package j5i.jianpu

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.jar.JarFile

/** Verifies a signed standalone jianpu plugin JAR before any code or model is used. */
internal object JianpuPluginJar {
    const val MAX_BYTES = 32 * 1024 * 1024
    private const val MAX_ENTRIES = 32
    private const val MAX_METADATA = 16 * 1024
    private const val MAX_DEX = 8 * 1024 * 1024
    private const val MAX_MODEL = 16 * 1024 * 1024
    private const val MAX_LICENSE = 64 * 1024
    private const val METADATA = "jianpu.json"
    private const val DEX = "classes.dex"
    private const val MODEL = "assets/nmp.onnx"
    private const val LICENSE = "assets/LICENSE-BASIC-PITCH.txt"
    private val identifier = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val className = Regex("[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+")

    data class Descriptor(
        val id: String,
        val name: String,
        val versionName: String,
        val entryClass: String,
        val modelSha256: String,
        val signerSha256: String,
        val fileSha256: String,
    )

    fun inspect(file: File): Descriptor {
        require(file.isFile && file.length() in 1..MAX_BYTES.toLong()) { "插件文件过大或为空" }
        var metadata: ByteArray? = null
        var dex: ByteArray? = null
        var model: ByteArray? = null
        var license: ByteArray? = null
        var signer: String? = null
        var total = 0
        val names = mutableSetOf<String>()
        JarFile(file, true).use { jar ->
            val entries = jar.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                require(names.add(entry.name) && names.size <= MAX_ENTRIES) { "插件条目重复或过多" }
                require(!entry.name.startsWith('/') && !entry.name.contains('\\') &&
                    entry.name.split('/').none { it == "." || it == ".." }) { "插件条目路径无效" }
                if (entry.isDirectory) continue
                val output = ByteArrayOutputStream()
                jar.getInputStream(entry).use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_BYTES) { "插件解压内容过大" }
                        output.write(buffer, 0, count)
                    }
                }
                val upper = entry.name.uppercase()
                val signatureMetadata = upper == "META-INF/MANIFEST.MF" ||
                    (upper.startsWith("META-INF/") && !upper.removePrefix("META-INF/").contains('/') &&
                        listOf(".SF", ".RSA", ".DSA", ".EC").any(upper::endsWith))
                if (signatureMetadata) continue
                require(entry.name in setOf(METADATA, DEX, MODEL, LICENSE)) { "插件包含不允许的条目" }
                val signers = entry.codeSigners ?: throw IllegalArgumentException("插件条目未签名")
                val hashes = signers.map { sha256(it.signerCertPath.certificates.first().encoded) }.toSet()
                require(hashes.size == 1) { "插件必须由单个证书签名" }
                val hash = hashes.single()
                require(signer == null || signer == hash) { "插件签名不一致" }
                signer = hash
                when (entry.name) {
                    METADATA -> metadata = output.toByteArray().also { require(it.size <= MAX_METADATA) }
                    DEX -> dex = output.toByteArray().also { require(it.isNotEmpty() && it.size <= MAX_DEX) }
                    MODEL -> model = output.toByteArray().also { require(it.isNotEmpty() && it.size <= MAX_MODEL) }
                    LICENSE -> license = output.toByteArray().also { require(it.size <= MAX_LICENSE) }
                }
            }
        }
        require(signer != null && metadata != null && dex != null && model != null && license != null) {
            "插件缺少已签名的描述、DEX、模型或许可证"
        }
        val root = JSONObject(metadata!!.toString(Charsets.UTF_8))
        val allowed = setOf("version", "type", "id", "name", "versionName", "entryClass", "model", "modelSha256", "license")
        require(root.keys().asSequence().all { it in allowed }) { "插件描述包含不支持的字段" }
        require(root.getInt("version") == 1 && root.getString("type") == "jianpu") { "不支持的简谱插件版本" }
        val id = root.getString("id").also { require(identifier.matches(it)) { "插件 ID 无效" } }
        val name = root.getString("name").trim().also { require(it.length in 1..80) { "插件名称无效" } }
        val versionName = root.getString("versionName").trim().also { require(it.length in 1..40) { "插件版本无效" } }
        val entryClass = root.getString("entryClass").also { require(className.matches(it) && it.length <= 200) { "插件入口无效" } }
        require(root.getString("model") == MODEL && root.getString("license") == LICENSE) { "插件资源路径无效" }
        val modelHash = sha256(model!!)
        require(root.getString("modelSha256").lowercase() == modelHash) { "Basic Pitch 模型校验失败" }
        require(license!!.toString(Charsets.UTF_8).isNotBlank()) { "插件许可证为空" }
        return Descriptor(id, name, versionName, entryClass, modelHash, signer!!, sha256(file.readBytes()))
    }

    fun readEntry(file: File, name: String, limit: Int): ByteArray {
        JarFile(file).use { jar ->
            val entry = jar.getEntry(name) ?: throw IllegalArgumentException("插件缺少条目: $name")
            require(!entry.isDirectory && entry.size <= limit.toLong()) { "插件条目过大" }
            val output = ByteArrayOutputStream()
            jar.getInputStream(entry).use { input ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= limit) { "插件条目过大" }
                    output.write(buffer, 0, count)
                }
            }
            return output.toByteArray()
        }
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
