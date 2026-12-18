package j5i.jianpu

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import kotlin.math.floor

/** Basic Pitch (ICASSP 2022) inference with the original 2 s / 30-frame overlapping windows. */
object BasicPitch {
    const val SAMPLE_RATE = 22050
    const val FFT_HOP = 256
    const val N_FFT = 2048
    const val AUDIO_N_SAMPLES = 43844
    const val AUDIO_WINDOW_LENGTH = 2
    const val ANNOTATIONS_FPS = SAMPLE_RATE / FFT_HOP
    const val ANNOT_N_FRAMES = 172
    const val N_OVERLAPPING_FRAMES = 30
    const val OVERLAP_LEN = N_OVERLAPPING_FRAMES * FFT_HOP
    const val HOP_SIZE = AUDIO_N_SAMPLES - OVERLAP_LEN
    const val N_SEMITONES = 88
    const val MIDI_OFFSET = 21
    const val INPUT_NAME = "serving_default_input_2:0"
    const val NOTE_OUTPUT = "StatefulPartitionedCall:1"
    const val ONSET_OUTPUT = "StatefulPartitionedCall:2"
    const val CONTOUR_OUTPUT = "StatefulPartitionedCall:0"
    const val WINDOW_OFFSET = (FFT_HOP.toDouble() / SAMPLE_RATE) *
        (ANNOT_N_FRAMES - AUDIO_N_SAMPLES.toDouble() / FFT_HOP) + 0.0018

    data class Output(val note: FloatArray, val onset: FloatArray, val nFrames: Int)

    fun frameToTime(frame: Int): Double =
        frame.toDouble() * FFT_HOP / SAMPLE_RATE - WINDOW_OFFSET * floor(frame.toDouble() / ANNOT_N_FRAMES)

    fun run(audio: FloatArray, modelPath: String, progress: (Int) -> Unit = {}): Output {
        require(audio.isNotEmpty()) { "音频为空" }
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        try {
            options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            options.setInterOpNumThreads(1)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            val session = environment.createSession(modelPath, options)
            session.use { ort ->
            require(ort.inputNames.contains(INPUT_NAME)) { "Basic Pitch 输入名称不匹配: ${ort.inputNames}" }
            require(ort.outputNames.contains(NOTE_OUTPUT) && ort.outputNames.contains(ONSET_OUTPUT)) {
                "Basic Pitch 输出名称不匹配: ${ort.outputNames}"
            }
            val pad = OVERLAP_LEN / 2
            val paddedLength = audio.size + pad
            val nWindows = (paddedLength + HOP_SIZE - 1) / HOP_SIZE
            val keptFrames = ANNOT_N_FRAMES - N_OVERLAPPING_FRAMES
            val nFrames = floor(audio.size * (ANNOTATIONS_FPS.toDouble() / SAMPLE_RATE)).toInt()
            val trim = minOf(nFrames, nWindows * keptFrames)
            if (trim <= 0) return Output(FloatArray(0), FloatArray(0), 0)
            val note = FloatArray(trim * N_SEMITONES)
            val onset = FloatArray(trim * N_SEMITONES)
            val window = FloatArray(AUDIO_N_SAMPLES)
            val outputNames = setOf(NOTE_OUTPUT, ONSET_OUTPUT)
            for (w in 0 until nWindows) {
                val baseFrame = w * keptFrames
                if (baseFrame >= trim) break
                window.fill(0f)
                val startPadded = w * HOP_SIZE
                for (j in 0 until AUDIO_N_SAMPLES) {
                    val position = startPadded + j
                    if (position >= pad) {
                        val index = position - pad
                        if (index < audio.size) window[j] = audio[index]
                    }
                }
                val tensor = OnnxTensor.createTensor(
                    environment,
                    FloatBuffer.wrap(window),
                    longArrayOf(1, AUDIO_N_SAMPLES.toLong(), 1),
                )
                tensor.use { input ->
                    ort.run(mapOf(INPUT_NAME to input), outputNames).use { result ->
                        val noteTensor = result.get(NOTE_OUTPUT).orElseThrow {
                            IllegalStateException("缺少音符输出")
                        } as OnnxTensor
                        val onsetTensor = result.get(ONSET_OUTPUT).orElseThrow {
                            IllegalStateException("缺少起始点输出")
                        } as OnnxTensor
                        val noteBuffer = noteTensor.floatBuffer
                        val onsetBuffer = onsetTensor.floatBuffer
                        val copyFrames = minOf(keptFrames, trim - baseFrame)
                        for (t in 0 until copyFrames) {
                            val sourceOffset = (t + N_OVERLAPPING_FRAMES / 2) * N_SEMITONES
                            val targetOffset = (baseFrame + t) * N_SEMITONES
                            noteBuffer.position(sourceOffset)
                            onsetBuffer.position(sourceOffset)
                            noteBuffer.get(note, targetOffset, N_SEMITONES)
                            onsetBuffer.get(onset, targetOffset, N_SEMITONES)
                        }
                    }
                }
                progress((w + 1) * 100 / nWindows)
            }
            progress(100)
            return Output(note = note, onset = onset, nFrames = trim)
            }
        } finally {
            options.close()
        }
    }
}
