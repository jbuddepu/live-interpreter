import Foundation
import Testing
@testable import InterpreterCore

@Suite("Shared HandsFreeArbiter Vector Suite")
struct HandsFreeArbiterTests {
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

    @Test("All shared arbiter JSON vectors match Android behavior")
    func sharedArbiterVectors() throws {
        let thisFile = URL(fileURLWithPath: #filePath)
        let repoRoot = thisFile
            .deletingLastPathComponent() // InterpreterCoreTests
            .deletingLastPathComponent() // Tests
            .deletingLastPathComponent() // InterpreterCore
            .deletingLastPathComponent() // ios
            .deletingLastPathComponent() // repo root
        let vectorsUrl = repoRoot.appendingPathComponent("shared/arbiter_test_vectors.json")
        let data = try Data(contentsOf: vectorsUrl)
        let suite = try JSONDecoder().decode(VectorSuite.self, from: data)

        #expect(!suite.vectors.isEmpty)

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

            #expect(decision.isUnclear == item.expectedUnclear, "Failed unclear check for \(item.name)")
            #expect(decision.winner?.direction.rawValue == item.expectedWinner, "Failed winner check for \(item.name)")
        }
    }
}
