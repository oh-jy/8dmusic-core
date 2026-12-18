package j5i.jianpu

/** Writes a monophonic MusicXML 4.0 partwise score with key, tempo, ties and rests. */
object MusicXmlWriter {
    private const val DIVISIONS = 4

    fun write(score: Score, title: String, lyrics: List<LyricPhrase> = emptyList()): String {
        val measures = buildMeasureSegments(score).ifEmpty {
            listOf(listOf(Segment(0, 16, null, false, false)))
        }
        val fifths = MusicTheory.keyFifths(score.keyTonic)
        val lyricSlots = LyricAligner.assign(score, lyrics)
        val xml = StringBuilder()
        xml.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        xml.append("""<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">""").append('\n')
        xml.append("""<score-partwise version="4.0">""").append('\n')
        xml.append("  <work><work-title>").append(escape(title)).append("</work-title></work>\n")
        xml.append("  <identification><encoding><software>8dmusic jianpu plugin</software></encoding></identification>\n")
        xml.append("  <part-list><score-part id=\"P1\"><part-name>Melody</part-name></score-part></part-list>\n")
        xml.append("  <part id=\"P1\">\n")
        measures.forEachIndexed { index, segments ->
            xml.append("    <measure number=\"").append(index + 1).append("\">\n")
            if (index == 0) {
                xml.append("      <attributes>\n")
                xml.append("        <divisions>").append(DIVISIONS).append("</divisions>\n")
                xml.append("        <key><fifths>").append(fifths).append("</fifths><mode>major</mode></key>\n")
                xml.append("        <time><beats>").append(score.beatsPerMeasure).append("</beats><beat-type>4</beat-type></time>\n")
                xml.append("        <clef><sign>G</sign><line>2</line></clef>\n")
                xml.append("      </attributes>\n")
                xml.append("      <direction placement=\"above\"><direction-type><metronome>")
                    .append("<beat-unit>quarter</beat-unit><per-minute>").append(score.bpm)
                    .append("</per-minute></metronome></direction-type><sound tempo=\"").append(score.bpm)
                    .append("\"/></direction>\n")
            }
            for (segment in segments) {
                xml.append("      <note>\n")
                if (segment.midi == null) {
                    xml.append("        <rest/>\n")
                } else {
                    val spelling = MusicTheory.spell(segment.midi, fifths)
                    xml.append("        <pitch><step>").append(spelling.step).append("</step>")
                    if (spelling.alter != 0) xml.append("<alter>").append(spelling.alter).append("</alter>")
                    xml.append("<octave>").append(spelling.octave).append("</octave></pitch>\n")
                }
                xml.append("        <duration>").append(segment.durationSteps).append("</duration>\n")
                if (segment.midi != null) {
                    if (segment.tieFromPrev) xml.append("        <tie type=\"stop\"/>\n")
                    if (segment.tieToNext) xml.append("        <tie type=\"start\"/>\n")
                }
                xml.append("        <voice>1</voice>\n")
                val (type, dotted) = typeOf(segment.durationSteps)
                xml.append("        <type>").append(type).append("</type>\n")
                if (dotted) xml.append("        <dot/>\n")
                if (segment.midi != null && (segment.tieFromPrev || segment.tieToNext)) {
                    xml.append("        <notations>")
                    if (segment.tieFromPrev) xml.append("<tied type=\"stop\"/>")
                    if (segment.tieToNext) xml.append("<tied type=\"start\"/>")
                    xml.append("</notations>\n")
                }
                if (segment.midi != null && !segment.tieFromPrev) {
                    lyricSlots[segment.startStep]?.forEachIndexed { index, slot ->
                        xml.append("        <lyric number=\"").append(index + 1).append("\"><syllabic>single</syllabic><text>")
                            .append(escape(slot.text)).append("</text></lyric>\n")
                    }
                }
                xml.append("      </note>\n")
            }
            if (index == measures.lastIndex) {
                xml.append("      <barline location=\"right\"><bar-style>light-heavy</bar-style></barline>\n")
            }
            xml.append("    </measure>\n")
        }
        xml.append("  </part>\n")
        xml.append("</score-partwise>\n")
        return xml.toString()
    }

    private fun typeOf(duration: Int): Pair<String, Boolean> = when (duration) {
        16 -> "whole" to false
        12 -> "half" to true
        8 -> "half" to false
        6 -> "quarter" to true
        4 -> "quarter" to false
        3 -> "eighth" to true
        2 -> "eighth" to false
        else -> "16th" to false
    }

    private fun escape(value: String): String = buildString(value.length) {
        for (ch in value) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }
}
