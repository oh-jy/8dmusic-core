package j5i.jianpu

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToLong
import java.util.function.Consumer
import java.util.function.IntConsumer

/** Entry point loaded reflectively by the host from the signed plugin JAR. */
class JianpuPlugin {
    @Suppress("unused")
    fun analyze(
        context: Context,
        audioUri: String,
        outputDirectory: String,
        modelPath: String,
        bpm: Int,
        progress: IntConsumer,
    ): String {
        val output = File(outputDirectory).apply { mkdirs() }
        val uri = Uri.parse(audioUri)
        val title = displayTitle(context, uri)
        return analyzeFull(context, uri, output, modelPath, bpm, title) { percent ->
            progress.accept(percent)
        }
    }

    /**
     * 整曲识别并在简谱 SVG / MusicXML 中叠加歌词。
     * lyricsJson 为宿主传入的 [{"t": 毫秒, "s": 文本}] 同步歌词数组；没有歌词时传空数组即可。
     */
    @Suppress("unused")
    fun analyzeWithLyrics(
        context: Context,
        audioUri: String,
        outputDirectory: String,
        modelPath: String,
        bpm: Int,
        lyricsJson: String,
        progress: IntConsumer,
    ): String {
        val output = File(outputDirectory).apply { mkdirs() }
        val uri = Uri.parse(audioUri)
        val title = displayTitle(context, uri)
        return analyzeFull(context, uri, output, modelPath, bpm, title, parseLyrics(lyricsJson)) { percent ->
            progress.accept(percent)
        }
    }

    /**
     * 先识别播放点附近的短片段并通过 preview 回调返回，再在后台补全整首歌曲。
     * 旧版宿主仍可调用上面的 analyze 入口。
     */
    @Suppress("unused")
    fun analyzeWithPreview(
        context: Context,
        audioUri: String,
        outputDirectory: String,
        modelPath: String,
        bpm: Int,
        positionMs: Long,
        progress: IntConsumer,
        preview: Consumer<String>,
    ): String {
        val output = File(outputDirectory).apply { mkdirs() }
        val uri = Uri.parse(audioUri)
        val title = displayTitle(context, uri)
        runPreview(context, uri, output, modelPath, bpm, positionMs, title, { percent ->
            progress.accept(percent)
        }, { payload -> preview.accept(payload) })
        return analyzeFull(context, uri, output, modelPath, bpm, title) { percent ->
            progress.accept(22 + percent * 78 / 100)
        }
    }

    private fun runPreview(
        context: Context,
        uri: Uri,
        output: File,
        modelPath: String,
        bpm: Int,
        positionMs: Long,
        title: String,
        progress: (Int) -> Unit,
        preview: (String) -> Unit,
    ) {
        try {
            val result = transcribeWindow(
                context = context,
                uri = uri,
                output = output,
                modelPath = modelPath,
                bpm = if (bpm in 40..240) bpm else null,
                keyTonic = null,
                positionMs = positionMs,
                title = title,
                xmlName = "preview.musicxml",
            ) { value -> progress(value) } ?: return
            if (result.optInt("noteCount", 0) <= 0) return
            progress(21)
            preview(result.toString())
        } catch (error: Exception) {
            Log.w("8DJianpu", "preview skipped", error)
        }
    }

    /**
     * 预览前沿续跑：以 positionMs 为锚点重新取 [positionMs - 5s, positionMs + 10s] 片段，
     * 沿用首段预览的速度与调号，输出与整首歌曲小节网格对齐的 MusicXML 供宿主拼接。
     */
    @Suppress("unused")
    fun analyzeSegment(
        context: Context,
        audioUri: String,
        outputDirectory: String,
        modelPath: String,
        bpm: Int,
        keyTonic: Int,
        positionMs: Long,
        progress: IntConsumer,
    ): String {
        val output = File(outputDirectory).apply { mkdirs() }
        val uri = Uri.parse(audioUri)
        val title = displayTitle(context, uri)
        val result = transcribeWindow(
            context = context,
            uri = uri,
            output = output,
            modelPath = modelPath,
            bpm = bpm.takeIf { it in 40..240 },
            keyTonic = keyTonic,
            positionMs = positionMs,
            title = title,
            xmlName = "segment.musicxml",
        ) { value -> progress.accept((value * 100 / 21).coerceIn(0, 100)) }
            ?: JSONObject().put("ok", false).put("noteCount", 0)
        return result.toString()
    }

