package j5i.spatial8d.feature.ui

import android.content.Context
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.FormBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal class ArtistImageStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("artist_images", Context.MODE_PRIVATE)
    private val dir = File(context.applicationContext.filesDir, "artist_images").apply { mkdirs() }

    fun images(artist: String): List<String> {
        val names = runCatching { JSONArray(prefs.getString("list_${id(artist)}", "[]")) }.getOrDefault(JSONArray())
        return (0 until names.length()).mapNotNull { index -> names.optString(index).takeIf { it.isNotBlank() } }
            .map { File(dir, it) }
            .filter { it.isFile && it.length() > 0 }
            .sortedByDescending { it.lastModified() }
            .map { it.absolutePath }
    }

    fun selected(artist: String): String? {
        val list = images(artist)
        val saved = prefs.getString("sel_${id(artist)}", null)
        return list.firstOrNull { it == saved } ?: list.firstOrNull()
    }

    fun select(artist: String, path: String) {
        if (path in images(artist)) prefs.edit().putString("sel_${id(artist)}", path).apply()
    }

    fun add(artist: String, bytes: ByteArray): String? {
        if (bytes.size !in 1024..8_000_000) return null
        val file = File(dir, "${id(artist)}-${System.currentTimeMillis()}-${bytes.size}.img")
        return runCatching {
            file.writeBytes(bytes)
            val key = id(artist)
            val names = JSONArray(prefs.getString("list_$key", "[]"))
            names.put(file.name)
            prefs.edit().putString("list_$key", names.toString()).apply()
            file.absolutePath
        }.getOrNull()
    }

    fun remove(artist: String, path: String) {
        val file = File(path)
        if (file.parentFile == dir) file.delete()
        val key = id(artist)
        val names = JSONArray(prefs.getString("list_$key", "[]"))
        val kept = JSONArray()
        for (index in 0 until names.length()) {
            val name = names.optString(index)
            if (name.isNotBlank() && name != file.name) kept.put(name)
        }
        prefs.edit().putString("list_$key", kept.toString()).apply()
        if (prefs.getString("sel_$key", null) == path) prefs.edit().remove("sel_$key").apply()
    }

    fun clear(artist: String) {
        images(artist).forEach { File(it).delete() }
        val key = id(artist)
        prefs.edit().remove("list_$key").remove("sel_$key").apply()
    }

    /** 为缺少歌手信息的单曲绑定用户手动输入的歌手名，后续按该歌手匹配图片。 */
    fun assignArtist(uri: String, artist: String) {
        if (uri.isBlank() || artist.isBlank()) return
        prefs.edit().putString("song_${uriKey(uri)}", artist.trim()).apply()
    }

    fun assignedArtist(uri: String): String =
        if (uri.isBlank()) "" else prefs.getString("song_${uriKey(uri)}", "").orEmpty().trim()

    private fun uriKey(uri: String): String = MessageDigest.getInstance("SHA-256")
        .digest(uri.toByteArray())
        .joinToString("") { "%02x".format(it) }
        .take(20)

    fun id(artist: String): String = MessageDigest.getInstance("SHA-256")
        .digest(artist.trim().lowercase(Locale.ROOT).toByteArray())
        .joinToString("") { "%02x".format(it) }
        .take(20)
}

internal data class ArtistImageCandidate(
    val artist: String,
    val source: String,
    val imageUrl: String
)

internal object ArtistImageSearch {
    private val client = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build()
    private val cache = LinkedHashMap<String, Pair<Long, Pair<List<ArtistImageCandidate>, String>>>(32, 0.75f, true)

