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

internal val exclusiveVisualModes = listOf(
    "visual.spatial_avatar" to SPATIAL_AVATAR_MODE,
    "visual.spectral" to 1, "visual.pcm" to 4, "visual.particles" to 2, "visual.travel" to 3, "visual.dream" to 34,
    "visual.stardustforms" to 38, "visual.gourd" to 40, "visual.morphmesh" to 35, "visual.ringtunnel" to 36, "visual.field" to 37,
    "visual.rain" to 13, "visual.starburst" to 14, "visual.filaments" to 15,
    "visual.orbits" to 16, "visual.seasons" to 17,
    "visual.3d" to 5, "visual.water" to 6, "visual.strings" to 7,
    "visual.stars" to 8, "visual.constellation" to 10,
    "visual.radial" to 11, "visual.ribbon" to 12, "visual.ripples" to 22,
    "visual.leaves" to 18, "visual.snow" to 19, "visual.fire" to 20,
    "visual.lightning" to 21, "visual.clouds" to 23,
    "visual.nebula" to 25, "visual.tunnel" to 26,
    "visual.prism" to 27, "visual.lightpaint" to 28, "visual.vortex" to 29,
    "visual.notes" to 30, "visual.grid" to 31, "visual.metal" to 32,
    "visual.kaleidoscope" to 33, "visual.sand" to 39
)

internal val visualModeGroups = listOf(
    "visual.group.analysis" to setOf(1, 4, 5, 7, 11),
    "visual.group.nature" to setOf(6, 13, 17, 18, 19, 20, 21, 23, 25),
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

internal fun visualTitleKey(mode: Int): String = when (mode) {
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
    in 18..33 -> exclusiveVisualModes.firstOrNull { it.second == mode }?.first ?: "analysis"
    else -> "analysis"
}

internal const val SPATIAL_CURVE_MODE = -2

internal fun visualizerPanel(state: Pair<Boolean, Int>): Int = when {
    !state.first -> 0
    state.second == SPATIAL_CURVE_MODE -> 1
    state.second == SPATIAL_AVATAR_MODE -> 0
    state.second == 1 -> 3
    else -> 2
}

/** 首页左右滑动的固定顺序：立体空间、音频分析、图谱、声谱，之后是其余效果。 */
internal val visualizerSwipeStates = listOf(
    true to SPATIAL_AVATAR_MODE,
    false to 0,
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
