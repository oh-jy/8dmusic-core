package j5i.spatial8d.feature.transfer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TransferMultipartTest {
    @Test fun parsesSingleFileAndFinishes() {
        val body = multipart("test-boundary", listOf("song.mp3" to "hello-audio".toByteArray()))
        val parts = readAll(body, "test-boundary")
        assertEquals(1, parts.size)
        assertEquals("song.mp3", parts[0].first)
        assertContentEquals("hello-audio".toByteArray(), parts[0].second)
    }

    @Test fun parsesMultipleFilesWithChineseNames() {
        val body = multipart(
            "xYz",
            listOf(
                "夜曲.mp3" to ByteArray(70_000) { (it % 251).toByte() },
                "晴天.flac" to "second".toByteArray()
            )
        )
        val parts = readAll(body, "xYz")
        assertEquals(listOf("夜曲.mp3", "晴天.flac"), parts.map { it.first })
        assertEquals(70_000, parts[0].second.size)
        assertContentEquals("second".toByteArray(), parts[1].second)
    }

    @Test fun parsesEmptyFile() {
        val body = multipart("b", listOf("empty.mp3" to ByteArray(0)))
        val parts = readAll(body, "b")
        assertEquals(1, parts.size)
        assertEquals(0, parts[0].second.size)
    }

    @Test fun keepsUnicodeAndStripsPathCharacters() {
        assertEquals("夜曲 (Live).mp3", sanitizeTransferName("夜曲 (Live).mp3"))
        assertEquals("歌曲_.mp3", sanitizeTransferName("../歌曲?.mp3"))
    }

    @Test fun normalizesSenderShareAddresses() {
        assertEquals("http://192.168.0.112:17831/share", normalizeShareUrl("192.168.0.112"))
        assertEquals("http://192.168.0.112:17831/share", normalizeShareUrl("http://192.168.0.112:17831"))
        assertEquals("http://192.168.0.112:17831/share", normalizeShareUrl("http://192.168.0.112:17831/share/"))
        assertEquals("https://example.test:17831/share", normalizeShareUrl("https://example.test/share"))
        assertNull(normalizeShareUrl(""))
        assertNull(normalizeShareUrl("http://"))
    }

    private fun readAll(body: ByteArray, boundary: String): List<Pair<String, ByteArray>> {
        val reader = MultipartUploadReader(ByteArrayInputStream(body), body.size.toLong(), boundary)
        val result = mutableListOf<Pair<String, ByteArray>>()
        while (true) {
            val part = reader.nextPart() ?: break
            val output = ByteArrayOutputStream()
            part.writeTo(output)
            result += part.fileName to output.toByteArray()
        }
        return result
    }

    private fun multipart(boundary: String, parts: List<Pair<String, ByteArray>>): ByteArray {
        val output = ByteArrayOutputStream()
        parts.forEach { (name, bytes) ->
            output.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            output.write(
                "Content-Disposition: form-data; name=\"files\"; filename=\"$name\"\r\n".toByteArray(Charsets.UTF_8)
            )
            output.write("Content-Type: application/octet-stream\r\n\r\n".toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        output.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return output.toByteArray()
    }
}
