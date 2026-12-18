package j5i.spatial8d.audio.timbre

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import j5i.jianpu.JianpuPluginRunner
import j5i.jianpu.JianpuPluginStore
import j5i.spatial8d.audio.InferenceRuntime
import j5i.spatial8d.core.PcmBuffer
import j5i.spatial8d.core.timbre.InstrumentPreset
import j5i.spatial8d.core.timbre.InstrumentRenderer
import j5i.spatial8d.core.timbre.TimbreNote
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal class TimbreController(
    private val context: Context,
    private val main: Handler,
    private val positionMs: () -> Long,
    private val install: (PcmBuffer, Boolean) -> Boolean,
    private val update: (String, Int) -> Unit,
    private val fail: (String) -> Unit,
) {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0

    fun cancel() { generation++ }

    fun close() {
        cancel()
        executor.shutdownNow()
    }

    fun start(uri: Uri, sourceIdentity: String, durationMs: Long, targetMs: Long, preset: InstrumentPreset) {
        val own = ++generation
        val started = SystemClock.elapsedRealtime()
        fun checkActive() {
            if (own != generation || Thread.currentThread().isInterrupted) throw CancellationException()
        }
        fun status(key: String, progress: Int = 0) = main.post { if (own == generation) update(key, progress) }
        fun publish(buffer: PcmBuffer, complete: Boolean) {
            main.post {
                if (own != generation || !install(buffer, complete)) buffer.close()
                else Log.i(TAG, "${preset.id} ${if (complete) "full" else "preview"} ready in ${SystemClock.elapsedRealtime() - started} ms")
            }
        }
        executor.execute {
            try {
                checkActive()
                val entry = JianpuPluginStore(context).current() ?: throw Unavailable("timbre.plugin")
                if (!InferenceRuntime.installed(context)) throw Unavailable("timbre.runtime")
                val sourceKey = digest("events-v1\n$sourceIdentity\n$durationMs\n${entry.descriptor.fileSha256}\n${entry.descriptor.modelSha256}")
                val directory = File(context.cacheDir, "$CACHE_DIRECTORY/$sourceKey")
                val cache = File(directory, "${preset.id}-v${InstrumentRenderer.VERSION}.pcm")
                val length = frame(durationMs) * 2L
                if (cache.isFile && cache.length() == length) {
                    val complete = cacheBuffer(cache, durationMs)
                    publish(complete, true)
                    return@execute
                }
                val reader = JianpuPluginRunner.eventReader(context, entry, uri) ?: throw Unavailable("timbre.plugin")
                val originFile = File(directory, "origin.txt")
                val origin = runCatching { originFile.readText().toLong() }.getOrNull()?.takeIf { it in 0 until BLOCK_MS }
                    ?: ((targetMs - 2000).coerceAtLeast(0) % BLOCK_MS).also { value ->
                        runCatching { writeAtomic(originFile, value.toString()) }
                    }
                val blocks = buildList {
                    add(0L)
                    var boundary = if (origin == 0L) BLOCK_MS else origin
                    while (boundary < durationMs) {
                        add(boundary)
                        boundary += BLOCK_MS
                    }
                    add(durationMs)
                }
                val first = blocks.indexOfLast { it <= targetMs }.coerceIn(0, blocks.size - 2)
                val count = blocks.size - 1
                val rolling = PcmBuffer(RATE, 1, false, durationMs * 1000, baseFrame = frame(blocks[first]),
                    rollingMemory = true, memoryLimitBytes = RATE * 2 * 48)
                var published = false
                var next = first
                var tail = ByteArray(0)
                val ready = BooleanArray(count)
                var rendered = 0
                var backfill = 0
                var staging: File? = null
                var output: RandomAccessFile? = runCatching {
                    directory.mkdirs()
                    File.createTempFile("render-", ".part", directory).also { staging = it }.let { RandomAccessFile(it, "rw") }
                }.getOrNull()
                var fullEnabled = output != null

                fun append(bytes: ByteArray) {
                    checkActive()
                    while (!rolling.append(bytes)) {
                        checkActive()
                        Thread.sleep(50)
                    }
                }

                fun abandonCache(error: IOException) {
                    Log.w(TAG, "PCM cache unavailable", error)
                    runCatching { output?.close() }
                    output = null
                    fullEnabled = false
                }

                try {
                    while (next < count || fullEnabled && rendered < count) {
                        checkActive()
                        if (fullEnabled && rendered == count) {
                            try {
                                requireNotNull(output).apply { setLength(length); close() }
                                moveAtomic(requireNotNull(staging), cache)
                                publish(cacheBuffer(cache, durationMs), true)
                                return@execute
                            } catch (error: IOException) {
                                abandonCache(error)
                            }
                        }
                        val activePosition = positionMs()
                        val needed = next < count && (!published || blocks[next] - activePosition <= 8000)
                        val disk = output
                        if (needed && disk != null && ready[next]) {
                            try {
                                val bytes = ByteArray((frame(blocks[next + 1]) - frame(blocks[next])) * 2)
                                disk.seek(frame(blocks[next]) * 2L)
                                disk.readFully(bytes)
                                val nextTail = ByteArray((frame(minOf(durationMs, blocks[next + 1] + OVERLAP_MS)) -
                                    frame(blocks[next + 1])) * 2)
                                disk.seek(length + next * OVERLAP_BYTES)
                                disk.readFully(nextTail)
                                append(bytes)
                                tail = nextTail
                                next++
                                continue
                            } catch (error: IOException) {
                                abandonCache(error)
                            }
                        }
                        while (backfill < count && ready[backfill]) backfill++
                        val index = when {
                            needed -> next
                            fullEnabled && backfill < count -> backfill
                            else -> { Thread.sleep(75); continue }
                        }
                        val from = blocks[index]
                        val to = blocks[index + 1]
                        val renderEnd = minOf(durationMs, to + OVERLAP_MS)
                        val beginRead = (from - OVERLAP_MS).coerceAtLeast(0)
                        val endRead = (renderEnd + OVERLAP_MS).coerceAtMost(durationMs)
                        val eventsFile = File(directory, "$from-$to.notes.json")
                        val notes = runCatching { parseNotes(eventsFile.readText(), beginRead, endRead) }.getOrNull()
                            ?: reader(beginRead, endRead) { checkActive() }.let { payload ->
                                checkActive()
                                parseNotes(payload, beginRead, endRead).also { runCatching { writeAtomic(eventsFile, payload) } }
                            }
                        val pcm = encode(InstrumentRenderer.render(notes, preset, from, renderEnd, ::checkActive))
                        val bodySize = (frame(to) - frame(from)) * 2
                        val body = pcm.copyOf(bodySize)
                        val ending = pcm.copyOfRange(bodySize, pcm.size)
                        if (index == next && needed) {
                            if (published && activePosition >= from) Log.w(TAG, "render frontier reached at $from ms")
                            append(if (tail.isEmpty()) body else crossfade(tail, body))
                            tail = ending
                            next++
                            if (!published) {
                                publish(rolling, false)
                                published = true
                            }
                            if (next == count) rolling.decodeDone = true
                        }
                        output?.let { file ->
                            try {
                                val previous = if (index > 0 && ready[index - 1]) ByteArray(
                                    (frame(minOf(durationMs, from + OVERLAP_MS)) - frame(from)) * 2
                                ).also {
                                    file.seek(length + (index - 1) * OVERLAP_BYTES)
                                    file.readFully(it)
                                } else null
                                file.seek(frame(from) * 2L)
                                file.write(if (previous == null) body else crossfade(previous, body))
                                ready[index] = true
                                rendered++
                                if (index + 1 < count && ready[index + 1]) {
                                    val offset = frame(to) * 2L
                                    val nextHead = ByteArray(minOf(ending.size, (frame(blocks[index + 2]) - frame(to)) * 2))
                                    file.seek(offset)
                                    file.readFully(nextHead)
                                    file.seek(offset)
                                    file.write(crossfade(ending, nextHead))
                                }
                                file.seek(length + index * OVERLAP_BYTES)
                                file.write(ending)
                            } catch (error: IOException) {
                                abandonCache(error)
                            }
                        }
                        if (published) status(if (fullEnabled) "timbre.partial" else "timbre.streaming", rendered * 100 / count)
                        if (fullEnabled && rendered == count) {
                            try {
                                checkActive()
                                requireNotNull(output).apply { setLength(length); close() }
                                moveAtomic(requireNotNull(staging), cache)
                                publish(cacheBuffer(cache, durationMs), true)
                                return@execute
                            } catch (error: IOException) {
                                abandonCache(error)
                            }
                        }
                    }
                    if (next == count) rolling.decodeDone = true
                } finally {
                    if (!published) rolling.close()
                    runCatching { output?.close() }
                    staging?.delete()
                }
            } catch (error: Exception) {
                if (own == generation && error !is CancellationException) {
                    Log.w(TAG, "${preset.id} rendering failed", error)
                    main.post { if (own == generation) fail((error as? Unavailable)?.key ?: "timbre.failed") }
                }
            } catch (error: LinkageError) {
                if (own == generation) {
                    Log.w(TAG, "Transcription runtime failed", error)
                    main.post { if (own == generation) fail("timbre.runtime") }
                }
            }
        }
    }

    private class Unavailable(val key: String) : IOException(key)

    companion object {
        const val CACHE_DIRECTORY = "instrument-timbre"
        private const val TAG = "8DTimbre"
        private const val RATE = InstrumentRenderer.SAMPLE_RATE
        private const val BLOCK_MS = 11_000L
        private const val OVERLAP_MS = 1_000L
        private const val OVERLAP_BYTES = RATE * 2L
        private fun frame(ms: Long) = InstrumentRenderer.frame(ms)

        private fun cacheBuffer(file: File, durationMs: Long) = PcmBuffer(RATE, 1, false, durationMs * 1000,
            completeFile = file)

        private fun parseNotes(payload: String, from: Long, to: Long): List<TimbreNote> {
            val result = JSONObject(payload)
            require(result.getLong("windowStartMs") in (from - 100)..(to + 100))
            val notes: JSONArray = result.getJSONArray("notes")
            return List(notes.length()) { index ->
                val event = notes.getJSONObject(index)
                TimbreNote(event.getLong("startMs").coerceIn(from, to), event.getLong("endMs").coerceIn(from, to),
                    event.getInt("midi"), event.getDouble("amplitude"))
            }
        }

        private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

        private fun writeAtomic(file: File, content: String) {
            file.parentFile?.mkdirs()
            val temporary = File.createTempFile("notes-", ".part", file.parentFile)
            try {
                temporary.writeText(content)
                moveAtomic(temporary, file)
            } finally { temporary.delete() }
        }

        private fun moveAtomic(from: File, to: File) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }

        private fun encode(samples: ShortArray): ByteArray = ByteArray(samples.size * 2).also { bytes ->
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples)
        }

        internal fun crossfade(previous: ByteArray, current: ByteArray): ByteArray {
            val frames = minOf(previous.size, current.size) / 2
            val old = ByteBuffer.wrap(previous).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val mix = ByteBuffer.wrap(current.copyOf()).order(ByteOrder.LITTLE_ENDIAN)
            val output = mix.asShortBuffer()
            for (index in 0 until frames) {
                val weight = index.toDouble() / (frames - 1).coerceAtLeast(1)
                output.put(index, (old.get(index) * (1 - weight) + output.get(index) * weight).roundToInt().toShort())
            }
            return mix.array()
        }
    }
}
