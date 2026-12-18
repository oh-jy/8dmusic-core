package j5i.spatial8d.ui

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

internal class RandomVisualTimeline(private val modes: List<Int>, private val minSeconds: Int, private val maxSeconds: Int, seed: Long) {
    private val random = Random(seed)
    private var endUs = 0L
    private var mode = modes.first()

    fun modeAt(timeUs: Long): Int {
        while (timeUs >= endUs) {
            val candidates = if (endUs > 0 && modes.size > 1) modes.filter { it != mode } else modes
            mode = candidates[random.nextInt(candidates.size)]
            endUs += random.nextInt(minSeconds, maxSeconds + 1) * 1_000_000L
        }
        return mode
    }
}

internal val graphStyleKeys = listOf("graph.style.original", "graph.style.wave", "graph.style.mirror",
    "graph.style.lines", "graph.style.dots", "graph.style.bars", "graph.style.segments",
    "graph.style.spectrumdots", "graph.style.mirrorspectrum", "graph.style.ribbon",
    "graph.style.multiline", "graph.style.particles", "graph.style.envelope")

internal const val SPATIAL_AVATAR_MODE = -4
internal const val NATURE_MERGED_MODE = 20
internal const val SPECTRUM_BIN_COUNT = 256
internal const val SPECTRUM_MIN_HZ = 20.0
internal const val SPECTRUM_MAX_HZ = 20000.0
internal const val SPECTROGRAM_COLUMNS = SPECTRUM_BIN_COUNT
internal const val SPECTROGRAM_ROWS = 192
internal const val SPECTROGRAM_INTERVAL_NS = 120_000_000L
internal const val DELAYED_ANALYSIS_INTERVAL_NS = 33_000_000L
internal const val SPECTROGRAM_WINDOW_FRAMES = 4096
internal const val SPECTROGRAM_MIN_DB = -135.4634f

/** 参考 Spectroid 的连续热力色带：黑 → 紫 → 红 → 橙 → 黄 → 白。 */
internal val spectrogramPalette: IntArray = IntArray(256) { index ->
    val position = index / 255f
    val angle = (0.6666667 + position) * 2.0 * PI
    val cosine = kotlin.math.cos(angle).toFloat()
    val sine = kotlin.math.sin(angle).toFloat()
    val chroma = position * (1f - position) / 2f
    val red = (((-0.14861f * cosine + 1.78277f * sine) * chroma + position) * 255f + .5f).toInt().coerceIn(0, 255)
    val green = (((-0.29227f * cosine - 0.90649f * sine) * chroma + position) * 255f + .5f).toInt().coerceIn(0, 255)
    val blue = (((1.97294f * cosine) * chroma + position) * 255f + .5f).toInt().coerceIn(0, 255)
    (0xff shl 24) or (red shl 16) or (green shl 8) or blue
}

internal val natureVisualKeys = listOf("visual.fire", "visual.lightning", "visual.clouds", "visual.nebula")
private val legacyNatureVisualScenes = mapOf(21 to 1, 23 to 2, 25 to 3)

internal val exclusiveVisualModes = listOf(
    "visual.spatial_avatar" to SPATIAL_AVATAR_MODE,
    "visual.spectral" to 1, "visual.pcm" to 4, "visual.particles" to 2, "visual.travel" to 3, "visual.dream" to 34,
    "visual.stardustforms" to 38, "visual.gourd" to 40, "visual.morphmesh" to 35, "visual.ringtunnel" to 36, "visual.field" to 37,
    "visual.rain" to 13, "visual.starburst" to 14, "visual.filaments" to 15,
    "visual.orbits" to 16, "visual.seasons" to 17,
    "visual.3d" to 5, "visual.water" to 6, "visual.strings" to 7,
    "visual.stars" to 8, "visual.constellation" to 10,
    "visual.radial" to 11, "visual.ribbon" to 12, "visual.ripples" to 22,
    "visual.leaves" to 18, "visual.snow" to 19, "visual.nature" to NATURE_MERGED_MODE,
    "visual.tunnel" to 26,
    "visual.prism" to 27, "visual.lightpaint" to 28, "visual.vortex" to 29,
    "visual.notes" to 30, "visual.grid" to 31, "visual.metal" to 32,
    "visual.kaleidoscope" to 33, "visual.sand" to 39
)

