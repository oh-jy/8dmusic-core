package j5i.spatial8d.feature.source

import android.util.Log
import j5i.spatial8d.AppExecutors
import j5i.spatial8d.MainActivity
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.ui.DanmakuSettings
import java.util.concurrent.Future

internal const val COMMENT_DANMAKU_BATCH_SIZE = 50
internal data class CommentPool(val source: String, val comments: List<OnlineComment>,
    val nextPages: Map<OnlineCommentTrack, Int> = emptyMap(),
    val buffered: List<OnlineComment> = emptyList(), val seenTexts: Set<String> = emptySet(),
    val lastPages: Map<OnlineCommentTrack, List<String>> = emptyMap()) {
    val hasMore: Boolean get() = nextPages.isNotEmpty() || buffered.isNotEmpty()
}

internal fun commentDanmakuText(value: String): String {
    val text = value.replace(Regex("[\\s\\u3000]+"), " ").trim()
    val end = text.offsetByCodePoints(0, minOf(100, text.codePointCount(0, text.length)))
    return "${text.take(end)}${if (end < text.length) "…" else ""}"
}

internal fun loadCommentBatch(pool: CommentPool, limit: Int = COMMENT_DANMAKU_BATCH_SIZE,
    load: (OnlineCommentTrack, Int) -> OnlineCommentPage): CommentPool {
    val pages = pool.nextPages.toMutableMap()
    val failedPages = mutableMapOf<OnlineCommentTrack, Int>()
    val lastPages = pool.lastPages.toMutableMap()
    val comments = pool.buffered.toMutableList()
    val seen = pool.seenTexts.toMutableSet().apply { addAll(pool.comments.map { commentDanmakuText(it.text) }) }
    var attempts = 0
    var failure: Exception? = null
    while (pages.isNotEmpty() && comments.size < limit && attempts < 12) {
        for ((track, page) in pages.toMap()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            if (comments.size >= limit || attempts >= 12) break
            attempts++
            try {
                val result = load(track, page)
                (if (page == 1) result.hot + result.latest else result.latest).forEach { comment ->
                    val text = commentDanmakuText(comment.text)
                    if (text.isNotEmpty() && seen.add(text)) comments += comment
                }
                val signature = result.latest.map { commentDanmakuText(it.text) }
                if (result.more && signature.isNotEmpty() && signature != lastPages[track]) pages[track] = page + 1
                else pages.remove(track)
                lastPages[track] = signature
            } catch (error: Exception) {
                if (error is InterruptedException || Thread.currentThread().isInterrupted) throw InterruptedException()
                failure = error
                failedPages[track] = page
                pages.remove(track)
            }
        }
    }
    if (comments.isEmpty()) failure?.let { throw it }
    pages.putAll(failedPages)
    return pool.copy(comments = comments.take(limit), buffered = comments.drop(limit), nextPages = pages,
        seenTexts = seen.toList().takeLast(500).toSet(), lastPages = lastPages.filterKeys { it in pages })
}

internal fun preferredCommentSources(preferred: String): List<String> =
    listOf(preferred).filter { it in onlineCommentSources } + onlineCommentSources.filter { it != preferred }

internal fun loadPreferredCommentPool(preferred: String, load: (String) -> CommentPool?): CommentPool? {
    var failure: Exception? = null
    for (source in preferredCommentSources(preferred)) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        try {
            load(source)?.takeIf { it.comments.isNotEmpty() }?.let { return it }
        } catch (error: Exception) {
            if (error is InterruptedException || Thread.currentThread().isInterrupted) throw InterruptedException()
            failure = error
        }
    }
    failure?.let { throw it }
    return null
}

internal fun MainActivity.loadCommentDanmaku(item: MusicItem, preferred: String): CommentPool? {
    val (title, artist) = commentMatchDefaults(item)
    val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
    val providers = pluginStore.list().filter {
        it.enabled && it.descriptor.id in onlineCommentSources &&
            "search" in it.descriptor.capabilities && "comments" in it.descriptor.capabilities
    }
    check(providers.isNotEmpty()) { "comments.provider_required" }
    return loadPreferredCommentPool(preferred) { source ->
        val provider = providers.firstOrNull { it.descriptor.id == source } ?: return@loadPreferredCommentPool null
        val matches = matchCommentTracks(source, pluginSearch(provider, query, 1, useCredentials = false), title, artist)
        val group = defaultCommentMatch(groupCommentTracks(matches), artist) ?: return@loadPreferredCommentPool null
        loadCommentBatch(CommentPool(source, emptyList(), group.tracks.associateWith { 1 })) { track, page ->
            loadOnlineCommentPage(provider, track, page)
        }
    }
}

internal fun MainActivity.loadNextCommentDanmaku(pool: CommentPool): CommentPool {
    val provider = pluginStore.list().firstOrNull {
        it.enabled && it.descriptor.id == pool.source && "comments" in it.descriptor.capabilities
    } ?: error("comments.provider_required")
    return loadCommentBatch(pool) { track, page -> loadOnlineCommentPage(provider, track, page) }
}

