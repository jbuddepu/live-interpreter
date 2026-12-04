package com.example.interpreter.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSelectorTest {

    @Test
    fun `selectBuiltInMic picks TYPE_BUILTIN_MIC and ignores bluetooth or wired mics`() {
        val inputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_SCO, 10, "Earbuds HFP"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_WIRED_HEADSET, 11, "USB-C Dongle"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_MIC, 12, "Phone Bottom Mic"),
        )

        val selected = DeviceSelector.selectBuiltInMic(inputs)

        assertEquals(12, selected?.id)
        assertEquals(DeviceSelector.TYPE_BUILTIN_MIC, selected?.type)
        assertTrue(DeviceSelector.isAcceptedInput(selected))
    }

    @Test
    fun `selectBuiltInMic returns null when built-in mic is missing`() {
        val inputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_SCO, 10, "Earbuds HFP"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_TELEPHONY, 14, "Modem"),
        )

        val selected = DeviceSelector.selectBuiltInMic(inputs)

        assertNull(selected)
        assertFalse(DeviceSelector.isAcceptedInput(selected))
    }

    @Test
    fun `selectBluetoothOutput picks A2DP and ignores speaker earpiece and SCO`() {
        val outputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_EARPIECE, 1, "Earpiece"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_SPEAKER, 2, "Speaker"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_SCO, 3, "Earbuds SCO"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_A2DP, 4, "Sony WH-1000XM5"),
        )

        val selection = DeviceSelector.selectBluetoothOutput(outputs)

        assertEquals(4, selection?.device?.id)
        assertEquals(OutputTransport.A2DP, selection?.transport)
        assertEquals("A2DP", selection?.transport?.label)
        assertTrue(DeviceSelector.isAcceptedOutput(selection?.device))
    }

    @Test
    fun `selectBluetoothOutput accepts LE Audio BLE_HEADSET with distinct label when no A2DP`() {
        val outputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_SPEAKER, 2, "Speaker"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_SCO, 3, "Earbuds SCO"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLE_HEADSET, 5, "Pixel Buds Pro LE"),
        )

        val selection = DeviceSelector.selectBluetoothOutput(outputs)

        assertEquals(5, selection?.device?.id)
        assertEquals(OutputTransport.LE_AUDIO, selection?.transport)
        assertEquals("LE Audio", selection?.transport?.label)
        assertTrue(DeviceSelector.isAcceptedOutput(selection?.device))
    }

    @Test
    fun `selectBluetoothOutput returns null when only speaker or SCO is present`() {
        val outputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_EARPIECE, 1, "Earpiece"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_SPEAKER, 2, "Speaker"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_SCO, 3, "Earbuds SCO"),
        )

        val selection = DeviceSelector.selectBluetoothOutput(outputs)

        assertNull(selection)
        assertFalse(DeviceSelector.isAcceptedOutput(outputs[1]))
        assertFalse(DeviceSelector.isAcceptedOutput(outputs[2]))
    }

    @Test
    fun `selectSpeaker picks TYPE_BUILTIN_SPEAKER and isAcceptedOutput rejects speaker for English`() {
        val outputs = listOf(
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_EARPIECE, 1, "Earpiece"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BUILTIN_SPEAKER, 2, "Phone Speaker"),
            AudioDeviceDescriptor(DeviceSelector.TYPE_BLUETOOTH_A2DP, 4, "realme Buds T300"),
        )

        val speaker = DeviceSelector.selectSpeaker(outputs)
        assertEquals(2, speaker?.id)
        assertTrue(DeviceSelector.isSpeakerOutput(speaker))
        // English output must NEVER accept speaker
        assertFalse(DeviceSelector.isAcceptedOutput(speaker))

        // Speaker route guard rejects Bluetooth A2DP/SCO and accepts only TYPE_BUILTIN_SPEAKER
        assertTrue(SpeakerPlaybackHelper.verifySpeakerRoute(speaker))
        assertFalse(SpeakerPlaybackHelper.verifySpeakerRoute(outputs[2]))
        assertFalse(SpeakerPlaybackHelper.verifySpeakerRoute(null))
    }
}
