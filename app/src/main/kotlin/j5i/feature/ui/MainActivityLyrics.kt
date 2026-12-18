package j5i.spatial8d.feature.ui
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.app.Dialog
import android.graphics.BitmapFactory
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.ViewGroup
import android.provider.MediaStore
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.OkHttpClient
import okhttp3.Request
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.audio.LyricsCandidate
import j5i.spatial8d.audio.LyricsResult
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.ui.ThemeUi
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.WeakHashMap

private val scoreImageClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build()
private const val scoreImageMaxBytes = 20L * 1024 * 1024

private data class ScoreImage(val bytes: ByteArray, val extension: String, val mime: String)

private data class DualLyricsState(
    val leftItem: MusicItem, val rightItem: MusicItem,
    var left: LyricsResult? = null, var right: LyricsResult? = null,
    var lastSwap: Boolean? = null, var lastEnded: Int? = null
)
private val dualLyricsStates = WeakHashMap<MainActivity, DualLyricsState>()

internal fun MainActivity.detailLyricLines(): Int =
    preferences.getInt("detailLyricLines", 0).takeIf { it in listOf(0, 1, 3) } ?: 0

internal fun MainActivity.currentLyricLines(): Int =
    if (lyricsView.fullScreen || playerPage?.containsLyrics(lyricsView) == true) detailLyricLines() else 3

internal fun MainActivity.dualLyricsSnapshot(): Pair<LyricsResult?, LyricsResult?>? =
    dualLyricsStates[this]?.let { it.left to it.right }

internal fun MainActivity.loadDualLyrics(left: MusicItem, right: MusicItem) {
    ++lyricsGeneration
    val state = DualLyricsState(left, right)
    dualLyricsStates[this] = state
    fun load(item: MusicItem, isLeft: Boolean) {
        lyrics.load(Lyrics.searchTitle(item.name, item.artist), item.artist, item.duration / 1000.0, { result ->
            if (dualLyricsStates[this] !== state) return@load
            result.onSuccess { if (isLeft) state.left = it else state.right = it }
            state.lastSwap = null
            refreshDualLyrics()
        }, allowNetwork = providerStore.list().any { it.enabled })
    }
    load(left, true)
    load(right, false)
    refreshDualLyrics()
}

internal fun MainActivity.refreshDualLyrics() {
    val state = dualLyricsStates[this] ?: return
    if (!isViewReady(this::lyricsView)) return
    val swapped = service?.player?.dualSwapped ?: false
    val player = service?.player
    val position = player?.position ?: 0.0
    val leftDuration = player?.dualLeftDuration?.takeIf { it > 0 } ?: state.leftItem.duration / 1000.0
    val rightDuration = player?.dualOtherDuration?.takeIf { it > 0 } ?: state.rightItem.duration / 1000.0
    val ended = when {
        leftDuration > 0 && leftDuration < rightDuration && position >= leftDuration -> 1
        rightDuration > 0 && rightDuration < leftDuration && position >= rightDuration -> 2
        else -> 0
    }
    if (state.lastSwap != swapped || state.lastEnded != ended) {
        val leftItem = when (ended) { 1 -> state.rightItem; 2 -> state.leftItem; else -> if (swapped) state.rightItem else state.leftItem }
        val rightItem = when (ended) { 1 -> state.rightItem; 2 -> state.leftItem; else -> if (swapped) state.leftItem else state.rightItem }
        val leftResult = if (leftItem === state.leftItem) state.left else state.right
        val rightResult = if (rightItem === state.leftItem) state.left else state.right
        fun edit(item: MusicItem, result: LyricsResult?) = showLyricsActions(item, result) { updated ->
            if (dualLyricsStates[this] !== state) return@showLyricsActions
            if (item.uri == state.leftItem.uri) state.left = updated
            if (item.uri == state.rightItem.uri) state.right = updated
            state.lastSwap = null
            refreshDualLyrics()
        }
        lyricsView.setDualLyrics(leftResult, rightResult, { edit(leftItem, leftResult) }, { edit(rightItem, rightResult) })
        if (isViewReady(this::visualizerView)) visualizerView.setDualLyrics(leftResult, rightResult)
        popupVisualizer?.setDualLyrics(leftResult, rightResult)
        state.lastSwap = swapped
        state.lastEnded = ended
    }
    lyricsView.setPosition(((service?.player?.position ?: 0.0) * 1000).toLong())
}

