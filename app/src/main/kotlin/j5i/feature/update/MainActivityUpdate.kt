package j5i.spatial8d.feature.update
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import j5i.spatial8d.BuildConfig
import j5i.spatial8d.audio.AudioModelPackage
import android.content.Intent
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import j5i.spatial8d.ui.ThemeUi
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Dns
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal const val UPDATE_URL = "https://api.github.com/repos/oh-jy/8dmusic-core/releases/latest"
private const val MAX_APK_BYTES = 300L * 1024 * 1024
private const val UPDATE_LATEST_VERSION = "updateLatestVersion"
private val updateClient = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS).callTimeout(5, TimeUnit.MINUTES).build()
private val updateBusy = AtomicBoolean(false)

private fun clientForWifi(wifi: Network): OkHttpClient = updateClient.newBuilder()
    .socketFactory(wifi.socketFactory)
    .dns(object : Dns {
        override fun lookup(hostname: String) = wifi.getAllByName(hostname).toList()
    }).build()

internal data class AppRelease(
    val version: String,
    val versionCode: Long,
    val notes: String,
    val apkUrl: String?,
    val sha256: String?,
    val json: String,
)

internal data class ReleaseAsset(val name: String, val url: String, val sha256: String?)

internal fun releaseNotesText(markdown: String): String = markdown.lineSequence()
    .map { it.trimEnd() }
    .fold(mutableListOf<String>()) { lines, line ->
        val normalized = when {
            line.isBlank() -> ""
            line.startsWith("###") -> line.removePrefix("###").trim()
            line.startsWith("##") -> line.removePrefix("##").trim()
            line.startsWith("#") -> line.removePrefix("#").trim()
            line.startsWith("- ") -> "• ${line.removePrefix("- ").trim()}"
            line.startsWith("* ") -> "• ${line.removePrefix("* ").trim()}"
            else -> line.trim()
        }.replace(Regex("""\*\*(.+?)\*\*"""), "$1")
            .replace(Regex("""`([^`]+)`"""), "$1")
        if (normalized.isEmpty() && lines.lastOrNull()?.isEmpty() == true) lines else lines.apply { add(normalized) }
    }
    .joinToString("\n")
    .trim()

internal fun parseReleaseAssets(json: String): List<ReleaseAsset> {
    val assets = JSONObject(json).optJSONArray("assets") ?: return emptyList()
    return (0 until assets.length()).mapNotNull { index ->
        val asset = assets.getJSONObject(index)
        val url = asset.optString("browser_download_url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val digest = asset.optString("digest").removePrefix("sha256:").lowercase()
            .takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) } ?: return@mapNotNull null
        ReleaseAsset(asset.optString("name"), url, digest)
    }
}

internal fun updateDownloadSources(apkUrl: String): List<String> {
    val uri = java.net.URI(apkUrl)
    require(uri.scheme == "https" && uri.host == "github.com" &&
        uri.path.startsWith("/oh-jy/8dmusic-core/releases/download/") && uri.userInfo == null && uri.port == -1 &&
        uri.query == null && uri.fragment == null) { "update.error.url" }
    return listOf(apkUrl, "https://ghfast.top/$apkUrl", "https://gh-proxy.com/$apkUrl")
}

internal fun releaseModelAsset(json: String, assetName: String): ReleaseAsset? {
    require(assetName in setOf(AudioModelPackage.SEPARATION_ASSET, AudioModelPackage.SEPARATION_HQ5_ASSET,
        AudioModelPackage.SEPARATION_FAST_ASSET, AudioModelPackage.ASR_ASSET, AudioModelPackage.RUNTIME_ASSET))
    val release = JSONObject(json)
    require(!release.optBoolean("prerelease") && !release.optBoolean("draft")) { "update.error.release_type" }
    val asset = parseReleaseAssets(json).singleOrNull { it.name == assetName } ?: return null
    updateDownloadSources(asset.url)
    require(java.net.URI(asset.url).path.substringAfterLast('/') == assetName) { "update.error.url" }
    return asset
}

