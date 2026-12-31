package j5i.spatial8d.feature.ui
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.Gravity
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.Mp3Cover
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.ui.ThemeUi

internal fun MainActivity.coverBytesForExport(item: MusicItem): ByteArray? {
    val manual = musicStore.coverFor(item).takeIf { it.isNotBlank() }?.let { path ->
        runCatching { File(Uri.parse(path).path ?: path).takeIf(File::isFile)?.readBytes() }.getOrNull()
    }
    if (manual != null) return manual
    return runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, Uri.parse(musicStore.readableUri(item).toString()))
            retriever.embeddedPicture
        } finally { retriever.release() }
    }.getOrNull()
}

private fun decodeCover(bytes: ByteArray, targetPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val target = targetPx.coerceAtLeast(64)
    while (bounds.outWidth / sample > target * 2 || bounds.outHeight / sample > target * 2) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    })
}

private fun MainActivity.coverTargetPx(): Int = maxOf(disc.width, disc.height, ThemeUi.dp(this, 192f))

internal fun MainActivity.refreshCover() {
    if (!isViewReady(this::disc)) return
    if (isLive) {
        val stationId = currentStationId
        val liveKey = "live:$stationId"
        if (coverLoadedUri == liveKey) return
        coverLoadedUri = liveKey
        coverHasImage = false
        disc.setImageResource(j5i.spatial8d.R.drawable.ic_app_round)
        val station = importedStations().firstOrNull { it.id == stationId }
        if (station == null) { service?.setArtwork(null); return }
        ensureRadioArt(station) { path ->
            main.post {
                if (isDestroyed || !isLive || currentStationId != stationId) return@post
                val bitmap = path?.let { decodeCover(File(it).readBytes(), coverTargetPx()) }
                if (bitmap != null) {
                    coverHasImage = true
                    disc.setImageBitmap(bitmap.toCircularCover())
                    service?.setArtwork(bitmap)
                } else service?.setArtwork(null)
            }
        }
        return
    }
    val item = currentItem?.takeUnless { isLive }
    val key = item?.uri.orEmpty()
    if (coverLoadedUri == key) return
    coverLoadedUri = key
    coverHasImage = false
    disc.setImageResource(j5i.spatial8d.R.drawable.ic_app_round)
    service?.setArtwork(null)
    val generation = ++coverGeneration
    if (item == null) return
    Thread {
        val bitmap = coverBytesForExport(item)?.let { decodeCover(it, coverTargetPx()) }
        main.post {
            if (generation != coverGeneration || currentItem?.uri != item.uri || isDestroyed) return@post
            if (bitmap != null) {
                coverHasImage = true
                disc.setImageBitmap(bitmap.toCircularCover())
                service?.setArtwork(bitmap)
            } else if (autoCoverAttempts.add(item.uri)) fetchAutomaticCover(item, generation)
        }
    }.start()
}

private fun Bitmap.toCircularCover(): Bitmap {
    val edge = minOf(width, height)
    if (edge <= 0) return this
    val left = (width - edge) / 2
    val top = (height - edge) / 2
    val square = Bitmap.createBitmap(this, left, top, edge, edge)
    val result = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
        shader = android.graphics.BitmapShader(square, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
    }
    canvas.drawCircle(edge / 2f, edge / 2f, edge / 2f, paint)
    if (square !== this && !square.isRecycled) square.recycle()
    return result
}

