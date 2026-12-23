package j5i.spatial8d.feature.ui

import android.app.AlertDialog
import android.content.ContentValues
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.view.ContextThemeWrapper
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import j5i.jianpu.JianpuPluginJar
import j5i.jianpu.JianpuPluginRunner
import j5i.jianpu.JianpuPluginStore
import j5i.spatial8d.MainActivity
import j5i.spatial8d.audio.InferenceRuntime
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.MusicStore
import j5i.spatial8d.ui.StaffAutoRecognizer
import j5i.spatial8d.ui.StaffScoreStore
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.feature.update.downloadReleaseAsset
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun MainActivity.showJianpuSheet() {
    val panel = JianpuPanel(this)
    val dialog = ThemeUi.showSheet(this, palette, t("tools.jianpu"), cancelLabel = t("close"),
        fullHeight = true, scrollable = false) {
        addView(panel.view, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    panel.onOpenRuntime = { dialog.dismiss(); showInferenceRuntimeSheet() }
    dialog.setOnShowListener { dialog.window?.setLayout(-1, -1) }
    dialog.setOnDismissListener {
        panel.close()
        jianpuPanel = null
    }
    jianpuPanel = panel
    dialog.show()
}

/** Optional standalone jianpu plugin UI; the plugin itself lives in a signed JAR. */
internal class JianpuPanel(private val activity: MainActivity) {
    private val palette = activity.palette
    private val store = JianpuPluginStore(activity)
    private val container = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(-1, -1)
    }
    private val pluginStatus = ThemeUi.text(activity, "", 12f, palette, role = ThemeUi.ROLE_SUB)
    private val hint = ThemeUi.text(activity, activity.t("jianpu.hint"), 12f, palette, role = ThemeUi.ROLE_SUB)
    private val sourceStatus = ThemeUi.text(activity, "", 13f, palette, bold = true)
    private val status = ThemeUi.text(activity, "", 13f, palette, role = ThemeUi.ROLE_SUB)
    private val resultMeta = ThemeUi.text(activity, "", 13f, palette, bold = true)
    private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(palette.accent)
        progressBackgroundTintList = ColorStateList.valueOf(palette.control)
        layoutParams = LinearLayout.LayoutParams(-1, ThemeUi.dp(activity, 8f)).apply {
            topMargin = ThemeUi.space(activity, 4f)
            bottomMargin = ThemeUi.space(activity, 4f)
        }
        visibility = View.GONE
    }
    private val importButton = ThemeUi.button(activity, palette, activity.t("jianpu.import")) {
        activity.openJianpuPlugin.launch(arrayOf("*/*"))
    }
    private val downloadButton = ThemeUi.button(activity, palette, activity.t("jianpu.download")) {
        onReleaseDownload()
    }
    private val removeButton = ThemeUi.button(activity, palette, activity.t("jianpu.remove")) { confirmRemove() }
    private val generateButton = ThemeUi.button(activity, palette, activity.t("jianpu.pick"), ThemeUi.ROLE_ACCENT_FILL) {
        onGenerate()
    }
    private val runtimeButton = ThemeUi.button(activity, palette, activity.t("jianpu.open_runtime")) {
        onOpenRuntime?.invoke()
    }
    private val saveButton = ThemeUi.button(activity, palette, activity.t("jianpu.save")) { saveAll() }
    private val web: WebView = WebView(
        ContextThemeWrapper(activity, if (activity.dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light)
    ).apply {
        setBackgroundColor(0xFFFFFFFF.toInt())
        settings.javaScriptEnabled = false
        settings.domStorageEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        webViewClient = object : WebViewClient() {}
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = ThemeUi.space(activity, 6f)
        }
        visibility = View.GONE
    }
    private var currentResult: JSONObject? = null
    private var busy = false
    private var closed = false
    private var hasPlugin = false
    private var sourceName = ""
    private var outputDirectory: File? = null
    var onOpenRuntime: (() -> Unit)? = null

    private val sourcePoller = object : Runnable {
        override fun run() {
            if (closed) return
            refreshSource()
            activity.main.postDelayed(this, 500)
        }
    }

    val view: View get() = container

    init {
        container.addView(pluginStatus)
        container.addView(ThemeUi.row(activity).apply {
            addView(importButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 6f) })
            addView(downloadButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 6f) })
            addView(removeButton, LinearLayout.LayoutParams(0, -2, 1f))
        })
        container.addView(hint)
        container.addView(runtimeButton, LinearLayout.LayoutParams(-1, -2))
        container.addView(sourceStatus)
        container.addView(generateButton, LinearLayout.LayoutParams(-1, -2))
        container.addView(progress)
        container.addView(status)
        container.addView(resultMeta)
        container.addView(saveButton, LinearLayout.LayoutParams(-1, -2))
        container.addView(web)
        refresh()
        refreshSource()
        activity.main.postDelayed(sourcePoller, 500)
    }

    fun refresh() {
        if (closed) return
        val loaded = runCatching { store.current() }
        val entry = loaded.getOrNull()
        if (loaded.isFailure) {
            pluginStatus.text = "${activity.t("jianpu.read_failed")}: ${activity.errorDetail(loaded.exceptionOrNull()!!)}"
            showInstalled(false)
            return
        }
        if (entry == null) {
            pluginStatus.text = activity.t("jianpu.not_installed")
            showInstalled(false)
            return
        }
        pluginStatus.text = activity.t("jianpu.installed").format(entry.descriptor.name, entry.descriptor.versionName)
        showInstalled(true)
        val runtime = InferenceRuntime.installed(activity)
        runtimeButton.visibility = if (runtime) View.GONE else View.VISIBLE
        if (!runtime && !busy) status.text = activity.t("jianpu.need_runtime")
        else if (!busy && status.text == activity.t("jianpu.need_runtime")) status.text = ""
        refreshSource()
    }

    private fun showInstalled(installed: Boolean) {
        hasPlugin = installed
        removeButton.visibility = if (installed) View.VISIBLE else View.GONE
        downloadButton.visibility = View.VISIBLE
        importButton.visibility = View.VISIBLE
        hint.visibility = if (installed) View.VISIBLE else View.GONE
        sourceStatus.visibility = if (installed) View.VISIBLE else View.GONE
        generateButton.visibility = if (installed) View.VISIBLE else View.GONE
        runtimeButton.visibility = View.GONE
        if (!installed) {
            web.visibility = View.GONE
            saveButton.visibility = View.GONE
            resultMeta.text = ""
            progress.visibility = View.GONE
        }
        refreshSource()
    }

    private fun currentSource(): MusicItem? {
        if (activity.isLive) return null
        val playing = activity.service?.currentTrack?.takeUnless {
            it.uri.startsWith("online://") || it.uri.startsWith("http")
        }
        return playing ?: activity.currentItem?.takeUnless {
            it.uri.startsWith("online://") || it.uri.startsWith("http")
        }
    }

    private fun refreshSource() {
        if (closed) return
        val item = currentSource()
        val name = item?.name.orEmpty()
        if (name != sourceName) {
            sourceName = name
            sourceStatus.text = if (item == null) activity.t("jianpu.no_source")
            else activity.t("jianpu.source").format(name)
        }
        if (!busy) {
            generateButton.isEnabled = hasPlugin && item != null && InferenceRuntime.installed(activity)
        }
    }

    fun onPluginPicked(uri: Uri) {
        if (closed || busy) return
        status.text = activity.t("jianpu.importing")
        Thread {
            val result = runCatching {
                val temporary = File.createTempFile("jianpu-pick-", ".jar", activity.cacheDir)
                try {
                    val input = activity.contentResolver.openInputStream(uri) ?: error("无法读取插件文件")
                    input.use { source ->
                        temporary.outputStream().use { target ->
                            val buffer = ByteArray(65536)
                            var total = 0
                            while (true) {
                                val count = source.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= JianpuPluginJar.MAX_BYTES) { "插件文件过大" }
                                target.write(buffer, 0, count)
                            }
                        }
                    }
                    temporary to JianpuPluginJar.inspect(temporary)
                } catch (error: Exception) {
                    temporary.delete()
                    throw error
                }
            }
            activity.main.post {
                if (closed) {
                    result.getOrNull()?.first?.delete()
                    return@post
                }
                result.onFailure {
                    status.text = "${activity.t("jianpu.import_failed")}: ${activity.errorDetail(it)}"
                }.onSuccess { (temporary, descriptor) ->
                    offerPlugin(temporary, descriptor)
                    return@onSuccess
                    status.text = ""
                    val message = activity.t("jianpu.import.message").format(
                        descriptor.name, descriptor.versionName, descriptor.entryClass,
                        descriptor.modelSha256, descriptor.signerSha256, descriptor.fileSha256,
                    )
                    AlertDialog.Builder(activity)
                        .setTitle(activity.t("jianpu.import.confirm"))
                        .setMessage(message)
                        .setNegativeButton(activity.t("cancel")) { _, _ -> temporary.delete() }
                        .setOnCancelListener { temporary.delete() }
                        .setPositiveButton(activity.t("jianpu.import.confirm")) { _, _ ->
                            Thread {
                                val installed = runCatching { store.install(temporary, descriptor) }
                                temporary.delete()
                                activity.main.post {
                                    if (closed) return@post
                                    installed.onSuccess {
                                        activity.toast(activity.t("jianpu.imported"))
                                        refresh()
                                    }.onFailure {
                                        status.text = "${activity.t("jianpu.import_failed")}: ${activity.errorDetail(it)}"
                                    }
                                }
                            }.start()
                        }.show()
                }
            }
        }.start()
    }

    private fun onReleaseDownload() {
        if (closed || busy) return
        busy = true
        status.text = activity.t("jianpu.downloading")
        Thread {
            val result = runCatching {
                val temporary = downloadReleaseAsset(activity, "jianpu-plugin-1.3.0.jar",
                    JianpuPluginJar.MAX_BYTES.toLong(), { !closed }, { value ->
                        activity.main.post { if (!closed) status.text = activity.t("jianpu.downloading") + " " + value + "%" }
                    })
                try {
                    temporary to JianpuPluginJar.inspect(temporary)
                } catch (error: Exception) {
                    temporary.delete()
                    throw error
                }
            }
            activity.main.post {
                busy = false
                if (closed) {
                    result.getOrNull()?.first?.delete()
                    return@post
                }
                result.onFailure { status.text = activity.t("jianpu.import_failed") + ": " + activity.errorDetail(it) }
                    .onSuccess { (temporary, descriptor) -> offerPlugin(temporary, descriptor) }
            }
        }.start()
    }

    private fun offerPlugin(temporary: File, descriptor: JianpuPluginJar.Descriptor) {
        if (closed) { temporary.delete(); return }
        status.text = ""
        val message = activity.t("jianpu.import.message").format(
            descriptor.name, descriptor.versionName, descriptor.entryClass,
            descriptor.modelSha256, descriptor.signerSha256, descriptor.fileSha256,
        )
        AlertDialog.Builder(activity)
            .setTitle(activity.t("jianpu.import.confirm"))
            .setMessage(message)
            .setNegativeButton(activity.t("cancel")) { _, _ -> temporary.delete() }
            .setOnCancelListener { temporary.delete() }
            .setPositiveButton(activity.t("jianpu.import.confirm")) { _, _ ->
                Thread {
                    val installed = runCatching { store.install(temporary, descriptor) }
                    temporary.delete()
                    activity.main.post {
                        if (closed) return@post
                        installed.onSuccess {
                            activity.toast(activity.t("jianpu.imported"))
                            refresh()
                        }.onFailure {
                            status.text = activity.t("jianpu.import_failed") + ": " + activity.errorDetail(it)
                        }
                    }
                }.start()
            }.show()
    }

    private fun onGenerate() {
        if (closed || busy) return
        val entry = runCatching { store.current() }.getOrNull()
        if (entry == null) {
            status.text = activity.t("jianpu.not_installed")
            return
        }
        if (!InferenceRuntime.installed(activity)) {
            status.text = activity.t("jianpu.need_runtime")
            return
        }
        val item = currentSource()
        if (item == null) {
            status.text = activity.t("jianpu.no_source")
            return
        }
        busy = true
        progress.progress = 0
        progress.visibility = View.VISIBLE
        status.text = activity.t("jianpu.working").format(0)
        web.visibility = View.GONE
        saveButton.visibility = View.GONE
        resultMeta.text = ""
        generateButton.isEnabled = false
        val trackKey = item.uri
        outputDirectory?.let { runCatching { it.deleteRecursively() } }
        currentResult = null
        val directory = File(activity.cacheDir, "jianpu/${System.currentTimeMillis()}").apply { mkdirs() }
        outputDirectory = directory
        val lyricLines = activity.currentLyrics?.takeIf { activity.currentItem?.uri == trackKey }?.lines.orEmpty()
            .filter { it.text.isNotBlank() && it.timeMs >= 0L }
        val lyricsJson = JSONArray().apply {
            for (line in lyricLines) put(JSONObject().put("t", line.timeMs).put("s", line.text))
        }.toString()
        Thread {
            val result = runCatching {
                val readable = MusicStore(activity).readableUri(item)
                val onProgress: (Int) -> Unit = { value ->
                    activity.main.post {
                        if (!closed) {
                            progress.progress = value.coerceIn(0, 100)
                            status.text = activity.t("jianpu.working").format(value.coerceIn(0, 100))
                        }
                    }
                }
                JianpuPluginRunner.analyzeWithLyrics(activity, entry, readable, directory, 0, lyricsJson, onProgress)
                    ?: JianpuPluginRunner.analyze(activity, entry, readable, directory, 0, onProgress)
            }
            activity.main.post {
                if (closed) {
                    runCatching { directory.deleteRecursively() }
                    return@post
                }
                result.onSuccess { showResult(it, trackKey) }.onFailure { error ->
                    busy = false
                    progress.visibility = View.GONE
                    runCatching { directory.deleteRecursively() }
                    if (outputDirectory === directory) outputDirectory = null
                    refreshSource()
                    status.text = "${activity.t("jianpu.failed")}: ${activity.errorDetail(error)}"
                }
            }
        }.start()
    }

    private fun showResult(raw: String, trackKey: String) {
        val result = runCatching { JSONObject(raw) }.getOrElse { error ->
            busy = false
            progress.visibility = View.GONE
            refreshSource()
            status.text = "${activity.t("jianpu.failed")}: ${activity.errorDetail(error)}"
            return
        }
        val svgFile = File(result.getString("svgPath"))
        val svg = runCatching { svgFile.readText(Charsets.UTF_8) }.getOrElse { error ->
            busy = false
            progress.visibility = View.GONE
            refreshSource()
            status.text = "${activity.t("jianpu.failed")}: ${activity.errorDetail(error)}"
            return
        }
        currentResult = result
        runCatching {
            StaffScoreStore.put(trackKey, File(result.getString("musicXmlPath")).readText(Charsets.UTF_8))
        }.onFailure {
            android.util.Log.w("8DJianpu", "staff score parse failed", it)
        }
        val noteCount = result.optInt("noteCount", 0)
        android.util.Log.i("8DJianpu", "result notes=$noteCount lyricChars=${result.optInt("lyricChars", 0)}")
        resultMeta.text = activity.t("jianpu.result").format(
            result.optString("title"), result.optString("key"), result.optInt("bpm"), noteCount,
        )
        val html = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1.0">""" +
            """<style>html,body{margin:0;padding:0;background:#ffffff;}svg{display:block;width:100%;height:auto;}</style></head><body>$svg</body></html>"""
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        web.visibility = View.VISIBLE
        saveButton.visibility = if (noteCount > 0) View.VISIBLE else View.GONE
        saveButton.isEnabled = noteCount > 0
        progress.visibility = View.GONE
        busy = false
        refreshSource()
        status.text = if (noteCount > 0) activity.t("jianpu.done") else activity.t("jianpu.empty")
    }

    private fun saveAll() {
        if (closed || busy) return
        val result = currentResult ?: return
        saveButton.isEnabled = false
        status.text = activity.t("jianpu.saving")
        Thread {
            val saved = runCatching {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val base = sanitizeName(result.optString("title", "简谱"))
                val files = listOf(
                    Triple(result.getString("midiPath"), "${base}_${stamp}.mid", "audio/midi"),
                    Triple(result.getString("rawMidiPath"), "${base}_${stamp}_raw.mid", "audio/midi"),
                    Triple(result.getString("musicXmlPath"), "${base}_${stamp}.musicxml", "application/vnd.recordare.musicxml+xml"),
                    Triple(result.getString("svgPath"), "${base}_${stamp}.svg", "image/svg+xml"),
                )
                files.map { (path, name, mime) -> publish(File(path), name, mime) }
            }
            activity.main.post {
                if (closed) return@post
                saved.onSuccess { locations ->
                    status.text = activity.t("jianpu.saved").format(locations.joinToString("\n"))
                    activity.toast(activity.t("jianpu.saved").format(locations.first()))
                }.onFailure {
                    status.text = "${activity.t("jianpu.save_failed")}: ${activity.errorDetail(it)}"
                }
                saveButton.isEnabled = true
            }
        }.start()
    }

    private fun publish(cache: File, name: String, mime: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = activity.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/8d/jianpu/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建导出文件")
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    cache.inputStream().use { input -> input.copyTo(output) }
                } ?: error("无法写入导出文件")
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                return "Download/8d/jianpu/$name"
            } catch (error: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
        }
        val directory = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: activity.filesDir, "8d/jianpu")
            .apply { mkdirs() }
        val target = File(directory, name)
        cache.copyTo(target, overwrite = true)
        return target.absolutePath
    }

    private fun confirmRemove() {
        AlertDialog.Builder(activity)
            .setMessage(activity.t("jianpu.remove.confirm"))
            .setNegativeButton(activity.t("cancel"), null)
            .setPositiveButton(activity.t("delete")) { _, _ ->
                runCatching { store.remove() }.onSuccess {
                    currentResult = null
                    web.loadUrl("about:blank")
                    web.visibility = View.GONE
                    saveButton.visibility = View.GONE
                    resultMeta.text = ""
                    activity.toast(activity.t("jianpu.removed"))
                    refresh()
                }.onFailure {
                    status.text = "${activity.t("jianpu.remove_failed")}: ${activity.errorDetail(it)}"
                }
            }.show()
    }

    private fun sanitizeName(value: String): String {
        val cleaned = value.replace(Regex("""[\\/:*?"<>|\s]+"""), "_").trim('_').take(40)
        return cleaned.ifBlank { "jianpu" }
    }

    fun close() {
        closed = true
        activity.main.removeCallbacks(sourcePoller)
        web.stopLoading()
        web.destroy()
        outputDirectory?.let { runCatching { it.deleteRecursively() } }
        outputDirectory = null
    }
}

/** 五线谱可视化停留约 0.7 秒后自动识别当前歌曲；先出播放附近片段，再补全全曲。 */
internal fun MainActivity.maybeAutoRecognizeStaff(positionMs: Long) {
    if (!isViewReady(this::visualizerView)) return
    val item = currentItem
    val key = item?.uri
    if (item == null || key == null || isLive || key.startsWith("online://") || key.startsWith("http") ||
        !visualizerView.staffVisibleOnScreen() ||
        (isPlayerPageVisible() && !visualizerInPlayer() && popupVisualizer !== visualizerView)) {
        staffAutoKey = null
        staffAutoSince = 0L
        StaffAutoRecognizer.onStaffHidden()
        return
    }
    val now = SystemClock.uptimeMillis()
    if (staffAutoKey != key) {
        staffAutoKey = key
        staffAutoSince = now
        return
    }
    if (now - staffAutoSince < 700L) return
    StaffAutoRecognizer.ensure(this, item, positionMs, visualizerView::refreshStaff)
}
