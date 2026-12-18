package j5i.spatial8d.core.timbre

import kotlin.math.*

data class TimbreNote(val startMs: Long, val endMs: Long, val midi: Int, val velocity: Double)

enum class InstrumentEngine { MODAL, PLUCKED, BOWED, WIND_REED, FREE_REED, SYNTH }

data class InstrumentPreset(
    val id: String, val engine: InstrumentEngine, val range: IntRange,
    val attack: Double, val release: Double, val decay: Double,
    val partials: List<Double>, val noise: Double = 0.0, val detune: Double = 0.0,
    val vibrato: Double = 0.0, val glide: Double = 0.0,
    val mono: Boolean = engine == InstrumentEngine.BOWED || engine == InstrumentEngine.WIND_REED,
) {
    val group get() = if (engine == InstrumentEngine.FREE_REED) InstrumentEngine.WIND_REED else engine
}

object InstrumentCatalog {
    private fun preset(id: String, engine: InstrumentEngine, range: IntRange, attack: Double, release: Double,
                       decay: Double, vararg partials: Double, noise: Double = 0.0, detune: Double = 0.0,
                       vibrato: Double = 0.0, glide: Double = 0.0, mono: Boolean = engine in setOf(InstrumentEngine.BOWED, InstrumentEngine.WIND_REED)) =
        InstrumentPreset(id, engine, range, attack, release, decay, partials.toList(), noise, detune, vibrato, glide, mono)

    val presets = with(InstrumentEngine.MODAL) {
        listOf(
            preset("music_box", this, 48..96, .003, .24, 3.8, 1.0, .22, .18, .09),
            preset("celesta", this, 48..96, .006, .16, 5.5, 1.0, .35, .09, .24),
            preset("piano", this, 21..108, .006, .22, 1.9, 1.0, .72, .37, .25, .12, .08, noise = .12, detune = .02),
            preset("electric_piano", this, 28..96, .011, .28, 1.55, 1.0, .24, .20, .07, vibrato = .08),
            preset("guitar", InstrumentEngine.PLUCKED, 40..88, .005, .17, 2.6, 1.0, .52, .22, .13, noise = .46),
            preset("harp", InstrumentEngine.PLUCKED, 24..103, .012, .34, 1.6, 1.0, .28, .17, .06, noise = .24),
            preset("guzheng", InstrumentEngine.PLUCKED, 36..96, .004, .23, 2.1, 1.0, .68, .44, .23, .10, noise = .53, glide = -.22, vibrato = .10),
            preset("erhu", InstrumentEngine.BOWED, 55..91, .063, .11, .16, 1.0, .80, .47, .31, .24, .17, noise = .06, vibrato = .38, glide = -.24),
            preset("violin", InstrumentEngine.BOWED, 55..103, .038, .14, .10, 1.0, .55, .72, .32, .28, .12, noise = .13, vibrato = .26, glide = -.08),
            preset("dizi", InstrumentEngine.WIND_REED, 60..96, .031, .08, .09, 1.0, .35, .33, .17, .14, noise = .10, vibrato = .23),
            preset("xiao", InstrumentEngine.WIND_REED, 55..89, .079, .14, .12, 1.0, .27, .10, .04, noise = .21, vibrato = .14),
            preset("ocarina", InstrumentEngine.WIND_REED, 60..91, .029, .10, .09, 1.0, .10, .035, noise = .08, vibrato = .10),
            preset("xun", InstrumentEngine.WIND_REED, 48..82, .085, .16, .13, 1.0, .13, .06, noise = .27, vibrato = .11),
            preset("suona", InstrumentEngine.WIND_REED, 57..93, .027, .105, .08, 1.0, .83, .66, .44, .33, .27, .15, noise = .09, vibrato = .34, glide = -.48),
            preset("saxophone", InstrumentEngine.WIND_REED, 48..88, .045, .11, .10, 1.0, .68, .46, .29, .16, .07, noise = .15, vibrato = .21),
            preset("harmonica", InstrumentEngine.FREE_REED, 60..96, .041, .105, .11, 1.0, .54, .32, .18, .11, noise = .14, detune = .05, vibrato = .19, mono = true),
            preset("accordion", InstrumentEngine.FREE_REED, 41..96, .051, .14, .07, 1.0, .54, .47, .21, .13, .09, noise = .07, detune = .15),
            preset("synth_lead", InstrumentEngine.SYNTH, 36..100, .019, .13, .15, 1.0, .49, .29, .19, .10, detune = .08, vibrato = .16),
            preset("synth_pad", InstrumentEngine.SYNTH, 36..96, .28, .55, .07, 1.0, .24, .18, .08, detune = .13),
            preset("synth_bass", InstrumentEngine.SYNTH, 24..59, .012, .17, 1.35, 1.0, .46, .15, .09),
            preset("chiptune", InstrumentEngine.SYNTH, 36..96, .004, .085, .65, 1.0, 0.0, .33, 0.0, .20, 0.0, .14),
        )
    }
    fun find(id: String) = presets.firstOrNull { it.id == id }
}

