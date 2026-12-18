package j5i.jianpu

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object MusicTheory {
    private val majorProfile = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val minorProfile = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    private val fifthsByTonic = intArrayOf(0, -5, 2, -3, 4, -1, 6, 1, -4, 3, -2, 5)
    private val keyNames = arrayOf("C", "Db", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")

    fun keyFifths(tonic: Int): Int = fifthsByTonic[((tonic % 12) + 12) % 12]
    fun keyName(tonic: Int): String = keyNames[((tonic % 12) + 12) % 12]

    fun estimateTempo(notes: List<NoteEvent>): Int {
        if (notes.size < 3) return 120
        val onsets = notes.map { it.start }.sorted().fold(ArrayList<Double>()) { acc, value ->
            if (acc.isEmpty() || value - acc.last() > 0.06) acc.add(value)
            acc
        }
        if (onsets.size < 3) return 120
        val deltas = ArrayList<Double>()
        for (i in 1 until onsets.size) {
            val delta = onsets[i] - onsets[i - 1]
            if (delta in 0.08..2.0) deltas += delta
        }
        if (deltas.size < 3) return 120
        var bestBpm = 120
        var bestScore = 0.0
        for (bpm in 60..180) {
            val beat = 60.0 / bpm
            var score = 0.0
            for (delta in deltas) {
                var localBest = 0.0
                for (multiple in 1..4) {
                    val error = delta - multiple * beat
                    val value = exp(-0.5 * (error / 0.03) * (error / 0.03))
                    if (value > localBest) localBest = value
                }
                score += localBest
            }
            score *= 1.0 - 0.12 * abs(bpm - 120) / 60.0
            if (score > bestScore) {
                bestScore = score
                bestBpm = bpm
            }
        }
        return if (bestScore < deltas.size * 0.25) 120 else bestBpm
    }

    fun quantize(raw: List<NoteEvent>, bpm: Int, stepsPerBeat: Int = 4, beatsPerMeasure: Int = 4): Score {
        return quantizeInternal(raw, bpm, 0.0, stepsPerBeat, beatsPerMeasure)
    }

    /**
     * 量化播放点附近的片段：raw 时间从片段开头起算，输出乐谱仍对齐整首歌曲的小节网格，
     * 并通过 startOffsetMs 告知宿主第 0 步对应的绝对播放时间。
     */
    fun quantizeWindow(
        raw: List<NoteEvent>,
        bpm: Int,
        clipStartSeconds: Double,
        stepsPerBeat: Int = 4,
        beatsPerMeasure: Int = 4,
        keyTonic: Int? = null,
    ): QuantizedWindow {
        val safeBpm = bpm.coerceIn(40, 240)
        val stepsPerMeasure = stepsPerBeat * beatsPerMeasure
        val stepSeconds = 60.0 / safeBpm / stepsPerBeat
        val measureSeconds = stepSeconds * stepsPerMeasure
        val firstMeasure = floor(clipStartSeconds.coerceAtLeast(0.0) / measureSeconds).toInt().coerceAtLeast(0)
        val baseStep = firstMeasure * stepsPerMeasure
        val baseSeconds = baseStep * stepSeconds
        val score = quantizeInternal(
            raw = raw,
            bpm = safeBpm,
            offsetSeconds = clipStartSeconds.coerceAtLeast(0.0) - baseSeconds,
            stepsPerBeat = stepsPerBeat,
            beatsPerMeasure = beatsPerMeasure,
            forcedKeyTonic = keyTonic,
        )
        return QuantizedWindow(score, (baseSeconds * 1000.0).roundToLong())
    }

    private fun quantizeInternal(
        raw: List<NoteEvent>,
        bpm: Int,
        offsetSeconds: Double,
        stepsPerBeat: Int,
        beatsPerMeasure: Int,
        forcedKeyTonic: Int? = null,
    ): Score {
        val safeBpm = bpm.coerceIn(40, 240)
        val stepsPerMeasure = stepsPerBeat * beatsPerMeasure
        val stepSeconds = 60.0 / safeBpm / stepsPerBeat
        data class Candidate(val midi: Int, val amplitude: Float, val origin: Int)
        data class GridNote(val start: Int, val end: Int, val midi: Int, val amplitude: Float, val origin: Int)

        val grid = ArrayList<GridNote>(raw.size)
        var maxEnd = 0
        raw.forEachIndexed { index, event ->
            val start = ((event.start + offsetSeconds) / stepSeconds).roundToInt().coerceAtLeast(0)
            var end = ((event.end + offsetSeconds) / stepSeconds).roundToInt()
            if (end <= start) end = start + 1
            grid += GridNote(start, end, event.midi, event.amplitude.coerceIn(0f, 1f), index)
            if (end > maxEnd) maxEnd = end
        }
        if (grid.isEmpty()) return Score(emptyList(), safeBpm, 0, 0, stepsPerBeat, beatsPerMeasure)
        val totalSteps = ((maxEnd + stepsPerMeasure - 1) / stepsPerMeasure) * stepsPerMeasure
        val candidates = Array(totalSteps) { ArrayList<Candidate>(2) }
        for (note in grid) {
            val end = minOf(note.end, totalSteps)
            for (step in note.start until end) {
                if (step >= 0) candidates[step].add(Candidate(note.midi, note.amplitude, note.origin))
            }
        }
        val stepNotes = arrayOfNulls<Candidate>(totalSteps)
        for (step in 0 until totalSteps) {
            val list = candidates[step]
            if (list.isEmpty()) continue
            var maxAmplitude = 0f
            for (candidate in list) if (candidate.amplitude > maxAmplitude) maxAmplitude = candidate.amplitude
            var best: Candidate? = null
            for (candidate in list) {
                if (candidate.amplitude >= maxAmplitude * 0.6f - 1e-6f) {
                    if (best == null || candidate.midi > best.midi ||
                        (candidate.midi == best.midi && candidate.amplitude > best.amplitude)) best = candidate
                }
            }
            stepNotes[step] = best ?: list.maxByOrNull { it.amplitude }
        }
        val notes = ArrayList<QuantizedNote>()
        var step = 0
        while (step < totalSteps) {
            val current = stepNotes[step]
            if (current == null) {
                step++
                continue
            }
            var end = step + 1
            while (end < totalSteps) {
                val next = stepNotes[end] ?: break
                if (next.midi != current.midi || next.origin != current.origin) break
                end++
            }
            var amplitude = 0f
            for (i in step until end) amplitude += stepNotes[i]!!.amplitude
            notes += QuantizedNote(step, end - step, current.midi, amplitude / (end - step))
            step = end
        }
        val keyTonic = forcedKeyTonic?.let { ((it % 12) + 12) % 12 } ?: estimateKey(notes)
        return Score(notes, safeBpm, keyTonic, totalSteps, stepsPerBeat, beatsPerMeasure)
    }

    fun estimateKey(notes: List<QuantizedNote>): Int {
        if (notes.isEmpty()) return 0
        val histogram = DoubleArray(12)
        for (note in notes) {
            val pc = ((note.midi % 12) + 12) % 12
            histogram[pc] += note.durationSteps * (0.5 + note.amplitude)
        }
        var bestTonic = 0
        var bestMinor = false
        var bestScore = Double.NEGATIVE_INFINITY
        for (tonic in 0 until 12) {
            val major = correlate(histogram, majorProfile, tonic)
            if (major > bestScore) {
                bestScore = major
                bestTonic = tonic
                bestMinor = false
            }
            val minor = correlate(histogram, minorProfile, tonic)
            if (minor > bestScore) {
                bestScore = minor
                bestTonic = tonic
                bestMinor = true
            }
        }
        return if (bestMinor) (bestTonic + 3) % 12 else bestTonic
    }

    private fun correlate(histogram: DoubleArray, profile: DoubleArray, tonic: Int): Double {
        var meanHistogram = 0.0
        var meanProfile = 0.0
        for (i in 0 until 12) {
            meanHistogram += histogram[i]
            meanProfile += profile[i]
        }
        meanHistogram /= 12.0
        meanProfile /= 12.0
        var numerator = 0.0
        var denomHistogram = 0.0
        var denomProfile = 0.0
        for (i in 0 until 12) {
            val h = histogram[(tonic + i) % 12] - meanHistogram
            val p = profile[i] - meanProfile
            numerator += h * p
            denomHistogram += h * h
            denomProfile += p * p
        }
        if (denomHistogram <= 1e-12 || denomProfile <= 1e-12) return 0.0
        return numerator / kotlin.math.sqrt(denomHistogram * denomProfile)
    }

    data class JianpuPitch(val accidental: String, val degree: Int, val octave: Int)

    fun toJianpu(midi: Int, keyTonic: Int): JianpuPitch {
        val relative = midi - (keyTonic + 60)
        val octave = Math.floorDiv(relative, 12)
        val semitone = Math.floorMod(relative, 12)
        return when (semitone) {
            0 -> JianpuPitch("", 1, octave)
            1 -> JianpuPitch("♯", 1, octave)
            2 -> JianpuPitch("", 2, octave)
            3 -> JianpuPitch("♭", 3, octave)
            4 -> JianpuPitch("", 3, octave)
            5 -> JianpuPitch("", 4, octave)
            6 -> JianpuPitch("♯", 4, octave)
            7 -> JianpuPitch("", 5, octave)
            8 -> JianpuPitch("♯", 5, octave)
            9 -> JianpuPitch("", 6, octave)
            10 -> JianpuPitch("♭", 7, octave)
            else -> JianpuPitch("", 7, octave)
        }
    }

    data class Spelling(val step: Char, val alter: Int, val octave: Int)

    fun spell(midi: Int, fifths: Int): Spelling {
        val pc = ((midi % 12) + 12) % 12
        val octave = midi / 12 - 1
        val sharpSteps = charArrayOf('C', 'C', 'D', 'D', 'E', 'F', 'F', 'G', 'G', 'A', 'A', 'B')
        val sharpAlter = intArrayOf(0, 1, 0, 1, 0, 0, 1, 0, 1, 0, 1, 0)
        val flatSteps = charArrayOf('C', 'D', 'D', 'E', 'E', 'F', 'G', 'G', 'A', 'A', 'B', 'B')
        val flatAlter = intArrayOf(0, -1, 0, -1, 0, 0, -1, 0, -1, 0, -1, 0)
        return if (fifths < 0) Spelling(flatSteps[pc], flatAlter[pc], octave)
        else Spelling(sharpSteps[pc], sharpAlter[pc], octave)
    }
}
