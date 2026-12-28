package j5i.spatial8d.feature.source

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.j5i.spatial8d.Mp3Export
import j5i.spatial8d.MainActivity
import j5i.spatial8d.audio.AudioDecoder
import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.core.writeWavHeader
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.feature.ui.errorDetail
import j5i.spatial8d.feature.ui.toast
import j5i.spatial8d.provider.ProviderAudioCache
import j5i.spatial8d.provider.ProviderMvCache
import j5i.spatial8d.provider.ProviderTrackRef
import j5i.spatial8d.ui.ThemeUi
import j5i.spatial8d.ui.AppLanguage
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val DOWNLOAD_RELATIVE_PATH = "Music/8D/"
private const val MP3_BITRATE = 320

private data class DownloadChoice(
    val label: String,
    val isVideo: Boolean,
    val option: ProviderTrackRef.MvOption? = null,
)

/** 在线歌曲/视频下载入口：选质量 → 自定义命名 → 下载并统一转成 320kbps MP3，发布到 Music/8D。 */
internal fun MainActivity.downloadOnlineTrack(item: MusicItem) {
    if (onlineDownloading) {
        toast(t("download.busy"))
        return
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        toast(t("download.unsupported"))
        return
    }
    Thread {
        val choices = mutableListOf<DownloadChoice>()
        runCatching {
            val parsed = Uri.parse(item.uri)
            if (parsed.host == "plugin" && !parsed.getQueryParameter("mv").isNullOrBlank()) {
                ProviderTrackRef.mvOptions(this, item).forEach { option ->
                    choices += DownloadChoice("${t("download.quality.video")} · ${option.label}", true, option)
                }
            }
        }
        choices += DownloadChoice(t("download.quality.audio"), false)
        main.post { pickDownloadQuality(item, choices) }
    }.start()
}

private fun MainActivity.pickDownloadQuality(item: MusicItem, choices: List<DownloadChoice>) {
    if (choices.size == 1) {
        askDownloadName(item, choices.first())
        return
    }
    val sheet = ThemeUi.showSheet(this, palette, t("download.quality.pick"), item.name.take(40)) {
        choices.forEach { choice ->
            addView(ThemeUi.button(this@pickDownloadQuality, palette, choice.label) {
                askDownloadName(item, choice)
            })
        }
    }
    sheet.show()
}

private fun MainActivity.askDownloadName(item: MusicItem, choice: DownloadChoice) {
    lateinit var sheet: android.app.Dialog
    val defaultName = sanitizeDownloadName(item.name)
    sheet = ThemeUi.showSheet(this, palette, t("download.name.title"),
        t("download.name.hint")) {
        val input = ThemeUi.input(this@askDownloadName, palette, t("download.name.hint")).apply {
            setText(defaultName)
            setSelection(text.length)
        }
        addView(input)
        addView(ThemeUi.button(this@askDownloadName, palette, t("download.confirm"), ThemeUi.ROLE_ACCENT_FILL) {
            val name = sanitizeDownloadName(input.text.toString()).ifBlank { defaultName }
            sheet.dismiss()
            runDownload(item, choice, name)
        })
    }
    sheet.show()
}

private fun sanitizeDownloadName(raw: String): String =
    raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(80)

