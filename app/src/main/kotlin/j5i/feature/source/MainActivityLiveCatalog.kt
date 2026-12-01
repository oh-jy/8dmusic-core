package j5i.spatial8d.feature.source
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import j5i.spatial8d.core.RadioSource
import j5i.spatial8d.core.RadioStation
import j5i.spatial8d.provider.ProviderPluginRunner
import j5i.spatial8d.provider.ProviderPluginStore
import j5i.spatial8d.ui.ThemeUi
import org.json.JSONObject

private fun liveUrl(value: String): Boolean = runCatching {
    val uri = java.net.URI(value)
    uri.scheme in setOf("http", "https") && uri.host != null && uri.rawUserInfo == null && uri.fragment == null
}.getOrDefault(false)

internal fun MainActivity.showTvLive() {
    val entry = runCatching { pluginStore.list().firstOrNull {
        it.enabled && it.descriptor.id == "platform.iyouhun" && "live-tv" in it.descriptor.capabilities
    } }.getOrNull()
    if (entry != null) {
        showLiveCatalog(entry, "tv")
    } else {
        lateinit var dialog: android.app.Dialog
        dialog = ThemeUi.showSheet(this, palette, t("live.tv"), subtitle = t("playback.plugin.missing"), compactPicker = true) {
            addView(ThemeUi.button(this@showTvLive, palette, t("settings")) { dialog.dismiss(); showSettingsSheet() })
            addView(ThemeUi.button(this@showTvLive, palette, t("video.links")) { dialog.dismiss(); showVideoLinks() })
            addView(ThemeUi.button(this@showTvLive, palette, t("video.library")) { dialog.dismiss(); showVideoLibrary() })
        }
        dialog.show()
    }
}

internal fun MainActivity.showLiveCatalog(entry: ProviderPluginStore.Entry, kind: String) {
    lateinit var dialog: android.app.Dialog
    val (catalog, loadCatalog) = buildLiveCatalog(entry, kind) { dialog.dismiss() }
    dialog = ThemeUi.showSheet(this, palette, if (kind == "tv") "" else "${entry.descriptor.name} · ${kind.uppercase()}", fullHeight = true, scrollable = false) {
        addView(catalog, LinearLayout.LayoutParams(-1, -1))
    }
    if (kind == "tv") {
        val header = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)?.findViewWithTag<android.widget.FrameLayout>("sheetHeader")
        header?.getChildAt(0)?.visibility = View.GONE
    }
    dialog.show()
    loadCatalog()
}

