package j5i.spatial8d.feature.source

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import j5i.spatial8d.AppExecutors
import j5i.spatial8d.MainActivity
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.feature.ui.cleanArtistName
import j5i.spatial8d.feature.ui.defaultCoverArtist
import j5i.spatial8d.ui.ThemeUi
import org.json.JSONObject
import java.util.concurrent.Future

internal data class CommentTrackMatch(val track: OnlineCommentTrack, val title: String, val artist: String, val album: String)
internal data class CommentTrackGroup(val match: CommentTrackMatch, val tracks: List<OnlineCommentTrack>)

private val artistSeparator = Regex("""\s+/\s+|[、;；]""")

private fun commentArtists(value: String): Set<String> =
    value.split(artistSeparator).map { normalizeOnlineTrackLabel(cleanArtistName(it) ?: return emptySet()) }.toSet()

internal fun commentMatchDefaults(item: MusicItem): Pair<String, String> {
    val artist = cleanArtistName(item.artist) ?: defaultCoverArtist(item)
    val filename = Lyrics.displayTitle(item.name)
    val prefix = "$artist - "
    val suffix = " · $artist"
    val title = when {
        artist.isNotEmpty() && filename.startsWith(prefix, ignoreCase = true) -> filename.drop(prefix.length).trim()
        artist.isNotEmpty() && filename.endsWith(suffix, ignoreCase = true) -> filename.dropLast(suffix.length).trim()
        else -> filename
    }
    return title to artist
}

internal fun matchCommentTracks(source: String, rows: List<JSONObject>, title: String, artist: String): List<CommentTrackMatch> {
    val expectedTitle = normalizeOnlineTrackLabel(title)
    val expectedArtists = commentArtists(artist)
    if (expectedTitle.isEmpty()) return emptyList()
    return rows.mapNotNull { row ->
        val resultTitle = row.optString("title")
        if (row.optBoolean("playlist") || normalizeOnlineTrackLabel(resultTitle) != expectedTitle) return@mapNotNull null
        val resultArtist = row.optString("artist")
        if (!commentArtists(resultArtist).containsAll(expectedArtists)) return@mapNotNull null
        val track = onlineCommentTrack(source, row.optString("id")) ?: return@mapNotNull null
        CommentTrackMatch(track, resultTitle, resultArtist, row.optString("album"))
    }.distinctBy { it.track }
}

internal fun groupCommentTracks(matches: List<CommentTrackMatch>): List<CommentTrackGroup> =
    matches.distinctBy { it.track }.groupBy {
        Triple(it.track.source, normalizeOnlineTrackLabel(it.title), commentArtists(it.artist))
    }.flatMap { (key, versions) ->
        if (key.third.isEmpty()) versions.map { CommentTrackGroup(it, listOf(it.track)) }
        else listOf(CommentTrackGroup(versions.first(), versions.map { it.track }))
    }

internal fun defaultCommentMatch(groups: List<CommentTrackGroup>, artist: String): CommentTrackGroup? {
    val expected = commentArtists(artist)
    if (expected.isEmpty()) return groups.firstOrNull()?.takeIf { first ->
        groups.all { commentArtists(it.match.artist) == commentArtists(first.match.artist) }
    }
    return groups.firstOrNull { commentArtists(it.match.artist) == expected } ?: groups.firstOrNull()
}