internal fun MainActivity.clearDualLyrics() {
    dualLyricsStates.remove(this)
    if (isViewReady(this::lyricsView)) {
        lyricsView.clearDualLyrics()
        lyricsView.onManual = { currentItem?.let { showLyricsActions(it, currentLyrics) } }
        lyricsView.setLyrics(currentLyrics)
        pushLyricsToVisualizer()
    }
}

internal fun MainActivity.showLyricsActions(item: MusicItem, result: LyricsResult?, onSaved: (LyricsResult) -> Unit = {
    currentLyrics = it
    lyricsView.setLyrics(it)
    pushLyricsToVisualizer()
}) {
    pickOption(t("lyrics.correct"), listOf(t("lyrics.search.action"), t("lyrics.edit.content")), -1) { choice ->
        when (choice) {
            0 -> showLyricsCandidates(item, onSaved)
            else -> showLyricsEditor(item, result, onSaved)
        }
    }
}

private fun resolveScoreImageUrl(baseUrl: String?, url: String?): String? {
    val raw = url?.trim().orEmpty()
    if (raw.isEmpty() || raw.startsWith("data:", true)) return null
    val resolved = runCatching { java.net.URI(baseUrl.orEmpty()).resolve(raw).toString() }.getOrDefault(raw)
    return resolved.takeIf {
        it.startsWith("http://", true) || it.startsWith("https://", true)
    }
}

private fun MainActivity.fetchScoreImage(url: String, onResult: (ScoreImage?) -> Unit) {
    Thread {
        val result = runCatching {
            val response = scoreImageClient.newCall(Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .build()).execute()
            response.use { value ->
                require(value.isSuccessful) { "HTTP ${value.code}" }
                val body = requireNotNull(value.body) { "Empty response" }
                require(body.contentLength() <= scoreImageMaxBytes) { t("score.image.too_large") }
                val bytes = body.bytes()
                require(bytes.size <= scoreImageMaxBytes) { t("score.image.too_large") }
                val mime = body.contentType()?.toString()?.substringBefore(';')?.trim().orEmpty()
                    .takeIf { it.startsWith("image/") } ?: "image/jpeg"
                val extension = when {
                    mime.contains("png") -> "png"
                    mime.contains("webp") -> "webp"
                    mime.contains("gif") -> "gif"
                    mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                    else -> url.substringBefore('?').substringAfterLast('.', "")
                        .takeIf { it.length in 3..4 && it.all(Char::isLetterOrDigit) } ?: "jpg"
                }
                ScoreImage(bytes, extension, mime)
            }
        }.getOrNull()
        main.post { onResult(result) }
    }.start()
}

private fun MainActivity.showScoreImageFullscreen(image: ScoreImage) {
    val bitmap = runCatching { BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size) }
        .getOrNull() ?: run { toast(t("score.image.failed")); return }
    lateinit var dialog: Dialog
    dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen).apply {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
        }
        root.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bitmap)
            contentDescription = t("score.title")
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(ThemeUi.button(context, palette, t("close"), ThemeUi.ROLE_ACCENT_FILL) {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = ThemeUi.dp(context, 8f)
            bottomMargin = ThemeUi.dp(context, 8f)
        })
        setContentView(root)
        setOnDismissListener { bitmap.recycle() }
    }
    dialog.show()
}

