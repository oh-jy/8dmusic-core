package j5i.jianpu

data class Segment(
    val startStep: Int,
    val durationSteps: Int,
    val midi: Int?,
    val tieFromPrev: Boolean,
    val tieToNext: Boolean,
)

private val STANDARD_DURATIONS = intArrayOf(16, 12, 8, 6, 4, 3, 2, 1)

private fun decompose(duration: Int): List<Int> {
    val result = ArrayList<Int>()
    var remaining = duration
    while (remaining > 0) {
        val part = STANDARD_DURATIONS.firstOrNull { it <= remaining } ?: remaining
        result += part
        remaining -= part
    }
    return result
}

private data class Piece(
    val start: Int,
    val end: Int,
    val midi: Int?,
    val tieFromPrev: Boolean,
    val tieToNext: Boolean,
)

/** Splits a monophonic score into per-measure display segments, including rests and ties. */
fun buildMeasureSegments(score: Score): List<List<Segment>> {
    if (score.totalSteps <= 0) return emptyList()
    val measureSize = score.stepsPerMeasure
    val measureCount = (score.totalSteps + measureSize - 1) / measureSize
    val measures = ArrayList<List<Segment>>(measureCount)
    for (measure in 0 until measureCount) {
        val measureStart = measure * measureSize
        val measureEnd = measureStart + measureSize
        val pieces = ArrayList<Piece>()
        var cursor = measureStart
        for (note in score.notes) {
            val noteStart = note.startStep
            val noteEnd = note.startStep + note.durationSteps
            if (noteEnd <= measureStart) continue
            if (noteStart >= measureEnd) break
            val clippedStart = maxOf(noteStart, measureStart)
            val clippedEnd = minOf(noteEnd, measureEnd)
            if (clippedEnd <= cursor) continue
            val start = maxOf(clippedStart, cursor)
            if (start > cursor) pieces += Piece(cursor, start, null, false, false)
            if (clippedEnd > start) {
                pieces += Piece(
                    start = start,
                    end = clippedEnd,
                    midi = note.midi,
                    tieFromPrev = noteStart < measureStart,
                    tieToNext = noteEnd > measureEnd,
                )
                cursor = clippedEnd
            }
            if (cursor >= measureEnd) break
        }
        if (cursor < measureEnd) pieces += Piece(cursor, measureEnd, null, false, false)
        val segments = ArrayList<Segment>()
        for (piece in pieces) {
            val parts = decompose(piece.end - piece.start)
            var position = piece.start
            parts.forEachIndexed { index, duration ->
                val first = index == 0
                val last = index == parts.lastIndex
                val tieFrom = piece.midi != null && if (first) piece.tieFromPrev else true
                val tieTo = piece.midi != null && if (last) piece.tieToNext else true
                segments += Segment(position, duration, piece.midi, tieFrom, tieTo)
                position += duration
            }
        }
        measures += segments
    }
    return measures
}
