package com.sky.siplink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RecordingStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    /**
     * One second of sound in a WAV file of 8-bit PCM: a file the store reads, and one
     * [AudioTranscoder] refuses before it asks anything of the platform, so the recording is kept
     * as the WAV file it is.
     */
    private fun unconvertible(): ByteArray {
        val rate = 8_000
        val buffer = ByteBuffer.allocate(HEAD + rate).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(HEAD - 8 + rate).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate).putShort(1).putShort(8)
        buffer.put("data".toByteArray()).putInt(rate)
        return buffer.array()
    }

    @Test
    fun `a recording kept as a WAV file is still there after the next start`() {
        val directory = folder.newFolder("recordings")
        val store = RecordingStore(directory) { KEEP }
        // Its start looks through the directory, on its own thread: over before the call is recorded, as in the app.
        store.idle()
        val path = store.newPath()
        File(path).writeBytes(unconvertible())
        store.begin(path, RecordingStore.CallFacts(number = "1002", name = "前台", incoming = true, line = "1001", startedAt = 1_000))
        store.finish(path)
        store.idle()

        val kept = store.recordings.value.single()
        assertEquals("It was converted, which this test does not expect", File(path).name, kept.file)
        assertEquals("前台", kept.name)
        assertEquals(1000L, kept.durationMs)

        // The next start comes across the WAV file again: it is the recording, not what a crash left behind.
        val next = RecordingStore(directory) { KEEP }
        next.idle()
        assertTrue("The file of the recording was removed", File(path).isFile)
        assertEquals(listOf(kept), next.recordings.value)
    }

    private companion object {
        const val HEAD = 44
        const val KEEP = 100
    }
}