internal fun downloadReleaseModel(context: Context, assetName: String, active: () -> Boolean,
    progress: (Int) -> Unit, load: (File) -> Unit) {
    val client = updateClient.newBuilder().followSslRedirects(false).build()
    val asset = client.newCall(Request.Builder().url(UPDATE_URL).build()).execute().use { response ->
        require(response.isSuccessful) { "GitHub Release HTTP ${response.code}" }
        releaseModelAsset(requireNotNull(response.body).string(), assetName)
            ?: error(j5i.spatial8d.ui.AppLanguage.text(context, "model.remote_missing"))
    }
    val sources = updateDownloadSources(asset.url)
    val expectedHash = requireNotNull(asset.sha256)
    val limit = AudioModelPackage.MODEL_LIMIT + 1024 * 1024
    val staged = File.createTempFile("audio-model-", ".zip", context.cacheDir)
    try {
        var failure: Exception? = null
        for (source in sources) {
            check(active()) { "Cancelled" }
            try {
                progress(0)
                client.newCall(Request.Builder().url(source).build()).execute().use { response ->
                    require(response.isSuccessful) { "Model download HTTP ${response.code}" }
                    val body = requireNotNull(response.body)
                    val size = body.contentLength()
                    require(size <= limit) { "Model package is too large" }
                    body.byteStream().use { input ->
                        staged.outputStream().buffered().use { output ->
                            val buffer = ByteArray(65536)
                            var total = 0L
                            while (true) {
                                check(active()) { "Cancelled" }
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= limit) { "Model package is too large" }
                                output.write(buffer, 0, count)
                                if (size > 0) progress((total * 90 / size).toInt().coerceAtMost(90))
                            }
                        }
                    }
                }
                AudioModelPackage.verify(staged, expectedHash, active)
                failure = null
                break
            } catch (error: Exception) { failure = error }
        }
        failure?.let { throw it }
        check(active()) { "Cancelled" }
        load(staged)
    } finally { staged.delete() }
}

internal fun downloadReleaseAsset(context: Context, assetName: String, maxBytes: Long,
    active: () -> Boolean, progress: (Int) -> Unit): File {
    val client = updateClient.newBuilder().followSslRedirects(false).build()
    val asset = client.newCall(Request.Builder().url(UPDATE_URL).build()).execute().use { response ->
        require(response.isSuccessful) { "GitHub Release HTTP ${response.code}" }
        val release = JSONObject(requireNotNull(response.body).string())
        require(!release.optBoolean("prerelease") && !release.optBoolean("draft")) { "update.error.release_type" }
        parseReleaseAssets(release.toString()).singleOrNull { it.name == assetName }
            ?: error("update.error.asset_missing")
    }
    require(java.net.URI(asset.url).path.substringAfterLast('/') == assetName) { "update.error.url" }
    val staged = File.createTempFile("release-asset-", ".${assetName.substringAfterLast('.') }", context.cacheDir)
    try {
        var failure: Exception? = null
        for (source in updateDownloadSources(asset.url)) {
            check(active()) { "Cancelled" }
            try {
                client.newCall(Request.Builder().url(source).build()).execute().use { response ->
                    require(response.isSuccessful) { "Release asset HTTP ${response.code}" }
                    val body = requireNotNull(response.body)
                    val size = body.contentLength()
                    require(size in 1..maxBytes) { "Release asset is too large" }
                    body.byteStream().use { input -> staged.outputStream().buffered().use { output ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            check(active()) { "Cancelled" }
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= maxBytes) { "Release asset is too large" }
                            output.write(buffer, 0, count)
                            if (size > 0) progress((total * 90 / size).toInt().coerceAtMost(90))
                        }
                    } }
                }
                val actual = MessageDigest.getInstance("SHA-256").digest(staged.readBytes())
                    .joinToString("") { "%02x".format(it) }
                require(actual == asset.sha256) { "SHA-256 mismatch; expected ${asset.sha256}, actual $actual" }
                progress(100)
                failure = null
                break
            } catch (error: Exception) { failure = error }
        }
        failure?.let { throw it }
        check(active()) { "Cancelled" }
        return staged
    } catch (error: Exception) {
        staged.delete()
        throw error
    }
}

