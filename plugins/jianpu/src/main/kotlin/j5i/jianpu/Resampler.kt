package j5i.jianpu

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

class FloatBuilder(capacity: Int = 4096) {
    private var data = FloatArray(capacity)
    var size: Int = 0
        private set

    fun add(value: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = value
    }

    fun addAll(values: FloatArray, offset: Int, count: Int) {
        if (size + count > data.size) {
            var capacity = data.size
            while (capacity < size + count) capacity *= 2
            data = data.copyOf(capacity)
        }
        System.arraycopy(values, offset, data, size, count)
        size += count
    }

    fun toArray(): FloatArray = data.copyOf(size)
}

/**
 * Streaming band-limited sinc resampler. Input may arrive in arbitrary chunks; output is
 * accumulated at the target rate. Edge samples are zero-padded by the filter radius.
 */
class StreamingResampler(private val sourceRate: Int, private val targetRate: Int = 22050) {
    private val radius = 8
    private val cutoff = min(1.0, targetRate.toDouble() / sourceRate) * 0.95
    private val output = FloatBuilder(maxOf(4096, targetRate * 4))
    private var buffer = FloatArray(16384)
    private var head = 0
    private var tail = 0
    private var bufferStart = 0L
    private var totalInput = 0L
    private var availableEnd = 0L
    private var nextOutput = 0L
    private var finished = false

    val outputSize: Int get() = output.size

    fun append(values: FloatArray, offset: Int = 0, count: Int = values.size - offset) {
        require(!finished)
        if (count <= 0) return
        if (sourceRate == targetRate) {
            output.addAll(values, offset, count)
            totalInput += count
            availableEnd = totalInput
            return
        }
        ensureCapacity(tail + count)
        System.arraycopy(values, offset, buffer, tail, count)
        tail += count
        totalInput += count
        availableEnd = totalInput
        produce(Long.MAX_VALUE)
        dropConsumed()
    }

    fun finish(): FloatArray {
        if (finished) return output.toArray()
        finished = true
        if (sourceRate == targetRate) return output.toArray()
        val expected = (totalInput.toDouble() * targetRate / sourceRate).roundToLong()
        val padding = radius
        ensureCapacity(tail + padding)
        for (i in 0 until padding) buffer[tail + i] = 0f
        tail += padding
        availableEnd += padding
        produce(expected)
        return output.toArray()
    }

    private fun ensureCapacity(required: Int) {
        if (required <= buffer.size) return
        if (head > 0) {
            val remaining = tail - head
            val copy = FloatArray(maxOf(required - head, remaining * 2, buffer.size))
            System.arraycopy(buffer, head, copy, 0, remaining)
            buffer = copy
            tail = remaining
            head = 0
            return
        }
        var capacity = buffer.size
        while (capacity < required) capacity *= 2
        buffer = buffer.copyOf(capacity)
    }

    private fun produce(limit: Long) {
        while (nextOutput < limit) {
            val position = nextOutput.toDouble() * sourceRate / targetRate
            val center = floor(position).toLong()
            val right = center + radius
            if (right >= availableEnd) break
            val fraction = position - center
            var sum = 0.0
            var norm = 0.0
            for (k in -radius + 1..radius) {
                val x = k - fraction
                val weight = sinc(cutoff * x) * blackman(x / radius)
                norm += weight
                val global = center + k
                if (global in 0 until availableEnd) {
                    val index = head + (global - bufferStart).toInt()
                    if (index in head until tail) sum += buffer[index] * weight
                }
            }
            output.add(if (norm != 0.0) (sum / norm).toFloat() else 0f)
            nextOutput++
        }
    }

    private fun dropConsumed() {
        if (nextOutput == 0L) return
        val nextPosition = nextOutput.toDouble() * sourceRate / targetRate
        val keepFrom = floor(nextPosition).toLong() - radius + 1
        while (head < tail && bufferStart < keepFrom) {
            head++
            bufferStart++
        }
        if (head > 8192) {
            val remaining = tail - head
            System.arraycopy(buffer, head, buffer, 0, remaining)
            tail = remaining
            head = 0
        }
    }

    private fun sinc(x: Double): Double = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)

    private fun blackman(u: Double): Double =
        if (abs(u) >= 1.0) 0.0 else 0.42 + 0.5 * cos(PI * u) + 0.08 * cos(2.0 * PI * u)

    companion object {
        fun resample(input: FloatArray, sourceRate: Int, targetRate: Int = 22050): FloatArray {
            val resampler = StreamingResampler(sourceRate, targetRate)
            resampler.append(input)
            return resampler.finish()
        }
    }
}
