package j5i.spatial8d.feature.playback
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.TextView
import com.j5i.spatial8d.MicWavRecorder
import j5i.spatial8d.ui.VideoExport
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.GifExport
import j5i.spatial8d.audio.exportDualLocal
import java.io.File
import java.io.OutputStream

private fun MainActivity.exportCurrentAudio(stream: OutputStream, mp3: Boolean = false, mp3Path: String? = null,
    mp3Metadata: ((String) -> Unit)? = null, onProgress: (Int) -> Unit, onDone: (Boolean, String) -> Unit,
    traceId: String = java.util.UUID.randomUUID().toString().take(8)) {
    val sourceStarted = SystemClock.elapsedRealtime()
    val playback = service ?: run {
        android.util.Log.e("8DExport", "task=$traceId event=source.failed reason=no_playback")
        stream.close(); onDone(false, t("audio.export.no_audio")); return
    }
    val tracks = playback.dualTracks
    if (tracks != null) {
        android.util.Log.i("8DExport", "task=$traceId event=source.start kind=dual")
        exportDualLocal(applicationContext, tracks, stream, mp3, mp3Path,
            playback.player.snapshotDualSwap(), mp3Metadata, onProgress, onDone, traceId)
    }
    else {
        val item = currentItem
        val uri = item?.uri?.let(Uri::parse)
        val localSource = uri?.scheme in setOf("content", "file")
        val onlineSource = item != null && (j5i.spatial8d.provider.ProviderTrackRef.isOnline(item) ||
            uri?.scheme in setOf("http", "https")) &&
            !item.uri.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        val canDecodeIndependently = (localSource || onlineSource) && !playback.player.hasCompleteExportPcm
        if (!canDecodeIndependently || item == null) {
            android.util.Log.i("8DExport", "task=$traceId event=source.start kind=playback_pcm " +
                "decodeDone=${playback.player.isDecodeDone} elapsedMs=${SystemClock.elapsedRealtime() - sourceStarted}")
            playback.player.export(stream, mp3 = mp3, mp3Path = mp3Path, mp3Metadata = mp3Metadata,
                onProgress = onProgress, onDone = onDone, traceId = traceId)
        } else Thread {
            val sourceKind = if (localSource) "local" else "online"
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                android.util.Log.i("8DExport", "task=$traceId event=source.start kind=$sourceKind independent=true")
                val sourceUri = if (localSource) musicStore.readableUri(item) else {
                    val cacheStarted = SystemClock.elapsedRealtime()
                    val existing = j5i.spatial8d.provider.ProviderAudioCache.cached(applicationContext, item)
                    val cached = existing ?: j5i.spatial8d.provider.ProviderAudioCache.cache(applicationContext, item, false)
                    android.util.Log.i("8DExport", "task=$traceId event=source.cache result=${if (existing == null) "fetched" else "hit"} " +
                        "elapsedMs=${SystemClock.elapsedRealtime() - cacheStarted} bytes=${cached.size}")
                    Uri.parse(cached.uri)
                }
                var nextProgressLog = 10
                val decodeStarted = SystemClock.elapsedRealtime()
                android.util.Log.i("8DExport", "task=$traceId event=decode.start kind=$sourceKind")
                val source = j5i.spatial8d.audio.AudioDecoder(applicationContext).decode(sourceUri, onProgress = { percent ->
                    if (percent >= nextProgressLog) {
                        android.util.Log.i("8DExport", "task=$traceId event=decode.progress percent=$percent " +
                            "elapsedMs=${SystemClock.elapsedRealtime() - decodeStarted}")
                        nextProgressLog = (percent / 10 + 1) * 10
                    }
                    onProgress(percent * 40 / 100)
                }, maxPcmBytes = Int.MAX_VALUE.toLong())
                android.util.Log.i("8DExport", "task=$traceId event=decode.done elapsedMs=${SystemClock.elapsedRealtime() - decodeStarted} " +
                    "frames=${source.frames} sampleRate=${source.sampleRate} channels=${source.channels}")
                if (currentItem?.uri != item.uri) {
                    source.close()
                    stream.close()
                    main.post { onDone(false, t("audio.export.changed")) }
                } else playback.player.export(stream, mp3 = mp3, mp3Path = mp3Path, mp3Metadata = mp3Metadata,
                    onProgress = onProgress, onDone = onDone, sourceOverride = source, traceId = traceId)
            } catch (exception: Exception) {
                runCatching { stream.close() }
                android.util.Log.e("8DExport", "task=$traceId event=source.failed kind=$sourceKind " +
                    "elapsedMs=${SystemClock.elapsedRealtime() - sourceStarted} error=${exception.javaClass.simpleName}")
                main.post { onDone(false, "${t("export.failed")}: ${errorDetail(exception)}") }
            }
        }.start()
    }
}

