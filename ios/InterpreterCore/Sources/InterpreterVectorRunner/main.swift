import Foundation
import InterpreterCore

private struct VectorCandidate: Decodable {
    let sourceText: String
    let translatedText: String
    let confidence: Double
    let detectedLang: String?
}

private struct VectorCase: Decodable {
    let name: String
    let de: VectorCandidate?
    let en: VectorCandidate?
    let expectedWinner: String?
    let expectedUnclear: Bool
}

private struct VectorSuite: Decodable {
    let minMargin: Double
    let vectors: [VectorCase]
}

@main
struct Runner {
    static func main() throws {
        let thisFile = URL(fileURLWithPath: #filePath)
        let repoRoot = thisFile
            .deletingLastPathComponent() // InterpreterVectorRunner
            .deletingLastPathComponent() // Sources
            .deletingLastPathComponent() // InterpreterCore
            .deletingLastPathComponent() // ios
            .deletingLastPathComponent() // repo root
        let vectorsUrl = repoRoot.appendingPathComponent("shared/arbiter_test_vectors.json")
        let data = try Data(contentsOf: vectorsUrl)
        let suite = try JSONDecoder().decode(VectorSuite.self, from: data)

        var passed = 0
        for item in suite.vectors {
            let de = item.de.map {
                UtteranceCandidate(
                    direction: .deToEn,
                    sourceText: $0.sourceText,
                    translatedText: $0.translatedText,
                    confidence: $0.confidence,
                    detectedLang: $0.detectedLang
                )
            }
            let en = item.en.map {
                UtteranceCandidate(
                    direction: .enToDe,
                    sourceText: $0.sourceText,
                    translatedText: $0.translatedText,
                    confidence: $0.confidence,
                    detectedLang: $0.detectedLang
                )
            }

            let decision = HandsFreeArbiter.arbitrate(
                deCandidate: de,
                enCandidate: en,
                minMargin: suite.minMargin
            )

            guard decision.isUnclear == item.expectedUnclear,
                  decision.winner?.direction.rawValue == item.expectedWinner else {
                fputs("FAIL \(item.name): got unclear=\(decision.isUnclear) winner=\(decision.winner?.direction.rawValue ?? "nil")\n", stderr)
                exit(1)
            }
            passed += 1
            print("PASS \(item.name) (de=\(String(format: "%.2f", decision.scoreDe)), en=\(String(format: "%.2f", decision.scoreEn)), reason=\(decision.reason))")
        }
        print("All \(passed)/\(suite.vectors.count) shared arbiter vectors passed!")
    }
}