    fun search(
        artist: String,
        onProgress: (List<ArtistImageCandidate>, String) -> Unit = { _, _ -> },
        log: (() -> String) -> Unit = {}
    ): Pair<List<ArtistImageCandidate>, String> {
        val name = artist.trim()
        if (name.isBlank()) return emptyList<ArtistImageCandidate>() to ""
        val key = name.lowercase(Locale.ROOT)
        val cached = synchronized(cache) { cache[key]?.takeIf { System.nanoTime() < it.first }?.second }
        if (cached != null) return cached
        val calls = CopyOnWriteArrayList<Call>()
        fun request(url: String, referer: String, body: FormBody? = null): JSONObject {
            check(!Thread.currentThread().isInterrupted)
            val builder = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").header("Referer", referer)
            if (body != null) builder.post(body)
            val call = client.newCall(builder.build())
            calls += call
            try {
                check(!Thread.currentThread().isInterrupted)
                return call.execute().use { response ->
                    require(response.isSuccessful) { "HTTP ${response.code}" }
                    val responseBody = requireNotNull(response.body)
                    responseBody.byteStream().use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            check(!Thread.currentThread().isInterrupted)
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= 2_000_000) { "响应过大" }
                            output.write(buffer, 0, count)
                        }
                        JSONObject(output.toString("UTF-8"))
                    }
                }
            } finally {
                calls -= call
            }
        }
        val sources = linkedMapOf<String, () -> List<ArtistImageCandidate>>(
            "QQ音乐" to {
                val primary = runCatching {
                    request("https://c.y.qq.com/soso/fcgi-bin/client_search_cp" +
                        "?w=${encode(name)}&format=json&t=9&n=15&p=1", "https://y.qq.com/")
                }.getOrNull()
                val parsed = primary?.takeIf { it.optInt("code", -1) == 0 }?.let {
                    parseQqArtistImages(it.optJSONObject("data")?.optJSONObject("singer")?.optJSONArray("list")
                        ?: JSONArray())
                }.orEmpty()
                if (parsed.isNotEmpty()) parsed else {
                    val json = request("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg" +
                        "?key=${encode(name)}&format=json", "https://y.qq.com/")
                    require(json.optInt("code", -1) == 0)
                    parseQqSmartboxArtistImages(
                        json.optJSONObject("data")?.optJSONObject("singer")?.optJSONArray("itemlist") ?: JSONArray()
                    )
                }
            },
            "酷狗" to {
                val json = request("https://mobileservice.kugou.com/api/v3/search/singer?keyword=${encode(name)}&page=1&pagesize=10", "https://www.kugou.com/")
                require(json.optInt("status") == 1)
                val singers = json.optJSONArray("data") ?: json.optJSONObject("data")?.optJSONArray("info") ?: JSONArray()
                val matches = (0 until singers.length()).mapNotNull { singers.optJSONObject(it) }
                    .filter { artistImageNameMatches(name, it.optString("singername")) }
                    .sortedByDescending { artistImageKey(it.optString("singername")) == artistImageKey(name) }.take(2)
                matches.flatMap { singer ->
                    val id = singer.optLong("singerid")
                    if (id <= 0) emptyList() else {
                        val detail = request("https://mobileservice.kugou.com/api/v3/singer/info?singerid=$id", "https://www.kugou.com/")
                        require(detail.optInt("status") == 1)
                        parseKugouArtistImages(JSONArray().put(detail.optJSONObject("data")))
                    }
                }
            },
            "网易云" to {
                val json = request(
                    "https://music.163.com/api/search/get/web",
                    "https://music.163.com/",
                    FormBody.Builder().add("s", name).add("type", "100").add("offset", "0").add("limit", "20").build()
                )
                require(json.optInt("code") == 200)
                parseNeteaseArtistImages(json.optJSONObject("result")?.optJSONArray("artists") ?: JSONArray())
            },
            "Deezer" to {
                val json = request("https://api.deezer.com/search/artist?q=${encode(name)}&limit=15", "https://www.deezer.com/")
                require(!json.has("error"))
                parseDeezerArtistImages(json.optJSONArray("data") ?: JSONArray())
            }
        )
        try {
            val result = collectArtistImages(name, sources.mapValues { (source, fetch) ->
                {
                    log { "search 检索歌手图片 source=$source query=${name.take(60).replace(Regex("\\p{Cntrl}"), " ")}" }
                    try { fetch() } catch (error: Exception) {
                        log { "search 歌手图片来源失败 source=$source error=${error.javaClass.simpleName}" }
                        throw error
                    }
                }
            }, onProgress = onProgress)
            if (result.first.isNotEmpty()) synchronized(cache) {
                cache[key] = (System.nanoTime() + TimeUnit.MINUTES.toNanos(5)) to result
                while (cache.size > 32) cache.remove(cache.keys.first())
            }
            return result
        } finally {
            calls.forEach { it.cancel() }
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
}

internal fun parseNeteaseArtistImages(artists: JSONArray): List<ArtistImageCandidate> =
    (0 until artists.length()).mapNotNull { index -> artists.optJSONObject(index)?.let { row ->
            val image = listOf(row.optString("picUrl"), row.optString("img1v1Url"))
                .mapNotNull(::artistImageUrl).firstOrNull()
                ?.let { if (it.contains('?')) it else "$it?param=600y600" }
            image?.let { ArtistImageCandidate(row.optString("name"), "网易云", it) }
    } }

internal fun parseDeezerArtistImages(rows: JSONArray): List<ArtistImageCandidate> =
    (0 until rows.length()).mapNotNull { index -> rows.optJSONObject(index)?.let { row ->
            val image = listOf(row.optString("picture_xl"), row.optString("picture_big"), row.optString("picture_medium"))
                .mapNotNull(::artistImageUrl).firstOrNull()
            image?.let { ArtistImageCandidate(row.optString("name"), "Deezer", it) }
    } }