private fun MainActivity.showScoreImageFullscreen(images: List<ScoreImage>, startIndex: Int = 0) {
    if (images.isEmpty()) return
    val index = startIndex.coerceIn(images.indices)
    val image = images[index]
    val bitmap = runCatching { BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size) }
        .getOrNull() ?: run { toast(t("score.image.failed")); return }
    lateinit var dialog: Dialog
    dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen).apply {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
        }
        root.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bitmap)
            contentDescription = t("score.title")
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = LinearLayout(context).apply { gravity = Gravity.CENTER }
        if (images.size > 1) {
            controls.addView(ThemeUi.button(context, palette, "◀", ThemeUi.ROLE_SURFACE_ALT) {
                if (index > 0) {
                    dialog.dismiss()
                    showScoreImageFullscreen(images, index - 1)
                }
            }, LinearLayout.LayoutParams(-2, ThemeUi.dp(context, 44f)).apply {
                rightMargin = ThemeUi.dp(context, 10f)
            })
            controls.addView(ThemeUi.button(context, palette, "${index + 1}/${images.size}",
                ThemeUi.ROLE_SURFACE_ALT, minHeightDp = 44f).apply { isEnabled = false },
                LinearLayout.LayoutParams(ThemeUi.dp(context, 72f), ThemeUi.dp(context, 44f)))
            controls.addView(ThemeUi.button(context, palette, "▶", ThemeUi.ROLE_SURFACE_ALT) {
                if (index < images.lastIndex) {
                    dialog.dismiss()
                    showScoreImageFullscreen(images, index + 1)
                }
            }, LinearLayout.LayoutParams(-2, ThemeUi.dp(context, 44f)).apply {
                leftMargin = ThemeUi.dp(context, 10f)
            })
        }
        root.addView(controls, LinearLayout.LayoutParams(-1, -2))
        root.addView(ThemeUi.button(context, palette, t("close"), ThemeUi.ROLE_ACCENT_FILL) {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = ThemeUi.dp(context, 8f)
            bottomMargin = ThemeUi.dp(context, 8f)
        })
        setContentView(root)
        setOnDismissListener { bitmap.recycle() }
    }
    dialog.show()
}

private fun MainActivity.saveScoreImage(image: ScoreImage) {
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
    val name = "score-$stamp.${image.extension}"
    runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, image.mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_DOWNLOADS}/8DTransfer")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Cannot create image file")
            try {
                requireNotNull(contentResolver.openOutputStream(uri, "w")).use { it.write(image.bytes) }
                contentResolver.update(uri, android.content.ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }, null, null)
            } catch (error: Exception) {
                contentResolver.delete(uri, null, null)
                throw error
            }
        } else {
            val directory = File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "8DTransfer").apply { mkdirs() }
            File(directory, name).writeBytes(image.bytes)
        }
    }.onSuccess { toast(t("score.image.saved")) }
        .onFailure { toast("${t("score.image.failed")}: ${it.message}") }
}

private fun MainActivity.showScoreImageActions(url: String) {
    pickOption(t("score.title"), listOf(t("score.image.view"), t("score.image.download")), -1) { choice ->
        fetchScoreImage(url) { image ->
            if (image == null) {
                toast(t("score.image.failed"))
                return@fetchScoreImage
            }
            when (choice) {
                0 -> showScoreImageFullscreen(image)
                else -> saveScoreImage(image)
            }
        }
    }
}

