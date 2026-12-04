package com.example.interpreter.translation

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WavHeaderParserTest {

    @Test
    fun `parses and strips standard 44-byte RIFF header`() {
        val pcm = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val header = ByteArray(44)
        // "RIFF"
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        // "WAVE"
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        // "fmt "
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16 // fmt chunk size
        header[20] = 1  // PCM
        header[22] = 1  // 1 channel
        // Sample rate 16000 = 0x00003E80 LE -> 80 3E 00 00
        header[24] = 0x80.toByte(); header[25] = 0x3E; header[26] = 0; header[27] = 0
        // Bits per sample = 16
        header[34] = 16
        // "data"
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = pcm.size.toByte()

        val parsed = WavHeaderParser.parseAndStrip(header + pcm)

        assertTrue(parsed.hasRiffHeader)
        assertEquals(16_000, parsed.sampleRateHz)
        assertEquals(1, parsed.channels)
        assertEquals(16, parsed.bitsPerSample)
        assertArrayEquals(pcm, parsed.pcmPayload)
    }

    @Test
    fun `passes raw pcm bytes through unchanged when no RIFF header`() {
        val raw = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val parsed = WavHeaderParser.parseAndStrip(raw)

        assertFalse(parsed.hasRiffHeader)
        assertNull(parsed.sampleRateHz)
        assertArrayEquals(raw, parsed.pcmPayload)
    }
}