object InstrumentRenderer {
    const val SAMPLE_RATE = 44_100
    const val VERSION = 1

    fun frame(ms: Long): Int = (ms * SAMPLE_RATE / 1000).toInt()

    fun voice(notes: List<TimbreNote>, preset: InstrumentPreset): List<TimbreNote> {
        val ordered = notes.filter { it.midi in 0..127 && it.endMs > it.startMs && it.velocity.isFinite() }
            .sortedBy { it.startMs }
        val melody = if (!preset.mono || ordered.isEmpty()) ordered else {
            val candidates = ArrayList<TimbreNote>()
            for (note in ordered) {
                val last = candidates.lastOrNull()
                if (last == null || note.startMs - last.startMs >= 65) candidates += note
                else if (note.midi > last.midi || note.midi == last.midi && note.velocity > last.velocity) {
                    candidates[candidates.lastIndex] = note
                }
            }
            val scores = DoubleArray(candidates.size)
            val previous = IntArray(candidates.size) { -1 }
            var bestEarlier = -1
            var earlier = 0
            candidates.forEachIndexed { index, note ->
                while (earlier < index && candidates[earlier].startMs < note.startMs - 1800) {
                    if (bestEarlier < 0 || scores[earlier] > scores[bestEarlier]) bestEarlier = earlier
                    earlier++
                }
                var best = if (bestEarlier >= 0) scores[bestEarlier] - .20 else 0.0
                if (best > 0) previous[index] = bestEarlier
                for (candidate in earlier until index) {
                    val last = candidates[candidate]
                    if (note.startMs - last.startMs < 65 || last.endMs > note.startMs + 65) continue
                    val score = scores[candidate] - abs(last.midi - note.midi) * .032 - min(.25, abs(note.startMs - last.endMs) / 4000.0)
                    if (score > best) {
                        best = score
                        previous[index] = candidate
                    }
                }
                scores[index] = max(0.0, best) + note.velocity.coerceIn(0.0, 1.0) * .65 + min(1.0, (note.endMs - note.startMs) / 470.0)
            }
            val path = ArrayList<TimbreNote>()
            var index = scores.indices.maxBy { scores[it] }
            while (index >= 0) {
                val note = candidates[index]
                val next = path.lastOrNull()
                val end = if (next != null && next.startMs <= note.endMs + 50) next.startMs else note.endMs
                path += note.copy(endMs = end)
                index = previous[index]
            }
            path.asReversed()
        }
        return melody.map { note ->
            var midi = note.midi
            while (midi < preset.range.first) midi += 12
            while (midi > preset.range.last) midi -= 12
            note.copy(midi = midi)
        }
    }