internal fun parseAppRelease(json: String, withAsr: Boolean): AppRelease {
    val release = JSONObject(json)
    val versionPattern = Regex("(?:^|[^0-9])(\\d+\\.\\d+\\.\\d+)(?:[-+](\\d+))?$")
    val tag = release.getString("tag_name")
    require(!release.optBoolean("prerelease") && !release.optBoolean("draft")) { "update.error.release_type" }
    val versionMatch = versionPattern.find(tag) ?: error("update.error.release_version")
    val version = versionMatch.groupValues[1]
    val versionCode = requireNotNull(
        versionMatch.groupValues[2].takeIf { it.isNotBlank() }?.toLongOrNull()
    ) { "update.error.release_version_code" }
    val assetName = if (withAsr) "app-release-asr.apk" else "app-release-no-asr.apk"
    val assets = release.getJSONArray("assets")
    for (index in 0 until assets.length()) {
        val asset = assets.getJSONObject(index)
        if (asset.optString("name") != assetName) continue
        val url = asset.getString("browser_download_url")
        updateDownloadSources(url)
        val digest = asset.optString("digest").removePrefix("sha256:")
        require(digest.matches(Regex("[a-fA-F0-9]{64}"))) { "update.error.hash" }
        return AppRelease(version, versionCode, release.optString("body"), url, digest.lowercase(), json)
    }
    return AppRelease(version, versionCode, release.optString("body"), null, null, json)
}

internal fun isNewerRelease(latest: AppRelease, currentVersionCode: Long): Boolean =
    latest.versionCode > currentVersionCode

internal fun MainActivity.hasAvailableUpdate(): Boolean {
    val cached = preferences.getString(UPDATE_LATEST_VERSION, null) ?: return false
    val currentVersionCode = runCatching {
        packageManager.getPackageInfo(packageName, 0).longVersionCode
    }.getOrNull() ?: return false
    return runCatching { isNewerRelease(parseAppRelease(cached, false), currentVersionCode) }
        .getOrDefault(false)
}

internal fun MainActivity.showUpdateManager() = checkAppUpdate()

private fun MainActivity.updateError(error: Throwable, fallback: String): String =
    error.message?.let { if (it.startsWith("update.error.")) t(it) else it } ?: fallback

private fun MainActivity.activeWifi(): Network? {
    val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = manager.activeNetwork ?: return null
    val caps = manager.getNetworkCapabilities(network) ?: return null
    return network.takeIf { caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) }
}

internal fun MainActivity.checkAppUpdateAutomatically() {
    val recent = System.currentTimeMillis() - preferences.getLong("updateLastCheck", 0L) < 6 * 60 * 60 * 1000L
    if (recent && (activeWifi() == null || preferences.getBoolean("updateLastCheckWifi", false))) return
    checkAppUpdate(automatic = true)
}

internal fun MainActivity.startUpdateNetworkMonitor() {
    if (updateNetworkCallback != null) return
    val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                main.postDelayed({ if (pageActive && !isFinishing && !isDestroyed) checkAppUpdateAutomatically() }, 4000)
            }
        }
    }
    runCatching { manager.registerDefaultNetworkCallback(callback) }.onSuccess { updateNetworkCallback = callback }
}

internal fun MainActivity.stopUpdateNetworkMonitor() {
    val callback = updateNetworkCallback ?: return
    updateNetworkCallback = null
    val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    runCatching { manager.unregisterNetworkCallback(callback) }
}

private fun MainActivity.recordUpdateCheck() {
    preferences.edit().putLong("updateLastCheck", System.currentTimeMillis())
        .putBoolean("updateLastCheckWifi", activeWifi() != null).apply()
}

internal fun validUpdateCache(file: File, sha256: String): Boolean {
    if (!file.isFile || file.length() <= 0 || file.length() > MAX_APK_BYTES) return false
    return runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == sha256
    }.getOrDefault(false)
}

private fun MainActivity.updateCacheFile(release: AppRelease): File =
    File(File(cacheDir, "updates"), "update-${requireNotNull(release.sha256)}.apk")