internal fun MainActivity.buildLiveCatalog(
    entry: ProviderPluginStore.Entry?,
    kind: String,
    embedded: Boolean = false,
    dismissCatalog: () -> Unit = {}
): Pair<LinearLayout, () -> Unit> {
    val catalog = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    if (entry == null) {
        catalog.addView(ThemeUi.row(this).apply {
            listOf(
                Triple(t("settings"), t("settings"), { showSettingsSheet() }),
                Triple(t("video.links.short"), t("video.links"), { showVideoLinks() }),
                Triple(t("video.library.short"), t("video.library"), { showVideoLibrary() })
            ).forEach { (label, description, action) ->
                addView(ThemeUi.button(this@buildLiveCatalog, palette, label, ThemeUi.ROLE_TEXT) { action() }.apply {
                    textSize = 11f
                    contentDescription = description
                    ThemeUi.hideOverflow(this)
                }, LinearLayout.LayoutParams(0, ThemeUi.dp(this@buildLiveCatalog, 38f), 1f))
            }
        })
        catalog.addView(ThemeUi.text(this, t("playback.plugin.missing"), 11f, palette, role = ThemeUi.ROLE_SUB))
        return catalog to {}
    }
    val cache = getSharedPreferences("live_catalog_cache", Context.MODE_PRIVATE)
    val refreshableTv = kind == "tv" && entry.descriptor.id == "platform.iyouhun"
    val embeddedPlayer = if (embedded && kind == "tv") LiveVideoPlayer(this).also { player ->
        liveVideoPlayer = player
        player.onPlaybackStart = { service?.pause() }
        catalog.addView(player, LinearLayout.LayoutParams(-1, ThemeUi.dp(this, 210f)).apply {
            bottomMargin = ThemeUi.dp(this@buildLiveCatalog, 8f)
        })
    } else null
    fun choose(title: String, items: List<String>, action: (Int) -> Unit) {
        lateinit var sheet: android.app.Dialog
        sheet = ThemeUi.showSheet(this, palette, title) {
            items.forEachIndexed { index, item ->
                addView(ThemeUi.button(this@buildLiveCatalog, palette, item, ThemeUi.ROLE_TEXT) {
                    sheet.dismiss()
                    action(index)
                }.apply { textSize = 11f })
            }
        }
        sheet.show()
    }
    fun webOnly(address: String) {
        if (liveUrl(address)) openWebVideo(address, live = true)
        else toast(t("live.failed"))
    }
    var loadCatalog: () -> Unit = {}
    catalog.apply {
        val categoryButton = ThemeUi.button(this@buildLiveCatalog, palette, t("live.category")).apply { textSize = 11f }
        val query = ThemeUi.input(this@buildLiveCatalog, palette, t("live.search")).apply { textSize = 11f }
        val status = ThemeUi.text(this@buildLiveCatalog, "", 10f, palette, role = ThemeUi.ROLE_SUB).apply {
            visibility = android.view.View.GONE
        }
        val rows = LinearLayout(this@buildLiveCatalog).apply { orientation = LinearLayout.VERTICAL }
        val more = ThemeUi.button(this@buildLiveCatalog, palette, t("source.more")).apply {
            textSize = 11f
            visibility = View.GONE
        }
        val updateButton = if (refreshableTv) ThemeUi.button(this@buildLiveCatalog, palette, t("live.refresh.short")).apply {
            textSize = 11f
            contentDescription = t("live.refresh")
            setPadding(ThemeUi.dp(this@buildLiveCatalog, 6f), 0, ThemeUi.dp(this@buildLiveCatalog, 6f), 0)
            isSingleLine = true
        } else null
        var categories = emptyList<Pair<String, String>>()
        var channels = emptyList<Pair<String, String>>()
        var next = ""
        var requestGeneration = 0
        var loading = false
        var selectedCategory = ""
        var catalogLoaded = false
        var loadPending = false

        fun invoke(operation: String, url: String, done: (JSONObject?, Boolean) -> Unit) {
            val generation = ++requestGeneration
            loading = true
            status.text = t("live.loading")
            status.visibility = android.view.View.VISIBLE
            more.isEnabled = false
            updateButton?.isEnabled = false
            val key = "${entry.descriptor.id}:$kind:$operation:$url"
            Thread {
                val response = runCatching {
                    val active = pluginStore.list().first { it.enabled && it.descriptor.id == entry.descriptor.id }
                    val request = JSONObject().put("version", 1).put("operation", operation).put("kind", kind).put("url", url)
                    JSONObject(ProviderPluginRunner.invoke(this@buildLiveCatalog, active, request.toString()))
                }
                val value = response.getOrNull()
                if (value != null && operation in setOf("liveCategories", "liveList")) cache.edit().putString(key, value.toString()).apply()
                val cached = if (value == null && operation in setOf("liveCategories", "liveList"))
                    runCatching { JSONObject(cache.getString(key, null) ?: "") }.getOrNull() else null
                runOnUiThread {
                    if (!isAttachedToWindow || isDestroyed || generation != requestGeneration) return@runOnUiThread
                    loading = false
                    more.isEnabled = true
                    updateButton?.isEnabled = true
                    status.text = if (value == null) t(if (cached == null) "live.failed" else "live.cached") else ""
                    status.visibility = if (status.text.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
                    done(value ?: cached, value == null)
                }
            }.start()
        }

        lateinit var playTvChannel: (String, String, Boolean) -> Unit

        fun openTvFullscreen(title: String, streams: List<String>) {
            val resumePosition = embeddedPlayer?.currentPosition() ?: 0
            val resumeKey = "tv-preview:${streams.first()}"
            preferences.edit().putInt("video-position:$resumeKey", resumePosition).apply()
            embeddedPlayer?.pause()
            val visibleChannels = (0 until rows.childCount).mapNotNull { index ->
                val button = rows.getChildAt(index) as? android.widget.TextView ?: return@mapNotNull null
                val channelUrl = button.tag as? String ?: return@mapNotNull null
                val channelTitle = button.text.toString()
                channelTitle to { playTvChannel(channelTitle, channelUrl, true) }
            }
            openExternalMedia(
                Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(streams.first()), "video/*")
                    .putExtra(Intent.EXTRA_TITLE, title)
                    .putExtra("j5i.live", true)
                    .putExtra("j5i.providerMv", resumeKey)
                    .putExtra("j5i.resumePosition", resumePosition)
                    .putStringArrayListExtra("j5i.liveStreams", ArrayList(streams)),
                visibleChannels,
                visibleChannels.indexOfFirst { it.first == title }
            )
        }

        embeddedPlayer?.onFullscreen = { title, streams, _ -> openTvFullscreen(title, streams) }

        playTvChannel = fun(title: String, channelUrl: String, fullscreen: Boolean) {
            invoke("liveResolve", channelUrl) { response, _ ->
                val lines = response?.optJSONArray("lines") ?: return@invoke
                if (lines.length() == 0) {
                    webOnly(channelUrl)
                } else if (kind == "tv" && "live-tv" in entry.descriptor.capabilities) {
                    val streams = (0 until lines.length()).map { lines.getJSONObject(it).optString("url") }
                        .filter(::liveUrl).distinct()
                    if (streams.isEmpty()) { toast(t("live.failed")); return@invoke }
                    if (embeddedPlayer != null) {
                        if (fullscreen) {
                            openTvFullscreen(title, streams)
                        } else {
                            val saved = preferences.getInt("video-position:tv-preview:${streams.first()}", 0)
                            embeddedPlayer.play(title, streams, saved)
                        }
                    } else {
                        val visibleChannels = (0 until rows.childCount).mapNotNull { index ->
                            val button = rows.getChildAt(index) as? android.widget.TextView ?: return@mapNotNull null
                            val visibleUrl = button.tag as? String ?: return@mapNotNull null
                            val channelTitle = button.text.toString()
                            channelTitle to { playTvChannel(channelTitle, visibleUrl, true) }
                        }
                        openExternalMedia(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(streams.first()), "video/*")
                            .putExtra(Intent.EXTRA_TITLE, title).putExtra("j5i.live", true)
                            .putStringArrayListExtra("j5i.liveStreams", ArrayList(streams)), visibleChannels,
                            visibleChannels.indexOfFirst { it.first == title })
                    }
                } else {
                    val lineItems = (0 until lines.length()).map { lines.getJSONObject(it) }
                    choose(title, lineItems.map { it.optString("title") }) { index ->
                        val lineUrl = lineItems[index].optString("url")
                        invoke("liveLine", lineUrl) { result, _ ->
                            if (result == null) {
                                toast(t("live.failed"))
                                return@invoke
                            }
                            val stream = result.optString("stream")
                            val web = result.optString("web").takeIf(::liveUrl)
                            val fallbackWeb = result.optString("fallbackWeb").takeIf(::liveUrl)
                            val canPlay = liveUrl(stream)
                            fun play() {
                                if (kind == "fm") {
                                    val station = RadioStation("${entry.descriptor.id}/${channelUrl.hashCode()}", title, entry.descriptor.name,
                                        entry.descriptor.name, "直播", "导入", "", listOf(RadioSource(lineItems[index].optString("title"), stream,
                                            if (Uri.parse(stream).path.orEmpty().endsWith(".m3u8", true)) "HLS" else "自动")))
                                    dismissCatalog(); playRadio(station)
                                } else {
                                    dismissCatalog()
                                    openExternalMedia(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(stream), "video/*").putExtra(Intent.EXTRA_TITLE, title).putExtra("j5i.live", true).putExtra("j5i.liveWeb", web).putExtra("j5i.liveFallbackWeb", fallbackWeb))
                                }
                            }
                            val webOptions = listOfNotNull(web?.let { t("live.web") to it }, fallbackWeb?.let { t("live.official") to it })
                            if (canPlay && webOptions.isEmpty()) play()
                            else if (canPlay) choose(title, listOf(t("play")) + webOptions.map { it.first }) { action ->
                                if (action == 0) play() else webOnly(webOptions[action - 1].second)
                            }
                            else if (webOptions.isNotEmpty()) webOnly(webOptions.first().second)
                            else toast(t("live.failed"))
                        }
                    }
                }
            }
        }

        fun render() {
            rows.removeAllViews()
            val text = query.text.toString().trim()
            channels.filter { text.isEmpty() || it.second.contains(text, true) }.forEach { (url, title) ->
                rows.addView(ThemeUi.button(this@buildLiveCatalog, palette, title, ThemeUi.ROLE_TEXT) {
                    playTvChannel(title, url, false)
                }.apply {
                    textSize = 11f
                    tag = url
                    ThemeUi.hideOverflow(this)
                })
            }
            more.visibility = if (next.isNotBlank()) android.view.View.VISIBLE else android.view.View.GONE
            // “加载更多”跟随列表内容放在队尾，滚动到最后一项后才出现，而不是固定在底部。
            (more.layoutParams as? LinearLayout.LayoutParams)?.let { it.width = -1 }
            rows.addView(more)
        }

        fun loadPage(url: String, append: Boolean) {
            invoke("liveList", url) { response, _ ->
                if (response != null) {
                    catalogLoaded = true
                    val array = response.optJSONArray("channels")
                    val result = if (array == null) emptyList() else (0 until minOf(array.length(), 500)).mapNotNull { index ->
                        val item = array.optJSONObject(index) ?: return@mapNotNull null
                        val address = item.optString("url")
                        val title = item.optString("title").take(100)
                        if (liveUrl(address) && title.isNotBlank()) address to title else null
                    }
                    channels = ((if (append) channels else emptyList()) + result).distinctBy { it.first }
                    next = response.optString("next").takeIf(::liveUrl).orEmpty()
                    render()
                }
            }
        }
        categoryButton.setOnClickListener {
            if (!loading && categories.isNotEmpty()) choose(t("live.category"), categories.map { it.second }) { index ->
                    selectedCategory = categories[index].first
                    categoryButton.text = categories[index].second
                    channels = emptyList(); next = ""; query.text.clear(); render()
                    loadPage(selectedCategory, false)
                }
        }
        more.setOnClickListener { if (!loading && next.isNotEmpty()) loadPage(next, true) }
        val refreshCatalog = {
            if (!loading) invoke("liveRefresh", "") { result, _ ->
                if (result != null) loadPage(selectedCategory, false)
            }
        }
        updateButton?.setOnClickListener {
            lateinit var confirm: android.app.Dialog
            confirm = ThemeUi.showSheet(this@buildLiveCatalog, palette, t("live.refresh"), subtitle = t("live.refresh.confirm"), compactPicker = true) {
                addView(ThemeUi.button(this@buildLiveCatalog, palette, t("live.refresh"), ThemeUi.ROLE_ACCENT_FILL) {
                    confirm.dismiss()
                    if (catalog.isAttachedToWindow && !isDestroyed) refreshCatalog()
                })
            }
            confirm.show()
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { render() }
        })
        addView(ThemeUi.row(this@buildLiveCatalog).apply {
            categoryButton.apply {
                setPadding(ThemeUi.dp(this@buildLiveCatalog, 3f), 0, ThemeUi.dp(this@buildLiveCatalog, 3f), 0)
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            addView(categoryButton, LinearLayout.LayoutParams(0, -2, 1f))
            if (refreshableTv) {
                fun action(label: String, description: String, onClick: () -> Unit) =
                    ThemeUi.button(this@buildLiveCatalog, palette, label) { onClick() }.apply {
                        textSize = 11f
                        contentDescription = description
                        setPadding(ThemeUi.dp(this@buildLiveCatalog, 6f), 0, ThemeUi.dp(this@buildLiveCatalog, 6f), 0)
                        isSingleLine = true
                    }
                updateButton?.let { addView(it, LinearLayout.LayoutParams(-2, -2)) }
                addView(action(t("video.links.short"), t("video.links")) { showVideoLinks() }, LinearLayout.LayoutParams(-2, -2))
                addView(action(t("video.library.short"), t("video.library")) { showVideoLibrary() }, LinearLayout.LayoutParams(-2, -2))
            }
        })
        addView(query); addView(status)
        addView(ScrollView(this@buildLiveCatalog).apply { addView(rows) }, LinearLayout.LayoutParams(-1, 0, 1f))
        loadCatalog = load@{
            if (catalogLoaded || loading || isDestroyed) return@load
            if (!isAttachedToWindow) {
                loadPending = true
                return@load
            }
            loadPending = false
            invoke("liveCategories", "") { response, _ ->
                val array = response?.optJSONArray("categories")
                categories = if (array == null) emptyList() else (0 until minOf(array.length(), 200)).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val address = item.optString("url"); val title = item.optString("title").take(80)
                    if (liveUrl(address) && title.isNotBlank()) address to title else null
                }
                val defaultCategory = categories.firstOrNull { it.second.contains("央视", true) || it.second.contains("CCTV", true) }
                    ?: categories.firstOrNull()
                defaultCategory?.let { (address, title) ->
                    selectedCategory = address; categoryButton.text = title; loadPage(address, false)
                }
                if (response != null && categories.isEmpty()) catalogLoaded = true
            }
        }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                if (loadPending) loadCatalog()
            }
            override fun onViewDetachedFromWindow(view: View) {
                loadPending = loading && !catalogLoaded
                requestGeneration++
                loading = false
                more.isEnabled = true
                updateButton?.isEnabled = true
                status.text = ""
                status.visibility = View.GONE
            }
        })
    }
    return catalog to loadCatalog
}
