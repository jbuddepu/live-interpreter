#if os(iOS)
import AVFoundation
import Foundation
import InterpreterCore

/// Phase 6 iOS Audio Engine & Route-Toggle Risk Prototype.
/// - Input: prefers built-in mic (never HFP `.allowBluetooth`).
/// - English output: routes over Bluetooth A2DP (`.allowBluetoothA2DP`).
/// - German output: toggles `overrideOutputAudioPort(.speaker)` per utterance and restores `.none`.
@MainActor
public final class AudioRouteEngine: ObservableObject {
    @Published public private(set) var isRunning = false
    @Published public private(set) var isPlayingGermanOnSpeaker = false
    @Published public private(set) var activeOutputLabel = "Idle"
    @Published public private(set) var lastRouteSwitchMs: Int = 0

    private let session = AVAudioSession.sharedInstance()
    private let engine = AVAudioEngine()
    private let playerNode = AVAudioPlayerNode()
    private var converter: AVAudioConverter?
    private let targetFormat = AVAudioFormat(
        commonFormat: .pcmFormatInt16,
        sampleRate: 16_000,
        channels: 1,
        interleaved: true
    )!

    public init() {}

    public func configureSessionForListening() throws {
        // Never include `.allowBluetooth` (HFP) — only `.allowBluetoothA2DP` for clean 48 kHz A2DP output.
        try session.setCategory(
            .playAndRecord,
            mode: .default,
            options: [.allowBluetoothA2DP]
        )
        try session.setPreferredSampleRate(16_000)
        try session.setPreferredIOBufferDuration(0.02)

        if let builtInMic = session.availableInputs?.first(where: { $0.portType == .builtInMic }) {
            try session.setPreferredInput(builtInMic)
        }
        try session.overrideOutputAudioPort(.none)
        try session.setActive(true)
        refreshRouteLabel()
    }

    public func startMicCapture(onPcm16Chunk: @escaping @Sendable (Data) -> Void) throws {
        guard !isRunning else { return }
        try configureSessionForListening()

        let inputNode = engine.inputNode
        let hwFormat = inputNode.outputFormat(forBus: 0)
        converter = AVAudioConverter(from: hwFormat, to: targetFormat)

        if !engine.attachedNodes.contains(playerNode) {
            engine.attach(playerNode)
            engine.connect(playerNode, to: engine.mainMixerNode, format: nil)
        }

        inputNode.removeTap(onBus: 0)
        inputNode.installTap(onBus: 0, bufferSize: 1024, format: hwFormat) { [weak self] buffer, _ in
            guard let self, let converter = self.converter else { return }
            let ratio = 16_000.0 / hwFormat.sampleRate
            let frameCapacity = AVAudioFrameCount(Double(buffer.frameLength) * ratio) + 16
            guard let outBuf = AVAudioPCMBuffer(pcmFormat: self.targetFormat, frameCapacity: frameCapacity) else {
                return
            }

            var error: NSError?
            var consumed = false
            converter.convert(to: outBuf, error: &error) { _, outStatus in
                if consumed {
                    outStatus.pointee = .noDataNow
                    return nil
                }
                consumed = true
                outStatus.pointee = .haveData
                return buffer
            }

            if error == nil, let ch0 = outBuf.int16ChannelData?[0], outBuf.frameLength > 0 {
                let byteCount = Int(outBuf.frameLength) * MemoryLayout<Int16>.size
                let data = Data(bytes: ch0, count: byteCount)
                onPcm16Chunk(data)
            }
        }

        engine.prepare()
        try engine.start()
        isRunning = true
    }

    public func stop() {
        engine.inputNode.removeTap(onBus: 0)
        playerNode.stop()
        engine.stop()
        try? session.overrideOutputAudioPort(.none)
        try? session.setActive(false, options: .notifyOthersOnDeactivation)
        isRunning = false
        isPlayingGermanOnSpeaker = false
        activeOutputLabel = "Idle"
    }

    /// Plays 16 kHz mono PCM16 audio, toggling `overrideOutputAudioPort(.speaker)` when requested,
    /// and restoring A2DP (`.none`) cleanly after playback finishes.
    public func playGerman(pcm16Data: Data, routeMode: SpeakerFallbackMode) async {
        guard !pcm16Data.isEmpty else { return }
        let start = Date()
        let shouldOverrideSpeaker = (routeMode != .earbudsOnly)

        if shouldOverrideSpeaker {
            try? session.overrideOutputAudioPort(.speaker)
            isPlayingGermanOnSpeaker = true
            refreshRouteLabel()
        }
        lastRouteSwitchMs = Int(Date().timeIntervalSince(start) * 1000)

        let floatFormat = AVAudioFormat(standardFormatWithSampleRate: 16_000, channels: 1)!
        let frameCount = AVAudioFrameCount(pcm16Data.count / 2)
        guard let buffer = AVAudioPCMBuffer(pcmFormat: floatFormat, frameCapacity: frameCount),
              let dst = buffer.floatChannelData?[0] else {
            restoreA2DP(shouldRestore: shouldOverrideSpeaker)
            return
        }
        buffer.frameLength = frameCount

        pcm16Data.withUnsafeBytes { raw in
            let samples = raw.bindMemory(to: Int16.self)
            for i in 0..<Int(frameCount) {
                // Normalize/boost cleanly to [-1.0, 1.0]
                let normalized = Float(samples[i]) / 32768.0
                dst[i] = max(-0.98, min(0.98, normalized * 2.2))
            }
        }

        await withCheckedContinuation { continuation in
            if !playerNode.isPlaying {
                playerNode.play()
            }
            playerNode.scheduleBuffer(buffer) {
                continuation.resume()
            }
        }

        restoreA2DP(shouldRestore: shouldOverrideSpeaker)
    }

    private func restoreA2DP(shouldRestore: Bool) {
        if shouldRestore {
            try? session.overrideOutputAudioPort(.none)
        }
        isPlayingGermanOnSpeaker = false
        refreshRouteLabel()
    }

    private func refreshRouteLabel() {
        let outputs = session.currentRoute.outputs.map { $0.portType.rawValue }.joined(separator: ", ")
        activeOutputLabel = outputs.isEmpty ? "None" : outputs
    }
}
#endif
