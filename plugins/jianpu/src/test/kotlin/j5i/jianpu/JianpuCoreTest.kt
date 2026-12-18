package j5i.jianpu

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JianpuCoreTest {
    private fun sine(frequency: Double, sampleRate: Int, seconds: Double, amplitude: Double = 0.8): FloatArray {
        val count = (sampleRate * seconds).toInt()
        return FloatArray(count) { (amplitude * sin(2.0 * PI * frequency * it / sampleRate)).toFloat() }
    }

    @Test fun resamplesAndStreamsConsistently() {
        val input = sine(440.0, 44100, 1.0)
        val whole = StreamingResampler.resample(input, 44100, 22050)
        assertEquals(22050, whole.size)
        val rms = sqrt(whole.sumOf { (it * it).toDouble() } / whole.size)
        assertTrue(abs(rms - 0.8 / sqrt(2.0)) < 0.03, "rms=$rms")

        val streaming = StreamingResampler(44100, 22050)
        var offset = 0
        while (offset < input.size) {
            val count = minOf(4096, input.size - offset)
            streaming.append(input, offset, count)
            offset += count
        }
        val chunked = streaming.finish()
        assertEquals(whole.size, chunked.size)
        var maxDiff = 0.0
        for (i in whole.indices) maxDiff = maxOf(maxDiff, abs(whole[i] - chunked[i]).toDouble())
        assertTrue(maxDiff < 1e-4, "maxDiff=$maxDiff")
    }

    @Test fun decodesSimpleNoteEvents() {
        val frames = FloatArray(100 * 88)
        val onsets = FloatArray(100 * 88)
        val pitch = 69 - 21
        for (t in 10 until 40) frames[t * 88 + pitch] = 0.8f
        onsets[10 * 88 + pitch] = 0.9f
        val notes = NoteDecoder.decode(frames, onsets, 100, inferOnsets = false)
        assertEquals(1, notes.size)
        assertEquals(69, notes[0].midi)
        assertEquals(10, notes[0].startFrame)
        assertEquals(40, notes[0].endFrame)
        assertTrue(abs(notes[0].amplitude - 0.8f) < 1e-4f)
    }

    @Test fun quantizesMelodyAndRendersOutputs() {
        val events = listOf(
            NoteEvent(0.0, 0.5, 60, 0.9f),
            NoteEvent(0.5, 1.0, 62, 0.8f),
            NoteEvent(1.0, 1.5, 64, 0.7f),
            NoteEvent(1.5, 2.0, 65, 0.6f),
        )
        val score = MusicTheory.quantize(events, 120)
        assertEquals(120, score.bpm)
        assertEquals(0, score.keyTonic)
        assertEquals(16, score.totalSteps)
        assertEquals(listOf(60, 62, 64, 65), score.notes.map { it.midi })
        assertEquals(listOf(4, 4, 4, 4), score.notes.map { it.durationSteps })

        val svg = JianpuSvg.render(score, "测试")
        assertContains(svg, "1=C")
        assertContains(svg, "♩=120")
        assertContains(svg, ">1</text>")
        assertContains(svg, ">2</text>")
        assertContains(svg, ">3</text>")
        assertContains(svg, ">4</text>")

        val xml = MusicXmlWriter.write(score, "测试")
        assertContains(xml, "<score-partwise version=\"4.0\">")
        assertContains(xml, "<step>C</step>")
        assertContains(xml, "<step>F</step>")
        assertContains(xml, "<fifths>0</fifths>")

        val midi = MidiWriter.writeQuantized(score, "测试")
        assertEquals("MThd", String(midi, 0, 4, Charsets.US_ASCII))
        assertEquals("MTrk", String(midi, 14, 4, Charsets.US_ASCII))
    }

    @Test fun quantizesPreviewOnAbsoluteMeasureGrid() {
        val events = listOf(
            NoteEvent(0.0, 0.5, 60, 0.9f),
            NoteEvent(1.0, 1.5, 62, 0.8f),
        )
        val quantized = MusicTheory.quantizeWindow(events, 120, clipStartSeconds = 5.0)
        assertEquals(4_000L, quantized.startOffsetMs)
        assertEquals(120, quantized.score.bpm)
        assertEquals(listOf(60, 62), quantized.score.notes.map { it.midi })
        assertEquals(listOf(8, 16), quantized.score.notes.map { it.startStep })
        assertEquals(listOf(4, 4), quantized.score.notes.map { it.durationSteps })
        assertEquals(32, quantized.score.totalSteps)
    }

    @Test fun previewWindowCoversPlaybackNeighborhood() {
        assertEquals(0L to 10_000L, JianpuPlugin.previewBounds(0L))
        assertEquals(5_000L to 20_000L, JianpuPlugin.previewBounds(10_000L))
        assertEquals(15_000L to 30_000L, JianpuPlugin.previewBounds(20_000L))
    }

    @Test fun previewWindowQuantizationCanPinContinuationKeyAndGrid() {
        val events = listOf(
            NoteEvent(0.0, 0.5, 60, 0.9f),
            NoteEvent(0.5, 1.0, 64, 0.9f),
            NoteEvent(1.0, 1.5, 67, 0.9f),
        )
        val auto = MusicTheory.quantizeWindow(events, 120, clipStartSeconds = 5.0)
        assertEquals(0, auto.score.keyTonic)
        val pinned = MusicTheory.quantizeWindow(events, 120, clipStartSeconds = 15.0, keyTonic = 9)
        assertEquals(9, pinned.score.keyTonic)
        assertEquals(14_000L, pinned.startOffsetMs)
        assertEquals(120, pinned.score.bpm)
        assertEquals(0, pinned.score.notes.first().startStep - 8)
        assertEquals(4_000L, auto.startOffsetMs)
    }

    @Test fun slicesDecodedPreviewAroundSeekPts() {
        val samples = FloatArray(22_050) { it.toFloat() }
        val window = AudioDecoder.sliceDecodedAudio(
            samples = samples,
            windowStartUs = 119_800_000L,
            requestedStartUs = 120_000_000L,
            requestedEndUs = 120_500_000L,
        )
        assertEquals(120_000L, window.startMs)
        assertEquals(11_025, window.samples.size)
        assertEquals(4_410f, window.samples.first())
        assertEquals(15_434f, window.samples.last())

        assertEquals(
            120_000_000L,
            AudioDecoder.chooseWindowStartPts(0L, 120_000_000L, 120_000_000L),
        )
        assertEquals(
            119_980_000L,
            AudioDecoder.chooseWindowStartPts(119_980_000L, 120_000_000L, 120_000_000L),
        )
    }

    @Test fun splitsNotesAcrossBarlinesWithTies() {
        val notes = listOf(
            QuantizedNote(12, 8, 60, 0.8f),
            QuantizedNote(20, 4, 62, 0.8f),
        )
        val score = Score(notes, 120, 0, 32)
        val measures = buildMeasureSegments(score)
        assertEquals(2, measures.size)
        val first = measures[0]
        assertEquals(2, first.size)
        assertTrue(first[0].midi == null && first[0].durationSteps == 12)
        assertEquals(60, first[1].midi)
        assertEquals(4, first[1].durationSteps)
        assertTrue(first[1].tieToNext)
        val second = measures[1]
        assertEquals(60, second[0].midi)
        assertTrue(second[0].tieFromPrev)
        assertEquals(4, second[0].durationSteps)
        assertEquals(62, second[1].midi)
        assertEquals(4, second[1].durationSteps)
        assertTrue(second[2].midi == null && second[2].durationSteps == 8)
    }

    @Test fun estimatesMajorKeys() {
        fun scale(tonic: Int, intervals: IntArray): List<QuantizedNote> =
            intervals.mapIndexed { index, semitone -> QuantizedNote(index * 4, 4, 60 + tonic + semitone, 0.8f) }
        assertEquals(0, MusicTheory.estimateKey(scale(0, intArrayOf(0, 2, 4, 5, 7, 9, 11))))
        assertEquals(7, MusicTheory.estimateKey(scale(7, intArrayOf(0, 2, 4, 5, 7, 9, 11))))
    }

    @Test fun runsBasicPitchOnSyntheticTone() {
        val model = System.getProperty("jianpu.model") ?: error("missing jianpu.model")
        val sampleRate = 22050
        val seconds = 2.0
        val count = (sampleRate * seconds).toInt()
        val audio = FloatArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val attack = (t / 0.02).coerceAtMost(1.0)
            val decay = kotlin.math.exp(-t * 0.8)
            val envelope = attack * decay
            val frequency = 440.0
            val signal = sin(2 * PI * frequency * t) + 0.5 * sin(4 * PI * frequency * t) + 0.25 * sin(6 * PI * frequency * t)
            (0.35 * envelope * signal).toFloat()
        }
        val output = BasicPitch.run(audio, model)
        assertTrue(output.nFrames > 150)
        val notes = NoteDecoder.decode(output.note, output.onset, output.nFrames)
        assertTrue(notes.isNotEmpty(), "Basic Pitch returned no notes")
        val a4 = notes.filter { it.midi == 69 }
        assertTrue(a4.isNotEmpty(), "No A4 detected; notes=${notes.map { it.midi to BasicPitch.frameToTime(it.startFrame) }}")
        val start = BasicPitch.frameToTime(a4.minOf { it.startFrame })
        assertTrue(start in 0.0..0.6, "A4 start=$start")
    }

    @Test fun writesRawMidiWithPolyphony() {
        val events = listOf(
            NoteEvent(0.0, 0.5, 60, 0.8f),
            NoteEvent(0.0, 0.5, 64, 0.7f),
            NoteEvent(0.5, 1.0, 67, 0.9f),
        )
        val bytes = MidiWriter.writeRaw(events, 120, "raw")
        assertEquals("MThd", String(bytes, 0, 4, Charsets.US_ASCII))
        assertTrue(bytes.size > 40)
    }

    @Test fun alignsLyricsToNotesAndRendersSvgAndMusicXml() {
        val notes = listOf(
            QuantizedNote(0, 4, 60, 0.9f),
            QuantizedNote(4, 4, 62, 0.9f),
            QuantizedNote(8, 4, 64, 0.9f),
            QuantizedNote(12, 4, 65, 0.9f),
        )
        val score = Score(notes, 120, 0, 16)
        val lyrics = listOf(
            LyricPhrase(0L, "你 好"),
            LyricPhrase(1_000L, "世界和平"),
        )
        val slots = LyricAligner.assign(score, lyrics)
        assertEquals(setOf(0, 4, 8, 12), slots.keys)
        assertEquals(listOf("你"), slots.getValue(0).map { it.text })
        assertEquals(listOf("好"), slots.getValue(4).map { it.text })
        assertEquals(listOf("世", "界"), slots.getValue(8).map { it.text })
        assertEquals(listOf(0, 1), slots.getValue(8).map { it.slot })
        assertEquals(listOf(2, 2), slots.getValue(8).map { it.slots })
        assertEquals(listOf("和", "平"), slots.getValue(12).map { it.text })

        val svg = JianpuSvg.render(score, "测试", lyrics)
        assertContains(svg, ">你</text>")
        assertContains(svg, ">界</text>")
        val xml = MusicXmlWriter.write(score, "测试", lyrics)
        assertContains(xml, "<lyric number=\"1\"><syllabic>single</syllabic><text>你</text></lyric>")
        assertContains(xml, "<lyric number=\"2\"><syllabic>single</syllabic><text>界</text></lyric>")
        assertTrue(xml.indexOf("<lyric") > xml.indexOf("<pitch>"))
        assertTrue(!JianpuSvg.render(score, "测试").contains(">你</text>"))
        assertTrue(!MusicXmlWriter.write(score, "测试").contains("<lyric"))
    }
}
