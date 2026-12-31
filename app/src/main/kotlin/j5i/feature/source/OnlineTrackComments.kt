package j5i.spatial8d.feature.source

import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import j5i.spatial8d.AppExecutors
import j5i.spatial8d.MainActivity
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.provider.ProviderPluginRunner
import j5i.spatial8d.ui.ThemeUi
import org.json.JSONObject
import java.net.URI
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Future

internal data class OnlineCommentTrack(val source: String, val id: String)

internal val onlineCommentSources = setOf("platform.netease", "platform.qq")

internal fun onlineCommentTrack(reference: String): OnlineCommentTrack? {
    if (!reference.startsWith("online://plugin/")) return null
    val uri = runCatching { URI(reference) }.getOrNull() ?: return null
    if (uri.path != "/play") return null
    val fields = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val source = fields["source"] ?: return null
    val id = fields["id"] ?: return null
    return onlineCommentTrack(source, id)
}

internal fun onlineCommentTrack(source: String, id: String): OnlineCommentTrack? {
    val valid = when (source) {
        "platform.netease" -> id.matches(Regex("[0-9]{1,19}"))
        "platform.qq" -> id.matches(Regex("[A-Za-z0-9]{1,32}"))
        else -> false
    }
    return if (valid) OnlineCommentTrack(source, id) else null
}

internal fun playbackCommentTrack(item: MusicItem, reference: MusicItem?): OnlineCommentTrack? {
    onlineCommentTrack(item.uri)?.let { return it }
    if (reference == null || item.id != reference.id) return null
    val track = onlineCommentTrack(reference.uri) ?: return null
    return track.takeIf { item.album == "plugin:https:${track.source}" || item.album == "在线缓存:${track.source}" }
}

internal data class OnlineComment(val author: String, val text: String, val likes: Long, val timeMs: Long)
internal data class OnlineCommentPage(val hot: List<OnlineComment>, val latest: List<OnlineComment>, val more: Boolean)

internal fun parseOnlineCommentPage(response: JSONObject): OnlineCommentPage {
    fun read(key: String): List<OnlineComment> {
        val rows = response.getJSONArray(key)
        require(rows.length() <= 20)
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.getJSONObject(index)
            if (row.isNull("text")) return@mapNotNull null
            val text = row.getString("text").trim().take(4000)
            if (text.isEmpty()) return@mapNotNull null
            val author = row.optString("author").takeUnless { row.isNull("author") }.orEmpty().trim().take(100)
            OnlineComment(author, text, row.optLong("likes").coerceAtLeast(0), row.optLong("timeMs").coerceAtLeast(0))
        }
    }
    return OnlineCommentPage(read("hot").sortedByDescending { it.likes },
        read("comments").sortedByDescending { it.timeMs }, response.getBoolean("more"))
}

internal fun mergeOnlineComments(comments: List<OnlineComment>, hot: Boolean): List<OnlineComment> {
    val seen = mutableSetOf<Triple<String, String, Long>>()
    val unique = comments.sortedByDescending { it.likes }.filter {
        it.author.isBlank() || it.timeMs <= 0 || seen.add(Triple(it.author, it.text, it.timeMs))
    }
    return if (hot) unique else unique.sortedByDescending { it.timeMs }
}

internal fun MainActivity.loadOnlineCommentPage(entry: j5i.spatial8d.provider.ProviderPluginStore.Entry,
    track: OnlineCommentTrack, page: Int): OnlineCommentPage {
    val request = JSONObject().put("version", 1).put("operation", "comments").put("id", track.id).put("page", page)
    return parseOnlineCommentPage(JSONObject(ProviderPluginRunner.invoke(this, entry, request.toString())))
}