internal fun MainActivity.updateExportProgress(message: String) {
    playbackStatus = message
    exportProgressText?.text = message
}

internal fun MainActivity.showExportProgress() {
    if (exportProgressDialog?.isShowing == true) return
    val dialog = ThemeUi.showSheet(this, palette, t("export.progress.title"), subtitle = t("export.progress.hint")) {
        addView(ThemeUi.text(this@showExportProgress, playbackStatus, 15f, palette).also { exportProgressText = it })
    }
    exportProgressDialog = dialog
    dialog.setOnDismissListener { exportProgressText = null; exportProgressDialog = null }
    dialog.show()
}

internal fun MainActivity.showExportResult(success: Boolean, message: String) {
    ThemeUi.showSheet(this, palette, t(if (success) "export.complete" else "export.failed"),
        subtitle = message, cancelLabel = t("close")) {}.show()
}

internal fun MainActivity.exportMp4(uri: Uri?, landscape: Boolean, resolution: Int, startSeconds: Double, durationSeconds: Double, gif: Boolean = false, preview: Boolean = false, smoothGifLoop: Boolean = false, previewTailSeconds: Int = 0, onComplete: () -> Unit = {}) {
    if (exporting) { showExportProgress(); return }
    val player = service?.player ?: run { showExportResult(false, t("export.load_first")); return }
    val traceId = java.util.UUID.randomUUID().toString().take(8)
    val taskStarted = SystemClock.elapsedRealtime()
    android.util.Log.i("8DExport", "task=$traceId event=begin format=${if (gif) "gif" else "video"}")
    val state = visualizerView.exportState().let { state ->
        val tracks = service?.dualTracks
        if (player.isDual) state.copy(dualLyrics = dualLyricsSnapshot(), dualSwap = player.snapshotDualSwap(),
            dualDurations = (player.dualLeftDuration.takeIf { it > 0 } ?: (tracks?.first?.duration ?: 0L) / 1000.0) to
                (player.dualOtherDuration.takeIf { it > 0 } ?: (tracks?.second?.duration ?: 0L) / 1000.0)) else state
    }
    val lyrics = currentLyrics
    val speed = if (player.isDual) 1.0 else player.transform.speed
    val reversed = !player.isDual && player.reverse
    val wav = File.createTempFile("8d-export-", ".wav", cacheDir)
    val video = File.createTempFile("8d-export-", if (gif) ".gif" else ".mp4", cacheDir)
    exporting = true
    exportStartedAt = SystemClock.elapsedRealtime()
    var phase = t("export.preparing")
    fun displayProgress() {
        val elapsed = (SystemClock.elapsedRealtime() - exportStartedAt) / 1000
        updateExportProgress(t("export.elapsed").format(phase, elapsed))
    }
    val heartbeat = object : Runnable {
        override fun run() {
            if (!exporting) return
            displayProgress()
            main.postDelayed(this, 1000)
        }
    }
    showExportProgress()
    displayProgress()
    main.postDelayed(heartbeat, 1000)
    exportCurrentAudio(wav.outputStream(), traceId = traceId, onProgress = { value -> main.post {
        if (exporting) {
            phase = t(if (value < 60) "export.preprocess" else "export.render")
            displayProgress()
        }
    } }, onDone = { ok, message ->
        if (!ok) {
            wav.delete(); video.delete(); if (uri != null) discardPending(uri)
            exportProgressDialog?.dismiss()
            exporting = false; main.removeCallbacks(heartbeat); playbackStatus = message; refreshPlayback(); showExportResult(false, message)
        } else Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            var error: String? = null
            try {
                var previousProgress = -1
                val report: (Int) -> Unit = { value ->
                    if (value != previousProgress) {
                        previousProgress = value
                        main.post {
                            if (exporting) {
                                phase = t("export.encoding").format(if (gif) "GIF" else t("video.title"), value)
                                displayProgress()
                            }
                        }
                    }
                }
                    val renderStarted = SystemClock.elapsedRealtime()
                    android.util.Log.i("8DExport", "task=$traceId event=video_render.start format=${if (gif) "gif" else "mp4"}")
                    if (gif) GifExport.render(applicationContext, wav, video, state, lyrics, landscape, startSeconds,
                    if (durationSeconds == 0.0) 5.0 else durationSeconds, speed, reversed, smoothGifLoop, report)
                else VideoExport.render(applicationContext, wav, video,
                    if (preview && previewTailSeconds == 0) state.copy(creative = state.creative.copy(outroText = "")) else state,
                    lyrics, landscape, resolution, speed, reversed, startSeconds, durationSeconds, previewTailSeconds, report)
                    android.util.Log.i("8DExport", "task=$traceId event=video_render.done elapsedMs=${SystemClock.elapsedRealtime() - renderStarted} bytes=${video.length()}")
                if (!preview) {
                    main.post { if (exporting) { phase = t("export.saving"); displayProgress() } }
                    val stream = contentResolver.openOutputStream(uri ?: error(t("export.no_destination"))) ?: error(t("mv.export.create_failed"))
                    stream.use { output -> video.inputStream().use { it.copyTo(output) } }
                      android.util.Log.i("8DExport", "task=$traceId event=video_save.done bytes=${video.length()}")
                }
            } catch (exception: Exception) {
                android.util.Log.e("8DExport", "video export failed", exception)
                error = errorDetail(exception).ifBlank { t("export.unknown_error") }
            } finally { wav.delete(); if (!preview || error != null) video.delete() }
            main.post {
                var saved = false
                try {
                    if (error == null) { onComplete(); saved = true } else if (uri != null) discardPending(uri)
                    playbackStatus = if (error == null) if (preview) t("export.preview.ready") else t("export.complete.format").format(if (gif) "GIF" else "MP4") else "${t("export.failed")}: $error"
                } catch (exception: Exception) {
                    if (uri != null) discardPending(uri); video.delete(); playbackStatus = "${t("export.save_failed").format("MP4")}: ${errorDetail(exception)}"
                }
                exporting = false; main.removeCallbacks(heartbeat); exportProgressDialog?.dismiss(); refreshPlayback()
                android.util.Log.i("8DExport", "task=$traceId event=${if (saved) "complete" else "failed"} totalMs=${SystemClock.elapsedRealtime() - taskStarted}")
                if (saved) {
                    if (preview) showVideoPreview(video)
                    else if (uri != null) showExportedVideoActions(uri, if (gif) "image/gif" else "video/mp4")
                } else showExportResult(false, playbackStatus)
            }
        }.start()
    })
}

