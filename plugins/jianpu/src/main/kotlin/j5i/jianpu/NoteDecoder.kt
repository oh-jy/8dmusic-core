package j5i.jianpu

/** Kotlin port of basic_pitch.note_creation.output_to_notes_polyphonic (v0.4.0). */
object NoteDecoder {
    const val MIDI_OFFSET = 21
    const val MAX_FREQ_IDX = 87
    const val N_SEMITONES = 88
    const val ENERGY_TOL = 11

    fun decode(
        note: FloatArray,
        onset: FloatArray,
        nFrames: Int,
        onsetThresh: Float = 0.5f,
        frameThresh: Float = 0.3f,
        minNoteLen: Int = 11,
        inferOnsets: Boolean = true,
        melodiaTrick: Boolean = true,
    ): List<RawNote> {
        if (nFrames <= 1) return emptyList()
        val frames = if (note.size == nFrames * N_SEMITONES) note else note.copyOf(nFrames * N_SEMITONES)
        val onsets = onset.copyOf(nFrames * N_SEMITONES)
        if (inferOnsets) {
            val diff = FloatArray(frames.size)
            for (t in 0 until nFrames) {
                val base = t * N_SEMITONES
                val prev1 = if (t >= 1) (t - 1) * N_SEMITONES else -1
                val prev2 = if (t >= 2) (t - 2) * N_SEMITONES else -1
                for (p in 0 until N_SEMITONES) {
                    val current = frames[base + p]
                    val d1 = current - if (prev1 >= 0) frames[prev1 + p] else 0f
                    val d2 = current - if (prev2 >= 0) frames[prev2 + p] else 0f
                    val value = minOf(d1, d2)
                    diff[base + p] = if (value > 0f) value else 0f
                }
            }
            val zeroRows = minOf(2, nFrames) * N_SEMITONES
            for (i in 0 until zeroRows) diff[i] = 0f
            var maxOnset = 0f
            for (value in onsets) if (value > maxOnset) maxOnset = value
            var maxDiff = 0f
            for (value in diff) if (value > maxDiff) maxDiff = value
            if (maxDiff > 0f && maxOnset > 0f) {
                val scale = maxOnset / maxDiff
                for (i in diff.indices) diff[i] *= scale
            } else {
                diff.fill(0f)
            }
            for (i in onsets.indices) if (diff[i] > onsets[i]) onsets[i] = diff[i]
        }

        val remaining = frames.copyOf()
        val events = ArrayList<RawNote>()

        // scipy.signal.argrelmax(onsets, axis=0) with mode="clip", then reversed row-major order.
        for (t in nFrames - 2 downTo 1) {
            val base = t * N_SEMITONES
            val prev = (t - 1) * N_SEMITONES
            val next = (t + 1) * N_SEMITONES
            for (p in MAX_FREQ_IDX downTo 0) {
                val value = onsets[base + p]
                if (value < onsetThresh) continue
                if (value <= onsets[prev + p] || value <= onsets[next + p]) continue
                val noteStart = t
                if (noteStart >= nFrames - 1) continue
                var i = noteStart + 1
                var k = 0
                while (i < nFrames - 1 && k < ENERGY_TOL) {
                    if (remaining[i * N_SEMITONES + p] < frameThresh) k++ else k = 0
                    i++
                }
                i -= k
                if (i - noteStart <= minNoteLen) continue
                for (frame in noteStart until i) {
                    val idx = frame * N_SEMITONES + p
                    remaining[idx] = 0f
                    if (p < MAX_FREQ_IDX) remaining[idx + 1] = 0f
                    if (p > 0) remaining[idx - 1] = 0f
                }
                var amplitude = 0f
                for (frame in noteStart until i) amplitude += frames[frame * N_SEMITONES + p]
                amplitude /= (i - noteStart)
                events += RawNote(noteStart, i, p + MIDI_OFFSET, amplitude)
            }
        }

        if (melodiaTrick) {
            val rowMax = FloatArray(nFrames)
            fun recomputeRow(t: Int) {
                val base = t * N_SEMITONES
                var value = 0f
                for (p in 0 until N_SEMITONES) if (remaining[base + p] > value) value = remaining[base + p]
                rowMax[t] = value
            }
            for (t in 0 until nFrames) recomputeRow(t)
            fun zero(t: Int, p: Int) {
                val idx = t * N_SEMITONES + p
                val old = remaining[idx]
                if (old == 0f) return
                remaining[idx] = 0f
                if (old == rowMax[t]) recomputeRow(t)
            }
            while (true) {
                var globalMax = -Float.MAX_VALUE
                var bestRow = 0
                for (t in 0 until nFrames) {
                    if (rowMax[t] > globalMax) {
                        globalMax = rowMax[t]
                        bestRow = t
                    }
                }
                if (globalMax <= frameThresh) break
                var freq = 0
                val bestBase = bestRow * N_SEMITONES
                for (p in 0 until N_SEMITONES) {
                    if (remaining[bestBase + p] == globalMax) {
                        freq = p
                        break
                    }
                }
                zero(bestRow, freq)
                var i = bestRow + 1
                var k = 0
                while (i < nFrames - 1 && k < ENERGY_TOL) {
                    if (remaining[i * N_SEMITONES + freq] < frameThresh) k++ else k = 0
                    zero(i, freq)
                    if (freq < MAX_FREQ_IDX) zero(i, freq + 1)
                    if (freq > 0) zero(i, freq - 1)
                    i++
                }
                val end = i - 1 - k
                i = bestRow - 1
                k = 0
                while (i > 0 && k < ENERGY_TOL) {
                    if (remaining[i * N_SEMITONES + freq] < frameThresh) k++ else k = 0
                    zero(i, freq)
                    if (freq < MAX_FREQ_IDX) zero(i, freq + 1)
                    if (freq > 0) zero(i, freq - 1)
                    i--
                }
                val start = i + 1 + k
                if (end - start <= minNoteLen) continue
                var amplitude = 0f
                for (frame in start until end) amplitude += frames[frame * N_SEMITONES + freq]
                amplitude /= (end - start)
                events += RawNote(start, end, freq + MIDI_OFFSET, amplitude)
            }
        }
        return events
    }
}
