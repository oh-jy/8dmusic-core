package j5i.spatial8d

import j5i.spatial8d.audio.AudioModelPackage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AudioModelPackageTest {
    @Test fun rejectsOversizedEmptyAndMislicensedPackages() {
        val directory = Files.createTempDirectory("audio-model-package").toFile()
        fun unpack(model: ByteArray, license: String) {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                for ((name, data) in listOf("model.onnx" to model, "LICENSE.txt" to license.toByteArray())) {
                    zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
                }
            }
            try {
                AudioModelPackage.unpack(ByteArrayInputStream(bytes.toByteArray()), directory,
                    mapOf("model.onnx" to 16L, "LICENSE.txt" to 32L)) { true }
            } finally { directory.listFiles()?.forEach { it.delete() } }
        }
        try {
            assertFailsWith<IllegalArgumentException> { unpack(ByteArray(17), "license") }
            assertFailsWith<IllegalArgumentException> { unpack(byteArrayOf(), "license") }
            assertFailsWith<IllegalArgumentException> { unpack(byteArrayOf(1), "   ") }
            unpack(byteArrayOf(1), "license")
            val file = directory.resolve("checksum")
            file.writeText("abc")
            AudioModelPackage.verify(file, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") { true }
            file.appendText("corrupt")
            assertFailsWith<IllegalArgumentException> {
                AudioModelPackage.verify(file, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") { true }
            }
            assertFailsWith<IllegalStateException> { AudioModelPackage.verify(file, "0".repeat(64)) { false } }
        } finally { directory.deleteRecursively() }
    }

    @Test fun reportsMissingAndUnexpectedRuntimeEntries() {
        val directory = Files.createTempDirectory("inference-runtime-package").toFile()
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("model.onnx")); zip.write(byteArrayOf(1)); zip.closeEntry()
            zip.putNextEntry(ZipEntry("LICENSE.txt")); zip.write("license".toByteArray()); zip.closeEntry()
        }
        val error = assertFailsWith<IllegalArgumentException> {
            AudioModelPackage.unpack(ByteArrayInputStream(bytes.toByteArray()), directory,
                mapOf("libsherpa-onnx-jni.so" to 16L, "libonnxruntime.so" to 16L,
                    "LICENSE.txt" to 32L)) { true }
        }
        assertEquals(true, error.message?.contains("libsherpa-onnx-jni.so"))
        assertEquals(true, error.message?.contains("model.onnx"))
        directory.deleteRecursively()
    }
}