private fun MainActivity.runDownload(item: MusicItem, choice: DownloadChoice, displayName: String) {
    if (onlineDownloading) {
        toast(t("download.busy"))
        return
    }
    onlineDownloading = true
    toast(t("download.progress"))
    Thread {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        val traceId = java.util.UUID.randomUUID().toString().take(8)
        val taskStarted = android.os.SystemClock.elapsedRealtime()
        var stage = "source"
        android.util.Log.i("8DDownload", "task=$traceId event=begin kind=${if (choice.isVideo) "video" else "audio"}")
        val result = runCatching {
            val source = if (choice.isVideo && choice.option != null) {
                stage = "mv_cache"
                val cacheStarted = android.os.SystemClock.elapsedRealtime()
                val media = ProviderMvCache.cache(this, item, choice.option, { true }) { _, _ -> }
                File(requireNotNull(Uri.parse(media.uri).path)).also {
                    android.util.Log.i("8DDownload", "task=$traceId event=source.cache kind=video elapsedMs=${android.os.SystemClock.elapsedRealtime() - cacheStarted} bytes=${it.length()}")
                }
            } else {
                stage = "audio_cache"
                val cacheStarted = android.os.SystemClock.elapsedRealtime()
                val existing = ProviderAudioCache.cached(this, item)
                val cached = existing ?: ProviderAudioCache.cache(this, item, false)
                File(requireNotNull(Uri.parse(cached.uri).path)).also {
                    android.util.Log.i("8DDownload", "task=$traceId event=source.cache kind=audio result=${if (existing == null) "fetched" else "hit"} elapsedMs=${android.os.SystemClock.elapsedRealtime() - cacheStarted} bytes=${it.length()}")
                }
            }
            check(source.isFile && source.length() > 1024) { t("download.empty") }
            stage = "transcode"
            val mp3 = transcodeToMp3(source, traceId)
            stage = "publish"
            publishMp3(mp3, displayName, item, traceId)
        }
        main.post {
            onlineDownloading = false
            val succeeded = result.isSuccess
            val message = result.fold(onSuccess = { t("download.done") }, onFailure = { errorDetail(it) })
            if (succeeded) android.util.Log.i("8DDownload", "task=$traceId event=complete totalMs=${android.os.SystemClock.elapsedRealtime() - taskStarted}")
            else {
                val failure = result.exceptionOrNull()
                android.util.Log.e("8DDownload", "task=$traceId event=failed stage=$stage totalMs=${android.os.SystemClock.elapsedRealtime() - taskStarted} error=${failure?.javaClass?.simpleName}", failure)
            }
            ThemeUi.showSheet(
                this, palette,
                if (succeeded) t("download.done") else t("download.failed"),
                message, cancelLabel = t("close")
            ) {}.show()
        }
    }.start()
}

/** 任意可解码音视频 → 16bit 立体声 WAV → LAME 320kbps MP3，返回缓存目录中的临时 MP3。 */
private fun MainActivity.transcodeToMp3(source: File, traceId: String): File {
    val decodeStarted = android.os.SystemClock.elapsedRealtime()
    android.util.Log.i("8DDownload", "task=$traceId event=decode.start bytes=${source.length()}")
    var nextProgressLog = 10
    val pcm = try {
        AudioDecoder(this).decode(Uri.fromFile(source), onProgress = { percent ->
            if (percent >= nextProgressLog) {
                android.util.Log.i("8DDownload", "task=$traceId event=decode.progress percent=$percent elapsedMs=${android.os.SystemClock.elapsedRealtime() - decodeStarted}")
                nextProgressLog = (percent / 10 + 1) * 10
            }
        }, maxPcmBytes = Int.MAX_VALUE.toLong())
    } catch (exception: Exception) {
        android.util.Log.e("8DDownload", "task=$traceId event=decode.failed elapsedMs=${android.os.SystemClock.elapsedRealtime() - decodeStarted} error=${exception.javaClass.simpleName}", exception)
        throw exception
    }
    android.util.Log.i("8DDownload", "task=$traceId event=decode.done elapsedMs=${android.os.SystemClock.elapsedRealtime() - decodeStarted} frames=${pcm.frames} sampleRate=${pcm.sampleRate} channels=${pcm.channels}")
    val wav = File.createTempFile("download-", ".wav", cacheDir)
    val mp3 = File.createTempFile("download-", ".mp3", cacheDir)
    var transcodeStage = "wav"
    try {
        val wavStarted = android.os.SystemClock.elapsedRealtime()
        val totalFrames = pcm.frames
        check(totalFrames > 0) { t("download.empty") }
        RandomAccessFile(wav, "rw").use { output ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            writeWavHeader(header, totalFrames, pcm.sampleRate)
            output.write(header.array())
            val chunk = 8192
            var frame = 0
            while (frame < totalFrames) {
                val count = minOf(chunk, totalFrames - frame)
                val raw = pcm.copyFrames(frame, count)
                if (raw == null) {
                    Thread.sleep(8)
                    continue
                }
                val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                val pcmBytes = ByteArray(count * 4)
                val out = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (index in 0 until count) {
                    var left = 0f
                    var right = 0f
                    for (channel in 0 until pcm.channels) {
                        val value = if (pcm.floatingPoint) input.float else input.short / 32768f
                        val sample = if (value.isFinite()) value else 0f
                        if (channel == 0) left = sample
                        if (channel == 1) right = sample
                    }
                    if (pcm.channels == 1) right = left
                    out.putShort(toShort16(left))
                    out.putShort(toShort16(right))
                }
                output.write(pcmBytes)
                frame += count
                pcm.releaseBefore(frame)
            }
        }
        pcm.close()
        android.util.Log.i("8DDownload", "task=$traceId event=wav.done elapsedMs=${android.os.SystemClock.elapsedRealtime() - wavStarted} bytes=${wav.length()} frames=$totalFrames")
        val encodeStarted = android.os.SystemClock.elapsedRealtime()
        transcodeStage = "mp3_encode"
        android.util.Log.i("8DDownload", "task=$traceId event=mp3.start bitrate=$MP3_BITRATE")
        Mp3Export.nativeEncodeBitrate(wav.absolutePath, mp3.absolutePath, MP3_BITRATE)
        check(mp3.isFile && mp3.length() > 1024) { t("download.empty") }
        android.util.Log.i("8DDownload", "task=$traceId event=mp3.done elapsedMs=${android.os.SystemClock.elapsedRealtime() - encodeStarted} bytes=${mp3.length()}")
        return mp3
    } catch (exception: Exception) {
        android.util.Log.e("8DDownload", "task=$traceId event=transcode.failed stage=$transcodeStage error=${exception.javaClass.simpleName}", exception)
        throw exception
    } finally {
        runCatching { pcm.close() }
        wav.delete()
    }
}

