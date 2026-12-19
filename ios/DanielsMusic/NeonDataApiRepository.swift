import Foundation

/// PostgREST-style Neon Data API client. Every request uses a short-lived
/// Better Auth JWT from NeonAuthRepository and relies on per-user RLS, so
/// payloads never include user_id.
final class NeonDataApiRepository {
    private let authRepository: NeonAuthRepository
    private let baseURL: URL?
    private let urlSession: URLSession
    private var cachedJwt: String?
    private var cachedJwtExpiresAtMs: Int64 = 0

    let isConfigured: Bool

    init(authRepository: NeonAuthRepository) {
        self.authRepository = authRepository
        let resolvedBaseURL = Self.normalizeBaseUrl(AppConfig.neonDataAPIURL)
        baseURL = resolvedBaseURL
        isConfigured = resolvedBaseURL != nil

        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.httpCookieAcceptPolicy = .never
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 25
        config.timeoutIntervalForResource = 35
        urlSession = URLSession(configuration: config)
    }

    func clearTokenCache() {
        cachedJwt = nil
        cachedJwtExpiresAtMs = 0
    }

    func pullAll() async throws -> RemoteSyncSnapshot {
        let favoritesResponse = try await execute(
            method: "GET",
            path: "favorites",
            query: [URLQueryItem(name: "select", value: "track_id,title,artist")]
        )
        let downloadsResponse = try await execute(
            method: "GET",
            path: "downloads",
            query: [URLQueryItem(name: "select", value: "track_id,title,artist")]
        )
        let playlistsResponse = try await execute(
            method: "GET",
            path: "playlists",
            query: [URLQueryItem(name: "select", value: "id,name")]
        )
        let playlistTracksResponse = try await execute(
            method: "GET",
            path: "playlist_tracks",
            query: [
                URLQueryItem(name: "select", value: "playlist_id,track_id,title,artist,position"),
                URLQueryItem(name: "order", value: "playlist_id.asc,position.asc"),
            ]
        )

        let favorites = parseTrackRows(try parseArray(favoritesResponse.body))
        let downloads = parseTrackRows(try parseArray(downloadsResponse.body))

        var playlists: [SyncPlaylistRow] = []
        for item in try parseArray(playlistsResponse.body) {
            guard let id = idLong(item, "id") else { continue }
            let rawName = stringValue(item, "name") ?? ""
            let name = rawName.isEmpty ? "Playlist" : rawName
            playlists.append(SyncPlaylistRow(id: id, name: name))
        }

        var playlistTracks: [SyncPlaylistTrackRow] = []
        let trackArray = try parseArray(playlistTracksResponse.body)
        for (index, item) in trackArray.enumerated() {
            guard let playlistId = idLong(item, "playlist_id"),
                  let trackId = stringValue(item, "track_id") else { continue }
            let rawTitle = stringValue(item, "title") ?? ""
            let rawArtist = stringValue(item, "artist") ?? ""
            let position = intValue(item, "position") ?? index
            playlistTracks.append(
                SyncPlaylistTrackRow(
                    playlistId: playlistId,
                    trackId: trackId,
                    title: rawTitle.isEmpty ? "Unknown title" : rawTitle,
                    artist: rawArtist.isEmpty ? "Unknown artist" : rawArtist,
                    position: position
                )
            )
        }
        playlistTracks.sort {
            if $0.playlistId != $1.playlistId { return $0.playlistId < $1.playlistId }
            return $0.position < $1.position
        }

        return RemoteSyncSnapshot(
            favorites: favorites,
            downloads: downloads,
            playlists: playlists,
            playlistTracks: playlistTracks
        )
    }

    func pushFavorite(_ row: SyncTrackRow) async throws {
        try await pushTrackRow(table: "favorites", row: row)
    }

    func deleteFavorite(trackId: String) async throws {
        try await deleteTrackRow(table: "favorites", trackId: trackId)
    }

    func pushDownload(_ row: SyncTrackRow) async throws {
        try await pushTrackRow(table: "downloads", row: row)
    }

    func upsertPlaylist(playlistId: Int64, name: String) async throws {
        let check = try await execute(
            method: "GET",
            path: "playlists",
            query: [
                URLQueryItem(name: "select", value: "id"),
                URLQueryItem(name: "id", value: "eq.\(playlistId)"),
                URLQueryItem(name: "limit", value: "1"),
            ]
        )
        let existingRows = try parseArray(check.body)
        if !existingRows.isEmpty {
            try await patchPlaylist(playlistId: playlistId, name: name)
        } else {
            let body: [String: Any] = ["id": playlistId, "name": name]
            let response = try await execute(
                method: "POST",
                path: "playlists",
                body: body,
                prefer: "return=minimal",
                allowedStatuses: [409]
            )
            if response.code == 409 {
                try await patchPlaylist(playlistId: playlistId, name: name)
            }
        }
    }

