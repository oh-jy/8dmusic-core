package j5i.jianpu

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Renders a quantized monophonic melody as a printable numbered-notation (简谱) SVG. */
object JianpuSvg {
    private const val PAGE_WIDTH = 900.0
    private const val LEFT = 48.0
    private const val CONTENT_LEFT = 64.0
    private const val CONTENT_RIGHT = 852.0
    private const val HEADER_HEIGHT = 112.0
    private const val ROW_HEIGHT = 104.0
    private const val LYRIC_ROW_EXTRA = 30.0
    private const val BASELINE_OFFSET = 54.0
    private const val LYRIC_BASELINE_OFFSET = 52.0
    private const val MEASURE_GAP = 8.0

    private data class Placed(
        val segment: Segment,
        val x: Double,
        val width: Double,
        val system: Int,
        val measure: Int,
        val measureX: Double,
        val barX: Double,
        val baseline: Double,
    )

    private data class SystemLayout(
        val measures: MutableList<Int> = ArrayList(),
        var width: Double = 0.0,
    )

    fun render(score: Score, title: String, lyrics: List<LyricPhrase> = emptyList()): String {
        val measures = buildMeasureSegments(score)
        val header = header(score, title)
        if (measures.isEmpty() || score.notes.isEmpty()) {
            val height = HEADER_HEIGHT + 70.0
            return buildString {
                append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(fmt(PAGE_WIDTH))
                append("\" height=\"").append(fmt(height)).append("\" viewBox=\"0 0 ").append(fmt(PAGE_WIDTH))
                append(" ").append(fmt(height)).append("\">\n")
                append("<rect width=\"").append(fmt(PAGE_WIDTH)).append("\" height=\"").append(fmt(height))
                    .append("\" fill=\"#ffffff\"/>\n")
                append("<title>").append(escape(title)).append("</title>\n")
                append(header)
                append("<text x=\"").append(fmt(PAGE_WIDTH / 2)).append("\" y=\"").append(fmt(HEADER_HEIGHT + 40))
                    .append("\" text-anchor=\"middle\" font-size=\"18\" fill=\"#6b7280\" font-family=\"'Noto Sans SC','Microsoft YaHei',sans-serif\">未识别到有效音符</text>\n")
                append("</svg>\n")
            }
        }

        val lyricSlots = LyricAligner.assign(score, lyrics)
        val rowHeight = if (lyricSlots.isEmpty()) ROW_HEIGHT else ROW_HEIGHT + LYRIC_ROW_EXTRA
        val measureWidths = measures.map { segments -> segments.sumOf { segmentWidth(it) } + MEASURE_GAP }
        val systems = ArrayList<SystemLayout>()
        var current = SystemLayout()
        measures.indices.forEach { index ->
            val width = measureWidths[index]
            if (current.measures.isNotEmpty() && current.width + width > CONTENT_RIGHT - CONTENT_LEFT) {
                systems += current
                current = SystemLayout()
            }
            current.measures += index
            current.width += width
        }
        if (current.measures.isNotEmpty()) systems += current

        val height = HEADER_HEIGHT + systems.size * rowHeight + 24.0
        val placed = ArrayList<Placed>()
        systems.forEachIndexed { systemIndex, layout ->
            val systemTop = HEADER_HEIGHT + systemIndex * rowHeight
            val baseline = systemTop + BASELINE_OFFSET
            var x = CONTENT_LEFT
            for (measureIndex in layout.measures) {
                val measureX = x
                for (segment in measures[measureIndex]) {
                    val width = segmentWidth(segment)
                    val barX = x + width
                    placed += Placed(segment, x, width, systemIndex, measureIndex, measureX, barX, baseline)
                    x = barX
                }
                x += MEASURE_GAP
            }
        }

        val svg = StringBuilder()
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(fmt(PAGE_WIDTH))
            .append("\" height=\"").append(fmt(height)).append("\" viewBox=\"0 0 ").append(fmt(PAGE_WIDTH))
            .append(" ").append(fmt(height)).append("\">\n")
        svg.append("<rect width=\"").append(fmt(PAGE_WIDTH)).append("\" height=\"").append(fmt(height))
            .append("\" fill=\"#ffffff\"/>\n")
        svg.append("<title>").append(escape(title)).append("</title>\n")
        svg.append(header)

        // Measure numbers and barlines.
        placed.filterIndexed { index, item ->
            index == 0 || placed[index - 1].measure != item.measure
        }.forEach { item ->
            val systemTop = HEADER_HEIGHT + item.system * rowHeight
            svg.append("<text x=\"").append(fmt(item.measureX)).append("\" y=\"").append(fmt(systemTop + 16))
                .append("\" font-size=\"11\" fill=\"#6b7280\" font-family=\"'Noto Sans SC','Microsoft YaHei',sans-serif\">")
                .append(item.measure + 1).append("</text>\n")
        }
        placed.filterIndexed { index, item ->
            index == placed.lastIndex || placed[index + 1].measure != item.measure
        }.forEach { item ->
            val systemTop = HEADER_HEIGHT + item.system * rowHeight
            val lastMeasure = item.measure == measures.lastIndex
            val width = if (lastMeasure) 2.6 else 1.4
            svg.append("<line x1=\"").append(fmt(item.barX)).append("\" y1=\"").append(fmt(systemTop + 30))
                .append("\" x2=\"").append(fmt(item.barX)).append("\" y2=\"").append(fmt(systemTop + 76))
                .append("\" stroke=\"#374151\" stroke-width=\"").append(fmt(width)).append("\"/>\n")
            if (lastMeasure) {
                svg.append("<line x1=\"").append(fmt(item.barX - 4.5)).append("\" y1=\"").append(fmt(systemTop + 30))
                    .append("\" x2=\"").append(fmt(item.barX - 4.5)).append("\" y2=\"").append(fmt(systemTop + 76))
                    .append("\" stroke=\"#374151\" stroke-width=\"1.2\"/>\n")
            }
        }

        // Notes and rests.
        for (item in placed) {
            val segment = item.segment
            val cx = item.x + 15.0
            val baseline = item.baseline
            val isRest = segment.midi == null
            val pitch = if (segment.midi == null) null else MusicTheory.toJianpu(segment.midi, score.keyTonic)
            val digit = if (pitch == null) "0" else pitch.accidental + pitch.degree
            svg.append("<text x=\"").append(fmt(cx)).append("\" y=\"").append(fmt(baseline))
                .append("\" text-anchor=\"middle\" font-size=\"25\" font-weight=\"600\" fill=\"#111827\" ")
                .append("font-family=\"'Times New Roman','Noto Serif',serif\">").append(escape(digit)).append("</text>\n")
            if (pitch != null) {
                if (pitch.octave > 0) {
                    for (i in 0 until min(pitch.octave, 3)) {
                        svg.append("<circle cx=\"").append(fmt(cx)).append("\" cy=\"")
                            .append(fmt(baseline - 22 - i * 5)).append("\" r=\"2.2\" fill=\"#111827\"/>\n")
                    }
                } else if (pitch.octave < 0) {
                    for (i in 0 until min(-pitch.octave, 3)) {
                        svg.append("<circle cx=\"").append(fmt(cx)).append("\" cy=\"")
                            .append(fmt(baseline + 22 + i * 5)).append("\" r=\"2.2\" fill=\"#111827\"/>\n")
                    }
                }
            }
            when (segment.durationSteps) {
                1 -> {
                    underline(svg, item, baseline + 8)
                    underline(svg, item, baseline + 13)
                }
                2 -> underline(svg, item, baseline + 8)
                3 -> {
                    underline(svg, item, baseline + 8)
                    dot(svg, item, baseline)
                }
                6 -> dot(svg, item, baseline)
                else -> {
                    if (segment.durationSteps == 8) dash(svg, item, baseline, 1)
                    else if (segment.durationSteps == 12) dash(svg, item, baseline, 2)
                    else if (segment.durationSteps == 16) dash(svg, item, baseline, 3)
                }
            }
        }

        // Ties between decomposed / cross-measure / cross-system segments.
        for (index in 0 until placed.size - 1) {
            val current = placed[index]
            if (current.segment.midi == null || !current.segment.tieToNext) continue
            val next = placed[index + 1]
            if (next.segment.midi != current.segment.midi) continue
            val y1 = current.baseline - 28
            val y2 = next.baseline - 28
            if (current.system == next.system) {
                val x1 = current.x + 8
                val x2 = next.x + 22
                val controlX = (x1 + x2) / 2
                svg.append("<path d=\"M ").append(fmt(x1)).append(' ').append(fmt(y1))
                    .append(" Q ").append(fmt(controlX)).append(' ').append(fmt(max(y1, y2) - 18))
                    .append(' ').append(fmt(x2)).append(' ').append(fmt(y2))
                    .append("\" fill=\"none\" stroke=\"#2563eb\" stroke-width=\"1.6\"/>\n")
            } else {
                svg.append("<path d=\"M ").append(fmt(current.x + 8)).append(' ').append(fmt(y1))
                    .append(" Q ").append(fmt((current.x + 8 + CONTENT_RIGHT - 8) / 2)).append(' ').append(fmt(y1 - 18))
                    .append(' ').append(fmt(CONTENT_RIGHT - 8)).append(' ').append(fmt(y1))
                    .append("\" fill=\"none\" stroke=\"#2563eb\" stroke-width=\"1.6\"/>\n")
                svg.append("<path d=\"M ").append(fmt(CONTENT_LEFT + 8)).append(' ').append(fmt(y2))
                    .append(" Q ").append(fmt((CONTENT_LEFT + 8 + next.x + 22) / 2)).append(' ').append(fmt(y2 - 18))
                    .append(' ').append(fmt(next.x + 22)).append(' ').append(fmt(y2))
                    .append("\" fill=\"none\" stroke=\"#2563eb\" stroke-width=\"1.6\"/>\n")
            }
        }

        // Lyrics under the numbered notes, aligned to each note onset.
        if (lyricSlots.isNotEmpty()) {
            for (item in placed) {
                val segment = item.segment
                if (segment.midi == null || segment.tieFromPrev) continue
                val slots = lyricSlots[segment.startStep] ?: continue
                val cx = item.x + 15.0
                val fontSize = if (slots.size >= 3) 12 else 14
                val gap = if (slots.size <= 1) 0.0
                    else minOf(16.0, (item.width - 4.0) / slots.size).coerceAtLeast(11.0)
                for (slot in slots) {
                    val x = cx + (slot.slot - (slots.size - 1) * 0.5) * gap
                    svg.append("<text x=\"").append(fmt(x)).append("\" y=\"")
                        .append(fmt(item.baseline + LYRIC_BASELINE_OFFSET))
                        .append("\" text-anchor=\"middle\" font-size=\"").append(fontSize)
                        .append("\" fill=\"#374151\" font-family=\"'Noto Sans SC','Microsoft YaHei',sans-serif\">")
                        .append(escape(slot.text)).append("</text>\n")
                }
            }
        }

        svg.append("</svg>\n")
        return svg.toString()
    }

