package j5i.jianpu

data class RawNote(
    val startFrame: Int,
    val endFrame: Int,
    val midi: Int,
    val amplitude: Float,
)

data class NoteEvent(
    val start: Double,
    val end: Double,
    val midi: Int,
    val amplitude: Float,
)

data class QuantizedNote(
    val startStep: Int,
    val durationSteps: Int,
    val midi: Int,
    val amplitude: Float,
)

data class Score(
    val notes: List<QuantizedNote>,
    val bpm: Int,
    val keyTonic: Int,
    val totalSteps: Int,
    val stepsPerBeat: Int = 4,
    val beatsPerMeasure: Int = 4,
) {
    val stepsPerMeasure: Int get() = stepsPerBeat * beatsPerMeasure
}

data class QuantizedWindow(
    val score: Score,
    /** MusicXML 第 0 步在整首歌曲中的绝对起始时间。 */
    val startOffsetMs: Long,
)
