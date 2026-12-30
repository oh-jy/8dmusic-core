package j5i.spatial8d.ui

import android.content.Context
import android.util.Log
import j5i.spatial8d.audio.LyricLine
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

internal val staffStepOrder = "CDEFGAB"

data class StaffNote(
    val startStep: Int,
    val durationSteps: Int,
    val midi: Int,
    val step: Char,
    val alter: Int,
    val octave: Int,
    val type: String,
    val dotted: Boolean,
) {
    val diatonic: Int get() = octave * 7 + staffStepOrder.indexOf(step.uppercaseChar()).coerceAtLeast(0)
}

data class StaffScore(
    val title: String,
    val bpm: Int,
    val keyFifths: Int,
    val beats: Int,
    val beatType: Int,
    val divisions: Int,
    val notes: List<StaffNote>,
    val totalSteps: Int,
    /** 乐谱第 0 步在整首歌曲中的绝对起始时间；局部预览大于 0。 */
    val startOffsetMs: Long = 0L,
    /** 是否已识别完整歌曲；片段预览为 false，全曲完成后替换为 true。 */
    val complete: Boolean = true,
) {
    val stepsPerMeasure: Int get() = (beats * divisions * 4 / beatType.coerceAtLeast(1)).coerceAtLeast(1)
    val stepMs: Double get() = 60_000.0 / bpm.coerceIn(20, 400) / divisions.coerceAtLeast(1)
    val keyName: String get() = keyNameForFifths(keyFifths)
    val measureMs: Double get() = stepsPerMeasure * stepMs

    fun startMs(note: StaffNote): Double = startOffsetMs + note.startStep * stepMs
    fun endMs(note: StaffNote): Double = startOffsetMs + (note.startStep + note.durationSteps) * stepMs

    /**
     * 将后续续跑片段按绝对小节网格接到当前预览之后：保留分界前的音符（跨界的截断到分界），
     * 分界及之后的音符全部采用后段结果，避免重叠窗口产生重复音符。
     */
    fun mergedWith(later: StaffScore): StaffScore {
        val shiftSteps = ((later.startOffsetMs - startOffsetMs) / stepMs).roundToInt()
        require(shiftSteps > 0) { "续跑片段必须位于当前预览之后" }
        val combined = ArrayList<StaffNote>(notes.size + later.notes.size)
        for (note in notes) {
            if (note.startStep >= shiftSteps) continue
            val endStep = note.startStep + note.durationSteps
            if (endStep > shiftSteps) {
                val trimmed = shiftSteps - note.startStep
                if (trimmed > 0) combined += note.copy(durationSteps = trimmed)
            } else {
                combined += note
            }
        }
        for (note in later.notes) {
            combined += note.copy(startStep = note.startStep + shiftSteps)
        }
        combined.sortBy { it.startStep }
        return copy(
            notes = combined,
            totalSteps = maxOf(totalSteps, shiftSteps + later.totalSteps),
            complete = false,
        )
    }
}

internal fun keyNameForFifths(fifths: Int): String = when (fifths.coerceIn(-7, 7)) {
    -7 -> "Cb"
    -6 -> "Gb"
    -5 -> "Db"
    -4 -> "Ab"
    -3 -> "Eb"
    -2 -> "Bb"
    -1 -> "F"
    0 -> "C"
    1 -> "G"
    2 -> "D"
    3 -> "A"
    4 -> "E"
    5 -> "B"
    6 -> "F#"
    else -> "C#"
}

/** 调号中该音级默认的升降：+1 升、-1 降、0 还原。 */
internal fun keySignatureAlter(step: Char, fifths: Int): Int {
    val upper = step.uppercaseChar()
    return when {
        fifths > 0 -> if ("FCGDAEB".indexOf(upper) in 0 until fifths.coerceAtMost(7)) 1 else 0
        fifths < 0 -> if ("BEADGCF".indexOf(upper) in 0 until (-fifths).coerceAtMost(7)) -1 else 0
        else -> 0
    }
}

/** MusicXML 调号（fifths）对应的简谱主音音级（0=C … 11=B）。 */
internal fun keyTonicPitchClass(fifths: Int): Int = Math.floorMod(fifths * 7, 12)

data class JianpuNumber(val accidental: String, val degree: Int, val octave: Int)