internal fun MainActivity.showCoverActions() {
    val item = currentItem?.takeUnless { isLive } ?: return
    val sheetGeneration = ++coverGeneration
    lateinit var dialog: android.app.Dialog
    lateinit var titleInput: android.widget.EditText
    lateinit var artistInput: android.widget.EditText
    lateinit var status: TextView
    lateinit var results: LinearLayout
    var searchGeneration = 0
    var previews: java.util.concurrent.ExecutorService? = null
    fun isActive() = !isDestroyed && !isFinishing && dialog.isShowing &&
        coverGeneration == sheetGeneration && currentItem?.uri == item.uri && !isLive
    fun search(itunesOnly: Boolean = false) {
        if (!isActive()) return
        val title = titleInput.text.toString().trim()
        val artist = artistInput.text.toString().trim()
        if (title.isBlank()) { titleInput.error = t("cover.title_hint"); return }
        val generation = ++searchGeneration
        previews?.shutdownNow()
        results.removeAllViews()
        status.text = t("cover.searching")
        Thread {
            val result = runCatching { searchMatchingCovers(title, artist, itunesOnly) }
            main.post {
                if (!isActive() || generation != searchGeneration) return@post
                result.onSuccess { found ->
                    val summary = if (found.candidates.isEmpty()) t("cover.none")
                        else t("cover.found").format(found.candidates.size)
                    status.text = "$summary\n${localizedCoverSearchStatus(found.status)}"
                    previews = showCoverCandidates(item, found.candidates, dialog, results) {
                        isActive() && generation == searchGeneration
                    }
                }.onFailure { status.text = t("cover.search_failed") }
            }
        }.start()
    }
    val artist = defaultCoverArtist(item)
    dialog = ThemeUi.showSheet(this, palette, t("cover.search"), t("cover.search_hint")) {
        addView(ThemeUi.text(this@showCoverActions, t("lyrics.title"), 11f, palette, role = ThemeUi.ROLE_SUB))
        titleInput = ThemeUi.input(this@showCoverActions, palette, t("cover.title_hint")).apply {
            setText(Lyrics.searchTitle(item.name, artist))
        }
        addView(titleInput)
        addView(ThemeUi.text(this@showCoverActions, t("lyrics.artist.optional"), 11f, palette, role = ThemeUi.ROLE_SUB))
        artistInput = ThemeUi.input(this@showCoverActions, palette, t("cover.artist_hint")).apply { setText(artist) }
        addView(artistInput)
        addView(ThemeUi.button(this@showCoverActions, palette, t("cover.search"), ThemeUi.ROLE_ACCENT) {
            search()
        })
        addView(ThemeUi.button(this@showCoverActions, palette, t("cover.search_itunes")) {
            search(itunesOnly = true)
        })
        if (coverHasImage) addView(ThemeUi.button(this@showCoverActions, palette, t("cover.restore_auto")) {
            if (!isActive()) return@button
            autoCoverAttempts.remove(item.uri)
            updateDisplayedCover(item, "")
            dialog.dismiss()
        })
        status = ThemeUi.text(this@showCoverActions, t("cover.choose_hint"), 11f, palette, role = ThemeUi.ROLE_SUB)
        addView(status)
        results = LinearLayout(this@showCoverActions).apply { orientation = LinearLayout.VERTICAL }
        addView(results)
    }
    dialog.setOnDismissListener { ++searchGeneration; previews?.shutdownNow() }
    dialog.show()
    search()
}

private fun MainActivity.localizedCoverSource(source: String): String = when (source) {
    "QQ音乐" -> t("cover.source.qq")
    "酷狗" -> t("cover.source.kugou")
    "网易云" -> t("cover.source.netease")
    else -> source
}

private fun MainActivity.localizedCoverSearchStatus(status: String): String = status.split(" · ").joinToString(" · ") { entry ->
    val source = entry.substringBeforeLast(' ')
    val detail = entry.substringAfterLast(' ')
    val count = detail.removeSuffix("项").toIntOrNull()
    val label = when {
        count != null -> t("cover.source.count").format(count)
        detail == "无匹配" -> t("cover.source.none")
        detail == "超时" -> t("cover.source.timeout")
        else -> t("cover.source.failed")
    }
    "${localizedCoverSource(source)} $label"
}

private val placeholderArtistNames = setOf(
    "未知歌手", "未知", "未知艺术家", "未知藝人", "<unknown>", "unknown", "unknown artist", "n/a", "null"
)