    private fun transcribeWindow(
        context: Context,
        uri: Uri,
        output: File,
        modelPath: String,
        bpm: Int?,
        keyTonic: Int?,
        positionMs: Long,
        title: String,
        xmlName: String,
        progress: (Int) -> Unit,
    ): JSONObject? {
        val (clipStartMs, clipEndMs) = previewBounds(positionMs)
        progress(1)
        val window = AudioDecoder.decodeWindowToMono22050(context, uri, clipStartMs, clipEndMs) { value ->
            progress(1 + value * 7 / 100)
        }
        if (window.samples.isEmpty()) return null
        progress(9)
        val modelOutput = BasicPitch.run(window.samples, modelPath) { value ->
            progress(9 + value * 11 / 100)
        }
        val duration = window.samples.size.toDouble() / BasicPitch.SAMPLE_RATE
        val durationMs = window.samples.size * 1000L / BasicPitch.SAMPLE_RATE
        val raw = NoteDecoder.decode(modelOutput.note, modelOutput.onset, modelOutput.nFrames)
        val events = raw.mapNotNull { note ->
            val start = BasicPitch.frameToTime(note.startFrame)
            val end = minOf(BasicPitch.frameToTime(note.endFrame), duration)
            if (end <= start + 0.02) null
            else NoteEvent(start, end, note.midi, note.amplitude.coerceIn(0f, 1f))
        }.sortedWith(compareBy<NoteEvent> { it.start }.thenBy { it.midi })
        val result = JSONObject()
            .put("ok", true)
            .put("noteCount", 0)
            .put("windowStartMs", window.startMs)
            .put("windowEndMs", window.startMs + durationMs)
            .put("durationMs", durationMs)
            .put("notes", eventJson(events, window.startMs))
        progress(20)
        if (events.isEmpty()) return result
        val localBpm = bpm ?: MusicTheory.estimateTempo(events)
        val quantized = MusicTheory.quantizeWindow(events, localBpm, window.startMs / 1000.0, keyTonic = keyTonic)
        if (quantized.score.notes.isEmpty()) return result
        val xml = File(output, xmlName)
        xml.writeText(MusicXmlWriter.write(quantized.score, title), Charsets.UTF_8)
        return result
            .put("ok", true)
            .put("musicXmlPath", xml.absolutePath)
            .put("startOffsetMs", quantized.startOffsetMs)
            .put("bpm", quantized.score.bpm)
            .put("key", MusicTheory.keyName(quantized.score.keyTonic))
            .put("noteCount", quantized.score.notes.size)
    }

    @Suppress("unused")
    fun analyzeEvents(
        context: Context, audioUri: String, modelPath: String,
        startMs: Long, endMs: Long, progress: IntConsumer,
    ): String {
        require(startMs >= 0 && endMs - startMs in 1..20_000)
        val window = AudioDecoder.decodeWindowToMono22050(context, Uri.parse(audioUri), startMs, endMs) {
            progress.accept(it / 5)
        }
        val durationMs = window.samples.size * 1000L / BasicPitch.SAMPLE_RATE
        val events = if (window.samples.isEmpty()) emptyList() else {
            val output = BasicPitch.run(window.samples, modelPath) { progress.accept(20 + it * 79 / 100) }
            NoteDecoder.decode(output.note, output.onset, output.nFrames).mapNotNull { note ->
                val start = BasicPitch.frameToTime(note.startFrame).coerceAtLeast(0.0)
                val end = minOf(BasicPitch.frameToTime(note.endFrame), durationMs / 1000.0)
                if (end <= start + .02) null else NoteEvent(start, end, note.midi, note.amplitude.coerceIn(0f, 1f))
            }
        }
        progress.accept(100)
        return JSONObject().put("windowStartMs", window.startMs)
            .put("windowEndMs", window.startMs + durationMs).put("notes", eventJson(events, window.startMs)).toString()
    }

    private fun eventJson(events: List<NoteEvent>, offsetMs: Long) = JSONArray().apply {
        events.forEach { note ->
            put(JSONObject().put("startMs", offsetMs + (note.start * 1000).roundToLong())
                .put("endMs", offsetMs + (note.end * 1000).roundToLong())
                .put("midi", note.midi).put("amplitude", note.amplitude.toDouble()))
        }
    }