internal class CommentMatchPanel(
    private val activity: MainActivity,
    initialTitle: String,
    initialArtist: String,
    private val revealEditor: () -> Unit,
    private val onSelect: (CommentTrackGroup) -> Unit
) {
    private val palette = activity.palette
    private fun t(key: String) = activity.t(key)
    private val title = ThemeUi.input(activity, palette, t("cover.title_hint")).apply {
        setText(initialTitle)
        imeOptions = EditorInfo.IME_ACTION_SEARCH
    }
    private val artist = ThemeUi.input(activity, palette, t("lyrics.artist.optional")).apply {
        setText(initialArtist)
        imeOptions = EditorInfo.IME_ACTION_SEARCH
    }
    private val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val search = ThemeUi.button(activity, palette, t("common.search"), ThemeUi.ROLE_ACCENT_FILL)
    private val status = ThemeUi.text(activity, "", ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB).apply {
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val editor = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        addView(ThemeUi.text(activity, t("metadata.title"), ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB))
        addView(title)
        addView(ThemeUi.text(activity, t("lyrics.artist.optional"), ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB))
        addView(artist)
        addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.space(context, 6f) })
        addView(results)
    }
    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(status)
        addView(editor)
    }
    val toggle = ThemeUi.button(activity, palette, t("source.comments.match.edit")) {
        val expanded = editor.visibility != View.VISIBLE
        expand(expanded)
        if (expanded) revealEditor()
    }
    private var generation = 0
    private var job: Future<*>? = null

    fun cancel() {
        generation++
        job?.cancel(true)
    }

    private fun message(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun expand(expanded: Boolean) {
        editor.visibility = if (expanded) View.VISIBLE else View.GONE
        toggle.text = t(if (expanded) "source.comments.match.collapse" else "source.comments.match.edit")
    }

    private fun select(group: CommentTrackGroup) {
        expand(false)
        onSelect(group)
    }

    private fun clearResults() {
        cancel()
        results.removeAllViews()
        message("")
        search.isEnabled = true
    }

    fun findMatches(hideKeyboard: Boolean = false) {
        clearResults()
        val songTitle = title.text.toString().trim()
        val artistName = artist.text.toString().trim()
        if (songTitle.isBlank()) {
            expand(true)
            message(t("cover.title_hint"))
            return
        }
        if (hideKeyboard) (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(title.windowToken, 0)
        val request = generation
        val query = listOf(songTitle, artistName).filter { it.isNotEmpty() }.joinToString(" ")
        search.isEnabled = false
        message(t("source.comments.match.loading"))
        job = AppExecutors.io.submit {
            val outcome = runCatching {
                val providers = activity.pluginStore.list().filter {
                    it.enabled && it.descriptor.id in onlineCommentSources &&
                        "search" in it.descriptor.capabilities && "comments" in it.descriptor.capabilities
                }
                val failed = mutableListOf<String>()
                val matches = providers.flatMap { provider ->
                    if (Thread.currentThread().isInterrupted) return@submit
                    val source = provider.descriptor.id
                    runCatching { matchCommentTracks(source, activity.pluginSearch(provider, query, 1, useCredentials = false), songTitle, artistName) }
                        .getOrElse {
                            if (it is InterruptedException) return@submit
                            failed += source
                            emptyList()
                        }
                }
                Triple(matches, failed, providers.size)
            }
            activity.main.post {
                if (request != generation || activity.isDestroyed || activity.isFinishing) return@post
                search.isEnabled = true
                outcome.onSuccess { (matches, failed, providerCount) ->
                    message(when {
                        providerCount == 0 -> t("source.comments.provider_required").format(
                            "${t("cover.source.netease")} / ${t("cover.source.qq")}")
                        failed.isNotEmpty() -> listOfNotNull(
                            t("source.comments.match.empty").takeIf { matches.isEmpty() && failed.size < providerCount },
                            t("source.search.unavailable").format(failed.joinToString(" / ") { t("cover.source.${it.substringAfter('.')}") })
                        ).joinToString("\n")
                        matches.isEmpty() -> t("source.comments.match.empty")
                        else -> ""
                    })
                    val groups = groupCommentTracks(matches)
                    groups.forEach { group ->
                        val match = group.match
                        val source = t("cover.source.${match.track.source.substringAfter('.')}")
                        val version = if (group.tracks.size > 1) t("source.comments.match.merged").format(group.tracks.size) else match.album
                        val details = listOf(match.artist, version).filter { it.isNotBlank() }.joinToString(" · ")
                        val label = listOf("$source · ${match.title}", details).filter { it.isNotBlank() }.joinToString("\n")
                        results.addView(ThemeUi.button(activity, palette, label) { select(group) },
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.space(activity, 4f) })
                    }
                    val preferred = defaultCommentMatch(groups, artistName)
                    if (preferred != null) select(preferred) else {
                        if (matches.isNotEmpty() && failed.isEmpty()) message(t("source.comments.match.choose"))
                        expand(true)
                    }
                }.onFailure {
                    message(t("plugin.search.failed"))
                    expand(true)
                }
            }
        }
    }
    init {
        for (input in listOf(title, artist)) {
            input.doAfterTextChanged { clearResults() }
            input.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) { findMatches(hideKeyboard = true); true } else false
            }
        }
        search.setOnClickListener { findMatches(hideKeyboard = true) }
    }
}
