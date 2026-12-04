#if os(iOS)
import InterpreterCore
import SwiftUI

private extension Color {
    static let bgLight = Color(red: 0.957, green: 0.957, blue: 0.957)
    static let cardWhite = Color.white
    static let cardBlack = Color(red: 0.051, green: 0.051, blue: 0.051)
    static let borderSubtle = Color(red: 0.886, green: 0.886, blue: 0.886)
    static let textPrimary = Color(red: 0.067, green: 0.067, blue: 0.067)
    static let textMuted = Color(red: 0.420, green: 0.447, blue: 0.502)
    static let simpleMint = Color(red: 0.475, green: 0.922, blue: 0.541)
}

public struct ContentView: View {
    @StateObject private var audioEngine = AudioRouteEngine()
    @State private var settings = TranslationSettings()
    @State private var selectedMode: InterpreterMode = .pushToTalk
    @State private var entries: [SubtitleEntry] = []
    @State private var showTextControls = false
    @State private var showSettings = false
    @State private var isHoldingSpeak = false
    @State private var statusMessage: String?

    public init() {}

    public var body: some View {
        VStack(spacing: 10) {
            headerBar
            modeAndQuotaBar

            if audioEngine.isPlayingGermanOnSpeaker {
                banner("Playing German on iPhone speaker", bg: Color.orange.opacity(0.15), fg: .orange)
            }
            if let msg = statusMessage {
                banner(msg, bg: Color.red.opacity(0.12), fg: .red)
            }

            splitCardsArea

            if showTextControls {
                textSizeDrawer
            }

            bottomDock

            Text("Raise iPhone volume for the other person")
                .font(.caption2)
                .foregroundStyle(Color.textMuted)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(Color.bgLight.ignoresSafeArea())
        .sheet(isPresented: $showSettings) {
            SettingsSheet(settings: $settings)
        }
    }

    private var headerBar: some View {
        HStack {
            HStack(spacing: 7) {
                Circle()
                    .fill(audioEngine.isRunning ? Color.green : Color.gray)
                    .frame(width: 8, height: 8)
                Text(audioEngine.isRunning ? "Listening" : "Idle")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Color.textPrimary)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(Color.cardWhite, in: Capsule())
            .overlay(Capsule().stroke(Color.borderSubtle, lineWidth: 1))

            Spacer()

            Button("Settings") { showSettings = true }
                .font(.caption.weight(.medium))
                .foregroundStyle(Color.textPrimary)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(Color.cardWhite, in: Capsule())
                .overlay(Capsule().stroke(Color.borderSubtle, lineWidth: 1))
        }
    }

    private var modeAndQuotaBar: some View {
        HStack(spacing: 8) {
            HStack(spacing: 2) {
                ForEach(InterpreterMode.allCases, id: \.self) { mode in
                    Button {
                        selectedMode = mode
                        settings.handsFreeEnabled = (mode == .handsFree)
                    } label: {
                        Text(mode.rawValue)
                            .font(.caption2.weight(selectedMode == mode ? .semibold : .medium))
                            .foregroundStyle(selectedMode == mode ? Color.white : Color.textMuted)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                            .background(selectedMode == mode ? Color.cardBlack : Color.clear, in: Capsule())
                    }
                }
            }
            .padding(3)
            .background(Color.cardWhite, in: Capsule())
            .overlay(Capsule().stroke(Color.borderSubtle, lineWidth: 1))

            Text(audioEngine.activeOutputLabel)
                .font(.system(size: 10, design: .monospaced))
                .foregroundStyle(Color.textMuted)
                .lineLimit(1)
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .background(Color.cardWhite, in: RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.borderSubtle, lineWidth: 1))
        }
    }