internal val visualModeGroups = listOf(
    "visual.group.analysis" to setOf(1, 4, 5, 7, 11),
    "visual.group.nature" to setOf(6, 13, 17, 18, 19, NATURE_MERGED_MODE),
    "visual.group.cosmic" to setOf(2, 3, 8, 10, 14, 16, 26, 27, 29, 34, 36, 37, 38),
    "visual.group.abstract" to setOf(12, 15, 22, 28, 30, 31, 32, 33, 35, 39, 40)
)

internal fun sandProgress(positionMs: Long, durationMs: Long, count: Int): Pair<Int, Float>? {
    if (durationMs <= 0 || count <= 0) return null
    val scaled = positionMs.coerceIn(0L, durationMs).toDouble() / durationMs * count
    val index = scaled.toInt().coerceAtMost(count - 1)
    return index to (scaled - index).toFloat().coerceIn(0f, 1f)
}

internal fun sandDensity(pixels: IntArray, width: Int, height: Int): FloatArray {
    val luminance = FloatArray(pixels.size) { index ->
        val color = pixels[index]
        val alpha = (color ushr 24) / 255f
        val light = ((color shr 16 and 255) * .299f + (color shr 8 and 255) * .587f + (color and 255) * .114f) / 255f
        1f - (1f - light) * alpha
    }
    return FloatArray(pixels.size) { index ->
        val x = index % width
        val y = index / width
        val left = luminance[y * width + (x - 1).coerceAtLeast(0)]
        val right = luminance[y * width + (x + 1).coerceAtMost(width - 1)]
        val top = luminance[(y - 1).coerceAtLeast(0) * width + x]
        val bottom = luminance[(y + 1).coerceAtMost(height - 1) * width + x]
        val edge = kotlin.math.abs(right - left) + kotlin.math.abs(bottom - top)
        val shadow = ((.88f - luminance[index]) / .70f).coerceIn(0f, 1f)
        (shadow * shadow * (3f - 2f * shadow) + edge * 1.3f).coerceIn(0f, 1f)
    }
}

internal fun sandRowProgress(progress: Float, row: Int): Float = (progress * 8f - row).coerceIn(0f, 1f)

internal fun nextVisualMode(current: Int, forward: Boolean): Int {
    val index = exclusiveVisualModes.indexOfFirst { it.second == current }
    return exclusiveVisualModes[(index + if (forward) 1 else -1).mod(exclusiveVisualModes.size)].second
}

internal fun isHorizontalVisualSwipe(deltaX: Float, deltaY: Float, threshold: Float): Boolean =
    kotlin.math.abs(deltaX) >= threshold && kotlin.math.abs(deltaX) > kotlin.math.abs(deltaY) * 1.25f

internal fun isVerticalGraphSwipe(deltaX: Float, deltaY: Float, threshold: Float): Boolean =
    kotlin.math.abs(deltaY) >= threshold && kotlin.math.abs(deltaY) > kotlin.math.abs(deltaX) * 1.25f

internal fun nextGraphStyle(current: Int, forward: Boolean): Int =
    (current + if (forward) 1 else -1).mod(graphStyleKeys.size)

internal fun nextNatureVisual(current: Int, forward: Boolean): Int =
    (current.coerceIn(natureVisualKeys.indices) + if (forward) 1 else -1).mod(natureVisualKeys.size)

/** 旧版四个自然效果已合并为模式 20；保留旧模式到内部场景的映射以兼容旧配方。 */
internal fun normalizeVisualMode(mode: Int): Pair<Int, Int?> =
    legacyNatureVisualScenes[mode]?.let { NATURE_MERGED_MODE to it } ?: (mode to null)

internal fun isVisualModeSupported(mode: Int): Boolean =
    exclusiveVisualModes.any { it.second == mode } || mode in legacyNatureVisualScenes