    private fun header(score: Score, title: String): String = buildString {
        append("<text x=\"").append(fmt(LEFT)).append("\" y=\"48\" font-size=\"26\" font-weight=\"700\" fill=\"#111827\" ")
            .append("font-family=\"'Noto Sans SC','Microsoft YaHei',sans-serif\">").append(escape(title)).append("</text>\n")
        append("<text x=\"").append(fmt(LEFT)).append("\" y=\"78\" font-size=\"15\" fill=\"#4b5563\" ")
            .append("font-family=\"'Noto Sans SC','Microsoft YaHei',sans-serif\">1=")
            .append(escape(MusicTheory.keyName(score.keyTonic))).append(" · ")
            .append(score.beatsPerMeasure).append("/4 · ♩=").append(score.bpm)
            .append(" · 主旋律</text>\n")
    }

    private fun segmentWidth(segment: Segment): Double = when (segment.durationSteps) {
        16 -> 80.0
        12 -> 62.0
        8 -> 46.0
        6 -> 38.0
        4 -> 30.0
        3 -> 34.0
        else -> 30.0
    }

    private fun underline(svg: StringBuilder, item: Placed, y: Double) {
        svg.append("<line x1=\"").append(fmt(item.x + 4)).append("\" y1=\"").append(fmt(y))
            .append("\" x2=\"").append(fmt(item.x + item.width - 4)).append("\" y2=\"").append(fmt(y))
            .append("\" stroke=\"#111827\" stroke-width=\"1.3\"/>\n")
    }

    private fun dot(svg: StringBuilder, item: Placed, baseline: Double) {
        svg.append("<circle cx=\"").append(fmt(item.x + 27)).append("\" cy=\"").append(fmt(baseline - 6))
            .append("\" r=\"2.4\" fill=\"#111827\"/>\n")
    }

    private fun dash(svg: StringBuilder, item: Placed, baseline: Double, count: Int) {
        for (i in 0 until count) {
            svg.append("<text x=\"").append(fmt(item.x + 37 + i * 18)).append("\" y=\"").append(fmt(baseline))
                .append("\" text-anchor=\"middle\" font-size=\"24\" fill=\"#111827\" ")
                .append("font-family=\"'Times New Roman',serif\">-</text>\n")
        }
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun escape(value: String): String = buildString(value.length) {
        for (ch in value) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(ch)
        }
    }
}
