package com.example.interpreter.audio

/**
 * Pure Kotlin representation of [android.media.AudioDeviceInfo] so device-selection
 * logic can be unit tested without Android framework mocks (AudioDeviceInfo is final).
 */
data class AudioDeviceDescriptor(
    val type: Int,
    val id: Int,
    val productName: String,
)

enum class OutputTransport(val label: String) {
    A2DP("A2DP"),
    LE_AUDIO("LE Audio"),
}

data class OutputSelection(
    val device: AudioDeviceDescriptor,
    val transport: OutputTransport,
)

object DeviceSelector {
    // Values match android.media.AudioDeviceInfo constants.
    const val TYPE_BUILTIN_EARPIECE = 1
    const val TYPE_BUILTIN_SPEAKER = 2
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_WIRED_HEADPHONES = 4
    const val TYPE_BLUETOOTH_SCO = 7
    const val TYPE_BLUETOOTH_A2DP = 8
    const val TYPE_TELEPHONY = 18
    const val TYPE_BUILTIN_MIC = 15
    const val TYPE_USB_DEVICE = 11
    const val TYPE_USB_HEADSET = 22
    const val TYPE_BLE_HEADSET = 26
    const val TYPE_BLE_SPEAKER = 27

    fun selectBuiltInMic(inputs: List<AudioDeviceDescriptor>): AudioDeviceDescriptor? {
        return inputs.firstOrNull { it.type == TYPE_BUILTIN_MIC }
    }

    /**
     * Selects an accepted Bluetooth media output: A2DP first, then LE Audio headset (API 31+).
     * Never selects SCO, built-in speaker, or earpiece.
     */
    fun selectBluetoothOutput(outputs: List<AudioDeviceDescriptor>): OutputSelection? {
        val a2dp = outputs.firstOrNull { it.type == TYPE_BLUETOOTH_A2DP }
        if (a2dp != null) {
            return OutputSelection(a2dp, OutputTransport.A2DP)
        }
        val ble = outputs.firstOrNull { it.type == TYPE_BLE_HEADSET }
        if (ble != null) {
            return OutputSelection(ble, OutputTransport.LE_AUDIO)
        }
        return null
    }

    fun isAcceptedInput(device: AudioDeviceDescriptor?): Boolean {
        return device?.type == TYPE_BUILTIN_MIC
    }

    fun isAcceptedOutput(device: AudioDeviceDescriptor?): Boolean {
        return device?.type == TYPE_BLUETOOTH_A2DP || device?.type == TYPE_BLE_HEADSET
    }

    /**
     * Selects the phone's built-in speaker. Allowed ONLY for German playback in SPEAK_PLAYBACK
     * (never for English audio).
     */
    fun selectSpeaker(outputs: List<AudioDeviceDescriptor>): AudioDeviceDescriptor? {
        return outputs.firstOrNull { it.type == TYPE_BUILTIN_SPEAKER }
    }

    fun isSpeakerOutput(device: AudioDeviceDescriptor?): Boolean {
        return device?.type == TYPE_BUILTIN_SPEAKER
    }

    fun outputTransportForType(type: Int?): OutputTransport? {
        return when (type) {
            TYPE_BLUETOOTH_A2DP -> OutputTransport.A2DP
            TYPE_BLE_HEADSET -> OutputTransport.LE_AUDIO
            else -> null
        }
    }

    fun deviceTypeName(type: Int): String {
        return when (type) {
            TYPE_BUILTIN_EARPIECE -> "TYPE_BUILTIN_EARPIECE"
            TYPE_BUILTIN_SPEAKER -> "TYPE_BUILTIN_SPEAKER"
            TYPE_WIRED_HEADSET -> "TYPE_WIRED_HEADSET"
            TYPE_WIRED_HEADPHONES -> "TYPE_WIRED_HEADPHONES"
            TYPE_BLUETOOTH_SCO -> "TYPE_BLUETOOTH_SCO"
            TYPE_BLUETOOTH_A2DP -> "TYPE_BLUETOOTH_A2DP"
            TYPE_USB_DEVICE -> "TYPE_USB_DEVICE"
            TYPE_BUILTIN_MIC -> "TYPE_BUILTIN_MIC"
            TYPE_TELEPHONY -> "TYPE_TELEPHONY"
            TYPE_USB_HEADSET -> "TYPE_USB_HEADSET"
            TYPE_BLE_HEADSET -> "TYPE_BLE_HEADSET"
            TYPE_BLE_SPEAKER -> "TYPE_BLE_SPEAKER"
            else -> "TYPE_$type"
        }
    }

    fun formatDevice(device: AudioDeviceDescriptor?): String {
        if (device == null) return "None"
        val name = device.productName.ifBlank { "Unknown" }
        return "${deviceTypeName(device.type)} · $name"
    }
}
