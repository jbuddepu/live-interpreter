package com.example.interpreter.translation

import java.util.ArrayDeque

data class QueuedAudioChunk(
    val pcmBytes: ByteArray,
    val segmentId: Long = -1L,
)

data class EnqueueResult(
    val bufferedMs: Long,
    val droppedOverflow: Boolean,
    val droppedMs: Long,
)

/**
 * Thread-safe jitter queue for 16 kHz mono PCM16 TTS audio.
 * Waits until [prebufferMs] is buffered before releasing chunks,
 * and drops oldest backlog if queue exceeds [maxBacklogMs].
 */
class AudioJitterQueue(
    private val sampleRateHz: Int = 16_000,
    private val bytesPerSample: Int = 2,
    private val channels: Int = 1,
    private val prebufferMs: Long = 80L,
    private val maxBacklogMs: Long = 10_000L, // Last-resort drop cap; speed control handles >3s
) {
    private val bytesPerSecond: Long = sampleRateHz.toLong() * bytesPerSample * channels
    private val prebufferBytes: Long = (prebufferMs * bytesPerSecond) / 1000L
    private val maxBacklogBytes: Long = (maxBacklogMs * bytesPerSecond) / 1000L

    private val lock = Any()
    private val queue = ArrayDeque<QueuedAudioChunk>()
    private var bufferedBytes: Long = 0L
    private var isPrimed: Boolean = false
    private var peakBacklogMs: Long = 0L
    private var totalDroppedMs: Long = 0L

    fun enqueue(pcmBytes: ByteArray, segmentId: Long = -1L): EnqueueResult {
        if (pcmBytes.isEmpty()) {
            return EnqueueResult(bufferedMs(), droppedOverflow = false, droppedMs = 0L)
        }
        synchronized(lock) {
            queue.addLast(QueuedAudioChunk(pcmBytes, segmentId))
            bufferedBytes += pcmBytes.size

            val curMs = bytesToMs(bufferedBytes)
            if (curMs > peakBacklogMs) {
                peakBacklogMs = curMs
            }

            var droppedBytes = 0L
            while (bufferedBytes > maxBacklogBytes && queue.size > 1) {
                val removed = queue.removeFirst()
                bufferedBytes -= removed.pcmBytes.size
                droppedBytes += removed.pcmBytes.size
            }
            val droppedMs = bytesToMs(droppedBytes)
            totalDroppedMs += droppedMs

            return EnqueueResult(
                bufferedMs = bytesToMs(bufferedBytes),
                droppedOverflow = droppedBytes > 0L,
                droppedMs = droppedMs,
            )
        }
    }

    fun maxBacklogMs(): Long = synchronized(lock) { peakBacklogMs }

    fun totalDroppedMs(): Long = synchronized(lock) { totalDroppedMs }

    fun resetMetrics() {
        synchronized(lock) {
            peakBacklogMs = 0L
            totalDroppedMs = 0L
        }
    }

    fun pollForPlayback(): QueuedAudioChunk? {
        synchronized(lock) {
            if (queue.isEmpty()) {
                isPrimed = false
                return null
            }
            if (!isPrimed) {
                if (bufferedBytes < prebufferBytes) {
                    return null
                }
                isPrimed = true
            }
            val chunk = queue.removeFirst()
            bufferedBytes -= chunk.pcmBytes.size
            if (queue.isEmpty()) {
                isPrimed = false
            }
            return chunk
        }
    }

    fun flush() {
        synchronized(lock) {
            queue.clear()
            bufferedBytes = 0L
            isPrimed = false
        }
    }

    fun bufferedMs(): Long {
        synchronized(lock) {
            return bytesToMs(bufferedBytes)
        }
    }

    private fun bytesToMs(bytes: Long): Long {
        return (bytes * 1000L) / bytesPerSecond
    }
}
