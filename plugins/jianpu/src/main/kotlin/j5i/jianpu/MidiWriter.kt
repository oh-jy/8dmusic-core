package j5i.jianpu

import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Minimal Standard MIDI File (format 0) writer for raw and quantized note events. */
object MidiWriter {
    private const val DIVISION = 480
    private const val STEPS_PER_QUARTER = 4
    private const val TICKS_PER_STEP = DIVISION / STEPS_PER_QUARTER

    private data class Event(val tick: Int, val order: Int, val data: ByteArray)

    fun writeRaw(notes: List<NoteEvent>, bpm: Int, title: String = "Basic Pitch"): ByteArray {
        val safeBpm = bpm.coerceIn(40, 240)
        val ticksPerSecond = DIVISION * safeBpm / 60.0
        val events = ArrayList<Event>()
        for (note in notes) {
            if (note.end <= note.start || note.start < 0) continue
            val startTick = (note.start * ticksPerSecond).roundToInt().coerceAtLeast(0)
            val endTick = maxOf(startTick + 1, (note.end * ticksPerSecond).roundToInt())
            val velocity = (note.amplitude.coerceIn(0f, 1f) * 127f).roundToInt().coerceIn(1, 127)
            events += Event(startTick, 1, byteArrayOf(0x90.toByte(), note.midi.coerceIn(0, 127).toByte(), velocity.toByte()))
            events += Event(endTick, 0, byteArrayOf(0x80.toByte(), note.midi.coerceIn(0, 127).toByte(), 0))
        }
        return build(safeBpm, title, events)
    }

    fun writeQuantized(score: Score, title: String = "Jianpu"): ByteArray {
        val events = ArrayList<Event>()
        for (note in score.notes) {
            val startTick = note.startStep * TICKS_PER_STEP
            val endTick = (note.startStep + note.durationSteps) * TICKS_PER_STEP
            val velocity = (note.amplitude.coerceIn(0f, 1f) * 127f).roundToInt().coerceIn(1, 127)
            events += Event(startTick, 1, byteArrayOf(0x90.toByte(), note.midi.coerceIn(0, 127).toByte(), velocity.toByte()))
            events += Event(endTick, 0, byteArrayOf(0x80.toByte(), note.midi.coerceIn(0, 127).toByte(), 0))
        }
        return build(score.bpm, title, events)
    }

    private fun build(bpm: Int, title: String, events: List<Event>): ByteArray {
        val track = ByteArrayOutputStream()
        writeMeta(track, 0x03, title.toByteArray(Charsets.UTF_8))
        val tempo = (60_000_000.0 / bpm.coerceIn(40, 240)).roundToInt()
        writeMeta(track, 0x51, byteArrayOf((tempo shr 16).toByte(), (tempo shr 8).toByte(), tempo.toByte()))
        writeMeta(track, 0x58, byteArrayOf(4, 2, 24, 8))
        writeVarLen(track, 0)
        track.write(0xC0)
        track.write(0)

        val sorted = events.sortedWith(compareBy<Event> { it.tick }.thenBy { it.order })
        var lastTick = 0
        for (event in sorted) {
            val tick = maxOf(event.tick, lastTick)
            writeVarLen(track, tick - lastTick)
            track.write(event.data)
            lastTick = tick
        }
        writeVarLen(track, 0)
        track.write(0xFF)
        track.write(0x2F)
        track.write(0x00)

        val trackBytes = track.toByteArray()
        val output = ByteArrayOutputStream()
        output.write("MThd".toByteArray(Charsets.US_ASCII))
        writeInt32(output, 6)
        writeInt16(output, 0)
        writeInt16(output, 1)
        writeInt16(output, DIVISION)
        output.write("MTrk".toByteArray(Charsets.US_ASCII))
        writeInt32(output, trackBytes.size)
        output.write(trackBytes)
        return output.toByteArray()
    }

    private fun writeMeta(out: ByteArrayOutputStream, type: Int, data: ByteArray) {
        writeVarLen(out, 0)
        out.write(0xFF)
        out.write(type)
        writeVarLen(out, data.size)
        out.write(data)
    }

    private fun writeVarLen(out: ByteArrayOutputStream, value: Int) {
        var buffer = value and 0x7f
        var remaining = value ushr 7
        val bytes = ArrayList<Int>(4)
        while (remaining > 0) {
            bytes += buffer or 0x80
            buffer = remaining and 0x7f
            remaining = remaining ushr 7
        }
        bytes += buffer
        for (i in bytes.indices.reversed()) out.write(bytes[i])
    }

    private fun writeInt16(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 8) and 0xff)
        out.write(value and 0xff)
    }

    private fun writeInt32(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 24) and 0xff)
        out.write((value shr 16) and 0xff)
        out.write((value shr 8) and 0xff)
        out.write(value and 0xff)
    }
}
