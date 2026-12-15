package j5i.spatial8d

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class InferenceRuntimeHashTest {
    @Test fun runtimeHashesMatchPackagingScript() {
        val root = listOf(
            File("app/src/main/kotlin/j5i/audio/InferenceRuntime.kt"),
            File("../app/src/main/kotlin/j5i/audio/InferenceRuntime.kt"),
            File("../../app/src/main/kotlin/j5i/audio/InferenceRuntime.kt"),
        ).first(File::isFile)
        val script = listOf(
            File("tools/package-inference-runtime.py"),
            File("../tools/package-inference-runtime.py"),
            File("../../tools/package-inference-runtime.py"),
        ).first(File::isFile)
        val source = root.readText()
        val packaging = script.readText()
        for (constant in listOf("SHERPA_LIBRARY", "ONNX_LIBRARY")) {
            val library = Regex("const val $constant = \"([^\"]+)\"").find(source)?.groupValues?.get(1)
                ?: error("Missing runtime library constant $constant")
            val sourceHash = Regex("\\s$constant to \"([a-f0-9]{64})\"").find(source)?.groupValues?.get(1)
            val scriptHash = Regex("\"$library\": \"([a-f0-9]{64})\"").find(packaging)?.groupValues?.get(1)
            assertEquals(scriptHash, sourceHash, "runtime hash mismatch for $library")
        }
    }
}
