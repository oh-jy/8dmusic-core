package j5i.spatial8d.feature.ui
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.isOnlineAudio
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.ThemeUi

internal fun MainActivity.dualText(key: String) = t("dual.$key")

internal fun filterDualTracks(tracks: List<MusicItem>, query: String): List<MusicItem> {
    if (query.isBlank()) return tracks
    val terms = query.trim().split(Regex("""[\p{Z}\s]+"""))
    return tracks.filter { track ->
        terms.all { term ->
            track.name.contains(term, ignoreCase = true) || track.artist.contains(term, ignoreCase = true) ||
                track.album.contains(term, ignoreCase = true)
        }
    }
}

private fun MainActivity.pickDualTrack(title: String, tracks: List<MusicItem>, selected: MusicItem?, onPick: (MusicItem) -> Unit) {
    val search = ThemeUi.input(this, palette, dualText("search"))
    val empty = ThemeUi.text(this, t("playlist.empty.filter"), ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB)
    var results = tracks
    val adapter = object : BaseAdapter() {
        override fun getCount() = results.size
        override fun getItem(position: Int) = results[position]
        override fun getItemId(position: Int) = getItem(position).id
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val row = recycled as? LinearLayout ?: LinearLayout(this@pickDualTrack).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = ThemeUi.controlHeight(context, 48f)
                val padding = ThemeUi.space(context, 10f)
                setPadding(padding, 0, padding, 0)
                addView(ThemeUi.text(context, "", ThemeUi.TEXT_BODY, palette).apply { ThemeUi.hideOverflow(this) })
                addView(ThemeUi.text(context, "", ThemeUi.TEXT_META, palette, role = ThemeUi.ROLE_SUB).apply { ThemeUi.hideOverflow(this) })
            }
            val active = item.id == selected?.id
            (row.getChildAt(0) as TextView).text = if (active) "✓ ${item.name}" else item.name
            (row.getChildAt(1) as TextView).text = listOf(AppLanguage.artist(this@pickDualTrack, item.artist),
                AppLanguage.album(this@pickDualTrack, item.album)).filter { it.isNotBlank() }.joinToString(" · ")
            row.background = ThemeUi.alternatingRowBackground(row, palette, position, active)
            return row
        }
    }
    val list = ListView(this).apply {
        divider = null
        setSelector(android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(palette.divider), null,
            android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)))
        setDrawSelectorOnTop(true)
        this.adapter = adapter
    }
    val dialog = ThemeUi.showSheet(this, palette, title, cancelLabel = t("close"), fullHeight = true, scrollable = false) {
        addView(search)
        addView(FrameLayout(this@pickDualTrack).apply {
            addView(list, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.space(context, 12f) })
            list.emptyView = empty
        }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = ThemeUi.space(context, 6f) })
    }
    search.doAfterTextChanged {
        results = filterDualTracks(tracks, it?.toString().orEmpty())
        adapter.notifyDataSetChanged()
        list.setSelection(0)
    }
    list.setOnItemClickListener { _, _, position, _ ->
        val item = adapter.getItem(position)
        dialog.dismiss()
        onPick(item)
    }
    dialog.show()
    tracks.indexOfFirst { it.id == selected?.id }.takeIf { it >= 0 }?.let(list::setSelection)
}