internal fun MainActivity.showSheetMusicSearch(initialQuery: String = "") {
    lateinit var dialog: Dialog
    dialog = ThemeUi.showSheet(this, palette, t("score.title"), t("score.hint"), fullHeight = true, compactPicker = true) {
        addView(ThemeUi.text(this@showSheetMusicSearch, t("score.image.hint"), 11f, palette, role = ThemeUi.ROLE_SUB))
        val input = ThemeUi.input(this@showSheetMusicSearch, palette, t("score.query")).apply {
            setText(initialQuery)
            setSelection(text.length)
        }
        addView(input, LinearLayout.LayoutParams(-1, -2))
        val web = android.webkit.WebView(ContextThemeWrapper(
            this@showSheetMusicSearch,
            if (dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light
        )).apply {
            setBackgroundColor(palette.surface)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (android.os.Build.VERSION.SDK_INT >= 33) settings.isAlgorithmicDarkeningAllowed = true
            setOnLongClickListener {
                val webView = it as android.webkit.WebView
                val hit = webView.hitTestResult
                val imageUrl = if (hit.type == android.webkit.WebView.HitTestResult.IMAGE_TYPE ||
                    hit.type == android.webkit.WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    resolveScoreImageUrl(webView.url, hit.extra)
                } else null
                if (imageUrl == null) false else {
                    showScoreImageActions(imageUrl)
                    true
                }
            }
            setDownloadListener { url, _, _, _, _ ->
                val imageUrl = resolveScoreImageUrl(this.url, url)
                if (imageUrl == null) {
                    toast(t("score.image.failed"))
                    return@setDownloadListener
                }
                fetchScoreImage(imageUrl) { image ->
                    if (image == null) toast(t("score.image.failed")) else saveScoreImage(image)
                }
            }
            webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: android.webkit.WebView,
                    request: android.webkit.WebResourceRequest
                ): Boolean = shouldOverrideUrlLoading(view, request.url.toString())

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(
                    view: android.webkit.WebView,
                    url: String
                ): Boolean = android.net.Uri.parse(url).scheme !in setOf("http", "https")
            }
        }
        fun openQuery(query: String) {
            if (query.isEmpty()) {
                toast(t("score.empty"))
                return
            }
            val encoded = java.net.URLEncoder.encode(query, "UTF-8")
            web.loadUrl("https://www.bing.com/search?q=$encoded")
        }
        addView(ThemeUi.row(this@showSheetMusicSearch).apply {
            addView(ThemeUi.button(this@showSheetMusicSearch, palette, t("score.open"), ThemeUi.ROLE_ACCENT_FILL) {
                openQuery(input.text.toString().trim())
            }, LinearLayout.LayoutParams(0, -2, 1f))
            listOf("score.staff", "score.numbered", "score.guitar").forEach { key ->
                addView(ThemeUi.button(this@showSheetMusicSearch, palette, t(key), ThemeUi.ROLE_CONTROL) {
                    openQuery("${input.text.toString().trim()} ${t(key)}".trim())
                }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    leftMargin = ThemeUi.dp(context, 4f)
                })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(this@showSheetMusicSearch, 8f) })
        addView(web, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = ThemeUi.dp(this@showSheetMusicSearch, 8f)
        })
        if (input.text.isNotBlank()) openQuery(input.text.toString().trim())
    }
    dialog.show()
}

internal fun MainActivity.showLyricsEditor(item: MusicItem, result: LyricsResult?, onSaved: (LyricsResult) -> Unit) {
    val original = result ?: LyricsResult(Lyrics.searchTitle(item.name, item.artist), item.artist, emptyList())
    val timed = original.lines.isNotEmpty()
    val initial = if (timed) original.lines.joinToString("\n") { line ->
        "[%02d:%02d.%03d]%s".format(java.util.Locale.US, line.timeMs / 60000,
            line.timeMs / 1000 % 60, line.timeMs % 1000, line.text)
    } else original.plainLyrics
    lateinit var dialog: Dialog
    dialog = ThemeUi.showSheet(this, palette, t("lyrics.edit.content"), t("lyrics.edit.hint"), fullHeight = true) {
        val input = ThemeUi.input(this@showLyricsEditor, palette, "").apply {
            setSingleLine(false)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP or Gravity.START
            setText(initial)
            minLines = 12
        }
        addView(input, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showLyricsEditor, 360f)))
        addView(ThemeUi.button(this@showLyricsEditor, palette, t("save"), ThemeUi.ROLE_ACCENT) {
            val value = input.text.toString().trim()
            val lines = Lyrics.parseLrc(value)
            if (timed && (lines.isEmpty() || value.lineSequence().count { it.isNotBlank() } != lines.size)) {
                toast(t("lyrics.edit.invalid"))
            } else {
                val updated = original.copy(lines = lines, plainLyrics = if (lines.isEmpty()) value else "", instrumental = false)
                try {
                    lyrics.saveEdited(Lyrics.searchTitle(item.name, item.artist), item.artist, item.duration / 1000.0, updated)
                    onSaved(updated)
                    dialog.dismiss()
                } catch (error: Exception) { toast("${t("lyrics.edit.failed")}: ${error.message}") }
            }
        })
    }
    dialog.show()
}

internal fun MainActivity.scheduleLyricsPrefetch() {
        main.removeCallbacks(prefetchLyrics)
        if (providerStore.list().none { it.enabled }) return
        val lastPrefetch = preferences.getLong("lyricsPrefetchLastAt", 0L)
        if (System.currentTimeMillis() - lastPrefetch < LYRICS_PREFETCH_INTERVAL_MS) return
        // 冷启动先完成恢复与当前歌词请求，再串行补曲库缓存，避免争抢首屏网络。
        main.postDelayed(prefetchLyrics, 8_000)
    }

