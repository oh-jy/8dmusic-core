package j5i.spatial8d

import j5i.spatial8d.audio.SeparationModel
import org.json.JSONObject
import org.json.JSONException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SeparationModelTest {
    private val model = byteArrayOf(1, 2, 3)
    private fun manifest(hash: String = MessageDigest.getInstance("SHA-256").digest(model).joinToString("") { "%02x".format(it) }) =
        JSONObject().put("format", "mdx-stft-v1").put("name", "Test model").put("sha256", hash)
            .put("sampleRate", 44100).put("fftSize", 6144).put("hopLength", 1024).put("bins", 2048)
            .put("timeFrames", 256).put("target", "instrumental").toString().toByteArray()

    private fun unpack(entries: List<Pair<String, ByteArray>>, active: () -> Boolean = { true }): SeparationModel {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, value) -> zip.putNextEntry(ZipEntry(name)); zip.write(value); zip.closeEntry() }
        }
        val directory = Files.createTempDirectory("separation-model-test").toFile()
        return try { SeparationModel.unpack(ByteArrayInputStream(bytes.toByteArray()), directory, active) }
        finally { directory.deleteRecursively() }
    }

    @Test fun acceptsVerifiedPackageAndRejectsUntrustedEntries() {
        val entries = listOf("manifest.json" to manifest(), "model.onnx" to model, "LICENSE.txt" to "test license".toByteArray())
        val parsed = unpack(entries)
        assertEquals(254976, parsed.usableFrames)
        assertEquals("instrumental", parsed.target)
        assertFailsWith<IllegalArgumentException> { unpack(entries + ("../escape" to model)) }
        assertFailsWith<IllegalArgumentException> { unpack(entries.dropLast(1)) }
        assertFailsWith<IllegalArgumentException> { unpack(entries.map { if (it.first == "manifest.json") it.first to manifest("0".repeat(64)) else it }) }
        assertFailsWith<JSONException> { unpack(entries.map { if (it.first == "manifest.json") it.first to "{}".toByteArray() else it }) }
        assertFailsWith<IllegalStateException> { unpack(entries) { false } }
    }
}
