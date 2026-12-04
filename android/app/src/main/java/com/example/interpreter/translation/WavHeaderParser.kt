package com.example.interpreter.translation

data class WavAudioFormat(
    val hasRiffHeader: Boolean,
    val sampleRateHz: Int?,
    val channels: Int?,
    val bitsPerSample: Int?,
    val pcmPayload: ByteArray,
)

object WavHeaderParser {
    private const val HEADER_SIZE = 44

    /**
     * Inspects synthesized audio bytes. If a standard RIFF/WAVE header is present,
     * parses sample rate, channels, and bits per sample, and strips the header
     * (locating the "data" chunk when present).
     */
    fun parseAndStrip(bytes: ByteArray): WavAudioFormat {
        if (bytes.size >= HEADER_SIZE &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        ) {
            val channels = readUInt16LE(bytes, 22)
            val sampleRate = readUInt32LE(bytes, 24).toInt()
            val bitsPerSample = readUInt16LE(bytes, 34)
            val dataOffset = findDataPayloadOffset(bytes)
            val pcm = if (dataOffset < bytes.size) {
                bytes.copyOfRange(dataOffset, bytes.size)
            } else {
                ByteArray(0)
            }
            return WavAudioFormat(
                hasRiffHeader = true,
                sampleRateHz = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                pcmPayload = pcm,
            )
        }

        return WavAudioFormat(
            hasRiffHeader = false,
            sampleRateHz = null,
            channels = null,
            bitsPerSample = null,
            pcmPayload = bytes,
        )
    }

    private fun findDataPayloadOffset(bytes: ByteArray): Int {
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val isData = bytes[offset] == 'd'.code.toByte() &&
                bytes[offset + 1] == 'a'.code.toByte() &&
                bytes[offset + 2] == 't'.code.toByte() &&
                bytes[offset + 3] == 'a'.code.toByte()
            val chunkSize = readUInt32LE(bytes, offset + 4).toInt()
            if (isData) {
                return offset + 8
            }
            if (chunkSize < 0) break
            offset += 8 + chunkSize + (chunkSize and 1)
        }
        return HEADER_SIZE.coerceAtMost(bytes.size)
    }

    private fun readUInt16LE(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readUInt32LE(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    }
}
