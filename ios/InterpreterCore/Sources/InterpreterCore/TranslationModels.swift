import Foundation

public enum VoiceGender: String, CaseIterable, Codable, Sendable {
    case femaleJenny = "en-US-JennyNeural"
    case femaleAria = "en-US-AriaNeural"
    case femaleSonia = "en-GB-SoniaNeural"
    case maleGuy = "en-US-GuyNeural"
    case maleDavis = "en-US-DavisNeural"
    case maleRyan = "en-GB-RyanNeural"

    public var label: String {
        switch self {
        case .femaleJenny: return "Female · Jenny (US)"
        case .femaleAria: return "Female · Aria (US)"
        case .femaleSonia: return "Female · Sonia (UK)"
        case .maleGuy: return "Male · Guy (US)"
        case .maleDavis: return "Male · Davis (US)"
        case .maleRyan: return "Male · Ryan (UK)"
        }
    }
}

public enum GermanVoice: String, CaseIterable, Codable, Sendable {
    case katja = "de-DE-KatjaNeural"
    case conrad = "de-DE-ConradNeural"

    public var label: String {
        switch self {
        case .katja: return "Female · Katja (DE)"
        case .conrad: return "Male · Conrad (DE)"
        }
    }
}

public enum InterpreterMode: String, CaseIterable, Codable, Sendable {
    case listenOnly = "Listen"
    case pushToTalk = "Speak"
    case handsFree = "Hands-Free"
}

public enum ConversationMode: String, Sendable {
    case listen
    case speakCapture
    case speakPlayback
}

public enum SpeakerFallbackMode: String, CaseIterable, Codable, Sendable {
    case toggleSpeakerPerUtterance = "Toggle Speaker (iPhone Speaker for DE, Earbuds for EN)"
    case earbudsOnly = "Earbuds Only (No route switch)"
    case speakerOnly = "Phone Speaker Only"
}

public struct SubtitleEntry: Identifiable, Equatable, Sendable {
    public let id: UUID
    public let sourceText: String
    public let translatedText: String
    public let simpleEnglish: String?
    public let isUserEnglish: Bool
    public let directionLabel: String?

    public init(
        id: UUID = UUID(),
        sourceText: String,
        translatedText: String,
        simpleEnglish: String? = nil,
        isUserEnglish: Bool = false,
        directionLabel: String? = nil
    ) {
        self.id = id
        self.sourceText = sourceText
        self.translatedText = translatedText
        self.simpleEnglish = simpleEnglish
        self.isUserEnglish = isUserEnglish
        self.directionLabel = directionLabel
    }
}

public struct TranslationSettings: Codable, Equatable, Sendable {
    public var backendBaseUrl: String = "http://127.0.0.1:8000"
    public var appApiKey: String = ""
    public var directAzureKey: String = ""
    public var directAzureRegion: String = "eastasia"
    public var segmentationSilenceMs: Int = 350
    public var initialSilenceMs: Int = 5000
    public var englishVoice: VoiceGender = .maleGuy
    public var germanVoice: GermanVoice = .katja
    public var speechSpeed: Double = 1.0
    public var subtitleFontSizePt: Double = 20.0
    public var simpleEnglishEnabled: Bool = false
    public var handsFreeEnabled: Bool = false
    public var speakerRouteMode: SpeakerFallbackMode = .toggleSpeakerPerUtterance

    public init() {}
}
