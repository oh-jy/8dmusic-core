package j5i.spatial8d.audio

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal object AudioModelPackage {
    const val SEPARATION_ASSET = "separation-model.zip"
    const val SEPARATION_HQ5_ASSET = "separation-model-hq5.zip"
    const val SEPARATION_FAST_ASSET = "separation-model-fast.zip"
    const val ASR_ASSET = "asr-model.zip"
    const val RUNTIME_ASSET = "inference-runtime.zip"
    const val MODEL_LIMIT = 256L * 1024 * 1024
    const val TEXT_LIMIT = 64L * 1024

    fun unpack(input: InputStream, directory: File, limits: Map<String, Long>, active: () -> Boolean) {
        require(directory.isDirectory && directory.list().isNullOrEmpty())
        val seen = mutableSetOf<String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val limit = limits[entry.name]
                require(!entry.isDirectory && limit != null && seen.add(entry.name)) {
                    "Unexpected or duplicate model package entry: ${entry.name}; expected ${limits.keys.sorted()}"
                }
                File(directory, entry.name).outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        check(active()) { "Cancelled" }
                        val count = zip.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= limit) { "Model package entry is too large" }
                        output.write(buffer, 0, count)
                    }
                    require(total > 0) { "Empty model package entry" }
                }
            }
        }
        val missing = limits.keys - seen
        val extra = seen - limits.keys
        require(seen == limits.keys && File(directory, "LICENSE.txt").readText().isNotBlank()) {
            "Incomplete model package; missing=${missing.sorted()}, extra=${extra.sorted()}"
        }
    }

    fun verify(file: File, expected: String, active: () -> Boolean) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                check(active()) { "Cancelled" }
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        require(actual == expected) {
            "SHA-256 mismatch; expected $expected, actual $actual"
        }
    }
}
