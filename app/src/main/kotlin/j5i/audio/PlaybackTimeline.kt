package j5i.spatial8d.audio

internal class PlaybackTimeline {
    private data class Pending(val position: Double, val duration: Double)
    @Volatile private var pending: Pending? = null

    fun begin(position: Double, duration: Double) {
        pending = Pending(position.coerceAtLeast(0.0), duration.coerceAtLeast(0.0))
    }

    fun finish() { pending = null }

    fun position(actual: Double): Double = pending?.position ?: actual

    fun duration(actual: Double): Double = pending?.let { maxOf(it.duration, actual) } ?: actual
}