internal fun MainActivity.showVideoPreview(file: File) {
    lateinit var player: android.widget.VideoView
    val dialog = ThemeUi.showSheet(this, palette, t("export.preview.title")) {
        player = android.widget.VideoView(this@showVideoPreview)
        addView(android.widget.FrameLayout(this@showVideoPreview).apply {
            addView(player, android.widget.FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER))
        }, android.widget.LinearLayout.LayoutParams(-1, ThemeUi.dp(this@showVideoPreview, 300f)))
    }
    dialog.setOnDismissListener { player.stopPlayback(); file.delete() }
    player.setVideoPath(file.absolutePath)
    player.setOnPreparedListener { media ->
        val frame = player.parent as android.widget.FrameLayout
        frame.post {
            if (media.videoWidth > 0 && media.videoHeight > 0 && frame.width > 0 && frame.height > 0) {
                val scale = minOf(frame.width.toFloat() / media.videoWidth, frame.height.toFloat() / media.videoHeight)
                player.layoutParams = android.widget.FrameLayout.LayoutParams(
                    (media.videoWidth * scale).toInt(), (media.videoHeight * scale).toInt(), android.view.Gravity.CENTER)
            }
        }
        media.isLooping = true; player.start()
    }
    player.setOnErrorListener { _, _, _ -> toast(t("export.preview.failed")); dialog.dismiss(); true }
    dialog.show()
}