/** 过滤占位歌手名和常见乱码，避免把无效名称当成真实歌手去匹配图片。 */
internal fun cleanArtistName(value: String): String? {
    val name = value.trim()
    if (name.isBlank() || name.lowercase(Locale.ROOT) in placeholderArtistNames) return null
    val garbled = name.any { it == '\uFFFD' || (it.isISOControl() && !it.isWhitespace()) } ||
        listOf("锟斤拷", "烫烫烫", "屯屯屯", "ï¿½", "Ã", "Â", "â€").any { it in name } ||
        name.count { it == '?' || it == '？' }.let { it >= 3 && it * 2 >= name.length }
    return name.takeUnless { garbled }
}

internal fun defaultCoverArtist(item: MusicItem): String = cleanArtistName(when {
    item.name.contains(" - ") -> item.name.substringBefore(" - ")
    item.name.contains(" · ") -> item.name.substringAfterLast(" · ")
    else -> item.artist
}).orEmpty()

internal fun MainActivity.artistNameForImage(item: MusicItem?): String {
    item ?: return ""
    cleanArtistName(item.artist)?.let { return it }
    defaultCoverArtist(item).takeIf { it.isNotBlank() }?.let { return it }
    return cleanArtistName(ArtistImageStore(this).assignedArtist(item.uri)).orEmpty()
}

private fun searchMatchingCovers(title: String, artist: String, itunesOnly: Boolean = false): CoverSearchResult {
    val converters = object : ThreadLocal<android.icu.text.Transliterator?>() {
        override fun initialValue() = if (android.os.Build.VERSION.SDK_INT >= 29)
            android.icu.text.Transliterator.getInstance("Traditional-Simplified") else null
    }
    return CoverSearch.search(title, artist, { converters.get()?.transliterate(it) ?: it }, itunesOnly) { message ->
        if (android.util.Log.isLoggable("8DCover", android.util.Log.INFO)) android.util.Log.i("8DCover", message())
    }
}

private fun MainActivity.fetchAutomaticCover(item: MusicItem, generation: Int) {
    Thread {
        val result = runCatching {
            val artist = defaultCoverArtist(item)
            val candidate = searchMatchingCovers(Lyrics.searchTitle(item.name, artist), artist).candidates.firstOrNull()
                ?: return@Thread
            val bytes = CoverSearch.imageBytes(candidate.imageUrl)
            require(BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null)
            val key = java.security.MessageDigest.getInstance("SHA-256").digest(item.uri.toByteArray())
                .joinToString("") { "%02x".format(it) }
            File(filesDir, "covers/$key.auto.img").apply { parentFile?.mkdirs(); writeBytes(bytes) }.absolutePath
        }
        main.post {
            if (isDestroyed || generation != coverGeneration || currentItem?.uri != item.uri || isLive || coverHasImage) return@post
            result.onSuccess { path -> updateDisplayedCover(item, path) }
        }
    }.start()
}