/** 与离线简谱插件一致的简谱标记：相对调号主音的音级、升降号与八度。 */
internal fun jianpuNumberFor(midi: Int, fifths: Int): JianpuNumber {
    val relative = midi - (keyTonicPitchClass(fifths) + 60)
    val octave = Math.floorDiv(relative, 12)
    val semitone = Math.floorMod(relative, 12)
    return when (semitone) {
        0 -> JianpuNumber("", 1, octave)
        1 -> JianpuNumber("♯", 1, octave)
        2 -> JianpuNumber("", 2, octave)
        3 -> JianpuNumber("♭", 3, octave)
        4 -> JianpuNumber("", 3, octave)
        5 -> JianpuNumber("", 4, octave)
        6 -> JianpuNumber("♯", 4, octave)
        7 -> JianpuNumber("", 5, octave)
        8 -> JianpuNumber("♯", 5, octave)
        9 -> JianpuNumber("", 6, octave)
        10 -> JianpuNumber("♭", 7, octave)
        else -> JianpuNumber("", 7, octave)
    }
}

/** 高音谱表（E4 为最下线，diatonic=30）需要的加线位置，按从低到高返回。 */
internal fun staffLedgerLines(diatonic: Int): List<Int> {
    if (diatonic < 29) {
        val lowest = if (diatonic % 2 == 0) diatonic else diatonic + 1
        val result = ArrayList<Int>()
        var value = 28
        while (value >= lowest) {
            result += value
            value -= 2
        }
        return result.reversed()
    }
    if (diatonic > 39) {
        val highest = if (diatonic % 2 == 0) diatonic else diatonic - 1
        val result = ArrayList<Int>()
        var value = 40
        while (value <= highest) {
            result += value
            value += 2
        }
        return result
    }
    return emptyList()
}

data class StaffLyricChar(
    val text: String,
    /** 对应音符的起始绝对时间，用于把歌词字符固定在音符正上方。 */
    val noteStartMs: Double,
    val startMs: Double,
    val endMs: Double,
    val slot: Int,
    val slots: Int,
)

/**
 * 歌词文件只有逐行时间轴，这里按行时间范围把字符依次落到该行前几个音符上；
 * 字符多于音符时在同一音符下均分时值并居中排开。
 */
internal fun mapLyricsToNotes(score: StaffScore, lines: List<LyricLine>): List<StaffLyricChar> {
    if (score.notes.isEmpty() || lines.isEmpty()) return emptyList()
    val sorted = lines.filter { it.text.isNotBlank() }.sortedBy { it.timeMs }
    if (sorted.isEmpty()) return emptyList()
    val toleranceMs = score.stepMs * 0.5
    val boundaries = IntArray(sorted.size + 1)
    var cursor = 0
    for (index in sorted.indices) {
        val threshold = sorted[index].timeMs - toleranceMs
        while (cursor < score.notes.size && score.startMs(score.notes[cursor]) < threshold) cursor++
        boundaries[index] = cursor
    }
    boundaries[sorted.size] = score.notes.size

    val result = ArrayList<StaffLyricChar>()
    for (lineIndex in sorted.indices) {
        val from = boundaries[lineIndex]
        val to = boundaries[lineIndex + 1]
        if (to <= from) continue
        val chars = sorted[lineIndex].text.filterNot { it.isWhitespace() }.map { it.toString() }
        if (chars.isEmpty()) continue
        val notes = score.notes.subList(from, to)
        val charCount = chars.size
        val noteCount = notes.size
        val assignments = IntArray(charCount) { charIndex ->
            if (charCount <= noteCount) {
                if (charCount == 1) 0
                else (charIndex.toLong() * (noteCount - 1) / (charCount - 1)).toInt()
            } else {
                ((charIndex.toLong() * noteCount) / charCount).toInt().coerceIn(0, noteCount - 1)
            }
        }
        val slots = IntArray(noteCount)
        for (noteIndex in assignments) slots[noteIndex]++
        val nextSlot = IntArray(noteCount)
        for (charIndex in 0 until charCount) {
            val noteIndex = assignments[charIndex]
            val note = notes[noteIndex]
            val total = slots[noteIndex].coerceAtLeast(1)
            val slot = nextSlot[noteIndex]++
            val noteStart = score.startMs(note)
            val noteEnd = score.endMs(note)
            val piece = (noteEnd - noteStart) / total
            val start = noteStart + piece * slot
            val end = if (slot == total - 1) noteEnd else start + piece
            result += StaffLyricChar(chars[charIndex], noteStart, start, end, slot, total)
        }
    }
    return result
}

