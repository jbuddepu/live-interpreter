package com.example.interpreter.translation

import com.example.interpreter.audio.AudioDeviceDescriptor
import com.example.interpreter.audio.DeviceSelector
import com.example.interpreter.audio.OutputTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoicePreviewPlayerTest {

    @Test
    fun `refuses preview when no A2DP or LE Audio output is connected`() {
        val outputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_EARPIECE, 1, "Earpiece"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_SPEAKER, 2, "Speaker"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_SCO, 3, "Headset SCO"),
        )

        assertNull(VoicePreviewPlayer.selectPreviewOutput(outputs))
    }

    @Test
    fun `allows preview when A2DP or LE Audio output is connected`() {
        val outputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_SPEAKER, 2, "Speaker"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_A2DP, 4, "realme Buds T300"),
        )

        val selected = VoicePreviewPlayer.selectPreviewOutput(outputs)
        assertEquals(4, selected?.device?.id)
        assertEquals(OutputTransport.A2DP, selected?.transport)
    }
}
