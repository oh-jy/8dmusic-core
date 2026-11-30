package j5i.spatial8d.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 直接作用于最终输出的 5 段峰值均衡器。
 * 不依赖设备 AudioEffect 实现，避免部分 ROM 上效果器创建成功但没有实际处理。
 */
internal class SoftwareEqualizer {
    private class Biquad {
        var b0 = 1.0
        var b1 = 0.0
        var b2 = 0.0
        var a1 = 0.0
        var a2 = 0.0
    }

    private val filters = Array(BANDS.size) { Biquad() }
    private val states = Array(2) { Array(BANDS.size) { DoubleArray(4) } }
    private var cachedRate = 0
    private var cachedGains = IntArray(BANDS.size)

    fun process(buffer: ByteArray, frames: Int, sampleRate: Int, gains: IntArray) {
        if (frames <= 0 || gains.size < BANDS.size) return
        if (sampleRate != cachedRate || !gains.contentEquals(cachedGains)) {
            cachedRate = sampleRate
            gains.copyInto(cachedGains)
            design(sampleRate, gains)
            states.forEach { channel -> channel.forEach { it.fill(0.0) } }
        }
        if (gains.all { it == 0 }) return

        var offset = 0
        repeat(frames) {
            val left = readSample(buffer, offset)
            val right = readSample(buffer, offset + 2)
            val outLeft = processSample(left, 0)
            val outRight = processSample(right, 1)
            writeSample(buffer, offset, outLeft)
            writeSample(buffer, offset + 2, outRight)
            offset += 4
        }
    }

    private fun processSample(input: Double, channel: Int): Double {
        var value = input
        for (band in filters.indices) {
            val biquad = filters[band]
            if (biquad.b0 == 1.0 && biquad.b1 == 0.0 && biquad.b2 == 0.0) continue
            val state = states[channel][band]
            val output = biquad.b0 * value + biquad.b1 * state[0] + biquad.b2 * state[1] -
                biquad.a1 * state[2] - biquad.a2 * state[3]
            state[1] = state[0]
            state[0] = value
            state[3] = state[2]
            state[2] = output
            value = output
        }
        return value.coerceIn(-1.0, 1.0)
    }

    private fun design(sampleRate: Int, gains: IntArray) {
        for (band in BANDS.indices) {
            val filter = filters[band]
            val gain = gains[band].toDouble()
            if (gain == 0.0) {
                filter.b0 = 1.0
                filter.b1 = 0.0
                filter.b2 = 0.0
                filter.a1 = 0.0
                filter.a2 = 0.0
                continue
            }
            val frequency = BANDS[band].coerceAtMost(sampleRate * 0.45)
            val omega = 2.0 * PI * frequency / sampleRate
            val alpha = sin(omega) / (2.0 * Q)
            val a = 10.0.pow(gain / 40.0)
            val a0 = 1.0 + alpha / a
            filter.b0 = (1.0 + alpha * a) / a0
            filter.b1 = (-2.0 * cos(omega)) / a0
            filter.b2 = (1.0 - alpha * a) / a0
            filter.a1 = (-2.0 * cos(omega)) / a0
            filter.a2 = (1.0 - alpha / a) / a0
        }
    }

    private fun readSample(buffer: ByteArray, offset: Int): Double {
        val bits = ((buffer[offset + 1].toInt() shl 8) or (buffer[offset].toInt() and 0xff)).toShort()
        return bits / 32768.0
    }

    private fun writeSample(buffer: ByteArray, offset: Int, value: Double) {
        val sample = (value.coerceIn(-1.0, 1.0) * 32767.0).roundToInt().coerceIn(-32768, 32767)
        buffer[offset] = (sample and 0xff).toByte()
        buffer[offset + 1] = ((sample shr 8) and 0xff).toByte()
    }

    private companion object {
        val BANDS = doubleArrayOf(60.0, 230.0, 910.0, 3_600.0, 14_000.0)
        const val Q = 1.0
    }
}