private fun MainActivity.showCoverCandidates(item: MusicItem, ordered: List<CoverCandidate>, sheet: android.app.Dialog,
    results: LinearLayout, isActive: () -> Boolean): java.util.concurrent.ExecutorService? {
    if (ordered.isEmpty()) return null
    val previews = mutableListOf<Pair<ImageView, String>>()
    val grid = GridLayout(this).apply { columnCount = 3 }
                    ordered.forEachIndexed { index, row ->
                        val previewUrl = row.previewUrl
                        val title = "${row.title}\n${row.artist}\n${localizedCoverSource(row.source)} · ${row.album.ifBlank { t("metadata.unknown_album") }}"
                        val image = ImageView(this@showCoverCandidates).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setBackgroundColor(palette.surfaceAlt)
                            layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(context, 104f))
                        }
                        val tile = LinearLayout(this@showCoverCandidates).apply {
                            orientation = LinearLayout.VERTICAL
                            background = ThemeUi.bgDrawable(context, palette.surfaceAlt, 8f)
                            setPadding(ThemeUi.dp(context, 4f), ThemeUi.dp(context, 4f), ThemeUi.dp(context, 4f), ThemeUi.dp(context, 4f))
                            addView(image)
                            addView(TextView(context).apply {
                                text = title
                                textSize = 10f
                                setTextColor(palette.text)
                                maxLines = 3
                                gravity = Gravity.CENTER
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(context, 52f))
                            })
                            setOnClickListener {
                                if (isActive()) downloadCover(item, row.imageUrl, sheet, isActive)
                            }
                        }
                        val params = GridLayout.LayoutParams(
                            GridLayout.spec(index / 3), GridLayout.spec(index % 3, 1, 1f)
                        ).apply {
                            width = 0
                            height = ThemeUi.dp(this@showCoverCandidates, 164f)
                            setMargins(ThemeUi.dp(this@showCoverCandidates, 3f), ThemeUi.dp(this@showCoverCandidates, 3f),
                                ThemeUi.dp(this@showCoverCandidates, 3f), ThemeUi.dp(this@showCoverCandidates, 3f))
                        }
                        grid.addView(tile, params)
                        previews += image to previewUrl
                    }
    results.addView(grid)
    val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
                previews.forEach { (image, url) -> executor.execute {
                    if (Thread.currentThread().isInterrupted || isDestroyed) return@execute
                    val bitmap = runCatching {
                        val bytes = CoverSearch.imageBytes(url)
                        decodeCover(bytes, ThemeUi.dp(this@showCoverCandidates, 104f))
                    }.getOrNull()
                    if (bitmap != null) main.post {
                        if (isActive() && image.isAttachedToWindow) image.setImageBitmap(bitmap)
                    }
                } }
    executor.shutdown()
    return executor
}

private fun MainActivity.downloadCover(item: MusicItem, url: String, dialog: android.app.Dialog, isActive: () -> Boolean) {
    Thread {
        val result = runCatching {
            val bytes = CoverSearch.imageBytes(url)
            require(bytes.size in 1024..5_000_000)
            require(BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null) { t("cover.invalid") }
            val key = java.security.MessageDigest.getInstance("SHA-256").digest(item.uri.toByteArray()).joinToString("") { "%02x".format(it) }
            val file = File(filesDir, "covers/$key.img").apply { parentFile?.mkdirs(); writeBytes(bytes) }
            val uri = Uri.parse(item.uri)
            val original = uri.path?.let(::File)
            val embedded = uri.scheme == "file" && original != null && original.extension.equals("mp3", true) &&
                runCatching { Mp3Cover.write(original, bytes) }.isSuccess
            file.absolutePath to embedded
        }
        main.post {
            result.onSuccess { (path, embedded) ->
                if (isActive()) {
                    updateDisplayedCover(item, path)
                    dialog.dismiss()
                    toast(t(if (embedded) "cover.saved_embedded" else "cover.saved_linked"))
                } else musicStore.updateCover(item, path)
            }.onFailure { if (isActive()) toast(t("cover.save_failed")) }
        }
    }.start()
}

private fun MainActivity.updateDisplayedCover(item: MusicItem, path: String) {
    val updated = musicStore.updateCover(item, path)
    fun replace(items: List<MusicItem>) = items.map { if (it.uri == item.uri) it.copy(coverUri = path) else it }
    songs = replace(songs).toMutableList()
    queue = replace(queue)
    currentQueue = replace(currentQueue)
    onlineQueue = replace(onlineQueue)
    service?.syncQueue(currentQueue, currentUri)
    if (currentItem?.uri == item.uri && !isLive) {
        currentItem = updated
        coverLoadedUri = null
        refreshCover()
        refreshPlayback()
    }
}
