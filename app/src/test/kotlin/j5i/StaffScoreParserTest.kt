package j5i.spatial8d.ui

import j5i.spatial8d.audio.LyricLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StaffScoreParserTest {
    @Test fun parsesMusicXmlMergesTiesAndComputesTiming() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">
            <score-partwise version="4.0">
              <work><work-title>Test</work-title></work>
              <part-list><score-part id="P1"><part-name>Melody</part-name></score-part></part-list>
              <part id="P1">
                <measure number="1">
                  <attributes>
                    <divisions>4</divisions>
                    <key><fifths>-3</fifths><mode>major</mode></key>
                    <time><beats>4</beats><beat-type>4</beat-type></time>
                    <clef><sign>G</sign><line>2</line></clef>
                  </attributes>
                  <direction><sound tempo="120"/></direction>
                  <note><pitch><step>E</step><alter>-1</alter><octave>4</octave></pitch><duration>4</duration><voice>1</voice><type>quarter</type></note>
                  <note><rest/><duration>4</duration><voice>1</voice><type>quarter</type></note>
                  <note><rest/><duration>2</duration><voice>1</voice><type>eighth</type></note>
                  <note><pitch><step>G</step><octave>4</octave></pitch><duration>6</duration><tie type="start"/><voice>1</voice><type>quarter</type><dot/></note>
                </measure>
                <measure number="2">
                  <note><pitch><step>G</step><octave>4</octave></pitch><duration>2</duration><tie type="stop"/><voice>1</voice><type>eighth</type></note>
                  <note><pitch><step>C</step><alter>1</alter><octave>5</octave></pitch><duration>8</duration><voice>1</voice><type>half</type></note>
                  <note><rest/><duration>6</duration><voice>1</voice><type>quarter</type><dot/></note>
                </measure>
              </part>
            </score-partwise>
        """.trimIndent()
        val score = StaffScoreParser.parse(xml)
        assertEquals("Test", score.title)
        assertEquals(120, score.bpm)
        assertEquals(-3, score.keyFifths)
        assertEquals(4, score.beats)
        assertEquals(4, score.beatType)
        assertEquals(4, score.divisions)
        assertEquals(16, score.stepsPerMeasure)
        assertEquals(125.0, score.stepMs, 0.0001)
        assertEquals("Eb", score.keyName)
        assertEquals(32, score.totalSteps)
        assertEquals(3, score.notes.size)

        val first = score.notes[0]
        assertEquals(0, first.startStep)
        assertEquals(4, first.durationSteps)
        assertEquals(63, first.midi)
        assertEquals('E', first.step)
        assertEquals(-1, first.alter)
        assertEquals(30, first.diatonic)
        assertEquals("quarter", first.type)

        val tied = score.notes[1]
        assertEquals(10, tied.startStep)
        assertEquals(8, tied.durationSteps)
        assertEquals(67, tied.midi)
        assertEquals("quarter", tied.type)
        assertTrue(tied.dotted)

        val last = score.notes[2]
        assertEquals(18, last.startStep)
        assertEquals(8, last.durationSteps)
        assertEquals(73, last.midi)
        assertEquals(35, last.diatonic)
        assertEquals("half", last.type)
    }

    @Test fun keySignatureAndLedgerHelpersMatchTrebleStaff() {
        assertEquals(1, keySignatureAlter('F', 1))
        assertEquals(0, keySignatureAlter('C', 1))
        assertEquals(-1, keySignatureAlter('B', -1))
        assertEquals(0, keySignatureAlter('E', -1))
        assertEquals(-1, keySignatureAlter('E', -3))
        assertEquals(0, keySignatureAlter('E', 0))

        assertTrue(staffLedgerLines(29).isEmpty())
        assertEquals(listOf(28), staffLedgerLines(28))
        assertEquals(listOf(28), staffLedgerLines(27))
        assertEquals(listOf(26, 28), staffLedgerLines(26))
        assertTrue(staffLedgerLines(39).isEmpty())
        assertEquals(listOf(40), staffLedgerLines(40))
        assertEquals(listOf(40), staffLedgerLines(41))
        assertEquals(listOf(40, 42), staffLedgerLines(42))

        assertEquals("C", keyNameForFifths(0))
        assertEquals("Eb", keyNameForFifths(-3))
        assertEquals("F#", keyNameForFifths(6))
    }

    @Test fun memoryStoreKeepsLruScoresAndTracksVersion() {
        val memory = StaffScoreMemory(capacity = 2)
        fun xml(step: String, title: String) = """
            <score-partwise>
              <work><work-title>$title</work-title></work>
              <part id="P1"><measure number="1">
                <attributes><divisions>4</divisions><key><fifths>0</fifths></key>
                  <time><beats>4</beats><beat-type>4</beat-type></time></attributes>
                <note><pitch><step>$step</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
              </measure></part>
            </score-partwise>
        """.trimIndent()
        val first = memory.put("a", xml("C", "Alpha"))
        assertEquals("Alpha", first.title)
        assertEquals(1L, memory.version)
        memory.put("b", xml("D", "Beta"))
        assertEquals(2L, memory.version)
        assertNotNull(memory.load("a"))
        memory.put("c", xml("E", "Gamma"))
        assertNull(memory.load("b"))
        assertNotNull(memory.load("a"))
        assertNotNull(memory.load("c"))
        memory.remove("a")
        assertNull(memory.load("a"))
        assertEquals(4L, memory.version)
    }

    @Test fun jianpuNumbersFollowKeySignatureAndOctave() {
        assertEquals(0, keyTonicPitchClass(0))
        assertEquals(7, keyTonicPitchClass(1))
        assertEquals(3, keyTonicPitchClass(-3))
        assertEquals(10, keyTonicPitchClass(-2))
        assertEquals(11, keyTonicPitchClass(5))
        assertEquals(6, keyTonicPitchClass(6))
        assertEquals(11, keyTonicPitchClass(-7))

        assertEquals(JianpuNumber("", 1, 0), jianpuNumberFor(63, -3))
        assertEquals(JianpuNumber("", 3, 0), jianpuNumberFor(67, -3))
        assertEquals(JianpuNumber("", 5, 0), jianpuNumberFor(70, -3))
        assertEquals(JianpuNumber("", 1, 1), jianpuNumberFor(75, -3))
        assertEquals(JianpuNumber("", 7, -1), jianpuNumberFor(62, -3))

        assertEquals(JianpuNumber("", 1, 0), jianpuNumberFor(60, 0))
        assertEquals(JianpuNumber("♯", 1, 0), jianpuNumberFor(61, 0))
        assertEquals(JianpuNumber("♯", 4, 0), jianpuNumberFor(66, 0))
        assertEquals(JianpuNumber("♯", 5, 0), jianpuNumberFor(68, 0))
        assertEquals(JianpuNumber("♭", 7, 0), jianpuNumberFor(70, 0))
        assertEquals(JianpuNumber("", 7, 0), jianpuNumberFor(71, 0))
    }

    @Test fun previewOffsetAlignsNotesAndFullScoreReplacesPreview() {
        val xml = """
            <score-partwise>
              <work><work-title>Preview</work-title></work>
              <part id="P1"><measure number="1">
                <attributes><divisions>4</divisions><key><fifths>0</fifths></key>
                  <time><beats>4</beats><beat-type>4</beat-type></time></attributes>
                <direction><sound tempo="120"/></direction>
                <note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
              </measure></part>
            </score-partwise>
        """.trimIndent()
        val memory = StaffScoreMemory(capacity = 2)
        val preview = memory.put("track", xml, startOffsetMs = 4_000L, complete = false)
        assertFalse(preview.complete)
        assertEquals(4_000L, preview.startOffsetMs)
        assertEquals(4_000.0, preview.startMs(preview.notes.first()), 0.0001)
        assertEquals(4_500.0, preview.endMs(preview.notes.first()), 0.0001)
        assertEquals(2_000.0, preview.measureMs, 0.0001)

        val full = memory.put("track", xml, startOffsetMs = 0L, complete = true)
        assertTrue(full.complete)
        assertEquals(0L, full.startOffsetMs)
        assertEquals(0.0, full.startMs(full.notes.first()), 0.0001)
        assertEquals(2L, memory.version)
        assertEquals("Preview", memory.load("track")?.title)
    }

    @Test fun mapsLyricsCharactersToNearbyNotes() {
        val xml = """
            <score-partwise>
              <work><work-title>Lyrics</work-title></work>
              <part id="P1"><measure number="1">
                <attributes><divisions>4</divisions><key><fifths>0</fifths></key>
                  <time><beats>4</beats><beat-type>4</beat-type></time></attributes>
                <direction><sound tempo="120"/></direction>
                <note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
                <note><pitch><step>D</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
                <note><pitch><step>E</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
                <note><pitch><step>F</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
              </measure></part>
            </score-partwise>
        """.trimIndent()
        val score = StaffScoreParser.parse(xml)
        val mapped = mapLyricsToNotes(score, listOf(
            LyricLine(0L, "你 好"),
            LyricLine(1_000L, "世界和平"),
        ))
        assertEquals(listOf("你", "好", "世", "界", "和", "平"), mapped.map { it.text })
        assertEquals(listOf(0.0, 500.0, 1_000.0, 1_000.0, 1_500.0, 1_500.0), mapped.map { it.noteStartMs })
        assertEquals(1_250.0, mapped[3].startMs, 0.0001)
        assertEquals(1_500.0, mapped[3].endMs, 0.0001)
        assertEquals(1, mapped[3].slot)
        assertEquals(2, mapped[3].slots)
        val spread = mapLyricsToNotes(score, listOf(LyricLine(0L, "歌词")))
        assertEquals(listOf(0.0, 1_500.0), spread.map { it.noteStartMs })
    }

    @Test fun mergesPreviewExtensionsOnAbsoluteGridAndKeepsIncomplete() {
        fun xml(notes: String) = """
            <score-partwise>
              <work><work-title>Extend</work-title></work>
              <part id="P1"><measure number="1">
                <attributes><divisions>4</divisions><key><fifths>0</fifths></key>
                  <time><beats>4</beats><beat-type>4</beat-type></time></attributes>
                <direction><sound tempo="120"/></direction>
                $notes
              </measure></part>
            </score-partwise>
        """.trimIndent()
        val memory = StaffScoreMemory(capacity = 2)
        val base = memory.put("track", xml("""
            <note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
            <note><pitch><step>D</step><octave>4</octave></pitch><duration>8</duration><type>half</type></note>
            <note><rest/><duration>4</duration><type>quarter</type></note>
        """), startOffsetMs = 4_000L, complete = false)
        assertEquals(16, base.totalSteps)
        val laterXml = xml("""
            <note><pitch><step>E</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
            <note><pitch><step>F</step><octave>4</octave></pitch><duration>4</duration><type>quarter</type></note>
            <note><rest/><duration>8</duration><type>half</type></note>
        """)
        val merged = memory.merge("track", laterXml, startOffsetMs = 5_000L)
        assertNotNull(merged)
        assertFalse(merged.complete)
        assertEquals(4_000L, merged.startOffsetMs)
        assertEquals(24, merged.totalSteps)
        assertEquals(listOf(0, 4, 8, 12), merged.notes.map { it.startStep })
        assertEquals(listOf(4, 4, 4, 4), merged.notes.map { it.durationSteps })
        assertEquals(listOf(60, 62, 64, 65), merged.notes.map { it.midi })
        assertEquals(2L, memory.version)

        val further = memory.merge("track", laterXml, startOffsetMs = 14_000L)
        assertNotNull(further)
        assertEquals(96, further.totalSteps)
        assertEquals(listOf(0, 4, 8, 12, 80, 84), further.notes.map { it.startStep })
        assertEquals(2, further.notes.count { it.midi == 64 })
        assertEquals(3L, memory.version)

        memory.put("track", laterXml, startOffsetMs = 0L, complete = true)
        assertNull(memory.merge("track", laterXml, startOffsetMs = 14_000L))
        assertEquals(4L, memory.version)
    }

    @Test fun previewExtensionTriggerAndAnchorFollowCoveredWindow() {
        assertFalse(staffPreviewNeedsExtension(3_999L, 10_000L))
        assertTrue(staffPreviewNeedsExtension(4_000L, 10_000L))
        assertFalse(staffPreviewNeedsExtension(50_000L, 0L))
        assertEquals(10_000L, staffPreviewExtensionAnchor(10_000L, 9_000L))
        assertEquals(25_000L, staffPreviewExtensionAnchor(10_000L, 25_000L))
    }
}