internal fun MainActivity.checkAppUpdate(automatic: Boolean = false) {
    if (!updateBusy.compareAndSet(false, true)) {
        if (!automatic) showUpdateMessage(t("update.check"), t("update.busy"))
        return
    }
    val wifi = activeWifi()
    var status: TextView? = null
    val dialog = if (automatic) null else ThemeUi.showSheet(this, palette, t("update.check"), compactPicker = true) {
        status = ThemeUi.text(this@checkAppUpdate, t("update.checking"), 14f, palette)
        addView(status)
    }
    dialog?.show()
    thread(name = "update-check") {
        val result = runCatching {
            val client = if (wifi == null) updateClient else clientForWifi(wifi)
            client.newCall(Request.Builder().url(UPDATE_URL).header("Accept", "application/vnd.github+json")
                .header("User-Agent", "8dmusic-android")
                .header("X-GitHub-Api-Version", "2022-11-28").build()).execute().use { response ->
                check(response.isSuccessful) { t("update.github").format(response.code) }
                val release = parseAppRelease(response.body?.string() ?: error(t("update.empty")), false)
                val file = if (release.sha256 != null) updateCacheFile(release) else null
                release to file?.takeIf { validUpdateCache(it, release.sha256!!) }
            }
        }
        runOnUiThread {
            updateBusy.set(false)
            if (isFinishing || isDestroyed || (automatic && !pageActive) || (!automatic && dialog?.isShowing != true)) return@runOnUiThread
            result.fold(onSuccess = { (release, cached) ->
                dialog?.dismiss()
                preferences.edit().putString(UPDATE_LATEST_VERSION, release.json).apply()
                val currentVersionCode = packageManager.getPackageInfo(packageName, 0).longVersionCode
                val newer = runCatching { isNewerRelease(release, currentVersionCode) }
                val currentWifi = activeWifi()
                if (newer.isFailure) {
                    if (!automatic) showUpdateMessage(t("update.check_failed"), newer.exceptionOrNull()?.let { updateError(it, t("update.version.invalid")) } ?: t("update.version.invalid"))
                } else if (newer.getOrDefault(false) && cached != null) {
                    recordUpdateCheck()
                    offerInstall(cached, release)
                } else if (newer.getOrDefault(false) && release.apkUrl != null && currentWifi != null) {
                    downloadAppUpdate(release, silent = true, wifi = currentWifi, automatic = automatic)
                } else {
                    recordUpdateCheck()
                    if (!automatic || newer.getOrDefault(false)) showRelease(release, newer.getOrDefault(false))
                }
            }, onFailure = { status?.text = t("update.check_failed.detail").format(updateError(it, t("update.network"))) })
        }
    }
}

private fun MainActivity.showUpdateMessage(title: String, message: String) {
    ThemeUi.showSheet(this, palette, title, compactPicker = true) {
        addView(ThemeUi.text(this@showUpdateMessage, message, 14f, palette))
    }.show()
}

private fun MainActivity.showRelease(release: AppRelease, newer: Boolean) {
    lateinit var dialog: android.app.Dialog
    dialog = ThemeUi.showSheet(this, palette, t(if (newer) "update.new" else "update.current"), compactPicker = true) {
        addView(ThemeUi.text(this@showRelease, t("update.versions").format(BuildConfig.VERSION_NAME, release.version), 14f, palette, bold = true))
        addView(ThemeUi.text(this@showRelease, releaseNotesText(release.notes).ifBlank { t("update.notes.empty") }, 13f, palette).apply {
            setPadding(0, ThemeUi.dp(this@showRelease, 10f), 0, ThemeUi.dp(this@showRelease, 10f))
        })
        if (newer && release.apkUrl == null) {
            addView(ThemeUi.text(this@showRelease, t("update.asset.missing"), 13f, palette))
        } else if (newer) {
            addView(ThemeUi.button(this@showRelease, palette, t("update.download_install")) {
                dialog.dismiss()
                downloadAppUpdate(release)
            })
        }
    }
    dialog.show()
}