    private var splitCardsArea: some View {
        ZStack {
            VStack(spacing: 8) {
                // Top White Card
                VStack(alignment: .leading, spacing: 10) {
                    Text("From · German")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(Color.textPrimary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(Color.bgLight, in: Capsule())
                        .overlay(Capsule().stroke(Color.borderSubtle, lineWidth: 1))

                    ScrollView {
                        if entries.isEmpty {
                            Text(audioEngine.isRunning ? "Listening..." : "Tap Start and speak German or English.")
                                .font(.system(size: max(15, settings.subtitleFontSizePt * 0.88)))
                                .foregroundStyle(Color.textMuted)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        } else {
                            VStack(alignment: .leading, spacing: 8) {
                                ForEach(entries) { entry in
                                    Text(entry.sourceText)
                                        .font(.system(size: max(15, settings.subtitleFontSizePt * 0.85)))
                                        .foregroundStyle(Color.textPrimary)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                            }
                        }
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color.cardWhite, in: RoundedRectangle(cornerRadius: 24))
                .overlay(RoundedRectangle(cornerRadius: 24).stroke(Color.borderSubtle, lineWidth: 1))

                // Bottom Jet-Black Card
                VStack(alignment: .leading, spacing: 10) {
                    Text("To · English")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(Color.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(Color(white: 0.14), in: Capsule())

                    ScrollView {
                        if entries.isEmpty {
                            Text("Drücken Sie Start und sprechen Sie Deutsch oder Englisch.")
                                .font(.system(size: max(15, settings.subtitleFontSizePt * 0.88)))
                                .foregroundStyle(Color.gray)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        } else {
                            VStack(alignment: .leading, spacing: 10) {
                                ForEach(entries) { entry in
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(entry.translatedText)
                                            .font(.system(size: settings.subtitleFontSizePt, weight: .semibold))
                                            .foregroundStyle(Color.white)
                                        if let simple = entry.simpleEnglish {
                                            Text("Simple: \(simple)")
                                                .font(.system(size: max(14, settings.subtitleFontSizePt * 0.78)))
                                                .foregroundStyle(Color.simpleMint)
                                        }
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                }
                            }
                        }
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color.cardBlack, in: RoundedRectangle(cornerRadius: 24))
            }

            Button {
                settings.handsFreeEnabled.toggle()
                selectedMode = settings.handsFreeEnabled ? .handsFree : .pushToTalk
            } label: {
                Text("⇄")
                    .font(.headline.bold())
                    .foregroundStyle(Color.white)
                    .frame(width: 44, height: 44)
                    .background(Color.cardBlack, in: Circle())
                    .overlay(Circle().stroke(Color.bgLight, lineWidth: 3))
            }
        }
    }

    private var textSizeDrawer: some View {
        HStack(spacing: 10) {
            Text("Size").font(.caption).foregroundStyle(Color.textMuted)
            Slider(value: $settings.subtitleFontSizePt, in: 16...32, step: 1)
                .tint(Color.cardBlack)
            Text("\(Int(settings.subtitleFontSizePt))pt")
                .font(.caption.monospaced())
                .foregroundStyle(Color.textPrimary)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(Color.cardWhite, in: RoundedRectangle(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(Color.borderSubtle, lineWidth: 1))
    }

    private var bottomDock: some View {
        HStack(spacing: 8) {
            Button {
                showTextControls.toggle()
            } label: {
                Text("Tt")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(showTextControls ? Color.white : Color.textPrimary)
                    .frame(width: 44, height: 44)
                    .background(showTextControls ? Color.cardBlack : Color.bgLight, in: Circle())
                    .overlay(Circle().stroke(Color.borderSubtle, lineWidth: 1))
            }

            Button {
                if audioEngine.isRunning {
                    audioEngine.stop()
                } else {
                    do {
                        try audioEngine.startMicCapture { _ in }
                        statusMessage = nil
                    } catch {
                        statusMessage = error.localizedDescription
                    }
                }
            } label: {
                Text(audioEngine.isRunning ? "Stop" : "Start")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 46)
                    .background(audioEngine.isRunning ? Color.red : Color.cardBlack, in: Capsule())
            }

            Button {
                // Hold-to-speak prototype action; attaches to Azure Speech SDK in Xcode target.
            } label: {
                Text(isHoldingSpeak ? "Speaking…" : "Hold to Speak EN")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(audioEngine.isRunning && selectedMode != .listenOnly ? Color.white : Color.textMuted)
                    .frame(maxWidth: .infinity)
                    .frame(height: 46)
                    .background(
                        audioEngine.isRunning && selectedMode != .listenOnly
                            ? (isHoldingSpeak ? Color.orange : Color.cardBlack)
                            : Color.bgLight,
                        in: Capsule()
                    )
                    .overlay(Capsule().stroke(Color.borderSubtle, lineWidth: 1))
            }
            .disabled(!audioEngine.isRunning || selectedMode == .listenOnly)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(Color.cardWhite, in: Capsule())
        .overlay(Capsule().stroke(Color.borderSubtle, lineWidth: 1))
    }

    private func banner(_ text: String, bg: Color, fg: Color) -> some View {
        Text(text)
            .font(.caption.weight(.medium))
            .foregroundStyle(fg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(bg, in: RoundedRectangle(cornerRadius: 14))
    }
}

private struct SettingsSheet: View {
    @Binding var settings: TranslationSettings
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("Voices") {
                    Picker("English Voice", selection: $settings.englishVoice) {
                        ForEach(VoiceGender.allCases, id: \.self) { v in
                            Text(v.label).tag(v)
                        }
                    }
                    Picker("German Voice", selection: $settings.germanVoice) {
                        ForEach(GermanVoice.allCases, id: \.self) { v in
                            Text(v.label).tag(v)
                        }
                    }
                }
                Section("Modes") {
                    Toggle("Simple-English subtitles", isOn: $settings.simpleEnglishEnabled)
                    Toggle("Hands-Free DE↔EN", isOn: $settings.handsFreeEnabled)
                    Picker("iOS Speaker Route", selection: $settings.speakerRouteMode) {
                        ForEach(SpeakerFallbackMode.allCases, id: \.self) { mode in
                            Text(mode.rawValue).tag(mode)
                        }
                    }
                }
                Section("Backend / Azure") {
                    TextField("Backend URL", text: $settings.backendBaseUrl)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("Direct Azure Key (optional)", text: $settings.directAzureKey)
                    TextField("Region", text: $settings.directAzureRegion)
                        .textInputAutocapitalization(.never)
                }
            }
            .navigationTitle("Settings")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}
#endif