internal fun spectrumBinHz(band: Int, count: Int = SPECTRUM_BIN_COUNT, sampleRate: Int = 44100): Double {
    require(count > 0 && sampleRate > 0)
    val maxHz = minOf(SPECTRUM_MAX_HZ, sampleRate * .5 * .98)
    val fraction = band.coerceIn(0, count - 1).toDouble() / (count - 1).coerceAtLeast(1)
    return SPECTRUM_MIN_HZ * Math.pow(maxHz / SPECTRUM_MIN_HZ, fraction)
}

internal fun spectrumColumnLevel(spectrum: DoubleArray, column: Int, columns: Int): Float {
    require(columns > 0)
    if (spectrum.isEmpty()) return 0f
    val start = column.coerceIn(0, columns - 1) * spectrum.size / columns
    val end = ((column + 1) * spectrum.size / columns).coerceAtLeast(start + 1).coerceAtMost(spectrum.size)
    var value = 0.0
    for (index in start until end) value = maxOf(value, spectrum[index])
    return value.toFloat().coerceIn(0f, 1f)
}

/**
 * 按真实音频帧连续生成声谱行：每个 33ms 音频周期恰好一行，不依赖 PCM 包大小或 UI 到达节奏。
 * 参考 Spectroid：Blackman-Harris 窗、固定 FFT 归一化、-135.46 dB 到 0 dB 映射与 0.30 平滑；
 * 显示端平方压暗，避免正常播放时中低能量铺满高亮色。
 */
