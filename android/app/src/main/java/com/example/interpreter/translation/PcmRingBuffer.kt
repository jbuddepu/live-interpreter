package com.example.interpreter.translation

/**
 * Fixed-capacity ring buffer storing the most recent ~2 s of 16 kHz mono PCM16 audio
 * so proactive recognizer restarts can replay recent speech without losing words.
 */
class PcmRingBuffer(
    private val capacityBytes: Int = 16_000 * 2 * 2, // 2 seconds at 16 kHz mono PCM16
) {
    private val buffer = ByteArray(capacityBytes)
    private var writePos = 0
    private var size = 0
    private val lock = Any()

    fun write(data: ByteArray, length: Int = data.size) {
        if (length <= 0) return
        synchronized(lock) {
            if (length >= capacityBytes) {
                val start = length - capacityBytes
                System.arraycopy(data, start, buffer, 0, capacityBytes)
                writePos = 0
                size = capacityBytes
                return
            }
            val firstPart = minOf(length, capacityBytes - writePos)
            System.arraycopy(data, 0, buffer, writePos, firstPart)
            val remaining = length - firstPart
            if (remaining > 0) {
                System.arraycopy(data, firstPart, buffer, 0, remaining)
            }
            writePos = (writePos + length) % capacityBytes
            size = minOf(capacityBytes, size + length)
        }
    }

    fun snapshot(): ByteArray {
        synchronized(lock) {
            if (size == 0) return ByteArray(0)
            val out = ByteArray(size)
            val start = (writePos - size + capacityBytes) % capacityBytes
            val firstPart = minOf(size, capacityBytes - start)
            System.arraycopy(buffer, start, out, 0, firstPart)
            val remaining = size - firstPart
            if (remaining > 0) {
                System.arraycopy(buffer, 0, out, firstPart, remaining)
            }
            return out
        }
    }

    fun clear() {
        synchronized(lock) {
            writePos = 0
            size = 0
        }
    }
}
