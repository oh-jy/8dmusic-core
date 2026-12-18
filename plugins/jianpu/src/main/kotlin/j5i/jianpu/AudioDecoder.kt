package j5i.jianpu

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToLong

/** Decodes an audio URI through the platform extractor/codec and returns mono 22.05 kHz PCM. */
object AudioDecoder {
    const val TARGET_SAMPLE_RATE = 22050
    private const val MAX_DURATION_SECONDS = 8 * 60
    private const val MAX_OUTPUT_SAMPLES = MAX_DURATION_SECONDS * TARGET_SAMPLE_RATE
    private const val ENCODING_PCM_24BIT_PACKED = 21
    private const val ENCODING_PCM_32BIT = 22

    data class DecodedWindow(val samples: FloatArray, val startMs: Long)

    fun decodeToMono22050(context: Context, uri: Uri, progress: (Int) -> Unit): FloatArray {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
        } catch (error: Exception) {
            extractor.release()
            throw IOException("无法读取音频文件: ${error.message ?: error.javaClass.simpleName}", error)
        }
        try {
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("文件中没有音轨")
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IllegalArgumentException("未知音频格式")
            extractor.selectTrack(trackIndex)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            fun optInt(key: String, default: Int): Int =
                if (format.containsKey(key)) format.getInteger(key) else default
            var sourceRate = optInt(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channels = optInt(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var encoding = optInt(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            var resampler = StreamingResampler(sourceRate, TARGET_SAMPLE_RATE)
            if (mime == "audio/raw") {
                decodeRaw(extractor, resampler, sourceRate, channels, encoding, durationUs, progress)
            } else {
                val codec = MediaCodec.createDecoderByType(mime)
                try {
                    codec.configure(format, null, null, 0)
                    codec.start()
                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    var idle = 0
                    while (!outputDone) {
                        if (!inputDone) {
                            val inputIndex = codec.dequeueInputBuffer(10_000)
                            if (inputIndex >= 0) {
                                val input = codec.getInputBuffer(inputIndex) ?: throw IOException("解码器输入缓冲区不可用")
                                input.clear()
                                val size = extractor.readSampleData(input, 0)
                                if (size < 0) {
                                    codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                                idle = 0
                            } else {
                                idle++
                            }
                        }
                        val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                        when {
                            outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFormat = codec.outputFormat
                                sourceRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                encoding = if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                    outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                } else AudioFormat.ENCODING_PCM_16BIT
                                resampler = StreamingResampler(sourceRate, TARGET_SAMPLE_RATE)
                                idle = 0
                            }
                            outputIndex >= 0 -> {
                                idle = 0
                                if (info.size > 0) {
                                    val buffer = codec.getOutputBuffer(outputIndex) ?: throw IOException("解码器输出缓冲区不可用")
                                    buffer.position(info.offset)
                                    buffer.limit(info.offset + info.size)
                                    buffer.order(ByteOrder.LITTLE_ENDIAN)
                                    appendPcm(buffer, channels, encoding, resampler)
                                    checkLimit(resampler)
                                    if (durationUs > 0) {
                                        progress((info.presentationTimeUs.coerceAtMost(durationUs) * 100 / durationUs).toInt().coerceIn(0, 100))
                                    }
                                }
                                codec.releaseOutputBuffer(outputIndex, false)
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                            }
                            outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                idle++
                            }
                        }
                        if (idle > 2000) throw IOException("音频解码超时")
                    }
                } finally {
                    runCatching { codec.stop() }
                    codec.release()
                }
            }
            val result = resampler.finish()
            checkLimit(result.size)
            return result
        } finally {
            extractor.release()
        }
    }