internal class CommentDanmakuController(private val activity: MainActivity) {
    private var requestKey: Pair<MusicItem, String>? = null
    private var generation = 0
    private var job: Future<*>? = null
    private var pool: CommentPool? = null
    private var history = emptyList<OnlineComment>()
    private var nextRequested = false
    val loading: Boolean get() = job != null
    var onChanged: (() -> Unit)? = null
    var statusKey = "visual.danmaku.disabled"
        private set

    init { activity.visualizerView.onCommentDanmakuBatchFinished = ::nextBatch }

    private fun display(comments: List<OnlineComment>): List<String> = comments.map { commentDanmakuText(it.text) }

    fun statusText(): String {
        val loaded = pool ?: return activity.t(statusKey)
        val source = activity.t("cover.source.${loaded.source.substringAfter('.')}")
        val label = activity.t("visual.danmaku.loaded").format(source, loaded.comments.size)
        return if (statusKey in listOf("source.comments.failed", "video.web.loading")) "$label\n${activity.t(statusKey)}" else label
    }

    fun sync(item: MusicItem?, settings: DanmakuSettings, foreground: Boolean, playing: Boolean) {
        activity.visualizerView.setCommentDanmakuPlaying(foreground && playing && settings.enabled)
        if (!settings.enabled || item == null) {
            if (requestKey != null) {
                cancel()
                pool = null
                history = emptyList()
                nextRequested = false
                requestKey = null
                activity.visualizerView.setCommentDanmaku(emptyList())
            }
            setStatus(if (settings.enabled) "no.song" else "visual.danmaku.disabled")
            return
        }
        if (!foreground) return
        val key = item to settings.preferredSource
        if (requestKey == key) {
            if (nextRequested && job == null) nextBatch()
            return
        }
        cancel()
        requestKey = key
        pool = null
        history = emptyList()
        nextRequested = false
        activity.visualizerView.setCommentDanmaku(emptyList())
        val request = generation
        job = AppExecutors.io.submit {
            val result = runCatching { activity.loadCommentDanmaku(item, settings.preferredSource) }
            activity.main.post {
                if (generation != request || activity.isFinishing || activity.isDestroyed) return@post
                job = null
                result.onSuccess { loaded ->
                    pool = loaded
                    history = loaded?.comments.orEmpty()
                    val texts = display(loaded?.comments.orEmpty())
                    activity.visualizerView.setCommentDanmaku(texts)
                    setStatus(if (loaded == null) "source.comments.empty" else "visual.danmaku.loaded")
                    Log.i("CommentDanmaku", "loaded source=${loaded?.source} count=${texts.size}")
                }.onFailure { error ->
                    setStatus(if (error.message == "comments.provider_required") "visual.danmaku.provider_required" else "source.comments.failed")
                    Log.w("CommentDanmaku", "Comment loading failed", error)
                }
            }
        }
        setStatus("source.comments.match.loading")
    }

    private fun nextBatch() {
        val current = pool ?: return
        nextRequested = true
        if (job != null || !activity.pageActive || !activity.visualizerView.creative.danmaku.enabled) return
        if (!current.hasMore) {
            nextRequested = false
            activity.visualizerView.appendCommentDanmaku(display(history))
            return
        }
        val request = generation
        job = AppExecutors.io.submit {
            val result = runCatching { activity.loadNextCommentDanmaku(current) }
            activity.main.post {
                if (request != generation || activity.isFinishing || activity.isDestroyed) return@post
                job = null
                nextRequested = false
                result.onSuccess { next ->
                    pool = if (next.comments.isEmpty()) next.copy(comments = current.comments) else next
                    history = (history + next.comments).distinctBy { commentDanmakuText(it.text) }.takeLast(200)
                    activity.visualizerView.appendCommentDanmaku(display(next.comments.ifEmpty { history }))
                    setStatus("visual.danmaku.loaded")
                    Log.i("CommentDanmaku", "next batch source=${next.source} count=${next.comments.size} more=${next.hasMore}")
                }.onFailure { error ->
                    activity.visualizerView.appendCommentDanmaku(display(history))
                    setStatus("source.comments.failed")
                    Log.w("CommentDanmaku", "Could not load the next batch", error)
                }
            }
        }
        setStatus("video.web.loading")
    }

    fun retry() {
        requestKey = null
        activity.refreshDanmaku()
    }

    fun pause() {
        activity.visualizerView.setCommentDanmakuPlaying(false)
        if (job != null) {
            cancel()
            if (pool == null) requestKey = null
        }
    }

    fun cancel() {
        generation++
        job?.cancel(true)
        job = null
    }

    private fun setStatus(key: String) {
        statusKey = key
        onChanged?.invoke()
    }
}

internal fun MainActivity.refreshDanmaku() {
    commentDanmaku.sync(currentItem.takeUnless { isLive }, visualizerView.creative.danmaku, pageActive,
        !isLive && service?.player?.isPlaying == true)
}