internal class SpectrogramAnalyzer(
    private val columns: Int = SPECTROGRAM_COLUMNS,
    val windowSize: Int = SPECTROGRAM_WINDOW_FRAMES,
    private val intervalNs: Long = SPECTROGRAM_INTERVAL_NS
) {
    init {
        require(columns > 0 && windowSize >= 2 && windowSize and (windowSize - 1) == 0)
    }

    private var rate = 44100
    var hopFrames = hopFramesFor(rate, intervalNs)
        private set
    private var bandRatio = bandRatioFor(rate, columns)
    private val window = FloatArray(windowSize) { index ->
        val angle = 2.0 * PI * index / (windowSize - 1)
        (0.35875 - 0.48829 * kotlin.math.cos(angle) + 0.14128 * kotlin.math.cos(2.0 * angle)
            - 0.01168 * kotlin.math.cos(3.0 * angle)).toFloat()
    }
    private val ring = FloatArray(windowSize)
    private var writeIndex = 0
    private var filled = 0
    private var sinceRow = 0
    private var dcAverage = 0f
    private val dcInputGain = 1f / (windowSize * 9)
    private val dcFeedback = 1f - dcInputGain
    private val real = FloatArray(windowSize)
    private val imaginary = FloatArray(windowSize)
    private val bitReverse = IntArray(windowSize)
    private val cosTable = FloatArray(windowSize / 2) { kotlin.math.cos(2.0 * PI * it / windowSize).toFloat() }
    private val sinTable = FloatArray(windowSize / 2) { kotlin.math.sin(2.0 * PI * it / windowSize).toFloat() }
    private val power = FloatArray(windowSize / 2 + 1)
    private val smoothed = FloatArray(columns) { SPECTROGRAM_MIN_DB }

    init {
        val bits = Integer.numberOfTrailingZeros(windowSize)
        for (index in 0 until windowSize) {
            bitReverse[index] = Integer.reverse(index) ushr (32 - bits)
        }
    }

    fun setSampleRate(value: Int) {
        val clamped = value.coerceIn(8000, 192000)
        if (clamped == rate) return
        rate = clamped
        hopFrames = hopFramesFor(clamped, intervalNs)
        bandRatio = bandRatioFor(clamped, columns)
        reset()
    }

    fun reset() {
        ring.fill(0f)
        writeIndex = 0
        filled = 0
        sinceRow = 0
        dcAverage = 0f
        smoothed.fill(SPECTROGRAM_MIN_DB)
    }

    /** 追加立体声 16-bit PCM，按音频帧节拍返回新生成的声谱行。 */
    fun addPcm(data: ByteArray, bytes: Int, onRow: (ByteArray) -> Unit): Int {
        val limit = minOf(bytes, data.size).coerceAtLeast(0)
        val frames = limit / 4
        if (frames <= 0) return 0
        var produced = 0
        val row = ByteArray(columns)
        var offset = 0
        for (frame in 0 until frames) {
            val left = ((data[offset].toInt() and 0xff) or (data[offset + 1].toInt() shl 8)).toShort().toInt()
            val right = ((data[offset + 2].toInt() and 0xff) or (data[offset + 3].toInt() shl 8)).toShort().toInt()
            offset += 4
            val mono = (left + right) * (0.5f / 32768f)
            ring[writeIndex] = mono - dcAverage
            dcAverage = dcAverage * dcFeedback + mono * dcInputGain
            writeIndex++
            if (writeIndex == windowSize) writeIndex = 0
            if (filled < windowSize) {
                filled++
                if (filled < windowSize) continue
                sinceRow = hopFrames
            } else {
                sinceRow++
            }
            if (sinceRow >= hopFrames) {
                sinceRow -= hopFrames
                analyzeRow(row)
                onRow(row.copyOf())
                produced++
            }
        }
        return produced
    }

    private fun analyzeRow(row: ByteArray) {
        var index = writeIndex
        for (i in 0 until windowSize) {
            real[i] = ring[index] * window[i]
            imaginary[i] = 0f
            index++
            if (index == windowSize) index = 0
        }
        fft()
        val half = windowSize / 2
        val normalization = 4f / (windowSize * windowSize)
        for (i in 0..half) {
            power[i] = (real[i] * real[i] + imaginary[i] * imaginary[i]) * normalization
        }
        power[0] = 0f
        for (column in 0 until columns) {
            val hz = spectrumBinHz(column, columns, rate)
            val centerBin = (hz * windowSize / rate).coerceIn(0.0, half.toDouble()).toFloat()
            val sample = maxOf(2.842170943040401E-14f, bandPower(centerBin))
            val db = (10.0 * kotlin.math.ln(sample.toDouble()) / kotlin.math.ln(10.0)).toFloat()
                .coerceIn(SPECTROGRAM_MIN_DB, 0f)
            val levelDb = smoothed[column] * 0.30f + db * 0.70f
            smoothed[column] = levelDb
            val linear = ((levelDb - SPECTROGRAM_MIN_DB) / -SPECTROGRAM_MIN_DB).coerceIn(0f, 1f)
            val level = linear * linear
            row[column] = (level * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
        }
    }

    private fun bandPower(centerBin: Float): Float {
        val half = windowSize / 2
        val root = kotlin.math.sqrt(bandRatio).toFloat()
        val low = (centerBin / root).coerceIn(0f, half.toFloat())
        val high = (centerBin * root).coerceIn(0f, half.toFloat())
        if (high - low < 1f) {
            val lower = centerBin.toInt().coerceIn(0, half)
            val upper = (lower + 1).coerceAtMost(half)
            val fraction = (centerBin - lower).coerceIn(0f, 1f)
            return power[lower] * (1f - fraction) + power[upper] * fraction
        }
        val start = kotlin.math.floor(low.toDouble()).toInt().coerceIn(0, half)
        val end = kotlin.math.ceil(high.toDouble()).toInt().coerceIn(start, half)
        var sum = 0f
        var weight = 0f
        for (bin in start..end) {
            val center = bin.toFloat()
            val overlap = (minOf(high, center + 0.5f) - maxOf(low, center - 0.5f)).coerceAtLeast(0f)
            if (overlap > 0f) {
                sum += power[bin] * overlap
                weight += overlap
            }
        }
        if (weight <= 0f) return 0f
        return sum / weight
    }

    private fun fft() {
        val n = windowSize
        for (i in 0 until n) {
            val j = bitReverse[i]
            if (j > i) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = ti
            }
        }
        var length = 2
        while (length <= n) {
            val half = length shr 1
            val step = n / length
            var start = 0
            while (start < n) {
                var k = 0
                while (k < half) {
                    val twiddle = k * step
                    val wr = cosTable[twiddle]
                    val wi = -sinTable[twiddle]
                    val a = start + k
                    val b = a + half
                    val tr = real[b] * wr - imaginary[b] * wi
                    val ti = real[b] * wi + imaginary[b] * wr
                    real[b] = real[a] - tr
                    imaginary[b] = imaginary[a] - ti
                    real[a] += tr
                    imaginary[a] += ti
                    k++
                }
                start += length
            }
            length = length shl 1
        }
    }

    private companion object {
        fun hopFramesFor(sampleRate: Int, intervalNs: Long = SPECTROGRAM_INTERVAL_NS): Int =
            (sampleRate.toDouble() * intervalNs / 1_000_000_000.0)
                .toInt().coerceAtLeast(1)

        fun bandRatioFor(sampleRate: Int, columns: Int): Double {
            val maxHz = minOf(SPECTRUM_MAX_HZ, sampleRate * .5 * .98)
            return Math.pow(maxHz / SPECTRUM_MIN_HZ, 1.0 / (columns - 1).coerceAtLeast(1))
        }
    }
}

