import Foundation

enum DeezerError: LocalizedError {
    case invalidResponse

    var errorDescription: String? {
        switch self {
        case .invalidResponse:
            return "Deezer returned an unexpected response."
        }
    }
}

enum DeezerClient {
    static func search(query: String) async throws -> [OnlineTrack] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }

        var components = URLComponents(string: "https://api.deezer.com/search")!
        components.queryItems = [
            URLQueryItem(name: "q", value: trimmed),
            URLQueryItem(name: "limit", value: "25"),
        ]
        guard let url = components.url else { return [] }

        var request = URLRequest(url: url)
        request.timeoutInterval = 20
        request.setValue(AppConfig.userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw DeezerError.invalidResponse
        }

        let decoded = try JSONDecoder().decode(SearchResponse.self, from: data)
        return decoded.data.compactMap { item in
            guard let preview = item.preview, preview.hasPrefix("https://") else { return nil }
            return track(from: item, preview: preview)
        }
    }

    static func track(id: Int) async throws -> OnlineTrack {
        guard let url = URL(string: "https://api.deezer.com/track/\(id)") else {
            throw DeezerError.invalidResponse
        }
        var request = URLRequest(url: url)
        request.timeoutInterval = 20
        request.setValue(AppConfig.userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw DeezerError.invalidResponse
        }
        let item = try JSONDecoder().decode(Item.self, from: data)
        guard let preview = item.preview, preview.hasPrefix("https://") else {
            throw DeezerError.invalidResponse
        }
        return track(from: item, preview: preview)
    }

    private static func track(from item: Item, preview: String) -> OnlineTrack {
        OnlineTrack(
            id: item.id,
            title: item.title ?? "Unknown title",
            artist: item.artist?.name ?? "Unknown artist",
            album: item.album?.title ?? "Unknown album",
            duration: Double(item.duration ?? 30),
            previewURL: preview
        )
    }

    private struct SearchResponse: Decodable {
        let data: [Item]
    }

    private struct Item: Decodable {
        let id: Int
        let title: String?
        let duration: Int?
        let preview: String?
        let artist: Artist?
        let album: Album?
    }

    private struct Artist: Decodable {
        let name: String?
    }

    private struct Album: Decodable {
        let title: String?
    }
}
