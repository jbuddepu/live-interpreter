import Foundation

public struct SpeechTokenResponse: Sendable, Equatable {
    public let token: String
    public let region: String
    public let expiresInSec: Int
}

public enum TokenClientError: Error, LocalizedError {
    case invalidUrl
    case httpError(Int, String)
    case emptyToken

    public var errorDescription: String? {
        switch self {
        case .invalidUrl: return "Invalid token URL"
        case .httpError(let code, let body): return "HTTP \(code): \(body)"
        case .emptyToken: return "Empty token returned"
        }
    }
}

public enum TokenClient {
    public static func fetchToken(
        baseUrl: String,
        appKey: String = "",
        azureKey: String = "",
        azureRegion: String = "eastasia"
    ) async throws -> SpeechTokenResponse {
        let cleanBase = baseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let isDefaultLocalhost = cleanBase.isEmpty
            || cleanBase == "http://127.0.0.1:8000"
            || cleanBase == "http://localhost:8000"

        if !azureKey.isEmpty && !azureRegion.isEmpty && isDefaultLocalhost {
            return try await fetchDirectAzureToken(azureKey: azureKey, azureRegion: azureRegion)
        }

        do {
            return try await fetchFromBackend(cleanBase: cleanBase, appKey: appKey)
        } catch {
            if !azureKey.isEmpty && !azureRegion.isEmpty {
                return try await fetchDirectAzureToken(azureKey: azureKey, azureRegion: azureRegion)
            }
            throw error
        }
    }

    private static func fetchDirectAzureToken(
        azureKey: String,
        azureRegion: String
    ) async throws -> SpeechTokenResponse {
        guard let url = URL(string: "https://\(azureRegion).api.cognitive.microsoft.com/sts/v1.0/issueToken") else {
            throw TokenClientError.invalidUrl
        }
        var request = URLRequest(url: url, timeoutInterval: 8)
        request.httpMethod = "POST"
        request.setValue(azureKey, forHTTPHeaderField: "Ocp-Apim-Subscription-Key")
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        let code = (response as? HTTPURLResponse)?.statusCode ?? -1
        let body = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard (200...299).contains(code), !body.isEmpty else {
            throw TokenClientError.httpError(code, body)
        }
        return SpeechTokenResponse(token: body, region: azureRegion, expiresInSec: 540)
    }

    private static func fetchFromBackend(
        cleanBase: String,
        appKey: String
    ) async throws -> SpeechTokenResponse {
        guard let url = URL(string: "\(cleanBase)/token") else {
            throw TokenClientError.invalidUrl
        }
        var request = URLRequest(url: url, timeoutInterval: 8)
        request.httpMethod = "GET"
        if !appKey.isEmpty {
            request.setValue(appKey, forHTTPHeaderField: "X-App-Key")
        }
        let (data, response) = try await URLSession.shared.data(for: request)
        let code = (response as? HTTPURLResponse)?.statusCode ?? -1
        let body = String(data: data, encoding: .utf8) ?? ""
        guard (200...299).contains(code) else {
            throw TokenClientError.httpError(code, body)
        }
        struct Payload: Decodable {
            let token: String
            let region: String
            let expires_in: Int?
        }
        let decoded = try JSONDecoder().decode(Payload.self, from: data)
        guard !decoded.token.isEmpty else { throw TokenClientError.emptyToken }
        return SpeechTokenResponse(
            token: decoded.token,
            region: decoded.region,
            expiresInSec: decoded.expires_in ?? 540
        )
    }
}