internal fun parseQqArtistImages(rows: JSONArray): List<ArtistImageCandidate> =
    (0 until rows.length()).mapNotNull { index -> rows.optJSONObject(index)?.let { row ->
        val mid = row.optString("singerMID").ifBlank { row.optString("mid") }
        val image = artistImageUrl(row.optString("singerPic"))?.replace("R150x150", "R500x500")
            ?: mid.takeIf { it.matches(Regex("[A-Za-z0-9]+")) }
                ?.let { "https://y.gtimg.cn/music/photo_new/T001R500x500M000$it.jpg" }
        image?.let { ArtistImageCandidate(row.optString("singerName").ifBlank { row.optString("name") }, "QQ音乐", it) }
    } }

internal fun parseQqSmartboxArtistImages(rows: JSONArray): List<ArtistImageCandidate> =
    (0 until rows.length()).mapNotNull { index -> rows.optJSONObject(index)?.let { row ->
        val name = row.optString("name").ifBlank { row.optString("singer") }
        val mid = row.optString("mid")
        val image = artistImageUrl(row.optString("pic"))?.replace("R150x150", "R500x500")
            ?: mid.takeIf { it.matches(Regex("[A-Za-z0-9]+")) }
                ?.let { "https://y.gtimg.cn/music/photo_new/T001R500x500M000$it.jpg" }
        image?.let { ArtistImageCandidate(name, "QQ音乐", it) }
    } }

internal fun parseKugouArtistImages(rows: JSONArray): List<ArtistImageCandidate> =
    (0 until rows.length()).mapNotNull { index -> rows.optJSONObject(index)?.let { row ->
        artistImageUrl(row.optString("imgurl").replace("{size}", "400"))?.let {
            ArtistImageCandidate(row.optString("singername"), "酷狗", it)
        }
    } }

private fun artistImageUrl(value: String): String? = value.replace("http://", "https://")
    .takeIf { it.startsWith("https://") && runCatching { java.net.URI(it).host != null }.getOrDefault(false) }

private fun artistImageKey(value: String) = value.lowercase(Locale.ROOT).replace(Regex("[\\s\\p{P}\\p{S}]+"), "")

private fun artistImageNameMatches(query: String, candidate: String): Boolean {
    val wanted = artistImageKey(query)
    val name = artistImageKey(candidate)
    return wanted.isNotEmpty() && name.isNotEmpty() && (name.contains(wanted) || wanted.contains(name))
}

internal fun rankArtistImages(rows: List<ArtistImageCandidate>, artist: String): List<ArtistImageCandidate> =
    rows.filter { artistImageNameMatches(artist, it.artist) && artistImageUrl(it.imageUrl) != null }
        .sortedByDescending { artistImageKey(it.artist) == artistImageKey(artist) }
        .distinctBy { it.source to it.imageUrl }

internal fun collectArtistImages(
    artist: String,
    sources: Map<String, () -> List<ArtistImageCandidate>>,
    timeoutMillis: Long = 9_000,
    onProgress: (List<ArtistImageCandidate>, String) -> Unit = { _, _ -> }
): Pair<List<ArtistImageCandidate>, String> {
    if (sources.isEmpty()) return emptyList<ArtistImageCandidate>() to ""
    val executor = Executors.newFixedThreadPool(minOf(4, sources.size))
    val completion = ExecutorCompletionService<Pair<String, Result<List<ArtistImageCandidate>>>>(executor)
    val rows = mutableListOf<ArtistImageCandidate>()
    val statuses = mutableMapOf<String, String>()
    fun snapshot(pending: String) = rankArtistImages(rows.sortedBy { sources.keys.indexOf(it.source) }, artist) to
        sources.keys.joinToString(" · ") { "$it ${statuses[it] ?: pending}" }
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    val futures = sources.map { (source, fetch) -> completion.submit { source to runCatching(fetch) } }
    try {
        repeat(sources.size) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) return snapshot("超时")
            val completed = completion.poll(remaining, TimeUnit.NANOSECONDS) ?: return snapshot("超时")
            val (source, result) = completed.get()
            result.onSuccess { candidates ->
                val matched = rankArtistImages(candidates, artist)
                rows += matched
                statuses[source] = if (matched.isEmpty()) "无匹配" else "${matched.size}项"
            }.onFailure { statuses[source] = "失败" }
            val progress = snapshot("检索中")
            onProgress(progress.first, progress.second)
        }
        return snapshot("超时")
    } finally {
        futures.forEach { it.cancel(true) }
        executor.shutdownNow()
    }
}
