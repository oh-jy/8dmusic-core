package j5i.spatial8d.audio

import android.content.Context
import android.icu.text.Transliterator
import android.os.Build
import android.text.Html
import android.util.Base64
import androidx.core.content.ContextCompat
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.abs
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.AppExecutors

/** 一行带时间轴的歌词；时间以歌曲播放位置为基准，不包含设备延时。 */
data class LyricLine(val timeMs: Long, val text: String)

data class LyricsResult(
    val trackName: String,
    val artistName: String,
    val lines: List<LyricLine>,
    val plainLyrics: String = "",
    val instrumental: Boolean = false
) {
    val synchronized: Boolean get() = lines.isNotEmpty()
}

data class LyricsCandidate(
    val trackName: String,
    val artistName: String,
    val durationSeconds: Double = 0.0,
    val source: String,
    val query: String,
    val synced: Boolean = false,
    val lrcDurationSeconds: Double = 0.0,
    val candidateDurationSeconds: Double = 0.0
)

/**
 * LRCLIB 检索失败时回退 QQ 歌词。调用方传入实际曲目时长，结果优先从本地缓存读取。
 * 回调始终切回主线程；查不到、无时间轴和网络失败均通过 Result 明确返回。
 */
class Lyrics(context: Context) {
    private val appContext = context.applicationContext
    private fun text(key: String) = AppLanguage.text(appContext, key)
    // 歌词属于可长期复用的下载内容，不能放在系统可能随时清理的 cacheDir。
    private val cache = File(appContext.filesDir, "lyrics")
    private val edits = File(appContext.filesDir, "lyrics-edited")
    private val legacyCache = File(appContext.cacheDir, "lyrics")
    private val failures = appContext.getSharedPreferences("lyrics_retry", Context.MODE_PRIVATE)
    private val prefetchExecutor = Executors.newSingleThreadExecutor()
    private val prefetchGeneration = AtomicInteger()
    private val requestLock = Any()
    private val requests = mutableMapOf<String, Pair<Long, MutableList<(Result<LyricsResult>) -> Unit>>>()

    /**
     * 手动检索候选列表。自动匹配写错时，允许用户在候选上重新选择，并可通过完整歌手/时长参与打分。
     */
    fun candidates(
        title: String,
        artist: String = "",
        durationSeconds: Double = 0.0,
        callback: (Result<List<LyricsCandidate>>) -> Unit,
        onProgress: (String) -> Unit = {}
    ) {
        fun progress(stage: String) = ContextCompat.getMainExecutor(appContext).execute { onProgress(stage) }
        if (title.isBlank()) {
            ContextCompat.getMainExecutor(appContext).execute { callback(Result.failure(IllegalArgumentException(text("lyrics.error.title")))) }
            return
        }
        progress(text("lyrics.searching"))
        thread(name = "lyrics-candidates") {
            val result = try {
                Result.success(searchCandidates(title.trim(), knownArtist(artist.trim()), durationSeconds))
            } catch (e: NoSuchElementException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(IOException(text("lyrics.error.network"), e))
            }
            ContextCompat.getMainExecutor(appContext).execute { callback(result) }
        }
    }

    fun load(
        title: String,
        artist: String = "",
        durationSeconds: Double = 0.0,
        callback: (Result<LyricsResult>) -> Unit,
        onProgress: (String) -> Unit = {},
        allowNetwork: Boolean = true
    ) {
        fun progress(stage: String) = ContextCompat.getMainExecutor(appContext).execute { onProgress(stage) }
        if (title.isBlank()) {
            ContextCompat.getMainExecutor(appContext).execute {
                callback(Result.failure(IllegalArgumentException(text("lyrics.error.title"))))
            }
            return
        }
        progress(text("lyrics.progress.cache"))
        val cleanTitle = title.trim()
        val cleanArtist = knownArtist(artist.trim())
        val failureKey = key(cleanTitle, cleanArtist, durationSeconds)
        val requestKey = failureKey + if (allowNetwork) ":network" else ":offline"
        // 合并相同请求；旧请求超时后允许新请求重试。
        val callbacks = synchronized(requestLock) {
            val pending = requests[requestKey]
            if (pending != null && System.currentTimeMillis() - pending.first < 30_000) {
                pending.second += callback
                null
            } else {
                mutableListOf(callback).also { requests[requestKey] = System.currentTimeMillis() to it }
            }
        } ?: return
        thread(name = "lyrics-search") {
            val result = try {
                // 本地持久歌词优先，兼容旧缓存以及元数据变化造成的精确键失配。
                Result.success(cachedLyrics(cleanTitle, cleanArtist, durationSeconds) ?: if (!allowNetwork) {
                    throw NoSuchElementException(text("lyrics.error.cache"))
                } else try {
                    progress(text("lyrics.progress.lrclib"))
                    fetch(title.trim(), artist.trim(), durationSeconds)
                } catch (e: Exception) {
                    Log.i("8DLyrics", "LRCLIB 未命中：${e.javaClass.simpleName}: ${e.message}")
                    progress(text("lyrics.progress.qq"))
                    try {
                        fetchQq(title.trim(), knownArtist(artist.trim()), durationSeconds)
                    } catch (qqError: Exception) {
                        Log.i("8DLyrics", "QQ 未命中：${qqError.message}")
                    progress(text("lyrics.progress.netease"))
                    try {
                        fetchNetease(title.trim(), knownArtist(artist.trim()), durationSeconds)
                    } catch (neteaseError: Exception) {
                        Log.i("8DLyrics", "网易云未命中：${neteaseError.message}")
                        progress(text("lyrics.progress.kugou"))
                        fetchKugou(title.trim(), knownArtist(artist.trim()), durationSeconds)
                    }
                    }
                })
            } catch (e: NoSuchElementException) {
                Log.i("8DLyrics", "QQ 无匹配：${e.message}")
                Result.failure(e)
            } catch (e: Exception) {
                Log.w("8DLyrics", "QQ 请求失败", e)
                Result.failure(IOException(text("lyrics.error.network"), e))
            }
            ContextCompat.getMainExecutor(appContext).execute {
                synchronized(requestLock) {
                    // 迟到的旧请求不能移除同一首歌的新请求。
                    if (requests[requestKey]?.second === callbacks) requests.remove(requestKey)
                }
                synchronized(requestLock) {
                    if (allowNetwork) {
                        if (result.isSuccess) failures.edit().remove(failureKey).apply()
                        else failures.edit().putInt(failureKey, (failures.getInt(failureKey, 0) + 1).coerceAtMost(5)).apply()
                    }
                }
                result.onSuccess { Log.i("8DLyrics", "歌词成功：${it.trackName} · ${it.artistName} · ${it.lines.size} 行") }
                callbacks.forEach { it(result) }
            }
        }
    }

