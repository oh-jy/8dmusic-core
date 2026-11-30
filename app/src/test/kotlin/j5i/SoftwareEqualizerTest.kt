package j5i.spatial8d.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class SoftwareEqualizerTest {
    @Test fun zeroGainsLeavePcmUntouched() {
        val source = tone(1_000.0)
        val output = source.copyOf()
        SoftwareEqualizer().process(output, FRAMES, RATE, IntArray(5))
        assertContentEquals(source, output)
    }

    @Test fun bassBoostRaisesLowFrequencyEnergy() {
        val source = tone(60.0)
        val output = source.copyOf()
        SoftwareEqualizer().process(output, FRAMES, RATE, intArrayOf(12, 0, 0, 0, 0))
        assertTrue(rms(output) > rms(source) * 2.0)
    }

    @Test fun trebleCutLowersHighFrequencyEnergy() {
        val source = tone(14_000.0)
        val output = source.copyOf()
        SoftwareEqualizer().process(output, FRAMES, RATE, intArrayOf(0, 0, 0, 0, -12))
        assertTrue(rms(output) < rms(source) * 0.6)
    }

    @Test fun bypassClearsHistoryBeforeReenablingSamePreset() {
        val equalizer = SoftwareEqualizer()
        val gains = intArrayOf(12, 0, 0, 0, 0)
        equalizer.process(tone(60.0), FRAMES, RATE, gains)
        val bypass = tone(1_000.0)
        val original = bypass.copyOf()
        equalizer.process(bypass, FRAMES, RATE, IntArray(5))
        assertContentEquals(original, bypass)
        val silence = ByteArray(1024 * 4)
        equalizer.process(silence, 1024, RATE, gains)
        assertContentEquals(ByteArray(silence.size), silence)
    }

    private fun tone(frequency: Double): ByteArray {
        val buffer = ByteArray(FRAMES * 4)
        for (frame in 0 until FRAMES) {
            val value = (sin(2.0 * PI * frequency * frame / RATE) * 0.2 * 32767.0).toInt()
            val offset = frame * 4
            buffer[offset] = (value and 0xff).toByte()
            buffer[offset + 1] = ((value shr 8) and 0xff).toByte()
            buffer[offset + 2] = (value and 0xff).toByte()
            buffer[offset + 3] = ((value shr 8) and 0xff).toByte()
        }
        return buffer
    }

    private fun rms(buffer: ByteArray): Double {
        var sum = 0.0
        var offset = 0
        while (offset < buffer.size) {
            val sample = ((buffer[offset + 1].toInt() shl 8) or
                (buffer[offset].toInt() and 0xff)).toShort() / 32768.0
            sum += sample * sample
            offset += 4
        }
        return sqrt(sum / (buffer.size / 4))
    }

    private companion object {
        const val RATE = 44_100
        const val FRAMES = RATE
    }
}
