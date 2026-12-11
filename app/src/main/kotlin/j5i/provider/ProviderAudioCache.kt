package j5i.spatial8d.provider

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.ui.AppLanguage
import org.json.JSONObject
import java.io.File

/** Provider audio is cached locally only after an explicit play/save/favorite action. */
internal object ProviderAudioCache {
    fun cached(context: Context, item: MusicItem): MusicItem? {
        val file = privateFile(context, item).takeIf { it.isFile && it.length() > 1024 }
        if (file != null) {
            remember(context, file, item)
            return item.copy(uri = android.net.Uri.fromFile(file).toString(), size = file.length(), album = cacheAlbum(item))
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val names = audioCacheExtensions.map { "${item.id}.$it" }
            context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.SIZE),
                "${MediaStore.Downloads.DISPLAY_NAME} IN (${names.joinToString(",") { "?" }}) AND ${MediaStore.Downloads.RELATIVE_PATH}=? AND ${MediaStore.Downloads.IS_PENDING}=0",
                (names + "Download/bili/").toTypedArray(), null)?.use { cursor ->
                if (cursor.moveToFirst() && cursor.getLong(1) > 1024) {
                    return item.copy(uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        cursor.getLong(0)).toString(), size = cursor.getLong(1), album = cacheAlbum(item))
                }
            }
        }
        return null
    }

    @Synchronized
    fun cache(context: Context, item: MusicItem, public: Boolean): MusicItem {
        cached(context, item)?.let { cached ->
            // A private favorite may later be explicitly published to
            // Download; do not silently skip that request.
            if (!public || Build.VERSION.SDK_INT < 29 || cached.uri.startsWith("content://")) return cached
        }
        val source = if (ProviderTrackRef.isOnline(item)) ProviderTrackRef.resolve(context, item) else item
        require(source.uri.startsWith("https://") || source.uri.startsWith("http://")) { "缓存只接受 HTTP(S) 音频" }
        val part = File(context.cacheDir, "provider-${item.id}.part")
        val cacheKey = privateFile(context, item)
        var target = cacheKey
        check(PlaybackCacheMetadata.tryBegin(cacheKey)) { AppLanguage.text(context, "cache.protected") }
        try {
            val pluginId = source.album.substringAfter("plugin:https:", "")
            val entry = if (pluginId.isNotEmpty()) ProviderPluginStore(context).list().first { it.enabled && it.descriptor.id == pluginId } else null
            val allowHttp = entry != null || source.album.startsWith("provider:http:")
            val headers = if (entry != null) {
                buildMap {
                    if ("referer" in entry.descriptor.capabilities) {
                        put("Referer", "https://www.bilibili.com/")
                        put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36")
                    }
                    val cookie = ProviderCredentials(context).get(pluginId)
                    if (cookie.isNotEmpty()) put("Cookie", cookie)
                }
            } else emptyMap()
            ProviderNetwork.open(source.uri, allowHttp, headers).use { response ->
                check(response.isSuccessful) { "音频缓存失败（HTTP ${response.code}）" }
                requireNotNull(response.body).byteStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            }
            check(part.length() > 1024) { "音频缓存内容为空" }
            val extractor = android.media.MediaExtractor()
            val mime: String
            val audioFormat: android.media.MediaFormat
            try {
                extractor.setDataSource(part.absolutePath)
                val audioTrack = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: error("缓存内容不是可识别的音频")
                audioFormat = extractor.getTrackFormat(audioTrack)
                mime = audioFormat.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            } finally { extractor.release() }
            val (extension, containerMime) = providerAudioFileFormat(mime)
            val quality = buildList {
                add(extension.uppercase(java.util.Locale.ROOT))
                if (audioFormat.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE))
                    add("${audioFormat.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)} Hz")
                if (audioFormat.containsKey(android.media.MediaFormat.KEY_BIT_RATE))
                    add("${audioFormat.getInteger(android.media.MediaFormat.KEY_BIT_RATE) / 1000} kbps")
            }.joinToString(" · ")
            if (public && Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "${item.id}.$extension")
                    put(MediaStore.Downloads.MIME_TYPE, containerMime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/bili/")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
                try {
                    requireNotNull(resolver.openOutputStream(uri, "w")).use { output -> part.inputStream().use { it.copyTo(output) } }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                    return item.copy(uri = uri.toString(), size = part.length(), album = cacheAlbum(item))
                } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
            }
            val actualTarget = File(cacheKey.parentFile, "${item.id}.$extension")
            if (actualTarget != cacheKey) {
                check(PlaybackCacheMetadata.tryBegin(actualTarget)) { AppLanguage.text(context, "cache.protected") }
                target = actualTarget
            }
            target.parentFile?.mkdirs()
            check(part.renameTo(target)) { "无法保存音频缓存" }
            remember(context, target, item)
            PlaybackCacheMetadata.put(context, target, item.name, "", quality)
            return item.copy(uri = android.net.Uri.fromFile(target).toString(), size = target.length(), album = cacheAlbum(item))
        } finally {
            part.delete()
            PlaybackCacheMetadata.end(cacheKey)
            if (target != cacheKey) PlaybackCacheMetadata.end(target)
        }
    }

    @Synchronized
    fun clearPlaybackCache(context: Context, protectedIds: Set<Long>): Pair<Int, Int> {
        val directory = File(context.filesDir, "provider-audio")
        var removed = 0
        var failed = 0
        directory.listFiles().orEmpty().forEach { file ->
            val id = audioCacheId(file.name) ?: return@forEach
            if (id !in protectedIds && !PlaybackCacheMetadata.isActive(file) && file.isFile && file.canonicalFile.parentFile == directory.canonicalFile) {
                if (file.delete()) { PlaybackCacheMetadata.remove(context, file); removed++ } else failed++
            }
        }
        return removed to failed
    }

    @Synchronized
    fun deletePrivate(context: Context, id: Long): Boolean {
        val directory = File(context.filesDir, "provider-audio")
        val file = audioCacheExtensions.map { File(directory, "$id.$it") }.firstOrNull { it.isFile } ?: return false
        if (!PlaybackCacheMetadata.tryBegin(file)) return false
        try {
            return if (!file.isFile || file.canonicalFile.parentFile != directory.canonicalFile) false
            else file.delete().also { if (it) PlaybackCacheMetadata.remove(context, file) }
        } finally { PlaybackCacheMetadata.end(file) }
    }

    fun delete(context: Context, item: MusicItem): Boolean {
        var deleted = privateFile(context, item).delete()
        if (Build.VERSION.SDK_INT >= 29) {
            val uri = cached(context, item)?.uri ?: return deleted
            if (uri.startsWith("content://")) deleted = context.contentResolver.delete(android.net.Uri.parse(uri), null, null) > 0 || deleted
        }
        return deleted
    }

    private fun privateFile(context: Context, item: MusicItem): File {
        val directory = File(context.filesDir, "provider-audio")
        return audioCacheExtensions.map { File(directory, "${item.id}.$it") }.firstOrNull { it.isFile }
            ?: File(directory, "${item.id}.m4a")
    }
    private fun remember(context: Context, file: File, item: MusicItem) {
        val source = runCatching { android.net.Uri.parse(item.uri).getQueryParameter("source").orEmpty() }.getOrDefault("")
            .ifEmpty { item.album.substringAfter("在线缓存:", "") }
        if (item.name.isNotBlank()) PlaybackCacheMetadata.put(context, file, item.name, source)
    }
    private fun cacheAlbum(item: MusicItem): String = if (item.uri.contains("source=platform.bilibili"))
        "在线缓存:platform.bilibili" else "在线缓存"
}

private val audioCacheExtensions = setOf("m4a", "mp3", "flac", "ogg", "aac", "wav")

internal fun providerAudioFileFormat(mime: String): Pair<String, String> = when (mime) {
    "audio/mpeg" -> "mp3" to "audio/mpeg"
    "audio/flac", "audio/x-flac" -> "flac" to "audio/flac"
    "audio/vorbis", "audio/opus", "audio/ogg" -> "ogg" to "audio/ogg"
    "audio/raw" -> "wav" to "audio/wav"
    else -> "m4a" to "audio/mp4"
}

internal fun audioCacheId(name: String): Long? =
    if (name.substringAfterLast('.', "") in audioCacheExtensions) name.substringBeforeLast('.').toLongOrNull() else null