internal fun MainActivity.exportPublicVideo(name: String, landscape: Boolean, resolution: Int, startSeconds: Double, durationSeconds: Double, gif: Boolean = false, smoothGifLoop: Boolean = false) {
    if (exporting) { showExportProgress(); return }
    if (android.os.Build.VERSION.SDK_INT < 29) {
        exportVideoLandscape = landscape; exportVideoResolution = resolution
        exportVideoStart = startSeconds; exportVideoDuration = durationSeconds
        exportVideoSmoothGifLoop = smoothGifLoop
        if (gif) saveGif.launch("$name.gif") else saveMp4.launch("$name.mp4")
        return
    }
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, "$name.${if (gif) "gif" else "mp4"}")
        put(MediaStore.Video.Media.MIME_TYPE, if (gif) "image/gif" else "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, if (gif) "Pictures/8D" else "Movies/8D")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val collection = if (gif) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val uri = contentResolver.insert(collection, values) ?: run {
        showExportResult(false, t("mv.export.create_failed"))
        return
    }
        exportMp4(uri, landscape, resolution, startSeconds, durationSeconds, gif, smoothGifLoop = smoothGifLoop) {
        values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
    }
}

internal fun MainActivity.showExportedVideoActions(uri: Uri, mime: String) {
    ThemeUi.showSheet(this, palette, t("export.complete")) {
        addView(ThemeUi.button(this@showExportedVideoActions, palette, t("export.preview"), ThemeUi.ROLE_SURFACE) {
            runCatching {
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure { toast(t("export.no_player")) }
        })
        addView(ThemeUi.button(this@showExportedVideoActions, palette, t("export.share"), ThemeUi.ROLE_ACCENT_FILL) {
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime)
                .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = android.content.ClipData.newRawUri("export", uri)
            runCatching { startActivity(android.content.Intent.createChooser(intent, t("export.share.title"))) }
                .onFailure { toast(t("export.no_share")) }
        })
    }.show()
}