private const val LYRICS_PREFETCH_INTERVAL_MS = 6 * 60 * 60 * 1000L

internal fun MainActivity.loadLyrics(item: MusicItem, manualTitle: String? = null) {
        val generation = ++lyricsGeneration
        var finished = false
        currentLyrics = null
        pushLyricsToVisualizer()
        if (isViewReady(this@loadLyrics::lyricsView)) lyricsView.clear()
        val title = manualTitle ?: Lyrics.searchTitle(item.name, item.artist)
        main.postDelayed({
            if (!finished && generation == lyricsGeneration && currentItem?.uri == item.uri) {
                finished = true
                lyricsView.showError(manualTitle ?: Lyrics.displayTitle(item.name), timedOut = true)
            }
        }, 25_000)
        lyrics.load(title, item.artist, item.duration / 1000.0, { result ->
            if (finished || generation != lyricsGeneration || currentItem?.uri != item.uri) return@load
            finished = true
            result.onSuccess {
                currentLyrics = it
                lyricsView.setLyrics(it)
                pushLyricsToVisualizer()
                updateDriving()
            }.onFailure { lyricsView.showError(manualTitle ?: Lyrics.displayTitle(item.name)) }
        }, { progress ->
            if (!finished && generation == lyricsGeneration && currentItem?.uri == item.uri) lyricsView.showProgress(progress)
        }, allowNetwork = providerStore.list().any { it.enabled })
    }

    /** 把当前歌词推给音频可视化视图（含弹窗副本），用于穿梭模式叠加字幕。 */

internal fun MainActivity.pushLyricsToVisualizer() {
        if (isViewReady(this@pushLyricsToVisualizer::visualizerView)) visualizerView.setLyrics(currentLyrics)
        popupVisualizer?.setLyrics(currentLyrics)
        updateDriving()
    }

    /** 长按歌词触发手动修正：允许搜索更新，或从多路候选里选择并预览。 */

internal fun MainActivity.showLyricsCandidates(item: MusicItem, onSaved: (LyricsResult) -> Unit = {
    if (currentItem?.uri == item.uri) {
        currentLyrics = it
        lyricsView.setLyrics(it)
        pushLyricsToVisualizer()
    }
}) {
        if (providerStore.list().none { it.enabled }) { toast(t("lyrics.enable_source")); return }
        if (lyricsDialog?.isShowing == true) return
        val title = Lyrics.searchTitle(item.name, item.artist)
        val artist = item.artist
        val duration = item.duration / 1000.0
        val sheet = ThemeUi.showSheet(this, palette, t("lyrics.correct"), t("lyrics.correct.hint"), fullHeight = true) {
            val titleInput = ThemeUi.input(this@showLyricsCandidates, palette, t("lyrics.title")).apply { setText(title) }
            val artistInput = ThemeUi.input(this@showLyricsCandidates, palette, t("lyrics.artist.optional")).apply {
                setText(artist.takeUnless { it.equals("未知歌手", ignoreCase = true) } ?: "")
            }
            addView(titleInput)
            addView(artistInput)
            addView(ThemeUi.text(this@showLyricsCandidates, t("lyrics.choose"), 12f, palette, role = ThemeUi.ROLE_SUB))

            // 候选按来源分组，可切换 tab 只看某一源。QQ 优先，便于命中中文歌曲原版时间轴。
            val sourceOrder = listOf("QQ", "LRCLIB", "酷狗")
            var bySource: Map<String, List<LyricsCandidate>> = emptyMap()
            var activeSource = "QQ"
            val list = LinearLayout(this@showLyricsCandidates).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val status = ThemeUi.text(this@showLyricsCandidates, t("lyrics.searching"), 12f, palette, role = ThemeUi.ROLE_SUB)
            val tabRow = LinearLayout(this@showLyricsCandidates).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            addView(tabRow)
            addView(list)
            addView(status)

            fun renderList() {
                list.removeAllViews()
                val items = bySource[activeSource].orEmpty()
                if (items.isEmpty()) {
                    if (bySource.isNotEmpty()) status.text = t("lyrics.no_candidates")
                    return
                }
                status.text = t("lyrics.candidates").format(activeSource, items.size)
                items.take(20).forEach { candidate ->
                    list.addView(LyricsCandidateRow(this@showLyricsCandidates, candidate, duration) { applyLyricsCandidate(item, candidate, onSaved) })
                }
            }

            fun renderTabs() {
                tabRow.removeAllViews()
                sourceOrder.forEach { source ->
                    val count = bySource[source]?.size ?: 0
                    val label = if (count > 0) "$source ($count)" else source
                    val selected = source == activeSource
                    val tab = ThemeUi.text(this@showLyricsCandidates, label, 12f, palette,
                        role = if (selected) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_SUB).apply {
                        setPadding(ThemeUi.dp(this@showLyricsCandidates, 12f), ThemeUi.dp(this@showLyricsCandidates, 6f),
                            ThemeUi.dp(this@showLyricsCandidates, 12f), ThemeUi.dp(this@showLyricsCandidates, 6f))
                        background = if (selected) ThemeUi.bgDrawable(this@showLyricsCandidates, palette.control, 8f) else null
                        setOnClickListener { activeSource = source; renderTabs(); renderList() }
                    }
                    tabRow.addView(tab)
                }
            }

            fun runSearch() {
                val q = titleInput.text.toString().trim().ifEmpty { title }
                val a = artistInput.text.toString().trim()
                bySource = emptyMap()
                list.removeAllViews()
                status.text = t("lyrics.searching")
                renderTabs()
                lyrics.candidates(q, a, duration, { result ->
                    result.onSuccess { all ->
                        bySource = all.groupBy { it.source }
                        // 默认落在第一个有结果的源，避免打开就是空列表。
                        activeSource = sourceOrder.firstOrNull { !bySource[it].isNullOrEmpty() } ?: "QQ"
                        renderTabs()
                        renderList()
                    }.onFailure { status.text = it.message ?: t("lyrics.search_failed") }
                }, { stage -> status.text = stage })
            }
            addView(ThemeUi.button(this@showLyricsCandidates, palette, t("lyrics.search"), ThemeUi.ROLE_ACCENT) { runSearch() })
            titleInput.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { runSearch(); true } else false
            }
            artistInput.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { runSearch(); true } else false
            }
            runSearch()
        }
        lyricsDialog = sheet
        sheet.show()
    }

    /** 选中候选后先预览歌词，确认后再写入本地缓存。 */