    private fun cachedLyrics(title: String, artist: String, duration: Double): LyricsResult? {
        cached(File(edits, key(title, artist, duration) + ".json"))?.let { return it }
        cacheFile(title, artist, duration).let { file ->
            cached(file)?.let { return it }
            File(legacyCache, file.name).let { old ->
                cached(old)?.let { result ->
                    writeCache(file, JSONObject(old.readText(Charsets.UTF_8)))
                    return result
                }
            }
        }
        val candidates = sequenceOf(cache, legacyCache).flatMap { directory ->
            directory.listFiles { file -> file.extension == "json" }?.asSequence() ?: emptySequence()
        }.mapNotNull { file ->
            try {
                val row = JSONObject(file.readText(Charsets.UTF_8))
                val result = parse(row)
                if (normalizeTitle(result.trackName) != normalizeTitle(title)) return@mapNotNull null
                val actualArtist = knownArtist(result.artistName)
                val artistMatches = artist.isEmpty() || actualArtist.isEmpty() ||
                    normalize(actualArtist) == normalize(artist)
                if (!artistMatches) return@mapNotNull null
                val savedDuration = row.optDouble("duration", 0.0)
                Triple(if (savedDuration > 0) abs(savedDuration - duration) else Double.MAX_VALUE,
                    result.synchronized, result)
            } catch (_: Exception) { null }
        }.sortedWith(compareBy<Triple<Double, Boolean, LyricsResult>>({ it.first }, { !it.second }))
        val best = candidates.firstOrNull() ?: return null
        if (best.first > 3.0) return null
        writeCache(cacheFile(title, artist, duration), JSONObject().apply {
            put("trackName", best.third.trackName)
            put("artistName", best.third.artistName)
            put("syncedLyrics", best.third.lines.joinToString("\n") {
                "[%02d:%02d.%02d]%s".format(it.timeMs / 60000, it.timeMs / 1000 % 60, it.timeMs % 1000 / 10, it.text)
            })
            put("plainLyrics", best.third.plainLyrics)
            put("instrumental", best.third.instrumental)
            put("duration", duration)
        })
        return best.third
    }

    private fun fetch(title: String, artist: String, duration: Double): LyricsResult {
        val cleanArtist = knownArtist(artist)
        val file = cacheFile(title, cleanArtist, duration)
        // 歌曲名是可靠锚点；歌手、时长和版本信息仅用于排序，避免被错误元数据或现场版过滤。
        val rows = JSONArray(request("https://lrclib.net/api/search?track_name=${encode(title)}") ?: "[]")
        val candidates = (0 until rows.length()).map { rows.getJSONObject(it) }
        val best = candidates.mapNotNull { candidate ->
            score(candidate, title, cleanArtist, duration)?.let { it to candidate }
        }.maxWithOrNull(compareBy({ it.first }, { synchronizedWeight(it.second) }))?.second
            ?: throw NoSuchElementException(text("lyrics.error.no_match"))
        return parse(best).also { writeCache(file, best) }
    }

    private fun searchCandidates(title: String, artist: String, duration: Double): List<LyricsCandidate> {
        // 各来源并行检索，单一来源失败不影响其它候选。
        val executor = AppExecutors.io
        val futures = mutableListOf<java.util.concurrent.Future<*>>()
        try {
            val lrclibFuture = executor.submit<List<LyricsCandidate>> {
                try {
                    val rows = JSONArray(request("https://lrclib.net/api/search?track_name=${encode(title)}") ?: "[]")
                    (0 until rows.length()).mapNotNull { rowToCandidate(rows.getJSONObject(it), "LRCLIB") }
                } catch (_: Exception) { emptyList() }
            }
            val qqFuture = executor.submit<List<LyricsCandidate>> {
                try { fetchQqCandidates(title, artist, duration) } catch (_: Exception) { emptyList() }
            }
            val kugouFuture = executor.submit<List<LyricsCandidate>> {
                try { fetchKugouCandidates(title, artist, duration) } catch (_: Exception) { emptyList() }
            }
            val neteaseFuture = executor.submit<List<LyricsCandidate>> {
                try { fetchNeteaseCandidates(title, artist) } catch (_: Exception) { emptyList() }
            }
            futures += listOf(lrclibFuture, qqFuture, kugouFuture, neteaseFuture)
            val merged = LinkedHashSet<LyricsCandidate>()
            merged += lrclibFuture.get(12, TimeUnit.SECONDS)
            merged += qqFuture.get(12, TimeUnit.SECONDS)
            merged += kugouFuture.get(12, TimeUnit.SECONDS)
            merged += neteaseFuture.get(12, TimeUnit.SECONDS)
            if (merged.isEmpty()) throw NoSuchElementException(text("lyrics.error.no_candidates"))
            return merged.sortedByDescending { scoreCandidate(it, title, artist, duration) }
        } finally {
            futures.forEach { it.cancel(true) }
        }
    }