    fun render(notes: List<TimbreNote>, preset: InstrumentPreset, fromMs: Long, toMs: Long,
               checkActive: () -> Unit = {}): ShortArray {
        val start = frame(fromMs)
        val end = frame(toMs)
        val mix = FloatArray(end - start)
        for (note in voice(notes, preset)) {
            checkActive()
            val onset = frame(note.startMs)
            val held = frame(note.endMs) - onset
            val release = (preset.release * SAMPLE_RATE).toInt()
            val first = max(0, start - onset)
            val last = min(held + release, end - onset)
            if (first >= last) continue
            val frequency = 440 * 2.0.pow((note.midi - 69) / 12.0)
            val velocity = note.velocity.coerceIn(0.08, 1.0)
            val seed = onset * 31 + note.midi
            val delay = if (preset.engine == InstrumentEngine.PLUCKED) {
                FloatArray((SAMPLE_RATE / frequency - .5).roundToInt().coerceAtLeast(2)) { index ->
                    (noise(seed, index) * preset.noise).toFloat()
                }.also { values ->
                    val mean = values.average().toFloat()
                    for (index in values.indices) values[index] -= mean
                }
            } else null
            val amplitude = preset.partials.sum()
            val phaseStep = 2 * PI * frequency / SAMPLE_RATE
            for (offset in (if (delay == null) first else 0) until last) {
                if (offset % 4096 == 0) checkActive()
                val time = offset.toDouble() / SAMPLE_RATE
                val wobble = preset.vibrato * min(1.0, max(0.0, time - .09) * 7) * sin(2 * PI * 5.2 * time)
                val bend = preset.glide * (1 - exp(-time * 22)) * .045
                val phase = phaseStep * offset + 2 * PI * frequency * (wobble * .0016 + bend)
                var value = 0.0
                if (delay != null) {
                    val cursor = offset % delay.size
                    value = delay[cursor] * 2.5
                    delay[cursor] = ((delay[cursor] + delay[(cursor + 1) % delay.size]) * .4997).toFloat()
                }
                if (offset < first) continue
                val chipPhase = if (preset.id == "chiptune") phaseStep * (offset / 4 * 4) else phase
                for ((index, weight) in preset.partials.withIndex()) {
                    if (weight == 0.0) continue
                    val harmonic = index + 1.0
                    val ratio = when (preset.id) {
                        "music_box" -> BOX_RATIOS[index]
                        "celesta" -> CELESTA_RATIOS[index]
                        "piano" -> harmonic * sqrt(1 + .00065 * harmonic * harmonic)
                        else -> harmonic
                    }
                    if (frequency * ratio >= SAMPLE_RATE * .45) break
                    val angle = chipPhase * ratio
                    val damp = if (preset.engine == InstrumentEngine.MODAL || delay != null) exp(-time * index * (1.7 - velocity)) else 1.0
                    val modulation = if (preset.id == "electric_piano") sin(phase * 2) * .45 * exp(-time * 4) else 0.0
                    val oscillator = if (preset.detune > 0) {
                        val offset = preset.detune * .00057762265
                        .62 * sin(angle + modulation) + .38 * sin(angle * (1 + offset) + modulation)
                    } else sin(angle + modulation)
                    value += oscillator * weight * damp
                }
                value /= amplitude
                if (preset.id == "chiptune") value = round(value * 8) / 8
                val air = if (preset.engine == InstrumentEngine.MODAL || delay != null) exp(-time * 65) else .68 + .32 * sin(time * 11)
                value += (noise(seed, offset) - noise(seed, offset - 1)) * preset.noise * air * .42
                val attack = min(1.0, time / preset.attack)
                val tail = min(1.0, (held + release - offset).toDouble() / release)
                val decay = exp(-min(time, 12.0) * preset.decay)
                mix[onset + offset - start] += (value * attack * tail * tail * decay * sqrt(velocity) * .51).toFloat()
            }
        }
        return ShortArray(mix.size) { index ->
            val value = mix[index]
            (value / (1 + abs(value)) * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun noise(seed: Int, index: Int): Double {
        var hash = seed + index * -1640531527
        hash = (hash xor (hash ushr 16)) * -2048144789
        return (hash xor (hash ushr 13)).toDouble() / Int.MAX_VALUE
    }

    private val BOX_RATIOS = doubleArrayOf(1.0, 2.01, 3.93, 6.82)
    private val CELESTA_RATIOS = doubleArrayOf(1.0, 2.76, 4.06, 5.4)
}