object StaffScoreParser {
    fun parse(xml: String, startOffsetMs: Long = 0L, complete: Boolean = true): StaffScore {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { factory.isExpandEntityReferences = false }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml.trimStart('\uFEFF'))))
        val root = document.documentElement
        val title = firstTagText(root, "work-title").orEmpty()
        val divisions = firstTagText(root, "divisions")?.toIntOrNull()?.coerceIn(1, 96) ?: 4
        val fifths = firstTagText(root, "fifths")?.toIntOrNull()?.coerceIn(-7, 7) ?: 0
        val beats = firstTagText(root, "beats")?.toIntOrNull()?.coerceIn(1, 32) ?: 4
        val beatType = firstTagText(root, "beat-type")?.toIntOrNull()?.coerceIn(1, 32) ?: 4
        val bpm = tempoOf(root) ?: 120
        val notes = ArrayList<MutableNote>()
        var cursor = 0
        var openTie: MutableNote? = null
        val parts = children(root, "part")
        for (part in parts) {
            for (measure in children(part, "measure")) {
                for (note in children(measure, "note")) {
                    val duration = firstText(note, "duration")?.toIntOrNull() ?: continue
                    if (firstChild(note, "rest") != null) {
                        openTie = null
                        cursor += duration
                        continue
                    }
                    val pitch = firstChild(note, "pitch") ?: run {
                        cursor += duration
                        continue
                    }
                    val stepText = firstText(pitch, "step")?.trim().orEmpty()
                    val step = stepText.firstOrNull()?.uppercaseChar() ?: 'C'
                    val alter = firstText(pitch, "alter")?.toIntOrNull() ?: 0
                    val octave = firstText(pitch, "octave")?.toIntOrNull() ?: 4
                    val midi = midiOf(step, alter, octave)
                    val type = firstText(note, "type")?.trim()?.lowercase().orEmpty().ifBlank { "quarter" }
                    val dotted = firstChild(note, "dot") != null
                    val tieStop = hasTie(note, "stop")
                    val tieStart = hasTie(note, "start")
                    val existing = openTie
                    if (tieStop && existing != null && existing.midi == midi) {
                        existing.duration += duration
                        if (!tieStart) openTie = null
                    } else {
                        val added = MutableNote(cursor, duration, midi, step, alter, octave, type, dotted)
                        notes += added
                        openTie = if (tieStart) added else null
                    }
                    cursor += duration
                }
            }
        }
        val totalSteps = maxOf(cursor, notes.maxOfOrNull { it.start + it.duration } ?: 0)
        return StaffScore(
            title = title,
            bpm = bpm.coerceIn(20, 400),
            keyFifths = fifths,
            beats = beats,
            beatType = beatType,
            divisions = divisions,
            notes = notes.map { StaffNote(it.start, it.duration, it.midi, it.step, it.alter, it.octave, it.type, it.dotted) },
            totalSteps = totalSteps,
            startOffsetMs = startOffsetMs.coerceAtLeast(0L),
            complete = complete,
        )
    }

    private class MutableNote(
        val start: Int,
        var duration: Int,
        val midi: Int,
        val step: Char,
        val alter: Int,
        val octave: Int,
        val type: String,
        val dotted: Boolean,
    )

    private fun midiOf(step: Char, alter: Int, octave: Int): Int {
        val semitone = when (step) {
            'C' -> 0
            'D' -> 2
            'E' -> 4
            'F' -> 5
            'G' -> 7
            'A' -> 9
            'B' -> 11
            else -> 0
        }
        return (octave + 1) * 12 + semitone + alter
    }

    private fun tempoOf(root: Element): Int? {
        val sounds = root.getElementsByTagName("sound")
        for (index in 0 until sounds.length) {
            val value = (sounds.item(index) as? Element)?.getAttribute("tempo")?.toIntOrNull()
            if (value != null) return value
        }
        val minutes = root.getElementsByTagName("per-minute")
        for (index in 0 until minutes.length) {
            val value = minutes.item(index).textContent?.trim()?.toIntOrNull()
            if (value != null) return value
        }
        return null
    }

    private fun hasTie(note: Element, type: String): Boolean {
        if (children(note, "tie").any { it.getAttribute("type") == type }) return true
        val notations = firstChild(note, "notations") ?: return false
        return children(notations, "tied").any { it.getAttribute("type") == type }
    }

    private fun firstText(element: Element, tag: String): String? =
        firstChild(element, tag)?.textContent?.trim()

    private fun firstTagText(root: Element, tag: String): String? =
        root.getElementsByTagName(tag).item(0)?.textContent?.trim()

    private fun firstChild(element: Element, tag: String): Element? {
        val nodes = element.childNodes
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element && node.tagName == tag) return node
        }
        return null
    }

    private fun children(element: Element, tag: String): List<Element> {
        val result = ArrayList<Element>()
        val nodes = element.childNodes
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element && node.tagName == tag) result += node
        }
        return result
    }
}

