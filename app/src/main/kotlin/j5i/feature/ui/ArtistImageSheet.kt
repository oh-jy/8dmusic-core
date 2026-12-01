package j5i.spatial8d.feature.ui

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.ui.ThemeUi
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal fun MainActivity.showArtistImageSheet() {
    val artist = artistNameForImage(currentItem)
    val store = ArtistImageStore(this)
    lateinit var dialog: Dialog
    lateinit var status: TextView
    var searchGeneration = 0
    var searchThread: Thread? = null
    val previews = Executors.newFixedThreadPool(4)
    val previewTasks = mutableListOf<Future<*>>()
    val shown = mutableSetOf<Pair<String, String>>()
    val queryInput = ThemeUi.input(this, palette, t("artist.image.query_hint")).apply {
        setText(artist)
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        contentDescription = t("artist.image.query_hint")
    }
    val gallery = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, ThemeUi.dp(this@showArtistImageSheet, 2f), 0, ThemeUi.dp(this@showArtistImageSheet, 2f))
    }
    val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val grid = GridLayout(this).apply { columnCount = 3 }
    results.addView(grid)

    fun sourceLabel(source: String) = when (source) {
        "QQ音乐" -> t("cover.source.qq")
        "酷狗" -> t("cover.source.kugou")
        "网易云" -> t("cover.source.netease")
        else -> source
    }

    fun searchDetail(detail: String) = detail.split(" · ").joinToString(" · ") { entry ->
        val value = entry.substringAfterLast(' ')
        val count = value.removeSuffix("项").toIntOrNull()
        val label = when {
            count != null -> t("cover.source.count").format(count)
            value == "无匹配" -> t("cover.source.none")
            value == "超时" -> t("cover.source.timeout")
            value == "检索中" -> t("artist.image.source.searching")
            else -> t("cover.source.failed")
        }
        "${sourceLabel(entry.substringBeforeLast(' '))} $label"
    }

    fun refreshGallery() {
        gallery.removeAllViews()
        // 无有效歌手名时不读取空键历史图片，避免把旧图误认成当前歌手的图片。
        val images = if (artist.isBlank()) emptyList() else store.images(artist)
        val selected = if (artist.isBlank()) null else store.selected(artist)
        if (images.isEmpty()) {
            gallery.addView(ThemeUi.text(this, t("artist.image.empty"), 10f, palette, role = ThemeUi.ROLE_SUB)
                .apply { setPadding(ThemeUi.dp(this@showArtistImageSheet, 2f), 0, 0, 0) })
            return
        }
        images.forEach { path ->
            val tile = FrameLayout(this).apply {
                background = ThemeUi.bgDrawable(this@showArtistImageSheet,
                    if (path == selected) palette.accent else palette.surfaceAlt, 9f)
                setPadding(ThemeUi.dp(this@showArtistImageSheet, 2f), ThemeUi.dp(this@showArtistImageSheet, 2f),
                    ThemeUi.dp(this@showArtistImageSheet, 2f), ThemeUi.dp(this@showArtistImageSheet, 2f))
                addView(ImageView(this@showArtistImageSheet).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(decodeThumb(path, ThemeUi.dp(this@showArtistImageSheet, 84f)))
                }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener {
                    store.select(artist, path)
                    refreshGallery()
                    playerPage?.refresh()
                    status.text = t("artist.image.selected")
                }
                setOnLongClickListener {
                    store.remove(artist, path)
                    refreshGallery()
                    playerPage?.refresh()
                    status.text = t("artist.image.removed")
                    true
                }
            }
            gallery.addView(tile, LinearLayout.LayoutParams(
                ThemeUi.dp(this@showArtistImageSheet, 88f), ThemeUi.dp(this@showArtistImageSheet, 88f)
            ).apply { rightMargin = ThemeUi.dp(this@showArtistImageSheet, 6f) })
        }
    }

    fun showSearchResults(rows: List<ArtistImageCandidate>) {
        val previewsList = mutableListOf<Pair<ImageView, String>>()
        rows.filter { shown.add(it.source to it.imageUrl) }.forEach { row ->
            val index = grid.childCount
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(palette.surfaceAlt)
                layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showArtistImageSheet, 84f))
            }
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ThemeUi.bgDrawable(this@showArtistImageSheet, palette.surfaceAlt, 8f)
                setPadding(ThemeUi.dp(this@showArtistImageSheet, 3f), ThemeUi.dp(this@showArtistImageSheet, 3f),
                    ThemeUi.dp(this@showArtistImageSheet, 3f), ThemeUi.dp(this@showArtistImageSheet, 3f))
                addView(image)
                addView(TextView(this@showArtistImageSheet).apply {
                    text = "${row.artist}\n${sourceLabel(row.source)}"
                    textSize = 9f
                    setTextColor(palette.sub)
                    maxLines = 2
                    gravity = Gravity.CENTER
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, ThemeUi.dp(this@showArtistImageSheet, 2f), 0, 0)
                }, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showArtistImageSheet, 34f)))
                setOnClickListener {
                    // 歌曲本身没有歌手时，用检索框里手动输入的歌手名作为保存归属。
                    val target = artist.ifBlank { queryInput.text.toString().trim() }
                    if (target.isBlank()) {
                        status.text = t("artist.image.query_empty")
                        return@setOnClickListener
                    }
                    status.text = t("artist.image.downloading")
                    Thread {
                        val result = runCatching {
                            val bytes = CoverSearch.imageBytes(row.imageUrl)
                            require(BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null)
                            bytes
                        }
                        main.post {
                            if (isDestroyed || !dialog.isShowing) return@post
                            result.onSuccess { bytes ->
                                val path = store.add(target, bytes)
                                if (path != null) {
                                    store.select(target, path)
                                    if (artist.isBlank()) {
                                        // 把用户手动输入的歌手名绑定到当前单曲，后续按该歌手匹配图片。
                                        currentItem?.uri?.let { store.assignArtist(it, target) }
                                        playerPage?.refresh()
                                        toast(t("artist.image.saved"))
                                        dialog.dismiss()
                                    } else {
                                        refreshGallery()
                                        playerPage?.refresh()
                                        status.text = t("artist.image.saved")
                                        toast(t("artist.image.saved"))
                                    }
                                } else status.text = t("artist.image.failed")
                            }.onFailure { status.text = t("artist.image.failed") }
                        }
                    }.start()
                }
            }
            grid.addView(tile, GridLayout.LayoutParams(
                GridLayout.spec(index / 3), GridLayout.spec(index % 3, 1, 1f)
            ).apply {
                width = 0
                height = ThemeUi.dp(this@showArtistImageSheet, 126f)
                setMargins(ThemeUi.dp(this@showArtistImageSheet, 3f), ThemeUi.dp(this@showArtistImageSheet, 3f),
                    ThemeUi.dp(this@showArtistImageSheet, 3f), ThemeUi.dp(this@showArtistImageSheet, 3f))
            })
            previewsList += image to row.imageUrl
        }
        val generation = searchGeneration
        previewsList.forEach { (image, url) ->
                previewTasks += previews.submit {
                    if (isDestroyed || Thread.currentThread().isInterrupted) return@submit
                    val bitmap = runCatching {
                        val bytes = CoverSearch.imageBytes(url)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }.getOrNull()
                    if (bitmap != null) main.post {
                        if (dialog.isShowing && generation == searchGeneration && image.isAttachedToWindow) image.setImageBitmap(bitmap)
                    }
                }
        }
    }

    fun searchOnline() {
        val query = queryInput.text.toString().trim()
        if (query.isBlank()) {
            queryInput.error = t("artist.image.query_empty")
            return
        }
        queryInput.error = null
        val generation = ++searchGeneration
        searchThread?.interrupt()
        previewTasks.forEach { it.cancel(true) }
        previewTasks.clear()
        shown.clear()
        grid.removeAllViews()
        status.text = t("artist.image.searching")
        fun publish(rows: List<ArtistImageCandidate>, detail: String, complete: Boolean) {
            main.post {
                if (isDestroyed || !dialog.isShowing || generation != searchGeneration) return@post
                val summary = if (rows.isNotEmpty()) t("artist.image.found").format(rows.size)
                    else if (complete) t("artist.image.none") else t("artist.image.searching")
                status.text = "$summary\n${searchDetail(detail)}"
                showSearchResults(rows)
            }
        }
        searchThread = Thread {
            runCatching {
                ArtistImageSearch.search(query, { rows, detail -> publish(rows, detail, false) }) { message ->
                    if (android.util.Log.isLoggable("8DArtistImage", android.util.Log.INFO))
                        android.util.Log.i("8DArtistImage", message())
                }
            }.onSuccess { (rows, detail) -> publish(rows, detail, true) }.onFailure {
                main.post {
                    if (!isDestroyed && dialog.isShowing && generation == searchGeneration)
                        status.text = t("artist.image.failed")
                }
            }
        }.also { it.start() }
    }

    queryInput.setOnEditorActionListener { _, action, _ ->
        if (action == EditorInfo.IME_ACTION_SEARCH) { searchOnline(); true } else false
    }

    dialog = ThemeUi.showSheet(this, palette, t("artist.image.title"),
        artist.ifBlank { t("artist.image.query_hint") }) {
        addView(ThemeUi.text(this@showArtistImageSheet, t("artist.image.hint"), 10f, palette,
            role = ThemeUi.ROLE_SUB))
        addView(HorizontalScrollView(this@showArtistImageSheet).apply {
            isHorizontalScrollBarEnabled = false
            addView(gallery)
        }, LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showArtistImageSheet, 96f)).apply {
            topMargin = ThemeUi.dp(this@showArtistImageSheet, 4f)
        })
        addView(queryInput)
        val buttons = LinearLayout(this@showArtistImageSheet).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, ThemeUi.dp(this@showArtistImageSheet, 4f), 0, 0)
        }
        buttons.addView(ThemeUi.button(this@showArtistImageSheet, palette, t("artist.image.local"),
            ThemeUi.ROLE_CONTROL) { openArtistImage.launch("image/*") },
            LinearLayout.LayoutParams(0, ThemeUi.dp(this@showArtistImageSheet, 36f), 1f))
        buttons.addView(ThemeUi.button(this@showArtistImageSheet, palette, t("artist.image.online"),
            ThemeUi.ROLE_ACCENT) { searchOnline() },
            LinearLayout.LayoutParams(0, ThemeUi.dp(this@showArtistImageSheet, 36f), 1f).apply {
                leftMargin = ThemeUi.dp(this@showArtistImageSheet, 5f)
            })
        buttons.addView(ThemeUi.button(this@showArtistImageSheet, palette, t("artist.image.clear"),
            ThemeUi.ROLE_CONTROL) {
            store.clear(artist)
            refreshGallery()
            playerPage?.refresh()
            status.text = t("artist.image.removed")
        }, LinearLayout.LayoutParams(0, ThemeUi.dp(this@showArtistImageSheet, 36f), 1f).apply {
            leftMargin = ThemeUi.dp(this@showArtistImageSheet, 5f)
        })
        addView(buttons)
        status = ThemeUi.text(this@showArtistImageSheet,
            if (artist.isBlank() || store.images(artist).isEmpty()) t("artist.image.empty") else "", 10f, palette,
            role = ThemeUi.ROLE_SUB).apply {
            setPadding(0, ThemeUi.dp(this@showArtistImageSheet, 6f), 0, ThemeUi.dp(this@showArtistImageSheet, 2f))
        }
        addView(status)
        addView(results)
    }
    artistImageSheetRefresh = {
        refreshGallery()
        status.text = t("artist.image.saved")
    }
    dialog.setOnDismissListener {
        artistImageSheetRefresh = null
        ++searchGeneration
        searchThread?.interrupt()
        previewTasks.forEach { it.cancel(true) }
        previews.shutdownNow()
    }
    refreshGallery()
    dialog.show()
    if (artist.isNotBlank()) {
        searchOnline()
    } else {
        // 歌手未知时直接把焦点放到检索框，等待用户手动输入。
        queryInput.requestFocus()
        queryInput.post {
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(queryInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }
}

private fun decodeThumb(path: String, size: Int): Bitmap? = runCatching {
    val file = File(path)
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (bounds.outWidth / sample > size * 2 && bounds.outHeight / sample > size * 2) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()
