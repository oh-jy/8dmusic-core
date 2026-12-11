package j5i.spatial8d.audio

data class AbLoopRange(val start: Double, val end: Double) {
    fun validFor(duration: Double) = start.isFinite() && end.isFinite() && duration.isFinite() &&
        start >= 0 && end - start >= 0.25 && end <= duration

    companion object {
        fun parse(value: String): Double? {
            val parts = value.trim().split(':')
            if (parts.size !in 1..3) return null
            val numbers = parts.map { it.toDoubleOrNull() ?: return null }
            if (numbers.any { !it.isFinite() || it < 0 } || numbers.drop(1).any { it >= 60 }) return null
            return numbers.fold(0.0) { total, number -> total * 60 + number }
        }
    }
}
