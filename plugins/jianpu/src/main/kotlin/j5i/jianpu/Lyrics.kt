package j5i.jianpu

/** 宿主传入的一行歌词：timeMs 为整首歌曲的绝对时间轴。 */
data class LyricPhrase(val timeMs: Long, val text: String)

/** 落在某个音符上方的单个歌词字符；同一音符多个字时按 slot/slots 横向均分。 */
data class LyricSlot(val text: String, val slot: Int, val slots: Int)

/**
 * 把按行计时的歌词逐字对齐到量化后的音符上：
 * 每行歌词覆盖从该行起始时间到下一行起始时间之间的音符，多出的字在同一音符内均分。
 */
object LyricAligner {
    fun assign(score: Score, phrases: List<LyricPhrase>): Map<Int, List<LyricSlot>> {
        if (score.notes.isEmpty() || phrases.isEmpty()) return emptyMap()
        val sorted = phrases.filter { it.text.isNotBlank() }.sortedBy { it.timeMs }
        if (sorted.isEmpty()) return emptyMap()
        val stepMs = 60_000.0 / score.bpm.coerceIn(20, 400) / score.stepsPerBeat.coerceAtLeast(1)
        val noteStarts = score.notes.map { it.startStep * stepMs }
        val toleranceMs = stepMs * 0.5
        val boundaries = IntArray(sorted.size + 1)
        var cursor = 0
        for (index in sorted.indices) {
            val threshold = sorted[index].timeMs - toleranceMs
            while (cursor < noteStarts.size && noteStarts[cursor] < threshold) cursor++
            boundaries[index] = cursor
        }
        boundaries[sorted.size] = score.notes.size

        val result = LinkedHashMap<Int, MutableList<LyricSlot>>()
        for (lineIndex in sorted.indices) {
            val from = boundaries[lineIndex]
            val to = boundaries[lineIndex + 1]
            if (to <= from) continue
            val chars = sorted[lineIndex].text.filterNot { it.isWhitespace() }.map { it.toString() }
            if (chars.isEmpty()) continue
            val noteCount = to - from
            val charCount = chars.size
            val assignments = IntArray(charCount) { charIndex ->
                if (charCount <= noteCount) charIndex
                else ((charIndex.toLong() * noteCount) / charCount).toInt().coerceIn(0, noteCount - 1)
            }
            val slots = IntArray(noteCount)
            for (noteIndex in assignments) slots[noteIndex]++
            val nextSlot = IntArray(noteCount)
            for (charIndex in 0 until charCount) {
                val localNote = assignments[charIndex]
                val total = slots[localNote].coerceAtLeast(1)
                val slot = nextSlot[localNote]++
                val startStep = score.notes[from + localNote].startStep
                result.getOrPut(startStep) { ArrayList() } += LyricSlot(chars[charIndex], slot, total)
            }
        }
        return result
    }
}
