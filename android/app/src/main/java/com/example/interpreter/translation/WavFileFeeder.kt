package com.example.interpreter.translation

import com.example.interpreter.audio.AudioLogger
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Feeds a 16 kHz mono PCM16 WAV file in real-time 100 ms chunks (1600 samples)
 * for repeatable Phase 3 testing (debug builds only).
 */
object WavFileFeeder {
    private const val CHUNK_SAMPLES = 1_600 // 100 ms at 16 kHz
    private const val CHUNK_MS = 100L

    fun feedFileLoop(
        wavFile: File,
        loops: Int,
        isRunning: () -> Boolean,
        isPaused: () -> Boolean,
        onChunk: (ShortArray, Int) -> Unit,
        onCompleted: () -> Unit,
    ) {
        val raw = try {
            wavFile.readBytes()
        } catch (e: Exception) {
            AudioLogger.e("Failed to read test WAV ${wavFile.name}", e)
            onCompleted()
            return
        }

        val parsed = WavHeaderParser.parseAndStrip(raw)
        if (parsed.hasRiffHeader) {
            AudioLogger.i(
                "FileTest WAV '${wavFile.name}': rate=${parsed.sampleRateHz}Hz, " +
                    "ch=${parsed.channels}, bits=${parsed.bitsPerSample}, payload=${parsed.pcmPayload.size}B"
            )
        }
        val pcmBytes = parsed.pcmPayload
        if (pcmBytes.size < 2) {
            AudioLogger.e("FileTest WAV '${wavFile.name}' has no PCM payload")
            onCompleted()
            return
        }

        val totalSamples = pcmBytes.size / 2
        val shortBuffer = ShortArray(totalSamples)
        ByteBuffer.wrap(pcmBytes, 0, totalSamples * 2)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
            .get(shortBuffer)

        val chunkBuf = ShortArray(CHUNK_SAMPLES)
        val safeLoops = loops.coerceAtLeast(1)

        for (loopIdx in 1..safeLoops) {
            if (!isRunning()) break
            AudioLogger.i("FileTest loop $loopIdx/$safeLoops started (${wavFile.name})")
            var offset = 0
            var nextTickNs = System.nanoTime()

            while (offset < totalSamples && isRunning()) {
                while (isRunning() && isPaused()) {
                    try {
                        Thread.sleep(50)
                        nextTickNs = System.nanoTime()
                    } catch (_: InterruptedException) {
                        return
                    }
                }
                if (!isRunning()) break

                val count = minOf(CHUNK_SAMPLES, totalSamples - offset)
                System.arraycopy(shortBuffer, offset, chunkBuf, 0, count)
                onChunk(chunkBuf, count)
                offset += count

                nextTickNs += CHUNK_MS * 1_000_000L
                val sleepNs = nextTickNs - System.nanoTime()
                if (sleepNs > 1_000_000L) {
                    try {
                        Thread.sleep(sleepNs / 1_000_000L)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        }
        AudioLogger.i("FileTest playback finished (${wavFile.name})")
        onCompleted()
    }
}