    /**
     * 只解码指定时间范围附近的 PCM，尽量从播放点之前最近的同步帧开始，
     * 避免为生成局部预览而解码整首歌曲。
     */
    fun decodeWindowToMono22050(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long,
        progress: (Int) -> Unit,
    ): DecodedWindow {
        val requestedStartMs = startMs.coerceAtLeast(0L)
        val requestedEndMs = endMs.coerceAtLeast(requestedStartMs + 1L)
        val startUs = requestedStartMs * 1000L
        val endUs = requestedEndMs * 1000L
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
        } catch (error: Exception) {
            extractor.release()
            throw IOException("无法读取音频文件: ${error.message ?: error.javaClass.simpleName}", error)
        }
        try {
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("文件中没有音轨")
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IllegalArgumentException("未知音频格式")
            extractor.selectTrack(trackIndex)
            runCatching { extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC) }
            fun optInt(key: String, default: Int): Int =
                if (format.containsKey(key)) format.getInteger(key) else default
            var sourceRate = optInt(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channels = optInt(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var encoding = optInt(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            var resampler = StreamingResampler(sourceRate, TARGET_SAMPLE_RATE)
            var firstInputPtsUs: Long? = null
            var firstOutputPtsUs: Long? = null
            fun report(posUs: Long) {
                val bounded = posUs.coerceIn(startUs, endUs)
                progress(((bounded - startUs) * 100 / (endUs - startUs)).toInt().coerceIn(0, 100))
            }

            if (mime == "audio/raw") {
                val buffer = ByteBuffer.allocateDirect(256 * 1024).order(ByteOrder.LITTLE_ENDIAN)
                while (true) {
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val posUs = extractor.sampleTime.takeIf { it >= 0 } ?: 0L
                    if (firstInputPtsUs == null) firstInputPtsUs = posUs
                    buffer.position(0)
                    buffer.limit(size)
                    appendPcm(buffer, channels, encoding, resampler)
                    checkLimit(resampler)
                    report(posUs)
                    extractor.advance()
                    if (posUs >= endUs) break
                }
            } else {
                val codec = MediaCodec.createDecoderByType(mime)
                try {
                    codec.configure(format, null, null, 0)
                    codec.start()
                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    var reachedRangeEnd = false
                    var idle = 0
                    while (!outputDone) {
                        if (!inputDone) {
                            val inputIndex = codec.dequeueInputBuffer(10_000)
                            if (inputIndex >= 0) {
                                val input = codec.getInputBuffer(inputIndex) ?: throw IOException("解码器输入缓冲区不可用")
                                input.clear()
                                if (reachedRangeEnd) {
                                    codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    val size = extractor.readSampleData(input, 0)
                                    if (size < 0) {
                                        codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        inputDone = true
                                    } else {
                                        val sampleUs = extractor.sampleTime.takeIf { it >= 0 } ?: 0L
                                        if (firstInputPtsUs == null) firstInputPtsUs = sampleUs
                                        codec.queueInputBuffer(inputIndex, 0, size, sampleUs, 0)
                                        report(sampleUs)
                                        extractor.advance()
                                        if (sampleUs >= endUs) reachedRangeEnd = true
                                    }
                                }
                                idle = 0
                            } else {
                                idle++
                            }
                        }
                        val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                        when {
                            outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFormat = codec.outputFormat
                                sourceRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                encoding = if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                    outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                } else AudioFormat.ENCODING_PCM_16BIT
                                resampler = StreamingResampler(sourceRate, TARGET_SAMPLE_RATE)
                                idle = 0
                            }
                            outputIndex >= 0 -> {
                                idle = 0
                                if (info.size > 0) {
                                    if (firstOutputPtsUs == null && info.presentationTimeUs >= 0) {
                                        firstOutputPtsUs = info.presentationTimeUs
                                    }
                                    val buffer = codec.getOutputBuffer(outputIndex)
                                        ?: throw IOException("解码器输出缓冲区不可用")
                                    buffer.position(info.offset)
                                    buffer.limit(info.offset + info.size)
                                    buffer.order(ByteOrder.LITTLE_ENDIAN)
                                    appendPcm(buffer, channels, encoding, resampler)
                                    checkLimit(resampler)
                                }
                                codec.releaseOutputBuffer(outputIndex, false)
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                            }
                            outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> idle++
                        }
                        if (idle > 2000) throw IOException("音频解码超时")
                    }
                } finally {
                    runCatching { codec.stop() }
                    codec.release()
                }
            }
            val output = resampler.finish()
            checkLimit(output.size)
            val windowStartUs = chooseWindowStartPts(firstOutputPtsUs, firstInputPtsUs, startUs)
            return sliceDecodedAudio(output, windowStartUs, startUs, endUs)
        } finally {
            extractor.release()
        }
    }

    internal fun chooseWindowStartPts(firstOutputPtsUs: Long?, firstInputPtsUs: Long?, requestedStartUs: Long): Long {
        val input = firstInputPtsUs?.takeIf { it >= 0L }
        val output = firstOutputPtsUs?.takeIf { it >= 0L }
        return when {
            output != null && (input == null || abs(output - input) <= 5_000_000L) -> output
            input != null -> input
            output != null -> output
            else -> requestedStartUs
        }
    }

    internal fun sliceDecodedAudio(
        samples: FloatArray,
        windowStartUs: Long,
        requestedStartUs: Long,
        requestedEndUs: Long,
    ): DecodedWindow {
        val startSample = (((requestedStartUs - windowStartUs).coerceAtLeast(0L) * TARGET_SAMPLE_RATE) / 1_000_000.0)
            .roundToLong().coerceIn(0L, samples.size.toLong()).toInt()
        val endSample = (((requestedEndUs - windowStartUs).coerceAtLeast(0L) * TARGET_SAMPLE_RATE) / 1_000_000.0)
            .roundToLong().coerceIn(startSample.toLong(), samples.size.toLong()).toInt()
        val sliced = if (startSample == 0 && endSample == samples.size) {
            samples
        } else {
            samples.copyOfRange(startSample, endSample)
        }
        val actualStartMs = ((windowStartUs + startSample * 1_000_000.0 / TARGET_SAMPLE_RATE) / 1000.0)
            .roundToLong().coerceAtLeast(0L)
        return DecodedWindow(sliced, actualStartMs)
    }

    private fun decodeRaw(
        extractor: MediaExtractor,
        resampler: StreamingResampler,
        sampleRate: Int,
        channels: Int,
        encoding: Int,
        durationUs: Long,
        progress: (Int) -> Unit,
    ) {
        val buffer = ByteBuffer.allocateDirect(256 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        while (true) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            buffer.position(0)
            buffer.limit(size)
            appendPcm(buffer, channels, encoding, resampler)
            checkLimit(resampler)
            if (durationUs > 0) {
                progress((extractor.sampleTime.coerceAtMost(durationUs) * 100 / durationUs).toInt().coerceIn(0, 100))
            }
            extractor.advance()
        }
    }

    private fun appendPcm(buffer: ByteBuffer, channels: Int, encoding: Int, resampler: StreamingResampler) {
        if (channels <= 0) return
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            AudioFormat.ENCODING_PCM_8BIT -> 1
            ENCODING_PCM_24BIT_PACKED -> 3
            ENCODING_PCM_32BIT -> 4
            else -> 2
        }
        val frameBytes = bytesPerSample * channels
        val frames = buffer.remaining() / frameBytes
        if (frames <= 0) return
        val mono = FloatArray(frames)
        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floats = buffer.asFloatBuffer()
                for (i in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) sum += floats.get(i * channels + c)
                    mono[i] = sum / channels
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                for (i in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        val value = buffer.get(i * channels + c).toInt() and 0xff
                        sum += (value - 128) / 128f
                    }
                    mono[i] = sum / channels
                }
            }
            ENCODING_PCM_24BIT_PACKED -> {
                for (i in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        val offset = (i * channels + c) * 3
                        val raw = (buffer.get(offset).toInt() and 0xff) or
                            ((buffer.get(offset + 1).toInt() and 0xff) shl 8) or
                            (buffer.get(offset + 2).toInt() shl 16)
                        sum += raw / 8388608f
                    }
                    mono[i] = sum / channels
                }
            }
            ENCODING_PCM_32BIT -> {
                val ints = buffer.asIntBuffer()
                for (i in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) sum += ints.get(i * channels + c) / 2147483648f
                    mono[i] = sum / channels
                }
            }
            else -> {
                val shorts = buffer.asShortBuffer()
                for (i in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until channels) sum += shorts.get(i * channels + c) / 32768f
                    mono[i] = sum / channels
                }
            }
        }
        resampler.append(mono)
    }

    private fun checkLimit(resampler: StreamingResampler) {
        if (resampler.outputSize > MAX_OUTPUT_SAMPLES) {
            throw IllegalArgumentException("音频过长，最多支持 8 分钟")
        }
    }

    private fun checkLimit(sampleCount: Int) {
        if (sampleCount > MAX_OUTPUT_SAMPLES) throw IllegalArgumentException("音频过长，最多支持 8 分钟")
    }
}