internal fun MainActivity.exportWav(uri: Uri, onComplete: () -> Unit = {}) {
        if (exporting) { showExportProgress(); return }
        val player = service?.player ?: run { showExportResult(false, t("export.load_first")); return }
        exporting = true
        exportStartedAt = SystemClock.elapsedRealtime()
        var phase = t("export.format.progress").format("WAV")
        fun displayProgress() {
            val elapsed = (SystemClock.elapsedRealtime() - exportStartedAt) / 1000
            updateExportProgress(t("export.elapsed").format(phase, elapsed))
        }
        val heartbeat = object : Runnable {
            override fun run() {
                if (!exporting) return
                displayProgress()
                main.postDelayed(this, 1000)
            }
        }
        val stream = contentResolver.openOutputStream(uri) ?: run {
            exporting = false
            showExportResult(false, t("mv.export.create_failed"))
            return
        }
        showExportProgress()
        displayProgress()
        main.postDelayed(heartbeat, 1000)
        var published = false
        val traceId = java.util.UUID.randomUUID().toString().take(8)
        android.util.Log.i("8DExport", "task=$traceId event=begin format=wav")
        exportCurrentAudio(stream, mp3 = false, traceId = traceId,
            onProgress = { percent -> main.post { phase = t("export.percent").format(percent); displayProgress() } },
            onDone = { ok, message ->
                var success = ok
                var result = message
                if (success) try { onComplete(); published = true } catch (exception: Exception) {
                    success = false
                    result = "${t("export.save_failed").format("WAV")}: ${errorDetail(exception)}"
                }
                if (!published) discardPending(uri)
                exporting = false; main.removeCallbacks(heartbeat); exportProgressDialog?.dismiss()
                android.util.Log.i("8DExport", "task=$traceId event=${if (success) "complete" else "failed"} totalMs=${SystemClock.elapsedRealtime() - exportStartedAt}")
                playbackStatus = result; refreshPlayback(); showExportResult(success, result)
            })
    }

internal fun MainActivity.exportMp3(uri: Uri, onComplete: () -> Unit = {}) {
        if (exporting) { showExportProgress(); return }
        val player = service?.player ?: run { showExportResult(false, t("export.load_first")); return }
        exporting = true
        exportStartedAt = SystemClock.elapsedRealtime()
        var phase = t("export.format.progress").format("MP3")
        fun displayProgress() {
            val elapsed = (SystemClock.elapsedRealtime() - exportStartedAt) / 1000
            updateExportProgress(t("export.elapsed").format(phase, elapsed))
        }
        val heartbeat = object : Runnable {
            override fun run() {
                if (!exporting) return
                displayProgress()
                main.postDelayed(this, 1000)
            }
        }
        val mp3 = java.io.File(cacheDir, "8d-export.mp3")
        val stream = contentResolver.openOutputStream(uri) ?: run {
            exporting = false
            showExportResult(false, t("mv.export.create_failed"))
            return
        }
        showExportProgress()
        displayProgress()
        main.postDelayed(heartbeat, 1000)
        val metadataItem = currentItem
        val metadataLyrics = currentLyrics
        val traceId = java.util.UUID.randomUUID().toString().take(8)
        android.util.Log.i("8DExport", "task=$traceId event=begin format=mp3")
        exportCurrentAudio(stream, mp3 = true, mp3Path = mp3.absolutePath, traceId = traceId, mp3Metadata = { path ->
            metadataItem?.let { item ->
                val text = metadataLyrics?.let { result ->
                    if (result.lines.isNotEmpty()) result.lines.joinToString("\n") { line ->
                        "[%02d:%02d.%03d]%s".format(java.util.Locale.US, line.timeMs / 60000,
                            line.timeMs / 1000 % 60, line.timeMs % 1000, line.text)
                    } else result.plainLyrics
                }.orEmpty()
                musicStore.writeMp3Metadata(path, item.name, item.artist, item.album, coverBytesForExport(item), text)
            }
        },
            onProgress = { percent -> main.post { phase = t("export.percent").format(percent); displayProgress() } },
            onDone = { ok, message ->
                mp3.delete()
                var success = ok
                var result = message
                if (ok) {
                    try {
                        onComplete()
                    } catch (e: Exception) {
                        success = false
                        result = "${t("export.save_failed").format("MP3")}: ${errorDetail(e)}"
                        discardPending(uri)
                    }
                } else discardPending(uri)
                exporting = false
                metadataItem?.takeIf { ok && it.artist.isNotBlank() }?.let { item ->
                    runCatching {
                        contentResolver.update(uri, ContentValues().apply {
                            put(MediaStore.Audio.Media.ARTIST, j5i.spatial8d.ui.AppLanguage.artist(this@exportMp3, item.artist))
                            put(MediaStore.Audio.Media.ALBUM, j5i.spatial8d.ui.AppLanguage.album(this@exportMp3, item.album))
                        }, null, null)
                    }
                }
                main.removeCallbacks(heartbeat); exportProgressDialog?.dismiss()
                android.util.Log.i("8DExport", "task=$traceId event=${if (success) "complete" else "failed"} totalMs=${SystemClock.elapsedRealtime() - exportStartedAt}")
                playbackStatus = result; refreshPlayback(); showExportResult(success, result)
            })
    }