    private fun fetchQqCandidates(title: String, artist: String, duration: Double): List<LyricsCandidate> {
        val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val primary = runCatching {
            val search = JSONObject(request("https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp" +
                "?w=${encode(query)}&format=json&n=20&p=1") ?: "{}")
            search.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list") ?: JSONArray()
        }.getOrElse {
            Log.i("8DLyrics", "QQ 搜索接口不可用，尝试联想搜索：${it.message}")
            JSONArray()
        }
        val candidates = (0 until primary.length()).mapNotNull { index ->
            val row = primary.optJSONObject(index) ?: return@mapNotNull null
            val name = Lyrics.decode(row.optString("songname"))
            val artists = row.optJSONArray("singer") ?: JSONArray()
            val singer = (0 until artists.length()).joinToString(" / ") {
                Lyrics.decode(artists.optJSONObject(it)?.optString("name").orEmpty())
            }
            val mid = row.optString("songmid")
            if (name.isBlank() || mid.isBlank()) return@mapNotNull null
            LyricsCandidate(
                trackName = name,
                artistName = singer,
                durationSeconds = row.optDouble("interval", 0.0),
                source = "QQ",
                query = mid,
                synced = true,
                candidateDurationSeconds = row.optDouble("interval", 0.0)
            )
        }
        if (candidates.isNotEmpty()) return candidates
        return fetchQqSmartboxCandidates(query)
    }

