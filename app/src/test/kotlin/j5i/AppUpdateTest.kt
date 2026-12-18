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
    private val assetUrl = "https://github.com/oh-jy/8dmusic-core/releases/download/mainv2-v2.19.0-261216101/app-release-no-asr.apk"
    private fun release(tag: String = "mainv2-v2.19.0-261216101", url: String = assetUrl, hash: String = "sha256:$digest") =
        """{"tag_name":"$tag","body":"更新说明","assets":[{"name":"app-release-no-asr.apk","browser_download_url":"$url","digest":"$hash"}]}"""

    @Test fun comparesNumericVersions() {
        assertTrue(isNewerRelease(parseAppRelease(release(), false), 261216100))
        assertFalse(isNewerRelease(parseAppRelease(release(), false), 261216101))
        assertFalse(isNewerRelease(parseAppRelease(release(), false), 261216102))
        assertTrue(isNewerRelease(parseAppRelease(release(tag = "mainv2-v2.18.7-261216102"), false), 261216101))
    }

    @Test fun downloadFallbacksOnlyWrapTrustedGithubRelease() {
        val url = assetUrl
        assertEquals(listOf(url, "https://ghfast.top/$url", "https://gh-proxy.com/$url"), updateDownloadSources(url))
        assertFailsWith<IllegalArgumentException> { updateDownloadSources("https://github.com.evil.test/oh-jy/8dmusic-core/releases/download/x/a.apk") }
        assertFailsWith<IllegalArgumentException> { updateDownloadSources("https://github.com/oh-jy/8dmusic-core/releases/download/x/a.apk?token=x") }
    }

    @Test fun matchesVariantAndRequiresTrustedAsset() {
        val result = parseAppRelease(release(), false)
        assertEquals("2.19.0", result.version)
        assertEquals(261216101L, result.versionCode)
        assertEquals(digest, result.sha256)
        assertNull(parseAppRelease(release(), true).apkUrl)
        assertFailsWith<IllegalArgumentException> { parseAppRelease(release(url = "https://example.com/app.apk"), false) }
        assertFailsWith<IllegalArgumentException> { parseAppRelease(release(hash = ""), false) }
        assertFailsWith<IllegalArgumentException> { parseAppRelease(release(tag = "mainv2-v2.19.0"), false) }
        assertFailsWith<IllegalStateException> { parseAppRelease(release(tag = "mainv2-v2.19.0-runtime"), false) }
    }

    @Test fun onlyStablePublishedReleasesAreAccepted() {
        for (flag in listOf("prerelease", "draft")) {
            val unpublished = release().replace("\"body\":", "\"$flag\":true,\"body\":")
            assertFailsWith<IllegalArgumentException> { parseAppRelease(unpublished, false) }
        }
        val beta = release().replace("\"tag_name\":\"mainv2-v2.19.0-261216101\"", "\"tag_name\":\"beta-latest\",\"name\":\"测试版 v2.19.0\",\"prerelease\":true")
        assertFailsWith<IllegalArgumentException> { parseAppRelease(beta, false) }
    }

    @Test fun releaseAssetDigestsAreParsed() {
        val json = """{"tag_name":"mainv2-v2.19.0-261216101","assets":[{"name":"all-platforms-provider.jar","browser_download_url":"https://github.com/oh-jy/8dmusic-core/releases/download/mainv2-v2.19.0-261216101/all-platforms-provider.jar","digest":"sha256:$digest"},{"name":"all-fm-base64.txt","browser_download_url":"https://github.com/oh-jy/8dmusic-core/releases/download/mainv2-v2.19.0-261216101/all-fm-base64.txt","digest":"sha256:${"b".repeat(64)}"}]}"""
        val assets = parseReleaseAssets(json)
        assertEquals(2, assets.size)
        assertEquals("all-platforms-provider.jar", assets[0].name)
        assertEquals(digest, assets[0].sha256)
    }

    @Test fun modelDownloadsRequireUniqueVerifiedTrustedAssets() {
        for (name in listOf("separation-model.zip", "separation-model-hq5.zip", "asr-model.zip")) {
            val json = release().replace("app-release-no-asr.apk", name)
            assertEquals(name, releaseModelAsset(json, name)?.name)
            assertEquals(digest, releaseModelAsset(json, name)?.sha256)
            assertNull(releaseModelAsset(json.replace("sha256:$digest", ""), name))
            assertNull(releaseModelAsset(release(), name))
            assertFailsWith<IllegalArgumentException> {
                releaseModelAsset(json.replace("github.com/", "evil.test/"), name)
            }
            assertFailsWith<IllegalArgumentException> {
                releaseModelAsset(json.replace("/mainv2-v2.19.0-261216101/$name", "/mainv2-v2.19.0-261216101/other.zip"), name)
            }
            assertFailsWith<IllegalArgumentException> {
                releaseModelAsset(json.replace("\"body\":", "\"draft\":true,\"body\":"), name)
            }
            val entry = org.json.JSONObject(json).getJSONArray("assets").getJSONObject(0)
            val duplicate = org.json.JSONObject(json).put("assets", org.json.JSONArray().put(entry).put(entry)).toString()
            assertNull(releaseModelAsset(duplicate, name))
        }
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