internal fun MainActivity.exportPublic(name: String, mp3: Boolean) {
        if (exporting) { toast(t("mv.export.busy")); return }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.${if (mp3) "mp3" else "wav"}")
            put(MediaStore.Audio.Media.MIME_TYPE, if (mp3) "audio/mpeg" else "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/8D")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        // 应用向公共 Music/8D 写自己创建的条目，不需要全盘存储权限。
        val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: run {
            showExportResult(false, t("mv.export.create_failed"))
            return
        }
        val done = {
            values.clear(); values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            Unit
        }
        if (mp3) exportMp3(uri, done) else exportWav(uri, done)
    }

internal fun MainActivity.discardPending(uri: Uri) {
        // 导出失败时撤销未发布条目，避免 Music 里留下 0 字节文件。
        if ("media" == uri.authority) contentResolver.delete(uri, "${MediaStore.Audio.Media.IS_PENDING}=1", null)
    }

internal fun MainActivity.togglePlaybackRecording(statusView: TextView) {
        if (recordingKind == "playback") {
            service?.player?.stopRecording(); service?.radio?.stopRecording()
            finishRecording(t("record.playback"), statusView)
            return
        }
        if (recordingKind.isNotEmpty()) { toast(t("record.stop_mic")); return }
        val playing = if (isLive) service?.radio?.isPlaying == true else service?.player?.isPlaying == true
        if (!playing) { statusView.text = t("record.play_first"); return }
        val path = java.io.File(cacheDir, "rec_${System.currentTimeMillis()}.wav").absolutePath
        val started = if (isLive) service?.radio?.startRecording(path) == true else service?.player?.startRecording(path) == true
        if (!started) { statusView.text = t("record.start_failed"); return }
        beginRecording("playback", path, statusView)
    }

internal fun MainActivity.startMicRecording() {
        if (recordingKind.isNotEmpty()) { toast(t("record.stop_current")); return }
        service?.player?.pause(); service?.radio?.pause()
        val path = java.io.File(cacheDir, "mic_${System.currentTimeMillis()}.wav").absolutePath
        Thread {
            val recorder = MicWavRecorder()
            recorder.setListener { data, length ->
                if (offlineAsrEnabled) offlineAsr.acceptPcm(data, length, 44100, 1)
            }
            if (!recorder.start(path, 44100, 1)) {
                main.post { toast(t("record.mic_failed")) }
                return@Thread
            }
            micRecorder = recorder
            if (offlineAsrEnabled) offlineAsr.start()
            main.post { beginRecording("mic", path, sourceStatusView ?: android.widget.TextView(this@startMicRecording)) }
        }.start()
    }

internal fun MainActivity.beginRecording(kind: String, path: String, statusView: TextView) {
        recordingKind = kind; recordingPath = path; recordingStartedAt = SystemClock.elapsedRealtime()
        statusView.text = t("record.started").format(t(if (kind == "mic") "record.mic" else "record.playback"))
        dismissSource()
        refreshPlayback()
    playlistDialog?.refreshContent()
    }

internal fun MainActivity.finishMicRecording(statusView: TextView) {
        val recorder = micRecorder ?: return
        micRecorder = null
        Thread {
            recorder.stop()
            recorder.setListener(null)
            main.post { finishRecording(t("record.mic"), statusView) }
        }.start()
    }
