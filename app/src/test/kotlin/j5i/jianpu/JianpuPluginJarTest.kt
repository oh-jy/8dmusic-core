package j5i.jianpu

import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class JianpuPluginJarTest {
    @TempDir lateinit var temporary: Path

    private fun writeJar(file: File, entries: Map<String, ByteArray>) {
        JarOutputStream(file.outputStream()).use { out ->
            entries.forEach { (name, data) ->
                out.putNextEntry(JarEntry(name))
                out.write(data)
                out.closeEntry()
            }
        }
    }

    private fun run(tool: String, vararg args: String) {
        val javaHome = File(System.getProperty("java.home"), "bin")
        val suffix = if ((System.getProperty("os.name") ?: "").startsWith("Windows")) ".exe" else ""
        val process = ProcessBuilder(listOf(File(javaHome, tool + suffix).absolutePath) + args)
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { output }
    }

    @Test fun verifiesSignedJianpuPluginAndRejectsTampering() {
        val model = "model-bytes".toByteArray()
        val manifest = """{"version":1,"type":"jianpu","id":"tool.jianpu","name":"Test","versionName":"1.0.0","entryClass":"j5i.jianpu.JianpuPlugin","model":"assets/nmp.onnx","modelSha256":"${JianpuPluginJar.sha256(model)}","license":"assets/LICENSE-BASIC-PITCH.txt"}"""
        val file = temporary.resolve("jianpu-plugin.jar").toFile()
        writeJar(file, mapOf(
            "jianpu.json" to manifest.toByteArray(),
            "classes.dex" to "test dex".toByteArray(),
            "assets/nmp.onnx" to model,
            "assets/LICENSE-BASIC-PITCH.txt" to "license".toByteArray(),
        ))
        assertFails { JianpuPluginJar.inspect(file) }
        val key = temporary.resolve("test.p12").toString()
        run("keytool", "-genkeypair", "-alias", "test", "-keystore", key, "-storepass", "testpass123",
            "-keypass", "testpass123", "-dname", "CN=Test", "-keyalg", "RSA", "-validity", "1", "-storetype", "PKCS12")
        run("jarsigner", "-keystore", key, "-storepass", "testpass123", file.absolutePath, "test")
        val descriptor = JianpuPluginJar.inspect(file)
        assertEquals("tool.jianpu", descriptor.id)
        assertEquals("j5i.jianpu.JianpuPlugin", descriptor.entryClass)
        assertEquals(JianpuPluginJar.sha256(model), descriptor.modelSha256)
        assertEquals(64, descriptor.signerSha256.length)
        assertEquals(64, descriptor.fileSha256.length)

        val tampered = temporary.resolve("tampered.jar").toFile()
        JarFile(file).use { source ->
            JarOutputStream(tampered.outputStream()).use { output ->
                val entries = source.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    output.putNextEntry(JarEntry(entry.name))
                    if (entry.name == "assets/nmp.onnx") output.write("changed".toByteArray())
                    else source.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
        }
        assertFails { JianpuPluginJar.inspect(tampered) }
    }

    @Test fun verifiesDeliveredPluginWhenAvailable() {
        val path = System.getenv("JIANPU_PLUGIN_JAR") ?: return
        val file = File(path)
        if (!file.isFile) return
        val descriptor = JianpuPluginJar.inspect(file)
        assertEquals("tool.jianpu", descriptor.id)
        assertEquals("j5i.jianpu.JianpuPlugin", descriptor.entryClass)
        assertEquals("2c3c1d144bfa61ad236e92e169c13535c880469a12a047d4e73451f2c059a0ec", descriptor.modelSha256)
        assertTrue(descriptor.signerSha256.length == 64 && descriptor.fileSha256.length == 64)
    }
}