    func replacePlaylistTracks(playlistId: Int64, rows: [SyncPlaylistTrackRow]) async throws {
        _ = try await execute(
            method: "DELETE",
            path: "playlist_tracks",
            query: [URLQueryItem(name: "playlist_id", value: "eq.\(playlistId)")],
            prefer: "return=minimal"
        )
        if rows.isEmpty { return }
        let body: [[String: Any]] = rows.enumerated().map { index, row in
            let position = row.position >= 0 ? row.position : index
            return [
                "playlist_id": playlistId,
                "track_id": row.trackId,
                "title": row.title,
                "artist": row.artist,
                "position": position,
            ]
        }
        _ = try await execute(
            method: "POST",
            path: "playlist_tracks",
            body: body,
            prefer: "return=minimal"
        )
    }

    func deletePlaylist(playlistId: Int64) async throws {
        _ = try await execute(
            method: "DELETE",
            path: "playlist_tracks",
            query: [URLQueryItem(name: "playlist_id", value: "eq.\(playlistId)")],
            prefer: "return=minimal"
        )
        _ = try await execute(
            method: "DELETE",
            path: "playlists",
            query: [URLQueryItem(name: "id", value: "eq.\(playlistId)")],
            prefer: "return=minimal"
        )
    }

    private func pushTrackRow(table: String, row: SyncTrackRow) async throws {
        let body: [String: Any] = [
            "track_id": row.trackId,
            "title": row.title,
            "artist": row.artist,
        ]
        let response = try await execute(
            method: "POST",
            path: table,
            body: body,
            prefer: "return=minimal",
            allowedStatuses: [409]
        )
        if response.code == 409 {
            let patchBody: [String: Any] = [
                "title": row.title,
                "artist": row.artist,
            ]
            _ = try await execute(
                method: "PATCH",
                path: table,
                query: [URLQueryItem(name: "track_id", value: "eq.\(row.trackId)")],
                body: patchBody,
                prefer: "return=minimal"
            )
        }
    }

    private func patchPlaylist(playlistId: Int64, name: String) async throws {
        _ = try await execute(
            method: "PATCH",
            path: "playlists",
            query: [URLQueryItem(name: "id", value: "eq.\(playlistId)")],
            body: ["name": name],
            prefer: "return=minimal"
        )
    }

    private func deleteTrackRow(table: String, trackId: String) async throws {
        _ = try await execute(
            method: "DELETE",
            path: table,
            query: [URLQueryItem(name: "track_id", value: "eq.\(trackId)")],
            prefer: "return=minimal"
        )
    }

    private func execute(
        method: String,
        path: String,
        query: [URLQueryItem] = [],
        body: Any? = nil,
        prefer: String? = nil,
        allowedStatuses: Set<Int> = []
    ) async throws -> DataResponse {
        guard let url = buildURL(path: path, query: query) else {
            throw SyncException("Cloud sync isn't configured in this build.")
        }
        let token = try await getToken(forceRefresh: false)
        let firstResponse = try await performNetworkRequest(
            method: method,
            url: url,
            body: body,
            prefer: prefer,
            token: token
        )
        let response: DataResponse
        if firstResponse.code == 401 {
            clearTokenCache()
            let refreshedToken = try await getToken(forceRefresh: true)
            response = try await performNetworkRequest(
                method: method,
                url: url,
                body: body,
                prefer: prefer,
                token: refreshedToken
            )
        } else {
            response = firstResponse
        }
        if !(200..<300).contains(response.code) && !allowedStatuses.contains(response.code) {
            throw SyncException(errorMessageFor(response), statusCode: response.code)
        }
        return response
    }

    private func performNetworkRequest(
        method: String,
        url: URL,
        body: Any?,
        prefer: String?,
        token: String
    ) async throws -> DataResponse {
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 25)
        request.httpMethod = method
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue(AppConfig.userAgent, forHTTPHeaderField: "User-Agent")
        if method == "POST" || method == "PATCH" {
            let payload = body ?? [String: Any]()
            guard JSONSerialization.isValidJSONObject(payload),
                  let data = try? JSONSerialization.data(withJSONObject: payload) else {
                throw SyncException("Unexpected response from the cloud sync server.")
            }
            request.httpBody = data
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        if let prefer = prefer, !prefer.isEmpty {
            request.setValue(prefer, forHTTPHeaderField: "Prefer")
        }
        do {
            let (data, response) = try await urlSession.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                throw SyncException("Unexpected response from the cloud sync server.")
            }
            return DataResponse(
                code: http.statusCode,
                body: String(data: data, encoding: .utf8) ?? ""
            )
        } catch let error as SyncException {
            throw error
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as URLError {
            if error.code == .cancelled || Task.isCancelled {
                throw CancellationError()
            }
            throw SyncException("No internet connection.", isNetwork: true)
        } catch {
            throw SyncException(error.localizedDescription)
        }
    }