private fun MainActivity.downloadAppUpdate(release: AppRelease, silent: Boolean = false, wifi: Network? = null,
    automatic: Boolean = false) {
    if (!updateBusy.compareAndSet(false, true)) return
    val directory = File(cacheDir, "updates").apply { mkdirs() }
    val file = updateCacheFile(release)
    val partial = File(directory, "download-${System.nanoTime()}.part")
    var status: TextView? = null
    val dialog = if (silent) null else ThemeUi.showSheet(this, palette, t("update.download"), compactPicker = true) {
        status = ThemeUi.text(this@downloadAppUpdate, t("update.downloading"), 14f, palette)
        addView(status, LinearLayout.LayoutParams(-1, -2))
    }
    dialog?.show()
    thread(name = "update-download") {
        val result = runCatching {
            if (validUpdateCache(file, requireNotNull(release.sha256))) return@runCatching
            val client = if (wifi == null) updateClient else clientForWifi(wifi)
            val sources = updateDownloadSources(requireNotNull(release.apkUrl))
            var lastError: Exception? = null
            var completed = false
            for ((index, source) in sources.withIndex()) {
                try {
                    check(wifi == null || activeWifi() == wifi) { t("update.wifi.lost") }
                    if (index > 0) Thread.sleep(500L * index)
                    client.newCall(Request.Builder().url(source).build()).execute().use { response ->
                check(response.isSuccessful) { t("update.download.failed_code").format(response.code) }
                val body = response.body ?: error(t("update.download.empty"))
                val length = body.contentLength()
                require(length <= MAX_APK_BYTES) { t("update.too_large") }
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                var lastPercent = -1
                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            check(wifi == null || activeWifi() == wifi) { t("update.wifi.lost") }
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_APK_BYTES) { t("update.too_large") }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            if (length > 0) {
                                val percent = (total * 100 / length).toInt().coerceAtMost(100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    runOnUiThread { if (dialog?.isShowing == true) status?.text = t("update.download.percent").format(percent) }
                                }
                            }
                        }
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                check(actual == release.sha256) { t("update.hash.failed") }
                if (file.exists()) check(file.delete()) { t("update.cache.replace_failed") }
                check(partial.renameTo(file)) { t("update.save_failed") }
                    }
                    completed = true
                    break
                } catch (error: Exception) {
                    partial.delete()
                    if (error is InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw error
                    }
                    if (wifi != null && activeWifi() != wifi) throw error
                    lastError = error
                }
            }
            if (!completed) throw lastError ?: IllegalStateException(t("update.sources.unavailable"))
        }
        runOnUiThread {
            updateBusy.set(false)
            if (isFinishing || isDestroyed || (automatic && !pageActive)) {
                partial.delete()
                return@runOnUiThread
            }
            dialog?.dismiss()
            result.fold(onSuccess = {
                recordUpdateCheck()
                offerInstall(file, release)
            }, onFailure = {
                partial.delete()
                if (!automatic) showUpdateMessage(t("update.download.failed"), updateError(it, t("update.network.retry")))
            })
        }
    }
}

private fun MainActivity.offerInstall(file: File, release: AppRelease) {
    lateinit var dialog: android.app.Dialog
    val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()
    dialog = ThemeUi.showSheet(this, palette, "${t("update.new")} ${release.version}", compactPicker = true) {
        addView(ThemeUi.text(this@offerInstall, releaseNotesText(release.notes).ifBlank { t("update.notes.empty") }, 13f, palette).apply {
            setPadding(0, 0, 0, ThemeUi.dp(this@offerInstall, 10f))
        })
        addView(ThemeUi.text(this@offerInstall, t(if (needsPermission) "update.install.permission_hint" else "update.install.signature"), 13f, palette))
        if (needsPermission) addView(ThemeUi.button(this@offerInstall, palette, t("update.install.allow")) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        })
        addView(ThemeUi.button(this@offerInstall, palette, t("update.install")) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                showUpdateMessage(t("update.install.permission"), t("update.install.permission_message"))
            } else {
                val uri = FileProvider.getUriForFile(this@offerInstall, "$packageName.updates", file)
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    dialog.dismiss()
                }.onFailure { showUpdateMessage(t("update.installer.failed"), it.message ?: t("update.retry")) }
            }
        })
    }
    dialog.show()
}
