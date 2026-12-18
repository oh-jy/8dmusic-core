package j5i.spatial8d.core

import j5i.spatial8d.core.timbre.InstrumentCatalog
import j5i.spatial8d.core.timbre.InstrumentRenderer
import j5i.spatial8d.core.timbre.TimbreNote
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InstrumentRendererTest {
    private val a4 = TimbreNote(100, 1_200, 69, 0.8)

    @Test fun allPresetsProduceAudibleBoundedAudio() {
        assertEquals(21, InstrumentCatalog.presets.size)
        assertEquals(21, InstrumentCatalog.presets.map { it.id }.toSet().size)
        for (preset in InstrumentCatalog.presets) {
            val samples = InstrumentRenderer.render(listOf(a4), preset, 0, 1_800)
            assertTrue(samples.isNotEmpty(), preset.id)
            assertTrue(samples.all { it != Short.MIN_VALUE && it != Short.MAX_VALUE }, preset.id)
            val rms = kotlin.math.sqrt(samples.sumOf { it.toDouble() * it } / samples.size)
            assertTrue(rms > 200.0, "${preset.id}: $rms")
        }
    }

    @Test fun allNotesUseEqualTemperamentFrequencies() {
        val preset = assertNotNull(InstrumentCatalog.find("ocarina"))
        val a4 = InstrumentRenderer.render(listOf(a4), preset, 0, 1_300)
        val a5 = InstrumentRenderer.render(listOf(TimbreNote(100, 1_200, 81, 0.8)), preset, 0, 1_300)
        val zeroCrossings = { samples: ShortArray ->
            (1 until samples.size).count { samples[it - 1] < 0 && samples[it] >= 0 }
        }
        val low = zeroCrossings(a4)
        val high = zeroCrossings(a5)
        assertTrue(low in 520..550, "A4 crossings: $low")
        assertTrue(high in 1040..1080, "A5 crossings: $high")
    }

    @Test fun monoVoicingKeepsTopNoteAndMelodicContinuity() {
        val notes = listOf(
            TimbreNote(0, 380, 60, 0.9), TimbreNote(0, 380, 72, 0.4),
            TimbreNote(0, 1_200, 48, 0.9),
            TimbreNote(500, 850, 64, 0.8), TimbreNote(500, 850, 74, 0.5),
            TimbreNote(1_000, 1_350, 67, 0.8), TimbreNote(1_000, 1_350, 76, 0.5),
        )
        val melody = InstrumentRenderer.voice(notes, assertNotNull(InstrumentCatalog.find("dizi")))
        assertEquals(listOf(72, 74, 76), melody.map { it.midi })
        assertEquals(380, melody[0].endMs)
    }

    @Test fun polyphonicInstrumentsKeepAllNotes() {
        val preset = assertNotNull(InstrumentCatalog.find("accordion"))
        val chord = listOf(TimbreNote(0, 500, 60, 0.8), TimbreNote(0, 500, 64, 0.8), TimbreNote(0, 500, 67, 0.8))
        assertEquals(3, InstrumentRenderer.voice(chord, preset).size)
    }

    @Test fun renderingIsIdenticalAcrossBlockBoundaries() {
        val notes = listOf(TimbreNote(150, 2_100, 62, 0.8), TimbreNote(900, 1_800, 69, 0.7))
        for (id in listOf("piano", "guitar", "accordion", "dizi", "chiptune")) {
            val preset = assertNotNull(InstrumentCatalog.find(id))
            val whole = InstrumentRenderer.render(notes, preset, 0, 2_600)
            val tail = InstrumentRenderer.render(notes, preset, 1_200, 2_600)
            val offset = InstrumentRenderer.frame(1_200)
            assertTrue(whole.copyOfRange(offset, whole.size).contentEquals(tail), id)
        }
    }

    @Test fun emptyEventsRenderSilence() {
        val silence = InstrumentRenderer.render(emptyList(), assertNotNull(InstrumentCatalog.find("piano")), 0, 500)
        assertTrue(silence.all { it == 0.toShort() })
    }
}