    private func getToken(forceRefresh: Bool) async throws -> String {
        let now = currentMillis()
        if !forceRefresh,
           let cached = cachedJwt,
           now < cachedJwtExpiresAtMs - 30_000 {
            return cached
        }
        do {
            let jwt = try await authRepository.getJwt()
            cachedJwt = jwt
            cachedJwtExpiresAtMs = parseJwtExpiryMillis(jwt) ?? (now + 10 * 60 * 1000)
            return jwt
        } catch let error as AuthException {
            throw SyncException(error.message, isNetwork: error.isNetwork)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw SyncException(error.localizedDescription)
        }
    }

    private func buildURL(path: String, query: [URLQueryItem]) -> URL? {
        guard let baseURL = baseURL else { return nil }
        var url = baseURL
        for segment in path.split(separator: "/") {
            url.appendPathComponent(String(segment))
        }
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
            return nil
        }
        if !query.isEmpty {
            components.queryItems = query
        }
        return components.url
    }

    private func errorMessageFor(_ response: DataResponse) -> String {
        let root = parseJsonObject(response.body)
        let serverMessage = root.flatMap { stringValue($0, "message") }
        if let serverMessage = serverMessage {
            return "Sync request failed (\(response.code)): \(serverMessage)"
        }
        return "Sync request failed (\(response.code))"
    }

    private func parseArray(_ raw: String) throws -> [[String: Any]] {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed == "null" { return [] }
        guard let data = trimmed.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data),
              let array = object as? [Any] else {
            throw SyncException("Unexpected response from the cloud sync server.")
        }
        return array.compactMap { $0 as? [String: Any] }
    }

    private func parseTrackRows(_ array: [[String: Any]]) -> [SyncTrackRow] {
        var rows: [SyncTrackRow] = []
        var seen = Set<String>()
        for item in array {
            guard let trackId = stringValue(item, "track_id"), seen.insert(trackId).inserted else {
                continue
            }
            let rawTitle = stringValue(item, "title") ?? ""
            let rawArtist = stringValue(item, "artist") ?? ""
            rows.append(
                SyncTrackRow(
                    trackId: trackId,
                    title: rawTitle.isEmpty ? "Unknown title" : rawTitle,
                    artist: rawArtist.isEmpty ? "Unknown artist" : rawArtist
                )
            )
        }
        return rows
    }

    private func parseJsonObject(_ raw: String?) -> [String: Any]? {
        let text = raw?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if text.isEmpty || text == "null" { return nil }
        guard let data = text.data(using: .utf8) else { return nil }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
    }

    private func stringValue(_ item: [String: Any], _ key: String) -> String? {
        guard let raw = item[key], !(raw is NSNull) else { return nil }
        let text: String
        if let value = raw as? String {
            text = value
        } else if let value = raw as? NSNumber {
            text = value.stringValue
        } else {
            text = String(describing: raw)
        }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private func idLong(_ item: [String: Any], _ key: String) -> Int64? {
        guard let raw = item[key], !(raw is NSNull) else { return nil }
        if let number = raw as? NSNumber {
            return number.int64Value
        }
        if let text = raw as? String {
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty { return nil }
            if let value = Int64(trimmed) { return value }
            return stableNegativeSyncId("remote-playlist:\(trimmed)")
        }
        return nil
    }

    private func intValue(_ item: [String: Any], _ key: String) -> Int? {
        guard let raw = item[key], !(raw is NSNull) else { return nil }
        if let number = raw as? NSNumber { return number.intValue }
        if let text = raw as? String { return Int(text.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return nil
    }

    private func parseJwtExpiryMillis(_ jwt: String) -> Int64? {
        let parts = jwt.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count >= 2 else { return nil }
        var payload = String(parts[1])
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let remainder = payload.count % 4
        if remainder > 0 {
            payload += String(repeating: "=", count: 4 - remainder)
        }
        guard let data = Data(base64Encoded: payload),
              let object = try? JSONSerialization.jsonObject(with: data),
              let root = object as? [String: Any],
              let exp = root["exp"] as? NSNumber else {
            return nil
        }
        let seconds = exp.int64Value
        return seconds > 0 ? seconds * 1000 : nil
    }

    private func currentMillis() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }

    private static func normalizeBaseUrl(_ rawValue: String) -> URL? {
        let trimmed = rawValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let parsed = URLComponents(string: trimmed),
              let scheme = parsed.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = parsed.host,
              !host.isEmpty else {
            return nil
        }
        var segments = parsed.path.split(separator: "/").map(String.init)
        let hasRestV1 = segments.count >= 2 &&
            segments[segments.count - 2] == "rest" &&
            segments.last == "v1"
        if !hasRestV1 {
            segments.append("rest")
            segments.append("v1")
        }
        var components = URLComponents()
        components.scheme = scheme
        components.host = host
        components.port = parsed.port
        components.path = "/" + segments.joined(separator: "/")
        return components.url
    }

    private struct DataResponse {
        let code: Int
        let body: String
    }
}
