import Foundation

public enum TranslationDirection: String, Codable, Sendable {
    case deToEn = "DE_TO_EN"
    case enToDe = "EN_TO_DE"

    public var label: String {
        switch self {
        case .deToEn: return "DE->EN"
        case .enToDe: return "EN->DE"
        }
    }
}

public struct UtteranceCandidate: Sendable, Equatable {
    public let direction: TranslationDirection
    public let sourceText: String
    public let translatedText: String
    public let confidence: Double
    public let detectedLang: String?
    public let timestampMs: Int64

    public init(
        direction: TranslationDirection,
        sourceText: String,
        translatedText: String,
        confidence: Double,
        detectedLang: String? = nil,
        timestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        self.direction = direction
        self.sourceText = sourceText
        self.translatedText = translatedText
        self.confidence = confidence
        self.detectedLang = detectedLang
        self.timestampMs = timestampMs
    }
}

public struct ArbiterDecision: Sendable, Equatable {
    public let winner: UtteranceCandidate?
    public let isUnclear: Bool
    public let scoreDe: Double
    public let scoreEn: Double
    public let droppedText: String?
    public let reason: String
}

/// Pure Swift 1:1 port of Android's HandsFreeArbiter.
public enum HandsFreeArbiter {
    private static let deStopwords: Set<String> = [
        "der", "die", "das", "den", "dem", "des", "und", "ist", "sind", "nicht", "ich", "wir",
        "sie", "es", "mir", "ihnen", "ein", "eine", "einen", "einem", "ja", "nein", "danke",
        "bitte", "guten", "tag", "heute", "morgen", "mit", "für", "auf", "wie", "geht", "können",
        "zum", "zur", "von", "zu", "haben", "sehr", "gut", "vielen", "dank", "hilfe", "nett", "bis",
    ]

    private static let enStopwords: Set<String> = [
        "the", "is", "are", "am", "and", "to", "you", "we", "they", "i", "not", "yes", "no",
        "hello", "thanks", "thank", "please", "today", "tomorrow", "with", "for", "on", "this",
        "that", "how", "doing", "very", "well", "could", "show", "way", "great", "day", "see",
        "welcome", "problem", "sorry",
    ]

    private static let germanChars = CharacterSet(charactersIn: "äöüß")

    public static func scoreCandidate(_ candidate: UtteranceCandidate) -> Double {
        var score = min(1.0, max(0.0, candidate.confidence))

        if let rawLid = candidate.detectedLang?.lowercased(), !rawLid.isEmpty {
            let expectedPrefix = candidate.direction == .deToEn ? "de" : "en"
            let oppositePrefix = candidate.direction == .deToEn ? "en" : "de"
            if rawLid.hasPrefix(expectedPrefix) {
                score += 0.15
            } else if rawLid.hasPrefix(oppositePrefix) {
                score -= 0.15
            }
        }

        let lower = candidate.sourceText.lowercased()
        let tokens = tokenizeAlpha(lower)
        let hasGermanChars = lower.unicodeScalars.contains { germanChars.contains($0) }
        let deHits = tokens.filter { deStopwords.contains($0) }.count + (hasGermanChars ? 1 : 0)
        let enHits = tokens.filter { enStopwords.contains($0) }.count

        if candidate.direction == .deToEn {
            if deHits > enHits {
                score += min(0.28, Double(deHits) * 0.07)
            } else if enHits > deHits {
                score -= min(0.20, Double(enHits) * 0.06)
            }
        } else {
            if enHits > deHits {
                score += min(0.28, Double(enHits) * 0.07)
            } else if deHits > enHits {
                score -= min(0.20, Double(deHits) * 0.06)
            }
        }

        let normSrc = normalizeAlnum(lower)
        let normTgt = normalizeAlnum(candidate.translatedText.lowercased())
        if normSrc.count >= 6 && normSrc == normTgt {
            score -= 0.25
        }

        return min(1.35, max(0.0, score))
    }

    public static func arbitrate(
        deCandidate: UtteranceCandidate?,
        enCandidate: UtteranceCandidate?,
        minMargin: Double = 0.08
    ) -> ArbiterDecision {
        if deCandidate == nil && enCandidate == nil {
            return ArbiterDecision(
                winner: nil,
                isUnclear: true,
                scoreDe: 0.0,
                scoreEn: 0.0,
                droppedText: nil,
                reason: "no_candidates"
            )
        }
        if let de = deCandidate, enCandidate == nil {
            let scoreDe = scoreCandidate(de)
            if scoreDe >= 0.35 {
                return ArbiterDecision(winner: de, isUnclear: false, scoreDe: scoreDe, scoreEn: 0.0, droppedText: nil, reason: "de_only")
            }
            return ArbiterDecision(winner: nil, isUnclear: true, scoreDe: scoreDe, scoreEn: 0.0, droppedText: de.sourceText, reason: "low_conf_de")
        }
        if let en = enCandidate, deCandidate == nil {
            let scoreEn = scoreCandidate(en)
            if scoreEn >= 0.35 {
                return ArbiterDecision(winner: en, isUnclear: false, scoreDe: 0.0, scoreEn: scoreEn, droppedText: nil, reason: "en_only")
            }
            return ArbiterDecision(winner: nil, isUnclear: true, scoreDe: 0.0, scoreEn: scoreEn, droppedText: en.sourceText, reason: "low_conf_en")
        }

        let de = deCandidate!
        let en = enCandidate!
        let scoreDe = scoreCandidate(de)
        let scoreEn = scoreCandidate(en)

        if abs(scoreDe - scoreEn) < minMargin {
            return ArbiterDecision(
                winner: nil,
                isUnclear: true,
                scoreDe: scoreDe,
                scoreEn: scoreEn,
                droppedText: "DE:'\(de.sourceText)' | EN:'\(en.sourceText)'",
                reason: "margin_too_close"
            )
        }

        if scoreDe > scoreEn {
            return ArbiterDecision(
                winner: de,
                isUnclear: false,
                scoreDe: scoreDe,
                scoreEn: scoreEn,
                droppedText: en.sourceText,
                reason: "de_higher_score"
            )
        } else {
            return ArbiterDecision(
                winner: en,
                isUnclear: false,
                scoreDe: scoreDe,
                scoreEn: scoreEn,
                droppedText: de.sourceText,
                reason: "en_higher_score"
            )
        }
    }

    private static func tokenizeAlpha(_ input: String) -> [String] {
        var result: [String] = []
        var current = ""
        for scalar in input.unicodeScalars {
            let isAllowed = (scalar.value >= 97 && scalar.value <= 122) || germanChars.contains(scalar)
            if isAllowed {
                current.unicodeScalars.append(scalar)
            } else if !current.isEmpty {
                result.append(current)
                current = ""
            }
        }
        if !current.isEmpty { result.append(current) }
        return result
    }

    private static func normalizeAlnum(_ input: String) -> String {
        var out = ""
        for scalar in input.unicodeScalars {
            let isAlphaNum = (scalar.value >= 97 && scalar.value <= 122)
                || (scalar.value >= 48 && scalar.value <= 57)
                || germanChars.contains(scalar)
            if isAlphaNum {
                out.unicodeScalars.append(scalar)
            }
        }
        return out
    }
}