internal fun MainActivity.applyLyricsCandidate(item: MusicItem, candidate: LyricsCandidate, onSaved: (LyricsResult) -> Unit) {
        val title = Lyrics.searchTitle(item.name, item.artist)
        val artist = item.artist
        val duration = item.duration / 1000.0
        var previewView: TextView? = null
        var subtitleView: TextView? = null
        val preview = Dialog(this).apply {
            val body = LinearLayout(this@applyLyricsCandidate).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ThemeUi.dp(this@applyLyricsCandidate, 18f), ThemeUi.dp(this@applyLyricsCandidate, 20f),
                    ThemeUi.dp(this@applyLyricsCandidate, 18f), ThemeUi.dp(this@applyLyricsCandidate, 10f))
                background = ThemeUi.bgDrawable(this@applyLyricsCandidate, palette.surface, 14f)
                addView(ThemeUi.text(this@applyLyricsCandidate, t("lyrics.preview"), 16f, palette, bold = true))
                val subtitle = ThemeUi.text(this@applyLyricsCandidate,
                    "${candidate.trackName} · ${candidate.artistName}", 12f, palette, role = ThemeUi.ROLE_SUB)
                subtitleView = subtitle
                addView(subtitle)
                val previewLines = TextView(this@applyLyricsCandidate).apply {
                    textSize = 13f
                    setTextColor(palette.text)
                    setPadding(0, ThemeUi.dp(this@applyLyricsCandidate, 10f), 0, ThemeUi.dp(this@applyLyricsCandidate, 10f))
                    maxLines = 14
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                previewView = previewLines
                addView(previewLines)
                addView(ThemeUi.row(this@applyLyricsCandidate, gravity = Gravity.END).apply {
                    addView(ThemeUi.text(this@applyLyricsCandidate, t("cancel"), 13f, palette, role = ThemeUi.ROLE_SUB).apply {
                        setPadding(ThemeUi.dp(this@applyLyricsCandidate, 12f), ThemeUi.dp(this@applyLyricsCandidate, 10f),
                            ThemeUi.dp(this@applyLyricsCandidate, 12f), ThemeUi.dp(this@applyLyricsCandidate, 10f))
                        setOnClickListener { dismiss() }
                    })
                    addView(ThemeUi.text(this@applyLyricsCandidate, t("lyrics.use"), 13f, palette, role = ThemeUi.ROLE_ACCENT).apply {
                        setPadding(ThemeUi.dp(this@applyLyricsCandidate, 12f), ThemeUi.dp(this@applyLyricsCandidate, 10f),
                            ThemeUi.dp(this@applyLyricsCandidate, 12f), ThemeUi.dp(this@applyLyricsCandidate, 10f))
                        setOnClickListener {
                            dismiss()
                            lyricsDialog?.dismiss()
                            ++lyricsGeneration
                            lyrics.applyCandidate(title, artist, duration, candidate, { result ->
                                result.onSuccess {
                                    onSaved(it)
                                    updateDriving()
                                }
                                    .onFailure { toast(it.message ?: t("lyrics.fetch_failed")) }
                            })
                        }
                    })
                })
            }
            setContentView(body)
            window?.setBackgroundDrawable(null)
            window?.setDimAmount(0.45f)
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setOnShowListener { window?.setLayout(ThemeUi.dp(this@applyLyricsCandidate, 320f), ViewGroup.LayoutParams.WRAP_CONTENT) }
        }
        preview.show()
        previewView?.text = t("lyrics.preview.loading")
        lyrics.previewCandidate(title, artist, duration, candidate, { result ->
            result.onSuccess { previewResult ->
                previewView?.text = if (previewResult.lines.isNotEmpty())
                    previewResult.lines.take(12).joinToString("\n") { it.text }
                else previewResult.plainLyrics.ifBlank { t("lyrics.preview.empty") }
                // 预览阶段拿到了真实 LRC，补上时长对比，帮助用户判断是否对得上原曲。
                val lrcDuration = previewResult.lines.lastOrNull()?.let { it.timeMs / 1000.0 } ?: 0.0
                val parts = mutableListOf("${candidate.trackName} · ${candidate.artistName}")
                if (duration > 0) parts += t("lyrics.current").format(time(duration))
                if (lrcDuration > 0) parts += "LRC ${time(lrcDuration)}"
                subtitleView?.text = parts.joinToString("  ·  ")
            }.onFailure {
                previewView?.text = "${t("lyrics.preview.failed")}: ${it.message}"
            }
        })
    }