    /** 主搜索接口偶发 500 / 空列表时，联想接口仍能稳定返回 songmid。 */
    private fun fetchQqSmartboxCandidates(query: String): List<LyricsCandidate> {
        val response = runCatching {
            JSONObject(request("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg" +
                "?key=${encode(query)}&format=json") ?: "{}")
        }.getOrElse {
            Log.i("8DLyrics", "QQ 联想搜索失败：${it.message}")
            return emptyList()
        }
        val rows = response.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("itemlist")
            ?: return emptyList()
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val mid = row.optString("mid").ifBlank { row.optString("songmid") }
            val name = decode(row.optString("name").ifBlank { row.optString("songname") })
            if (mid.isBlank() || name.isBlank()) return@mapNotNull null
            val duration = runCatching {
                val detail = JSONObject(request("https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg" +
                    "?songmid=${encode(mid)}&format=json"))
                (detail.optJSONArray("data") ?: JSONArray()).optJSONObject(0)
                    ?.optDouble("interval", 0.0) ?: 0.0
            }.getOrDefault(0.0)
            LyricsCandidate(
                trackName = name,
                artistName = decode(row.optString("singer")),
                source = "QQ",
                query = mid,
                synced = true,
                candidateDurationSeconds = duration
            )
        }
    }

    private fun fetchKugouCandidates(title: String, artist: String, duration: Double): List<LyricsCandidate> {
        fun search(query: String): List<LyricsCandidate> {
            val url = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=${encode(query)}" +
                if (duration > 0) "&duration=${(duration * 1000).toInt()}" else ""
            val rows = JSONObject(request(url) ?: "{}").optJSONArray("candidates") ?: JSONArray()
            val direct = parseKugouCandidates(JSONObject().put("candidates", rows))
            if (direct.isNotEmpty()) return direct
            return parseKugouSongCandidates(kugouSongSearch(query))
        }
        val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val candidates = search(query)
        return if (candidates.isEmpty() && artist.isNotBlank()) search(title) else candidates
    }

    private fun kugouSongSearch(query: String): JSONArray {
        val url = "https://songsearch.kugou.com/song_search_v2?keyword=${encode(query)}" +
            "&page=1&pagesize=20&userid=-1&clientver=&platform=WebFilter&tag=em" +
            "&filter=2&iscorrection=1&privilege_filter=0"
        val response = JSONObject(request(url) ?: "{}")
        return response.optJSONObject("data")?.optJSONArray("lists") ?: JSONArray()
    }

    private fun fetchNeteaseCandidates(title: String, artist: String): List<LyricsCandidate> {
        val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val response = JSONObject(request("https://music.163.com/api/search/get?s=${encode(query)}&type=1&offset=0&limit=20") ?: "{}")
        return parseNeteaseCandidates(response)
    }

    /**
     * 使用选中的候选强制写入缓存。手动选择代表当时的意图，不能再次被旧缓存或自动打分覆盖。
     */
    fun applyCandidate(
        title: String,
        artist: String,
        durationSeconds: Double,
        candidate: LyricsCandidate,
        callback: (Result<LyricsResult>) -> Unit,
        onProgress: (String) -> Unit = {}
    ) {
        fun progress(stage: String) = ContextCompat.getMainExecutor(appContext).execute { onProgress(stage) }
        progress(text("lyrics.progress.fetch"))
        thread(name = "lyrics-apply") {
            val result = try {
                val fetched = fetchCandidate(candidate, title, artist, durationSeconds, persist = true)
                File(edits, key(title, knownArtist(artist), durationSeconds) + ".json").delete()
                failures.edit().remove(key(title, knownArtist(artist), durationSeconds)).apply()
                Result.success(fetched)
            } catch (e: Exception) {
                Result.failure(e)
            }
            ContextCompat.getMainExecutor(appContext).execute { callback(result) }
        }
    }

    /** 候选确认前的预览读取，不写本地缓存；与 applyCandidate 共用抓取逻辑。 */
    fun previewCandidate(
        title: String,
        artist: String,
        durationSeconds: Double,
        candidate: LyricsCandidate,
        callback: (Result<LyricsResult>) -> Unit,
        onProgress: (String) -> Unit = {}
    ) {
        fun progress(stage: String) = ContextCompat.getMainExecutor(appContext).execute { onProgress(stage) }
        progress(text("lyrics.progress.fetch"))
        thread(name = "lyrics-preview") {
            val result = try {
                Result.success(fetchCandidate(candidate, title, artist, durationSeconds, persist = false))
            } catch (e: Exception) {
                Result.failure(e)
            }
            ContextCompat.getMainExecutor(appContext).execute { callback(result) }
        }
    }

    private fun fetchCandidate(
        candidate: LyricsCandidate,
        title: String,
        artist: String,
        duration: Double,
        persist: Boolean
    ): LyricsResult = when (candidate.source) {
        "QQ" -> fetchQqByMid(candidate, title, artist, duration, persist)
        "酷狗" -> fetchKugouById(candidate, title, artist, persist)
        "网易云" -> fetchNeteaseById(candidate, title, artist, duration, persist)
        "LRCLIB" -> fetchLrclibRow(candidate, title, artist, duration, persist)
        else -> throw NoSuchElementException(text("lyrics.error.source"))
    }

    private fun fetchLrclibRow(
        candidate: LyricsCandidate,
        title: String,
        artist: String,
        duration: Double,
        persist: Boolean
    ): LyricsResult {
        val row = try { JSONObject(candidate.query) } catch (_: Exception) { null }
            ?: throw NoSuchElementException(text("lyrics.error.lrclib_content"))
        val result = parse(row)
        if (persist) writeCache(cacheFile(title, knownArtist(artist), duration), result.toRow(duration))
        return result
    }

    private fun fetchQqByMid(
        candidate: LyricsCandidate,
        title: String,
        artist: String,
        duration: Double,
        persist: Boolean
    ): LyricsResult {
        val mid = candidate.query
        val decodedMid = decode(mid)
        if (decodedMid.isBlank()) throw NoSuchElementException(text("lyrics.error.qq_id"))
        val lyric = JSONObject(request("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg" +
            "?songmid=${encode(decodedMid)}&format=json&nobase64=1&g_tk=5381") ?: "{}")
        val synced = lyric.optString("lyric")
        val lines = parseLrc(synced)
        if (lines.isEmpty() && synced.isBlank()) throw NoSuchElementException(text("lyrics.error.content"))
        val result = LyricsResult(candidate.trackName, candidate.artistName, lines, toSimplified(synced))
        if (persist) writeCache(cacheFile(title, knownArtist(artist), duration), result.toRow(duration))
        return result
    }

    private fun fetchKugouById(
        candidate: LyricsCandidate,
        title: String,
        artist: String,
        persist: Boolean
    ): LyricsResult {
        val raw = decode(candidate.query)
        val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        val parts = decoded.split("|", limit = 3)
        if (parts.size == 3 && parts[0] == "hash") {
            val hash = parts[1].takeIf { it.isNotBlank() }
                ?: throw NoSuchElementException(text("lyrics.error.kugou_id"))
            val durationMs = parts[2].toLongOrNull()
                ?: throw NoSuchElementException(text("lyrics.error.kugou_id"))
            val hashLyric = fetchKugouLrcByHash(hash, durationMs)
            val hashLines = parseLrc(hashLyric)
            if (hashLines.isEmpty()) throw NoSuchElementException(text("lyrics.error.content"))
            val hashResult = LyricsResult(candidate.trackName, candidate.artistName, hashLines, toSimplified(hashLyric))
            if (persist) writeCache(cacheFile(title, knownArtist(artist), 0.0), hashResult.toRow(candidate.durationSeconds))
            return hashResult
        }
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) throw NoSuchElementException(text("lyrics.error.kugou_id"))
        val lyricUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&fmt=lrc&charset=utf8" +
            "&id=${encode(parts[0])}&accesskey=${encode(parts[1])}"
        val lyric = JSONObject(request(lyricUrl) ?: "{}")
        val synced = String(Base64.decode(lyric.optString("content"), Base64.DEFAULT), Charsets.UTF_8)
        val lines = parseLrc(synced)
        if (lines.isEmpty() && synced.isBlank()) throw NoSuchElementException(text("lyrics.error.content"))
        val result = LyricsResult(candidate.trackName, candidate.artistName, lines, toSimplified(synced))
        if (persist) writeCache(cacheFile(title, knownArtist(artist), 0.0), result.toRow(candidate.durationSeconds))
        return result
    }

    private fun fetchKugouLrcByHash(hash: String, durationMs: Long): String {
        val url = "https://m.kugou.com/app/i/krc.php?cmd=100&hash=${encode(hash)}&timelength=$durationMs"
        return request(url).orEmpty()
    }

    private fun fetchNeteaseById(
        candidate: LyricsCandidate,
        title: String,
        artist: String,
        duration: Double,
        persist: Boolean
    ): LyricsResult {
        val id = candidate.query.toLongOrNull()
            ?: throw NoSuchElementException(text("lyrics.error.netease_id"))
        val response = JSONObject(request("https://music.163.com/api/song/lyric?id=$id&lv=1&kv=1&tv=-1") ?: "{}")
        val synced = response.optJSONObject("lrc")?.optString("lyric").orEmpty()
        val lines = parseLrc(synced)
        if (lines.isEmpty()) throw NoSuchElementException(text("lyrics.error.content"))
        val result = LyricsResult(candidate.trackName, candidate.artistName, lines, toSimplified(synced))
        if (persist) writeCache(cacheFile(title, knownArtist(artist), duration), result.toRow(duration))
        return result
    }

    private fun LyricsResult.toRow(duration: Double) = JSONObject().apply {
        put("trackName", trackName)
        put("artistName", artistName)
        put("syncedLyrics", lines.joinToString("\n") {
            val total = it.timeMs
            "[%02d:%02d.%03d]%s".format(Locale.US, total / 60000, total / 1000 % 60, total % 1000, it.text)
        })
        put("plainLyrics", plainLyrics)
        put("instrumental", instrumental)
        put("duration", duration)
    }

    fun saveEdited(title: String, artist: String, duration: Double, result: LyricsResult) {
        check(edits.isDirectory || edits.mkdirs()) { "Cannot create lyrics directory" }
        val file = File(edits, key(title, knownArtist(artist), duration) + ".json")
        val temp = File(edits, file.name + ".tmp")
        temp.writeText(result.toRow(duration).toString(), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText(Charsets.UTF_8), Charsets.UTF_8)
            temp.delete()
        }
    }

    fun associate(sourceTitle: String, sourceArtist: String, sourceDuration: Double,
        targetTitle: String, targetArtist: String, targetDuration: Double) {
        val source = key(sourceTitle, sourceArtist, sourceDuration)
        val target = key(targetTitle, targetArtist, targetDuration)
        if (source == target) return
        val files = listOf(File(edits, "$source.json"), cacheFile(sourceTitle, sourceArtist, sourceDuration))
        files.firstOrNull(File::isFile)?.let { original ->
            runCatching {
                File(edits, "$target.json").writeBytes(original.readBytes())
                if (!File(edits, "$target.json").isFile) {
                    cacheFile(targetTitle, targetArtist, targetDuration).writeBytes(original.readBytes())
                }
            }
        }
    }

    private fun rowToCandidate(row: JSONObject, source: String): LyricsCandidate? {
        val trackName = row.optString("trackName", row.optString("name"))
        val artistName = row.optString("artistName")
        val syncedLyrics = row.optString("syncedLyrics")
        val hasLyrics = syncedLyrics.isNotBlank() ||
            row.optString("plainLyrics").isNotBlank() || row.optBoolean("instrumental")
        if (trackName.isBlank() || !hasLyrics) return null
        // LRC 实际覆盖时长取最后一行时间戳；纯文本无时间轴则为 0。
        val lrcDuration = if (syncedLyrics.isNotBlank()) {
            parseLrc(syncedLyrics).lastOrNull()?.let { it.timeMs / 1000.0 } ?: 0.0
        } else 0.0
        return LyricsCandidate(
            trackName = trackName,
            artistName = artistName,
            durationSeconds = row.optDouble("duration", 0.0),
            source = source,
            query = row.toString(),
            synced = syncedLyrics.isNotBlank(),
            lrcDurationSeconds = lrcDuration
        )
    }

    /**
     * 手动候选排序：歌名完全一致 > 歌名包含 > 其它；歌手一致加权；时长接近加权；有同步歌词加权。
     * 用户最关心"歌名 + 歌手都对 + 时长贴得上"，对应分数最高。
     */
    private fun scoreCandidate(candidate: LyricsCandidate, title: String, artist: String, duration: Double): Int {
        val wantedTitle = normalizeTitle(title)
        val actualTitle = normalizeTitle(candidate.trackName)
        var score = when {
            wantedTitle.isEmpty() || actualTitle.isEmpty() -> 0
            actualTitle == wantedTitle -> 200
            actualTitle.contains(wantedTitle) || wantedTitle.contains(actualTitle) -> 80
            else -> 0
        }
        val wantedArtist = normalize(knownArtist(artist))
        val actualArtist = normalize(candidate.artistName)
        score += when {
            wantedArtist.isEmpty() -> 10
            actualArtist == wantedArtist -> 120
            actualArtist.contains(wantedArtist) || wantedArtist.contains(actualArtist) -> 50
            else -> 0
        }
        if (duration > 0 && candidate.durationSeconds > 0) {
            val diff = abs(duration - candidate.durationSeconds)
            score += when {
                diff <= 1.0 -> 60
                diff <= 3.0 -> 30
                diff <= 5.0 -> 10
                else -> 0
            }
        }
        if (candidate.synced) score += 40
        // 来源权重：LRCLIB 候选自带完整 LRC，无需二次抓取，排序略优先。
        if (candidate.source == "LRCLIB") score += 5
        return score
    }

    /** QQ 的公开搜索与歌词接口独立回退，LRCLIB 过载时不必把整首歌判为无歌词。 */
    private fun fetchQq(title: String, artist: String, duration: Double): LyricsResult {
        val candidates = fetchQqCandidates(title, knownArtist(artist), duration)
        Log.i("8DLyrics", "QQ 搜索候选：$title · ${candidates.size}")
        val best = candidates.maxByOrNull { scoreCandidate(it, title, artist, duration) }
            ?: throw NoSuchElementException(text("lyrics.error.no_match"))
        Log.i("8DLyrics", "QQ 选择：${best.trackName} · ${best.query}")
        return fetchQqByMid(best, title, artist, duration, persist = true)
    }

    fun cancelPrefetch() { prefetchGeneration.incrementAndGet() }

    /** 后台串行预取整个曲库；仅自动任务受失败次数限制，手动搜索始终可用。 */
    fun prefetch(songs: List<MusicItem>, maxSongs: Int = 10) {
        val generation = prefetchGeneration.incrementAndGet()
        prefetchExecutor.execute {
            songs.asSequence().filterNot { it.uri.startsWith("http") }.take(maxSongs.coerceAtLeast(0)).forEach { item ->
                if (generation != prefetchGeneration.get()) return@execute
                val title = searchTitle(item.name, item.artist)
                val artist = knownArtist(item.artist)
                val requestKey = key(title, artist, item.duration / 1000.0)
                if (hasCached(title, artist, item.duration / 1000.0) || failures.getInt(requestKey, 0) >= 5) return@forEach
                val done = CountDownLatch(1)
                val result = AtomicReference<Result<LyricsResult>>()
                load(title, artist, item.duration / 1000.0, {
                    result.set(it)
                    done.countDown()
                })
                done.await(45, TimeUnit.SECONDS)
                Log.i("8DLyrics", "后台预取：$title · ${if (result.get()?.isSuccess == true) "成功" else "未命中"}")
                if (generation == prefetchGeneration.get()) Thread.sleep(750)
            }
        }
    }

    fun hasCached(title: String, artist: String, durationSeconds: Double): Boolean =
        cachedLyrics(title, knownArtist(artist), durationSeconds) != null

    private fun cacheFile(title: String, artist: String, duration: Double) =
        File(cache, key(title, artist, duration) + ".json")

    /** 酷狗公开歌词检索使用歌手与时长挑候选，避免把同名翻唱匹配到本地原曲。 */
    private fun fetchKugou(title: String, artist: String, duration: Double): LyricsResult {
        val candidates = fetchKugouCandidates(title, artist, duration)
            .filter { scoreCandidate(it, title, artist, duration) > 0 }
        val best = candidates.maxByOrNull { scoreCandidate(it, title, artist, duration) }
            ?: throw NoSuchElementException(text("lyrics.error.kugou_match"))
        return fetchKugouById(best, title, artist, persist = true)
    }

    private fun fetchNetease(title: String, artist: String, duration: Double): LyricsResult {
        val candidate = fetchNeteaseCandidates(title, artist)
            .maxByOrNull { scoreCandidate(it, title, artist, duration) }
            ?: throw NoSuchElementException(text("lyrics.error.no_match"))
        return fetchNeteaseById(candidate, title, artist, duration, persist = true)
    }

    private fun cached(file: File): LyricsResult? = try {
        if (file.isFile) parse(JSONObject(file.readText(Charsets.UTF_8))) else null
    } catch (_: Exception) {
        // 损坏缓存按未命中处理，不删除用户目录中的其他文件。
        null
    }

    private fun parse(row: JSONObject): LyricsResult {
        val synced = row.optString("syncedLyrics")
        return LyricsResult(
            row.optString("trackName", row.optString("name")),
            row.optString("artistName"),
            parseLrc(synced),
            toSimplified(row.optString("plainLyrics")),
            row.optBoolean("instrumental")
        )
    }

    private fun score(row: JSONObject, title: String, artist: String, duration: Double): Int? {
        val hasLyrics = row.optString("syncedLyrics").isNotBlank() ||
            row.optString("plainLyrics").isNotBlank()
        if (!hasLyrics && !row.optBoolean("instrumental")) return null
        val actualTitle = normalizeTitle(row.optString("trackName", row.optString("name")))
        val wantedTitle = normalizeTitle(title)
        if (actualTitle.isEmpty() || wantedTitle.isEmpty()) return null
        val titleScore = when {
            actualTitle == wantedTitle -> 100
            actualTitle.contains(wantedTitle) || wantedTitle.contains(actualTitle) -> 60
            else -> return null
        }
        val actualArtist = normalize(row.optString("artistName"))
        val wantedArtist = normalize(artist)
        val artistScore = when {
            wantedArtist.isEmpty() -> 10
            actualArtist == wantedArtist -> 50
            actualArtist.contains(wantedArtist) || wantedArtist.contains(actualArtist) -> 25
            else -> -20
        }
        val reportedDuration = row.optDouble("duration", 0.0)
        val durationScore = if (duration <= 0 || reportedDuration <= 0) 0
        else (30 - abs(duration - reportedDuration) * 5).toInt().coerceAtLeast(-30)
        return titleScore + artistScore + durationScore + synchronizedWeight(row)
    }

    private fun synchronizedWeight(row: JSONObject) = if (row.optString("syncedLyrics").isNotBlank()) 40 else 0

    private fun writeCache(file: File, row: JSONObject) {
        try {
            cache.mkdirs()
            val temp = File(cache, file.name + ".tmp")
            temp.writeText(row.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.writeText(temp.readText(Charsets.UTF_8), Charsets.UTF_8)
                temp.delete()
            }
        } catch (_: Exception) {
            // 缓存不可写不影响本次歌词展示。
        }
    }

    private fun writeCache(file: File, row: JSONObject, result: LyricsResult) {
        writeCache(file, JSONObject().apply {
            put("trackName", result.trackName)
            put("artistName", result.artistName)
            put("syncedLyrics", result.lines.joinToString("\n") {
                val total = it.timeMs
                "[%02d:%02d.%02d]%s".format(total / 60000, total / 1000 % 60, total % 1000 / 10, it.text)
            })
            put("plainLyrics", result.plainLyrics)
            put("instrumental", result.instrumental)
            put("duration", if (row.has("interval")) row.optDouble("interval") else row.optDouble("duration") / 1000.0)
        })
    }

    private fun request(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 12_000
            setRequestProperty("Accept", "application/json")
            if (URL(url).host == "c.y.qq.com") {
                // QQ 歌词接口会对自定义 UA 返回 -1310，搜索接口则不受此限制。
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Referer", "https://y.qq.com/")
            } else if (URL(url).host == "music.163.com") {
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Referer", "https://music.163.com/")
            } else if (URL(url).host.endsWith("kugou.com")) {
                setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                setRequestProperty("Referer", "https://www.kugou.com/")
            } else {
                setRequestProperty("User-Agent", "8dmusic-kt/1.0")
            }
        }
        return try {
            when (val status = connection.responseCode) {
                HttpURLConnection.HTTP_NOT_FOUND -> throw NotFoundException()
                in 200..299 -> connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                    val text = it.readText()
                    if (text.length > 1_000_000) throw IOException(this.text("lyrics.error.response_size")) else text
                }
                else -> throw IOException("HTTP $status · ${URL(url).host}")
            }
        } finally {
            connection.disconnect()
        }
    }

    private class NotFoundException : IOException()

    companion object {
        internal fun parseKugouCandidates(response: JSONObject): List<LyricsCandidate> {
            val rows = response.optJSONArray("candidates") ?: JSONArray()
            return (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val id = row.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val accessKey = row.optString("accesskey").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val title = row.optString("song").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                LyricsCandidate(
                    trackName = title,
                    artistName = row.optString("singer"),
                    durationSeconds = row.optDouble("duration", 0.0) / 1000.0,
                    source = "酷狗",
                    query = "$id|$accessKey",
                    synced = true
                )
            }
        }

        internal fun parseKugouSongCandidates(rows: JSONArray): List<LyricsCandidate> =
            (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val hash = row.optString("FileHash").ifBlank { row.optString("HQFileHash") }
                    .takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val durationSeconds = row.optDouble("Duration", row.optDouble("HQDuration", 0.0))
                val durationMs = if (durationSeconds > 0) (durationSeconds * 1000).toLong() else 0L
                val title = stripHtml(row.optString("SongName", row.optString("OriSongName")))
                    .takeIf { it.isNotBlank() } ?: return@mapNotNull null
                LyricsCandidate(
                    trackName = title,
                    artistName = stripHtml(row.optString("SingerName")),
                    durationSeconds = durationSeconds,
                    source = "酷狗",
                    query = "hash|$hash|$durationMs",
                    synced = true
                )
            }

        internal fun parseNeteaseCandidates(response: JSONObject): List<LyricsCandidate> {
            val rows = response.optJSONObject("result")?.optJSONArray("songs") ?: JSONArray()
            return (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val id = row.optLong("id", 0L).takeIf { it > 0 } ?: return@mapNotNull null
                val title = row.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val artists = row.optJSONArray("artists") ?: row.optJSONArray("ar") ?: JSONArray()
                val artist = (0 until artists.length()).mapNotNull { artistIndex ->
                    artists.optJSONObject(artistIndex)?.optString("name")?.takeIf { it.isNotBlank() }
                }.joinToString(" / ")
                LyricsCandidate(
                    trackName = title,
                    artistName = artist,
                    durationSeconds = row.optDouble("duration", row.optDouble("dt", 0.0)) / 1000.0,
                    source = "网易云",
                    query = id.toString(),
                    synced = true
                )
            }
        }

        // ICU transliteration requires Android 10; older releases keep the original text.
        private val traditionalToSimplified by lazy {
            if (Build.VERSION.SDK_INT >= 29) Transliterator.getInstance("Traditional-Simplified") else null
        }

        private fun toSimplified(value: String) =
            if (Build.VERSION.SDK_INT >= 29) traditionalToSimplified?.transliterate(value) ?: value else value

        /** 支持 [mm:ss.xx]、[mm:ss:xx]、小时及同一行多个时间戳；标签和空行会忽略。 */
        fun parseLrc(lrc: String): List<LyricLine> {
            val timestamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
            val lines = mutableListOf<LyricLine>()
            lrc.lineSequence().forEach { raw ->
                val matches = timestamp.findAll(raw).toList()
                if (matches.isEmpty()) return@forEach
                val text = raw.substring(matches.last().range.last + 1).trim()
                if (text.isEmpty()) return@forEach
                matches.forEach { match ->
                    val minutes = match.groupValues[1].toLongOrNull() ?: return@forEach
                    val seconds = match.groupValues[2].toLongOrNull() ?: return@forEach
                    if (seconds >= 60) return@forEach
                    val fraction = match.groupValues[3]
                    val millis = when (fraction.length) {
                        1 -> (fraction + "00").toLong()
                        2 -> (fraction + "0").toLong()
                        3 -> fraction.toLong()
                        else -> 0L
                    }
                    lines += LyricLine((minutes * 60 + seconds) * 1000 + millis, toSimplified(text))
                }
            }
            return lines.sortedBy { it.timeMs }
        }

        private fun normalize(value: String) = value.lowercase(Locale.ROOT)
            .replace(Regex("[\\s\\p{P}\\p{S}]+"), "")
        private fun normalizeTitle(value: String) = value.substringBeforeLast('.')
            .replace(Regex("(?i)[\\[(（【][^\\])）】]*(?:live|现场|翻唱|cover|remix|伴奏|版|version)[^\\])）】]*[\\])）】]"), "")
            .let(::normalize)
        private fun knownArtist(value: String) = value.trim().takeUnless {
            val artist = normalize(it)
            artist.isEmpty() || artist in setOf("unknown", "unknownartist", "未知歌手", "未知艺术家", "佚名")
        }.orEmpty()
        private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        private fun decode(value: String) = Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString()
        private fun stripHtml(value: String) = value
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .trim()
        private fun key(title: String, artist: String, duration: Double): String {
            val input = "${normalize(title)}|${normalize(artist)}"
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            // 文件名仍保留旧格式，时长不参与身份，避免媒体扫描的四舍五入变化使缓存失效。
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun displayTitle(fileName: String): String = fileName.trim()
            .replace(Regex("\\.[a-zA-Z0-9]{1,8}$"), "")

        /** 播放页等处统一展示“歌手 - 歌名”，避免文件名已经带歌手时重复。 */
        fun displayTitleWithArtist(fileName: String, artist: String): String {
            val name = displayTitle(fileName)
            val cleanedArtist = knownArtist(artist)
            if (cleanedArtist.isEmpty() || looksGarbledArtist(cleanedArtist)) return name
            val normalizedName = name.replace(Regex("\\s*[-–—·]\\s*"), "-").trim()
            val normalizedArtist = cleanedArtist.replace(Regex("\\s*[-–—·]\\s*"), "-").trim()
            val cleanedName = if (normalizedName.startsWith(normalizedArtist, ignoreCase = true) &&
                normalizedName.length > normalizedArtist.length &&
                normalizedName[normalizedArtist.length] == '-'
            ) normalizedName.substring(normalizedArtist.length + 1).trim() else normalizedName
            return if (cleanedName == cleanedArtist) cleanedArtist else "$cleanedArtist - $cleanedName"
        }

        /** 列表展示只保留歌名：移除扩展名、歌手名、连接符及连接符两侧空格。 */
        fun displaySongTitle(fileName: String, artist: String): String {
            val name = displayTitle(fileName).replace(Regex("\\s+"), " ").trim()
            val cleanedArtist = knownArtist(artist).takeUnless(::looksGarbledArtist).orEmpty()
            if (cleanedArtist.isNotEmpty()) {
                val escaped = Regex.escape(cleanedArtist)
                val withoutPrefix = name.replace(
                    Regex("^\\s*(?:$escaped\\s*[-–—·|/]\\s*)+", RegexOption.IGNORE_CASE),
                    "",
                ).trim()
                val withoutArtist = withoutPrefix.replace(
                    Regex("\\s*[-–—·|/]\\s*$escaped\\s*$", RegexOption.IGNORE_CASE),
                    "",
                ).trim()
                if (withoutArtist != name) return withoutArtist
            }
            val dashParts = name.split(Regex("\\s+[-–—]\\s+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            return if (dashParts.size >= 2) dashParts.last() else name
        }

        /**
         * 保守识别乱码歌手：含替换符，或没有任何中日韩文字却出现两个以上 Latin-1 增补区字符
         * （UTF-8 被按 Latin-1 解码的典型特征）。Björk、Beyoncé 这类只含一个特殊字符的正常名称不会命中。
         */
        private fun looksGarbledArtist(value: String): Boolean {
            if (value.contains('�')) return true
            val hasCjk = value.any { it.code in 0x4E00..0x9FFF || it.code in 0x3400..0x4DBF }
            val mojibakeCount = value.count { it.code in 0x80..0xFF }
            return !hasCjk && mojibakeCount >= 2
        }

        /** 常见文件名为“歌手 - 歌名”；只调整展示和检索，不修改原始文件名。 */
        fun searchTitle(fileName: String, artist: String): String {
            val name = displayTitle(fileName)
            // 在线曲库使用“歌名 · 歌手”，先拆分避免只剩歌手参与检索。
            name.substringBefore(" · ").takeIf { artist.isNotBlank() && name.endsWith(" · $artist") }?.let { return it.trim() }
            // 歌手元数据常缺失，但本地文件普遍按“歌手 - 歌名”命名，不能把整段当作歌名。
            val withoutArtist = if (artist.isNotBlank() && name.startsWith(artist, ignoreCase = true))
                name.substring(artist.length).trimStart('-', '–', '—', '·', ' ') else name
            return withoutArtist.substringAfterLast(" - ").substringAfterLast(" · ").trim()
        }
    }
}