internal fun MainActivity.showDualMode(retry: Boolean = true) {
    val player = service?.player
    if (player == null) {
        if (retry) {
            toast(dualText("preparing"))
            startService(android.content.Intent(this, j5i.spatial8d.audio.PlaybackService::class.java))
            main.postDelayed({ if (!isFinishing && !isDestroyed) showDualMode(retry = false) }, 350L)
        } else {
            toast(dualText("unavailable"))
        }
        return
    }
    val available = songs.filterNot { it.isOnlineAudio() }
    if (available.isEmpty()) { toast(dualText("empty")); return }
    val active = service?.dualTracks
    var left: MusicItem? = (if (player.dualSwapped) active?.second else active?.first)
        ?: currentItem?.takeIf { !it.isOnlineAudio() && it in available }
    var right: MusicItem? = if (player.dualSwapped) active?.first else active?.second
    lateinit var dialog: android.app.Dialog
    var updateTracks: (() -> Unit)? = null
    dialog = ThemeUi.showSheet(this, palette, dualText("title")) {
        addView(ThemeUi.text(this@showDualMode, dualText("hint"), 12f, palette, role = ThemeUi.ROLE_SUB))
        fun trackButton(isLeft: Boolean) = ThemeUi.button(this@showDualMode, palette, "", ThemeUi.ROLE_CONTROL).apply {
            setOnClickListener {
                pickDualTrack(dualText(if (isLeft) "left" else "right"), available, if (isLeft) left else right) { item ->
                    if (isLeft) left = item else right = item
                    updateTracks?.invoke()
                }
            }
        }
        val leftButton = trackButton(true)
        val rightButton = trackButton(false)
        updateTracks = {
            leftButton.text = "${dualText("left")} · ${left?.name ?: dualText("choose")}"
            rightButton.text = "${dualText("right")} · ${right?.name ?: dualText("choose")}"
        }
        updateTracks?.invoke()
        addView(leftButton, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showDualMode, 44f)))
        addView(rightButton, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showDualMode, 44f)))
        if (active != null && player.isDual) addView(ThemeUi.button(this@showDualMode, palette, dualText("swap"), ThemeUi.ROLE_CONTROL) {
            player.swapDual()
            refreshDualLyrics()
            refreshPlayback()
        })
        val random = CheckBox(this@showDualMode).apply {
            text = dualText("random")
            setTextColor(palette.text)
            isChecked = player.dualRandomMaxSeconds > 0
            buttonTintList = android.content.res.ColorStateList.valueOf(palette.accent)
        }
        addView(random)
        val row = ThemeUi.row(this@showDualMode)
        val min = ThemeUi.input(this@showDualMode, palette, dualText("min")).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(player.dualRandomMinSeconds.coerceIn(1, 60).toString())
        }
        val max = ThemeUi.input(this@showDualMode, palette, dualText("max")).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(player.dualRandomMaxSeconds.takeIf { it > 0 }?.coerceIn(1, 60)?.toString() ?: "10")
        }
        row.addView(min, LinearLayout.LayoutParams(0, ThemeUi.dp(this@showDualMode, 42f), 1f))
        row.addView(max, LinearLayout.LayoutParams(0, ThemeUi.dp(this@showDualMode, 42f), 1f).apply {
            leftMargin = ThemeUi.dp(this@showDualMode, 8f)
        })
        addView(row)
        addView(ThemeUi.button(this@showDualMode, palette, dualText("start"), ThemeUi.ROLE_ACCENT_FILL) {
            val leftItem = left
            val rightItem = right
            if (leftItem == null || rightItem == null) { toast(dualText("selected")); return@button }
            val minSeconds = min.text.toString().toIntOrNull()
            val maxSeconds = max.text.toString().toIntOrNull()
            if (random.isChecked && (minSeconds == null || maxSeconds == null || minSeconds !in 1..60 || maxSeconds !in 1..60 || minSeconds > maxSeconds)) {
                toast(dualText("invalid")); return@button
            }
            if (recordingKind.isNotEmpty()) { toast(t("plugin.stop_recording")); return@button }
            player.dualRandomMinSeconds = minSeconds ?: 1
            player.dualRandomMaxSeconds = if (random.isChecked) maxSeconds!! else 0
            ++loadGeneration
            ++radioGeneration
            radioProbes.forEach { it.stop() }
            radioProbes = emptyList()
            service?.radio?.stop()
            isLive = false
            offlineAsrEnabled = false
            asrTranscript = ""
            if (offlineAsrLazy.isInitialized()) offlineAsr.stop()
            stationIndex = -1
            currentStationId = ""
            radioSources = emptyList()
            radioSourceIndex = -1
            currentItem = leftItem
            currentUri = leftItem.uri
            playbackStatus = t("status.preparing")
            service?.loadDual(leftItem, rightItem)
            dialog.dismiss()
            refreshPlayback()
        })
        if (active != null) addView(ThemeUi.button(this@showDualMode, palette, dualText("stop"), ThemeUi.ROLE_CONTROL) {
            service?.stopLocal()
            dialog.dismiss()
            refreshPlayback()
            load(active.first, autoplay = false)
        })
    }
    if (active != null) {
        var displayedSwap = player.dualSwapped
        player.onDualSwapChanged = { swapped ->
            if (swapped != displayedSwap) {
                val previousLeft = left
                left = right
                right = previousLeft
                displayedSwap = swapped
                updateTracks?.invoke()
            }
        }
        dialog.setOnDismissListener { player.onDualSwapChanged = null }
    }
    dialog.show()
}