private class LyricsCandidateRow(
        private val activity: MainActivity,
        private val candidate: LyricsCandidate,
        private val trackDurationSeconds: Double,
        private val onClick: () -> Unit
    ) : LinearLayout(activity) {
        init {
            orientation = LinearLayout.VERTICAL
            setPadding(ThemeUi.dp(activity, 10f), ThemeUi.dp(activity, 10f),
                ThemeUi.dp(activity, 10f), ThemeUi.dp(activity, 10f))
            background = ThemeUi.bgDrawable(activity, activity.palette.control, 8f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = ThemeUi.dp(activity, 6f)
            }
            isClickable = true
            setOnClickListener { onClick() }

            // 主行：歌名 / 歌手 / 来源。
            addView(ThemeUi.text(activity,
                "${candidate.trackName}  ·  ${candidate.artistName}  ·  ${candidate.source}",
                13f, activity.palette, bold = true))

            // 副行：同步标记 + 当前曲目时长 vs 歌词/LRC 时长。
            val parts = mutableListOf<String>()
            parts += activity.t(if (candidate.synced) "lyrics.synced" else "lyrics.plain")
            if (trackDurationSeconds > 0) parts += activity.t("lyrics.current").format(activity.time(trackDurationSeconds))
            val candidateDuration = candidate.lrcDurationSeconds.takeIf { it > 0 }
                ?: candidate.candidateDurationSeconds.takeIf { it > 0 }
                ?: candidate.durationSeconds
            if (candidateDuration > 0) parts += activity.t("lyrics.duration").format(activity.time(candidateDuration))
            addView(ThemeUi.text(activity, parts.joinToString("  ·  "),
                11f, activity.palette, role = ThemeUi.ROLE_SUB))
        }
    }