internal fun blendVisualColor(first: Int, second: Int, ratio: Float): Int {
    val t = ratio.coerceIn(0f, 1f)
    fun channel(shift: Int): Int {
        val a = (first shr shift) and 0xff
        val b = (second shr shift) and 0xff
        return (a + (b - a) * t).toInt().coerceIn(0, 255)
    }
    return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

internal fun visualTitleKey(mode: Int): String = when (mode) {
    STAFF_MODE -> "visual.staff"
    1 -> "visual.spectrogram"
    2 -> "visual.particles"
    3 -> "visual.travel"
    34 -> "visual.dream"
    in 35..38, 40 -> exclusiveVisualModes.firstOrNull { it.second == mode }?.first ?: "analysis"
    5 -> "visual.3d.title"
    6 -> "visual.water.title"
    7 -> "visual.strings.title"
    8 -> "visual.stars.title"
    10 -> "visual.constellation.title"
    11 -> "visual.radial.title"
    12 -> "visual.ribbon.title"
    13 -> "visual.rain.title"
    14 -> "visual.starburst.title"
    15 -> "visual.filaments.title"
    16 -> "visual.orbits.title"
    17 -> "visual.seasons.title"
    NATURE_MERGED_MODE, 21, 23, 25 -> "visual.nature"
    in 18..33 -> exclusiveVisualModes.firstOrNull { it.second == mode }?.first ?: "analysis"
    else -> "analysis"
}

internal const val SPATIAL_CURVE_MODE = -2
internal const val STAFF_MODE = -5

internal fun visualizerPanel(state: Pair<Boolean, Int>): Int = when {
    !state.first -> 0
    state.second == SPATIAL_CURVE_MODE -> 1
    state.second == SPATIAL_AVATAR_MODE -> 0
    state.second == STAFF_MODE -> 5
    state.second == 1 -> 3
    else -> 2
}

/** 首页左右滑动的固定顺序：立体空间、音频分析、五线谱、图谱、声谱，之后是其余效果。 */
internal val visualizerSwipeStates = listOf(
    true to SPATIAL_AVATAR_MODE,
    false to 0,
    true to STAFF_MODE,
    true to 4,
    true to 1
) + exclusiveVisualModes.map { true to it.second }
    .filter { it.second !in setOf(SPATIAL_AVATAR_MODE, 4, 1, 39) } +
    listOf(true to 39, true to SPATIAL_CURVE_MODE)

internal fun nextVisualizerState(exclusive: Boolean, mode: Int, forward: Boolean): Pair<Boolean, Int> {
    val current = exclusive to mode
    val index = visualizerSwipeStates.indexOf(current).takeIf { it >= 0 } ?: 0
    return visualizerSwipeStates[(index + if (forward) 1 else -1).mod(visualizerSwipeStates.size)]
}

internal fun videoFrameCount(durationUs: Long): Long = (durationUs * 30 + 999_999) / 1_000_000
internal fun videoFrameTimeUs(frame: Long): Long = frame * 1_000_000 / 30
internal fun outroFormationProgress(elapsed: Float, duration: Float): Float {
    val progress = (elapsed / (duration * .85f).coerceAtLeast(.1f)).coerceIn(0f, 1f)
    return progress * progress * (3f - 2f * progress)
}

internal fun videoPreviewTail(first: Long, frames: Long, sampleRate: Int, seconds: Int): Pair<Long, Long> {
    require(first >= 0 && frames > 0 && sampleRate > 0 && seconds > 0)
    val length = minOf(frames, seconds.toLong() * sampleRate)
    return first + frames - length to length
}

internal fun videoClipFrames(totalFrames: Long, sampleRate: Int, startSeconds: Double, durationSeconds: Double): Pair<Long, Long> {
    require(totalFrames > 0 && sampleRate > 0 && startSeconds.isFinite() && durationSeconds.isFinite())
    require(startSeconds >= 0 && durationSeconds >= 0)
    val first = (startSeconds * sampleRate).toLong()
    require(first < totalFrames)
    val count = if (durationSeconds > 0) minOf(totalFrames - first, (durationSeconds * sampleRate).toLong()) else totalFrames - first
    require(count > 0)
    return first to count
}

internal fun dreamScene(epoch: Int): Int {
    var value = (epoch / 4) * 0x45d9f3b + 0x12345
    value = (value xor (value ushr 16)) * 0x45d9f3b
    val offset = ((value xor (value ushr 16)).ushr(1) % 2) * 2
    return (offset + epoch) % 4
}

internal const val DREAM_SCENE_SECONDS = 7.0

internal fun dreamBlend(seconds: Double): Float {
    val progress = (seconds / DREAM_SCENE_SECONDS).mod(1.0).toFloat()
    val transition = ((progress - .55f) / .45f).coerceIn(0f, 1f)
    return transition * transition * (3f - 2f * transition)
}

internal fun seasonHeight(horizontal: Float, depth: Float, seconds: Double, energy: Float): Float {
    val position = horizontal + seconds * .035 + depth * .24
    val angle = position * 2.0 * PI
    val broad = .5 + .5 * kotlin.math.cos(angle - .8)
    val second = .5 + .5 * kotlin.math.cos(angle * 2.0 + depth * 2.4 + .7)
    val detail = kotlin.math.sin(angle * 5.0 + depth * 5.0) * .025 +
        kotlin.math.sin(angle * 9.0 - depth * 8.0) * .012
    val swell = 1.0 + .10 * sin(seconds * .24 + depth * 2.0) + energy.coerceIn(0f, 1f) * .14
    return ((broad * broad * .34 + second * second * .17 + detail) * swell).toFloat()
}

internal fun stringDisplacement(fraction: Float, seconds: Double, strength: Float, harmonic: Int): Float {
    if (fraction <= 0f || fraction >= 1f) return 0f
    return (sin(fraction * PI) * sin(fraction * PI * harmonic - seconds * (12.0 + harmonic * 2.0)) *
        strength.coerceIn(0f, 1f)).toFloat()
}

internal class SpectrumTerrainHistory(val rows: Int = 15, val columns: Int = 48) {
    private val levels = Array(rows) { FloatArray(columns) }
    private var head = -1
    private var lastSampleNs = 0L
    var size = 0
        private set

    fun accept(spectrum: DoubleArray, nowNs: Long) {
        if (spectrum.isEmpty() || (size > 0 && nowNs - lastSampleNs < 100_000_000L)) return
        head = (head + 1) % rows
        for (column in 0 until columns) {
            levels[head][column] = spectrum[column * spectrum.lastIndex / (columns - 1)].toFloat()
        }
        size = (size + 1).coerceAtMost(rows)
        lastSampleNs = nowNs
    }

    operator fun get(age: Int, column: Int): Float = levels[(head - age).mod(rows)][column]

    fun clear() {
        head = -1
        size = 0
        lastSampleNs = 0L
    }
}