private fun toShort16(value: Float): Short =
    (value.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

private fun MainActivity.publishMp3(mp3: File, baseName: String, item: MusicItem, traceId: String) {
    val publishStarted = android.os.SystemClock.elapsedRealtime()
    val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val name = uniqueMp3Name(baseName)
    val values = ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.mp3")
        put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
        put(MediaStore.Audio.Media.RELATIVE_PATH, DOWNLOAD_RELATIVE_PATH)
        put(MediaStore.Audio.Media.IS_PENDING, 1)
    }
    val uri = requireNotNull(contentResolver.insert(collection, values)) { t("download.failed") }
    try {
        requireNotNull(contentResolver.openOutputStream(uri)).use { target ->
            mp3.inputStream().use { it.copyTo(target) }
        }
        android.util.Log.i("8DDownload", "task=$traceId event=publish.copy.done elapsedMs=${android.os.SystemClock.elapsedRealtime() - publishStarted} bytes=${mp3.length()}")
        // 下载产物写真实歌手/专辑：MP3 内嵌 ID3 供文件信息展示，MediaStore 列供系统媒体库展示。
        val path = mediaStorePath(uri)
        if (path != null) runCatching {
            musicStore.writeMp3Metadata(path,
                Lyrics.displayTitle(item.name), AppLanguage.artist(this, item.artist),
                AppLanguage.album(this, item.album.ifBlank { t("metadata.unknown_album") }))
        }
        contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.Audio.Media.IS_PENDING, 0)
            put(MediaStore.Audio.Media.ARTIST, AppLanguage.artist(this@publishMp3, item.artist).ifBlank { t("metadata.unknown_artist") })
            put(MediaStore.Audio.Media.ALBUM, AppLanguage.album(this@publishMp3, item.album.ifBlank { t("metadata.unknown_album") }))
        }, null, null)
        android.util.Log.i("8DDownload", "task=$traceId event=publish.complete elapsedMs=${android.os.SystemClock.elapsedRealtime() - publishStarted}")
    } catch (error: Exception) {
        runCatching { contentResolver.delete(uri, null, null) }
        throw error
    } finally {
        mp3.delete()
    }
}

private fun MainActivity.mediaStorePath(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()

private fun MainActivity.uniqueMp3Name(base: String): String {
    var candidate = base
    var suffix = 2
    while (mp3Exists("$candidate.mp3")) {
        candidate = "$base ($suffix)"
        suffix++
    }
    return candidate
}

private fun MainActivity.mp3Exists(fileName: String): Boolean {
    contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Audio.Media._ID),
        "${MediaStore.Audio.Media.DISPLAY_NAME}=? AND ${MediaStore.Audio.Media.RELATIVE_PATH}=?",
        arrayOf(fileName, DOWNLOAD_RELATIVE_PATH), null
    )?.use { return it.moveToFirst() }
    return false
}
