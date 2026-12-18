package j5i.spatial8d.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimbrePcmTest {
    @Test fun completeFileSupportsRandomAccessWithoutSpillBackpressure() {
        val file = File.createTempFile("timbre-", ".pcm")
        try {
            file.writeBytes(ByteArray(8_000) { index ->
                val sample = (index / 2 % 200 - 100) * 100
                if (index % 2 == 0) (sample and 255).toByte() else (sample shr 8).toByte()
            })
            PcmBuffer(44_100, 1, false, completeFile = file).use { pcm ->
                assertTrue(pcm.decodeDone)
                assertEquals(4_000, pcm.frames)
                assertEquals(0, pcm.retainedStartFrame())
                val scratch = DoubleArray(1)
                pcm.frame(1_234, 1, scratch)
                assertEquals(pcm.sample(1_234, 0), scratch[0])
                assertTrue(kotlin.math.abs(scratch[0]) > 0.01)
                assertEquals(2, pcm.copyFrames(1_234, 1)?.size)
            }
            assertTrue(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test fun completeFileBufferIsNotSpillBackpressured() {
        val file = File.createTempFile("timbre-long-", ".pcm")
        try {
            file.writeBytes(ByteArray(200_000))
            val pcm = PcmBuffer(44_100, 1, false, completeFile = file)
            assertTrue(pcm.frames == 100_000)
            assertTrue(!pcm.isDiskBacked)
            assertTrue(pcm.copyFrames(99_999, 1) != null)
            pcm.close()
            assertTrue(file.exists())
        } finally { file.delete() }
    }
}