/** 会话内内存缓存；自动识别结果不落盘，超出容量时淘汰最久未使用的歌曲。 */
internal class StaffScoreMemory(private val capacity: Int = 6) {
    @Volatile var version: Long = 0L
        private set

    private val lock = Any()
    private val scores = object : LinkedHashMap<String, StaffScore>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StaffScore>?): Boolean = size > capacity
    }

    fun put(
        trackKey: String,
        xml: String,
        startOffsetMs: Long = 0L,
        complete: Boolean = true,
    ): StaffScore {
        val score = StaffScoreParser.parse(xml, startOffsetMs, complete)
        synchronized(lock) { scores[trackKey] = score }
        version++
        return score
    }

    fun load(trackKey: String): StaffScore? = synchronized(lock) { scores[trackKey] }

    /** 把续跑片段的 MusicXML 合并进当前内存预览；没有预览或全曲已完成时返回 null。 */
    fun merge(trackKey: String, xml: String, startOffsetMs: Long): StaffScore? {
        val later = StaffScoreParser.parse(xml, startOffsetMs, complete = false)
        if (later.notes.isEmpty()) return null
        synchronized(lock) {
            val base = scores[trackKey] ?: return null
            if (base.complete) return null
            if (later.bpm != base.bpm || later.divisions != base.divisions ||
                later.beats != base.beats || later.beatType != base.beatType) return null
            val deltaMs = later.startOffsetMs - base.startOffsetMs
            if (deltaMs <= 0L) return null
            val shiftSteps = (deltaMs / base.stepMs).roundToInt()
            if (shiftSteps <= 0 || kotlin.math.abs(shiftSteps * base.stepMs - deltaMs) > base.stepMs * 0.05) return null
            val merged = base.mergedWith(later)
            scores[trackKey] = merged
            version++
            return merged
        }
    }

    fun remove(trackKey: String) {
        synchronized(lock) { scores.remove(trackKey) }
        version++
    }
}

/** 识别出的 MusicXML 只在内存中供五线谱可视化读取；不写入应用私有目录。 */
object StaffScoreStore {
    private val memory = StaffScoreMemory()
    val version: Long get() = memory.version

    fun put(
        trackKey: String,
        xml: String,
        startOffsetMs: Long = 0L,
        complete: Boolean = true,
    ): StaffScore {
        val score = memory.put(trackKey, xml, startOffsetMs, complete)
        runCatching {
            Log.i("8DStaff", "memory track=${trackKey.take(120)} notes=${score.notes.size} bpm=${score.bpm} " +
                "offset=${score.startOffsetMs} complete=${score.complete}")
        }
        return score
    }

    fun load(trackKey: String): StaffScore? = memory.load(trackKey)

    fun merge(trackKey: String, xml: String, startOffsetMs: Long): StaffScore? {
        val merged = memory.merge(trackKey, xml, startOffsetMs) ?: return null
        runCatching {
            Log.i("8DStaff", "extended track=${trackKey.take(120)} notes=${merged.notes.size} " +
                "steps=${merged.totalSteps} offset=${merged.startOffsetMs} complete=${merged.complete}")
        }
        return merged
    }

    fun remove(trackKey: String) = memory.remove(trackKey)

    /** 清理旧版本遗留的私有目录乐谱缓存与中断的临时识别输出。 */
    fun cleanupLegacy(context: Context) {
        runCatching {
            File(context.filesDir, "jianpu-scores").deleteRecursively()
            val cutoff = System.currentTimeMillis() - 10 * 60_000L
            listOf(File(context.cacheDir, "jianpu"), File(context.cacheDir, "jianpu-auto")).forEach { parent ->
                parent.listFiles()?.forEach { child ->
                    if (child.lastModified() < cutoff) runCatching { child.deleteRecursively() }
                }
            }
        }
    }
}
