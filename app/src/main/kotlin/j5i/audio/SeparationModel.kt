package j5i.spatial8d.audio

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream

internal data class SeparationModel(val name: String, val sha256: String, val sampleRate: Int,
    val fftSize: Int, val hopLength: Int, val bins: Int, val timeFrames: Int,
    val target: String, val compensation: Float, val directory: File) {
    val segmentFrames get() = hopLength * (timeFrames - 1)
    val usableFrames get() = segmentFrames - fftSize
    val shape get() = longArrayOf(1, 4, bins.toLong(), timeFrames.toLong())
    fun session(context: Context): OrtSession {
        // Must load the external libonnxruntime.so before touching any ai.onnxruntime class:
        // its static initializer calls loadLibrary("onnxruntime4j_jni") which NEEDEDs libonnxruntime.so.
        InferenceRuntime.ensureOnnxRuntime(context)
        return OrtSession.SessionOptions().use { options ->
            // Four inference threads per worker is the measured sweet spot on PKB110.
            val cores = Runtime.getRuntime().availableProcessors()
            options.setIntraOpNumThreads(cores.coerceIn(2, 4))
            options.setInterOpNumThreads(1)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            options.setMemoryPatternOptimization(true)
            OrtEnvironment.getEnvironment().createSession(File(directory, "model.onnx").absolutePath, options)
        }
    }
    fun validateSession(session: OrtSession) {
        require(session.inputInfo.size == 1 && session.outputInfo.size == 1) { "Expected one input and output" }
        (session.inputInfo.values + session.outputInfo.values).forEach { node ->
            val info = node.info as? TensorInfo ?: error("Expected tensor")
            require(info.type == OnnxJavaType.FLOAT && info.shape.size == 4 &&
                info.shape.zip(shape.toList()).all { (actual, expected) -> actual == -1L || actual == expected }) {
                "Model shape must match [1,4,$bins,$timeFrames] float32"
            }
        }
    }
    companion object {
        fun read(directory: File): SeparationModel {
            val json = JSONObject(File(directory, "manifest.json").readText())
            require(json.getString("format") == "mdx-stft-v1") { "Unsupported model format" }
            val result = SeparationModel(json.getString("name").take(100), json.getString("sha256").lowercase(),
                json.getInt("sampleRate"), json.getInt("fftSize"), json.getInt("hopLength"), json.getInt("bins"),
                json.getInt("timeFrames"), json.getString("target"), json.optDouble("compensation", 1.0).toFloat(), directory)
            with(result) {
                require(name.isNotBlank() && sha256.matches(Regex("[a-f0-9]{64}"))) { "Invalid model identity" }
                require(sampleRate in 16000..48000 && fftSize in setOf(1024,2048,3072,4096,5120,6144,7680,8192) &&
                    hopLength in 128..fftSize/2 && bins in 1..fftSize/2+1 && timeFrames in 32..256 &&
                    usableFrames >= fftSize && 4L*bins*timeFrames <= 4_194_304 &&
                    compensation.isFinite() && compensation in .1f..2f && target in setOf("vocals", "instrumental")) {
                    "Unsupported model parameters"
                }
            }
            return result
        }

        fun unpack(input: InputStream, directory: File, active: () -> Boolean = { true }): SeparationModel {
            AudioModelPackage.unpack(input, directory, mapOf("manifest.json" to AudioModelPackage.TEXT_LIMIT,
                "model.onnx" to AudioModelPackage.MODEL_LIMIT, "LICENSE.txt" to AudioModelPackage.TEXT_LIMIT), active)
            return read(directory).also { model ->
                AudioModelPackage.verify(File(directory, "model.onnx"), model.sha256, active)
            }
        }
    }
}
