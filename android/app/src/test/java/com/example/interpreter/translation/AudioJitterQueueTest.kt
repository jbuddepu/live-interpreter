package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioJitterQueueTest {

    @Test
    fun `waits for 150ms prebuffer before releasing playback chunks`() {
        val queue = AudioJitterQueue(prebufferMs = 150L, maxBacklogMs = 3_000L)
        // 16 kHz mono PCM16 = 32 bytes/ms -> 100 ms = 3200 bytes
        val chunk100ms = ByteArray(3_200) { 1 }
        val chunk60ms = ByteArray(1_920) { 2 }

        val res1 = queue.enqueue(chunk100ms, segmentId = 1L)
        assertEquals(100L, res1.bufferedMs)
        assertNull(queue.pollForPlayback())

        val res2 = queue.enqueue(chunk60ms, segmentId = 1L)
        assertEquals(160L, res2.bufferedMs)

        val first = queue.pollForPlayback()
        assertNotNull(first)
        assertEquals(3_200, first?.pcmBytes?.size)

        val second = queue.pollForPlayback()
        assertNotNull(second)
        assertEquals(1_920, second?.pcmBytes?.size)
        assertNull(queue.pollForPlayback())
    }

    @Test
    fun `drops oldest backlog when exceeding 3 seconds`() {
        val queue = AudioJitterQueue(prebufferMs = 150L, maxBacklogMs = 3_000L)
        // 1 second = 32,000 bytes
        val oneSecond = ByteArray(32_000)

        queue.enqueue(oneSecond, segmentId = 1L)
        queue.enqueue(oneSecond, segmentId = 2L)
        val r3 = queue.enqueue(oneSecond, segmentId = 3L)
        assertFalse(r3.droppedOverflow)

        val r4 = queue.enqueue(oneSecond, segmentId = 4L)
        assertTrue(r4.droppedOverflow)
        assertEquals(1_000L, r4.droppedMs)
        assertTrue(queue.bufferedMs() <= 3_000L)
    }

    @Test
    fun `flush clears all buffered audio immediately`() {
        val queue = AudioJitterQueue()
        queue.enqueue(ByteArray(6_400), segmentId = 1L)
        assertEquals(200L, queue.bufferedMs())

        queue.flush()

        assertEquals(0L, queue.bufferedMs())
        assertNull(queue.pollForPlayback())
    }
}
