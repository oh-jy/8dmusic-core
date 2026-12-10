package j5i.spatial8d
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.io.File
import java.security.MessageDigest

class AppUpdateTest {
    private val digest = "a".repeat(64)
    private fun release(url: String = "https://github.com/oh-jy/8dmusic-core/releases/download/v2.19.0/app-release-no-asr.apk", hash: String = "sha256:$digest") =
        """{"tag_name":"mainv2-v2.19.0","body":"更新说明","assets":[{"name":"app-release-no-asr.apk","browser_download_url":"$url","digest":"$hash"}]}"""

    @Test fun comparesNumericVersions() {
        assertTrue(isNewerRelease("2.19.0", "2.9.9"))
        assertFalse(isNewerRelease("2.18.7", "2.18.7"))
        assertFalse(isNewerRelease("2.17.9", "2.18.0"))
    }

    @Test fun downloadFallbacksOnlyWrapTrustedGithubRelease() {
        val url = "https://github.com/oh-jy/8dmusic-core/releases/download/v2.19.0/app-release-no-asr.apk"
        assertEquals(listOf(url, "https://ghfast.top/$url", "https://gh-proxy.com/$url"), updateDownloadSources(url))
        assertFailsWith<IllegalArgumentException> { updateDownloadSources("https://github.com.evil.test/oh-jy/8dmusic-core/releases/download/x/a.apk") }
        assertFailsWith<IllegalArgumentException> { updateDownloadSources("https://github.com/oh-jy/8dmusic-core/releases/download/x/a.apk?token=x") }
    }

    @Test fun matchesVariantAndRequiresTrustedAsset() {
        val result = parseAppRelease(release(), false)
        assertEquals("2.19.0", result.version)
        assertEquals(digest, result.sha256)
        assertNull(parseAppRelease(release(), true).apkUrl)
        assertFailsWith<IllegalArgumentException> { parseAppRelease(release(url = "https://example.com/app.apk"), false) }
        assertFailsWith<IllegalArgumentException> { parseAppRelease(release(hash = ""), false) }
    }

    @Test fun betaUsesFixedTagAndReleaseTitle() {
        val beta = release().replace("\"tag_name\":\"mainv2-v2.19.0\"", "\"tag_name\":\"beta-latest\",\"name\":\"测试版 v2.19.0\",\"prerelease\":true")
        assertEquals("2.19.0", parseAppRelease(beta, false).version)
        assertFailsWith<IllegalArgumentException> { parseAppRelease(beta.replace("\"prerelease\":true", "\"prerelease\":false"), false) }
    }

    @Test fun releaseAssetDigestsAreParsed() {
        val json = """{"tag_name":"mainv2-v2.19.0","assets":[{"name":"all-platforms-provider.jar","browser_download_url":"https://github.com/oh-jy/8dmusic-core/releases/download/v2.19.0/all-platforms-provider.jar","digest":"sha256:$digest"},{"name":"all-fm-base64.txt","browser_download_url":"https://github.com/oh-jy/8dmusic-core/releases/download/v2.19.0/all-fm-base64.txt","digest":"sha256:${"b".repeat(64)}"}]}"""
        val assets = parseReleaseAssets(json)
        assertEquals(2, assets.size)
        assertEquals("all-platforms-provider.jar", assets[0].name)
        assertEquals(digest, assets[0].sha256)
    }

    @Test fun releaseNotesDoNotExposeMarkdownMarkers() {
        val notes = releaseNotesText("""
            ## 3.7.2

            - **歌曲同步**：按 `SHA-256` 去重
            - 修复更新展示
        """.trimIndent())
        assertEquals("""
            3.7.2

            • 歌曲同步：按 SHA-256 去重
            • 修复更新展示
        """.trimIndent(), notes)
        assertFalse(notes.contains("##"))
        assertFalse(notes.contains("**"))
        assertFalse(notes.contains("`"))
    }

    @Test fun cacheRequiresMatchingCompleteContent() {
        val file = File.createTempFile("update-test", ".apk")
        try {
            file.writeText("cached apk")
            val hash = MessageDigest.getInstance("SHA-256").digest("cached apk".toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            assertTrue(validUpdateCache(file, hash))
            file.appendText("modified")
            assertFalse(validUpdateCache(file, hash))
            assertFalse(validUpdateCache(file, digest))
        } finally {
            file.delete()
        }
    }
}