internal fun MainActivity.showOnlineTrackComments(item: MusicItem, initialTrack: OnlineCommentTrack?) {
    fun sourceName(track: OnlineCommentTrack) = t("cover.source.${track.source.substringAfter('.')}")
    fun sourceLabel(track: OnlineCommentTrack) = t("source.comments.from").format(sourceName(track))
    val defaults = if (initialTrack == null) commentMatchDefaults(item) else null
    val title = defaults?.first?.ifBlank { item.name } ?: item.name
    var currentTracks = listOfNotNull(initialTrack)
    lateinit var selectMatch: (CommentTrackGroup) -> Unit
    lateinit var scroll: ScrollView
    val matcher = defaults?.let { (name, artist) ->
        CommentMatchPanel(this, name, artist, revealEditor = { scroll.scrollTo(0, 0) }) { selectMatch(it) }
    }
    val dateTime = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    val latest = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val hot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val latestTab = ThemeUi.button(this, palette, t("source.comments.latest"))
    val hotTab = ThemeUi.button(this, palette, t("source.comments.hot"))
    val status = ThemeUi.text(this, "", ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB).apply {
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val more = ThemeUi.button(this, palette, t("source.more"))
    val sourceInfo = ThemeUi.text(this, initialTrack?.let(::sourceLabel).orEmpty(), ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB)
    val tabs = ThemeUi.row(this).apply {
        addView(hotTab, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(context, 4f) })
        addView(latestTab, LinearLayout.LayoutParams(0, -2, 1f))
    }
    scroll = ScrollView(this).apply {
        addView(LinearLayout(this@showOnlineTrackComments).apply {
            orientation = LinearLayout.VERTICAL
            matcher?.let { addView(it.view) }
            addView(latest)
            addView(hot)
            addView(status)
            addView(more)
        })
    }
    val sheet = ThemeUi.showSheet(this, palette, t("source.comments"), title,
        cancelLabel = t("close"), fullHeight = true, scrollable = false) {
        addView(ThemeUi.row(this@showOnlineTrackComments).apply {
            addView(sourceInfo, LinearLayout.LayoutParams(0, -2, 1f))
            matcher?.let { addView(it.toggle, LinearLayout.LayoutParams(-2, -2)) }
        })
        addView(tabs)
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    val nextPages = currentTracks.associateWith { 1 }.toMutableMap()
    val failedTracks = mutableSetOf<OnlineCommentTrack>()
    val hotComments = mutableListOf<OnlineComment>()
    val latestComments = mutableListOf<OnlineComment>()
    var showHot = true
    var loading = false
    var needsProvider = false
    var generation = 0
    var job: Future<*>? = null

    fun pendingPages() = if (showHot) nextPages.filterValues { it == 1 } else nextPages.toMap()

    fun render() {
        val hasTrack = currentTracks.isNotEmpty()
        tabs.visibility = if (hasTrack) View.VISIBLE else View.GONE
        latest.visibility = if (showHot) View.GONE else View.VISIBLE
        hot.visibility = if (showHot) View.VISIBLE else View.GONE
        latestTab.isSelected = !showHot
        hotTab.isSelected = showHot
        for (tab in listOf(latestTab, hotTab)) {
            tab.tag = if (tab.isSelected) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(tab, palette)
        }
        val pending = pendingPages()
        val failed = pending.keys.any { it in failedTracks }
        val visibleComments = (if (showHot) hot else latest).childCount
        val message = when {
            needsProvider -> t("source.comments.provider_required").format(sourceName(currentTracks.first()))
            loading && pending.isNotEmpty() -> t("video.web.loading")
            failed -> t(if (visibleComments > 0 && currentTracks.size > 1) "source.comments.partial_failure" else "source.comments.failed")
            pending.isEmpty() && visibleComments == 0 -> t("source.comments.empty")
            else -> null
        }
        status.text = message.orEmpty()
        status.visibility = if (hasTrack && message != null) View.VISIBLE else View.GONE
        more.visibility = if (hasTrack && !needsProvider && !loading && pending.isNotEmpty()) View.VISIBLE else View.GONE
        more.text = t(if (failed && pending.keys.all { it in failedTracks }) "source.comments.retry" else "source.more")
    }

    fun addComments(list: LinearLayout, comments: List<OnlineComment>) {
        comments.forEach { comment ->
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val padding = ThemeUi.space(this@showOnlineTrackComments, 10f)
                setPadding(padding, padding, padding, padding)
                background = ThemeUi.bgDrawable(this@showOnlineTrackComments, palette.surfaceAlt, 8f)
                val author = comment.author.ifEmpty { t("source.comments.anonymous") }
                val time = comment.timeMs.takeIf { it > 0 }?.let { dateTime.format(Date(it)) }
                val details = listOfNotNull(author, time, t("source.comments.likes").format(comment.likes)).joinToString(" · ")
                addView(ThemeUi.text(this@showOnlineTrackComments, details,
                    ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB))
                addView(ThemeUi.text(this@showOnlineTrackComments, comment.text, ThemeUi.TEXT_BODY, palette).apply {
                    setTextIsSelectable(true)
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.space(this@showOnlineTrackComments, ThemeUi.ITEM_GAP) })
        }
    }

    fun loadPage() {
        val source = currentTracks.firstOrNull()?.source ?: return
        val requested = pendingPages()
        if (loading || requested.isEmpty()) return
        val requestGeneration = generation
        loading = true
        render()
        job = AppExecutors.io.submit {
            val result = runCatching {
                val entry = pluginStore.list().firstOrNull {
                    it.enabled && it.descriptor.id == source && "comments" in it.descriptor.capabilities
                } ?: return@runCatching null
                requested.mapValues { (track, page) ->
                    if (Thread.currentThread().isInterrupted) return@submit
                    runCatching {
                        loadOnlineCommentPage(entry, track, page)
                    }.also { if (it.exceptionOrNull() is InterruptedException) return@submit }
                }
            }
            main.post {
                if (requestGeneration != generation || isFinishing || isDestroyed || !sheet.isShowing) return@post
                loading = false
                result.onSuccess { outcomes ->
                    needsProvider = outcomes == null
                    var rebuildHot = false
                    var rebuildLatest = false
                    outcomes?.forEach { (track, outcome) ->
                        outcome.onSuccess { comments ->
                            val page = requested.getValue(track)
                            failedTracks.remove(track)
                            if (comments.more) nextPages[track] = page + 1 else nextPages.remove(track)
                            if (page == 1 && hotComments.addAll(comments.hot)) rebuildHot = true
                            if (latestComments.addAll(comments.latest)) rebuildLatest = true
                        }.onFailure {
                            failedTracks += track
                        }
                    }
                    if (rebuildHot) {
                        hot.removeAllViews()
                        addComments(hot, mergeOnlineComments(hotComments, hot = true))
                    }
                    if (rebuildLatest) {
                        latest.removeAllViews()
                        addComments(latest, mergeOnlineComments(latestComments, hot = false))
                    }
                }.onFailure {
                    failedTracks.addAll(requested.keys)
                }
                render()
            }
        }
    }

    fun selectTab(hotSelected: Boolean) {
        if (showHot == hotSelected) return
        showHot = hotSelected
        render()
        scroll.scrollTo(0, 0)
    }
    selectMatch = { group ->
        val match = group.match
        val merged = t("source.comments.match.merged").format(group.tracks.size).takeIf { group.tracks.size > 1 }
        sourceInfo.text = listOfNotNull(match.title, match.artist, sourceLabel(match.track), merged)
            .filter { it.isNotBlank() }.joinToString(" · ")
        scroll.scrollTo(0, 0)
        if (currentTracks.toSet() != group.tracks.toSet()) {
            generation++
            job?.cancel(true)
            currentTracks = group.tracks
            nextPages.clear()
            group.tracks.forEach { nextPages[it] = 1 }
            failedTracks.clear()
            loading = false
            needsProvider = false
            latestComments.clear()
            hotComments.clear()
            latest.removeAllViews()
            hot.removeAllViews()
            loadPage()
        }
    }
    latestTab.setOnClickListener { selectTab(false) }
    hotTab.setOnClickListener { selectTab(true) }
    more.setOnClickListener { loadPage() }
    sheet.setOnDismissListener {
        matcher?.cancel()
        job?.cancel(true)
    }
    sheet.show()
    render()
    if (matcher != null) matcher.findMatches() else loadPage()
}