    private fun analyzeFull(
        context: Context,
        uri: Uri,
        output: File,
        modelPath: String,
        bpm: Int,
        title: String,
        lyrics: List<LyricPhrase> = emptyList(),
        progress: (Int) -> Unit,
    ): String {
        progress(1)
        val audio = AudioDecoder.decodeToMono22050(context, uri) { value ->
            progress(2 + value * 26 / 100)
        }
        val duration = audio.size.toDouble() / BasicPitch.SAMPLE_RATE
        progress(28)
        val modelOutput = BasicPitch.run(audio, modelPath) { value ->
            progress(30 + value * 45 / 100)
        }
        val raw = NoteDecoder.decode(modelOutput.note, modelOutput.onset, modelOutput.nFrames)
        val events = raw.mapNotNull { note ->
            val start = BasicPitch.frameToTime(note.startFrame)
            val end = minOf(BasicPitch.frameToTime(note.endFrame), duration)
            if (end <= start + 0.02) null
            else NoteEvent(start, end, note.midi, note.amplitude.coerceIn(0f, 1f))
        }.sortedWith(compareBy<NoteEvent> { it.start }.thenBy { it.midi })
        progress(78)
        val actualBpm = if (bpm in 40..240) bpm else MusicTheory.estimateTempo(events)
        val score = MusicTheory.quantize(events, actualBpm)
        val quantizedMidi = File(output, "quantized.mid")
        val rawMidi = File(output, "raw.mid")
        val musicXml = File(output, "score.musicxml")
        val svg = File(output, "score.svg")
        val rawEvents = File(output, "events.json")
        quantizedMidi.writeBytes(MidiWriter.writeQuantized(score, title))
        rawMidi.writeBytes(MidiWriter.writeRaw(events, actualBpm, title))
        musicXml.writeText(MusicXmlWriter.write(score, title, lyrics), Charsets.UTF_8)
        svg.writeText(JianpuSvg.render(score, title, lyrics), Charsets.UTF_8)
        rawEvents.writeText(eventJson(events, 0).toString(), Charsets.UTF_8)
        val lyricChars = LyricAligner.assign(score, lyrics).values.sumOf { it.size }
        progress(100)
        return JSONObject()
            .put("ok", true)
            .put("title", title)
            .put("bpm", score.bpm)
            .put("key", MusicTheory.keyName(score.keyTonic))
            .put("keyTonic", score.keyTonic)
            .put("keyFifths", MusicTheory.keyFifths(score.keyTonic))
            .put("noteCount", score.notes.size)
            .put("rawNoteCount", events.size)
            .put("lyricChars", lyricChars)
            .put("durationSec", duration)
            .put("midiPath", quantizedMidi.absolutePath)
            .put("rawMidiPath", rawMidi.absolutePath)
            .put("eventsPath", rawEvents.absolutePath)
            .put("musicXmlPath", musicXml.absolutePath)
            .put("svgPath", svg.absolutePath)
            .toString()
    }

    private fun parseLyrics(raw: String): List<LyricPhrase> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val result = ArrayList<LyricPhrase>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val text = item.optString("s").trim()
                if (text.isNotEmpty()) result += LyricPhrase(item.optLong("t", 0L).coerceAtLeast(0L), text)
            }
            result
        }.getOrDefault(emptyList())
    }

    private fun displayTitle(context: Context, uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull().orEmpty().ifBlank {
            runCatching { File(uri.path.orEmpty()).name }.getOrDefault("")
        }
        val base = name.substringBeforeLast('.').trim().take(40)
        return base.ifBlank { "简谱" }
    }

    companion object {
        internal const val PREVIEW_LOOKBACK_MS = 5_000L
        internal const val PREVIEW_LOOKAHEAD_MS = 10_000L

        /** 优先识别当前播放点前 5 秒到后 10 秒的片段，便于歌词按行完整对齐。 */
        internal fun previewBounds(positionMs: Long): Pair<Long, Long> {
            val position = positionMs.coerceAtLeast(0L)
            return maxOf(0L, position - PREVIEW_LOOKBACK_MS) to position + PREVIEW_LOOKAHEAD_MS
        }
    }
}
