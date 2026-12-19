using System.Net.Http;
using System.Text;
using System.Text.Json;

namespace DanielsMusic;

/// <summary>
/// PostgREST-style Neon Data API client. Every request uses a short-lived
/// Better Auth JWT from NeonAuthRepository and relies on per-user RLS, so
/// payloads never include user_id.
/// </summary>
public sealed class NeonDataApiRepository
{
    private sealed class DataResponse
    {
        public int Code { get; init; }
        public string Body { get; init; } = "";
    }

    private readonly NeonAuthRepository _authRepository;
    private readonly string? _baseUrl;
    private readonly HttpClient _http;
    private readonly object _tokenLock = new();
    private string? _cachedJwt;
    private long _cachedJwtExpiresAtMs;

    public bool IsConfigured => _baseUrl != null;

    public NeonDataApiRepository(NeonAuthRepository authRepository)
    {
        _authRepository = authRepository;
        _baseUrl = NormalizeBaseUrl(AppConfig.NeonDataApiUrl);
        var handler = new HttpClientHandler
        {
            UseCookies = false,
        };
        _http = new HttpClient(handler)
        {
            Timeout = TimeSpan.FromSeconds(25),
        };
    }

    public void ClearTokenCache()
    {
        lock (_tokenLock)
        {
            _cachedJwt = null;
            _cachedJwtExpiresAtMs = 0;
        }
    }

    public async Task<RemoteSyncSnapshot> PullAllAsync(
        CancellationToken cancellationToken = default)
    {
        var favoritesResponse = await ExecuteAsync(
            HttpMethod.Get,
            "favorites",
            new[]
            {
                new KeyValuePair<string, string>("select", "track_id,title,artist"),
            },
            cancellationToken: cancellationToken
        );
        var downloadsResponse = await ExecuteAsync(
            HttpMethod.Get,
            "downloads",
            new[]
            {
                new KeyValuePair<string, string>("select", "track_id,title,artist"),
            },
            cancellationToken: cancellationToken
        );
        var playlistsResponse = await ExecuteAsync(
            HttpMethod.Get,
            "playlists",
            new[]
            {
                new KeyValuePair<string, string>("select", "id,name"),
            },
            cancellationToken: cancellationToken
        );
        var playlistTracksResponse = await ExecuteAsync(
            HttpMethod.Get,
            "playlist_tracks",
            new[]
            {
                new KeyValuePair<string, string>("select", "playlist_id,track_id,title,artist,position"),
                new KeyValuePair<string, string>("order", "playlist_id.asc,position.asc"),
            },
            cancellationToken: cancellationToken
        );

        var favorites = ParseTrackRows(ParseArray(favoritesResponse.Body));
        var downloads = ParseTrackRows(ParseArray(downloadsResponse.Body));

        var playlists = new List<SyncPlaylistRow>();
        foreach (var item in ParseArray(playlistsResponse.Body))
        {
            var id = IdLong(item, "id");
            if (!id.HasValue) continue;
            var rawName = StringValue(item, "name") ?? "";
            var name = rawName.Length == 0 ? "Playlist" : rawName;
            playlists.Add(new SyncPlaylistRow(id.Value, name));
        }

        var playlistTracks = new List<SyncPlaylistTrackRow>();
        var trackArray = ParseArray(playlistTracksResponse.Body);
        for (var index = 0; index < trackArray.Count; index++)
        {
            var item = trackArray[index];
            var playlistId = IdLong(item, "playlist_id");
            var trackId = StringValue(item, "track_id");
            if (!playlistId.HasValue || trackId == null) continue;
            var rawTitle = StringValue(item, "title") ?? "";
            var rawArtist = StringValue(item, "artist") ?? "";
            var position = IntValue(item, "position") ?? index;
            playlistTracks.Add(new SyncPlaylistTrackRow(
                playlistId.Value,
                trackId,
                rawTitle.Length == 0 ? "Unknown title" : rawTitle,
                rawArtist.Length == 0 ? "Unknown artist" : rawArtist,
                position
            ));
        }
        playlistTracks = playlistTracks
            .OrderBy(row => row.PlaylistId)
            .ThenBy(row => row.Position)
            .ToList();

        return new RemoteSyncSnapshot
        {
            Favorites = favorites,
            Downloads = downloads,
            Playlists = playlists,
            PlaylistTracks = playlistTracks,
        };
    }

    public Task PushFavoriteAsync(SyncTrackRow row, CancellationToken cancellationToken = default) =>
        PushTrackRowAsync("favorites", row, cancellationToken);

    public Task DeleteFavoriteAsync(string trackId, CancellationToken cancellationToken = default) =>
        DeleteTrackRowAsync("favorites", trackId, cancellationToken);

    public Task PushDownloadAsync(SyncTrackRow row, CancellationToken cancellationToken = default) =>
        PushTrackRowAsync("downloads", row, cancellationToken);

    public async Task UpsertPlaylistAsync(
        long playlistId,
        string name,
        CancellationToken cancellationToken = default)
    {
        var check = await ExecuteAsync(
            HttpMethod.Get,
            "playlists",
            new[]
            {
                new KeyValuePair<string, string>("select", "id"),
                new KeyValuePair<string, string>("id", $"eq.{playlistId}"),
                new KeyValuePair<string, string>("limit", "1"),
            },
            cancellationToken: cancellationToken
        );
        var existingRows = ParseArray(check.Body);
        if (existingRows.Count > 0)
        {
            await PatchPlaylistAsync(playlistId, name, cancellationToken);
            return;
        }
        var body = new Dictionary<string, object>
        {
            ["id"] = playlistId,
            ["name"] = name,
        };
        var response = await ExecuteAsync(
            HttpMethod.Post,
            "playlists",
            body: body,
            prefer: "return=minimal",
            allowedStatuses: new HashSet<int> { 409 },
            cancellationToken: cancellationToken
        );
        if (response.Code == 409)
        {
            await PatchPlaylistAsync(playlistId, name, cancellationToken);
        }
    }

    public async Task ReplacePlaylistTracksAsync(
        long playlistId,
        IReadOnlyList<SyncPlaylistTrackRow> rows,
        CancellationToken cancellationToken = default)
    {
        await ExecuteAsync(
            HttpMethod.Delete,
            "playlist_tracks",
            new[]
            {
                new KeyValuePair<string, string>("playlist_id", $"eq.{playlistId}"),
            },
            prefer: "return=minimal",
            cancellationToken: cancellationToken
        );
        if (rows.Count == 0) return;
        var body = new List<Dictionary<string, object>>();
        for (var index = 0; index < rows.Count; index++)
        {
            var row = rows[index];
            var position = row.Position >= 0 ? row.Position : index;
            body.Add(new Dictionary<string, object>
            {
                ["playlist_id"] = playlistId,
                ["track_id"] = row.TrackId,
                ["title"] = row.Title,
                ["artist"] = row.Artist,
                ["position"] = position,
            });
        }
        await ExecuteAsync(
            HttpMethod.Post,
            "playlist_tracks",
            body: body,
            prefer: "return=minimal",
            cancellationToken: cancellationToken
        );
    }

    public async Task DeletePlaylistAsync(
        long playlistId,
        CancellationToken cancellationToken = default)
    {
        await ExecuteAsync(
            HttpMethod.Delete,
            "playlist_tracks",
            new[]
            {
                new KeyValuePair<string, string>("playlist_id", $"eq.{playlistId}"),
            },
            prefer: "return=minimal",
            cancellationToken: cancellationToken
        );
        await ExecuteAsync(
            HttpMethod.Delete,
            "playlists",
            new[]
            {
                new KeyValuePair<string, string>("id", $"eq.{playlistId}"),
            },
            prefer: "return=minimal",
            cancellationToken: cancellationToken
        );
    }

    private async Task PushTrackRowAsync(
        string table,
        SyncTrackRow row,
        CancellationToken cancellationToken)
    {
        var body = new Dictionary<string, object>
        {
            ["track_id"] = row.TrackId,
            ["title"] = row.Title,
            ["artist"] = row.Artist,
        };
        var response = await ExecuteAsync(
            HttpMethod.Post,
            table,
            body: body,
            prefer: "return=minimal",
            allowedStatuses: new HashSet<int> { 409 },
            cancellationToken: cancellationToken
        );
        if (response.Code == 409)
        {
            var patchBody = new Dictionary<string, object>
            {
                ["title"] = row.Title,
                ["artist"] = row.Artist,
            };
            await ExecuteAsync(
                HttpMethod.Patch,
                table,
                new[]
                {
                    new KeyValuePair<string, string>("track_id", $"eq.{row.TrackId}"),
                },
                body: patchBody,
                prefer: "return=minimal",
                cancellationToken: cancellationToken
            );
        }
    }

    private async Task PatchPlaylistAsync(
        long playlistId,
        string name,
        CancellationToken cancellationToken)
    {
        await ExecuteAsync(
            HttpMethod.Patch,
            "playlists",
            new[]
            {
                new KeyValuePair<string, string>("id", $"eq.{playlistId}"),
            },
            body: new Dictionary<string, object> { ["name"] = name },
            prefer: "return=minimal",
            cancellationToken: cancellationToken
        );
    }

    private async Task DeleteTrackRowAsync(
        string table,
        string trackId,
        CancellationToken cancellationToken)
    {
        await ExecuteAsync(
            HttpMethod.Delete,
            table,
            new[]
            {
                new KeyValuePair<string, string>("track_id", $"eq.{trackId}"),
            },
            prefer: "return=minimal",
            cancellationToken: cancellationToken
        );
    }

    private async Task<DataResponse> ExecuteAsync(
        HttpMethod method,
        string path,
        IEnumerable<KeyValuePair<string, string>>? query = null,
        object? body = null,
        string? prefer = null,
        HashSet<int>? allowedStatuses = null,
        CancellationToken cancellationToken = default)
    {
        var url = BuildUrl(path, query);
        if (url == null)
        {
            throw new SyncException("Cloud sync isn't configured in this build.");
        }
        var token = await GetTokenAsync(forceRefresh: false, cancellationToken);
        var firstResponse = await PerformRequestAsync(
            method,
            url,
            body,
            prefer,
            token,
            cancellationToken
        );
        DataResponse response;
        if (firstResponse.Code == 401)
        {
            ClearTokenCache();
            var refreshedToken = await GetTokenAsync(forceRefresh: true, cancellationToken);
            response = await PerformRequestAsync(
                method,
                url,
                body,
                prefer,
                refreshedToken,
                cancellationToken
            );
        }
        else
        {
            response = firstResponse;
        }
        if ((response.Code < 200 || response.Code >= 300) &&
            !(allowedStatuses?.Contains(response.Code) ?? false))
        {
            throw new SyncException(ErrorMessageFor(response), statusCode: response.Code);
        }
        return response;
    }

    private async Task<DataResponse> PerformRequestAsync(
        HttpMethod method,
        string url,
        object? body,
        string? prefer,
        string token,
        CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(method, url);
        request.Headers.TryAddWithoutValidation("Authorization", $"Bearer {token}");
        request.Headers.TryAddWithoutValidation("Accept", "application/json");
        request.Headers.TryAddWithoutValidation("User-Agent", AppConfig.UserAgent);
        if (method == HttpMethod.Post || method == HttpMethod.Patch)
        {
            var payload = body ?? new Dictionary<string, object>();
            var json = JsonSerializer.Serialize(payload);
            request.Content = new StringContent(json, Encoding.UTF8, "application/json");
        }
        if (!string.IsNullOrWhiteSpace(prefer))
        {
            request.Headers.TryAddWithoutValidation("Prefer", prefer);
        }
        try
        {
            using var response = await _http.SendAsync(
                request,
                HttpCompletionOption.ResponseContentRead,
                cancellationToken
            );
            var responseBody = await response.Content.ReadAsStringAsync(cancellationToken);
            return new DataResponse
            {
                Code = (int)response.StatusCode,
                Body = responseBody,
            };
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            throw;
        }
        catch (OperationCanceledException)
        {
            throw new SyncException("No internet connection. Check your connection and try again.", isNetwork: true);
        }
        catch (HttpRequestException)
        {
            throw new SyncException("No internet connection. Check your connection and try again.", isNetwork: true);
        }
        catch (SyncException)
        {
            throw;
        }
        catch (Exception error)
        {
            throw new SyncException(error.Message);
        }
    }

    private async Task<string> GetTokenAsync(
        bool forceRefresh,
        CancellationToken cancellationToken)
    {
        var now = CurrentMillis();
        if (!forceRefresh)
        {
            lock (_tokenLock)
            {
                if (_cachedJwt != null && now < _cachedJwtExpiresAtMs - 30_000)
                {
                    return _cachedJwt;
                }
            }
        }
        try
        {
            var jwt = await _authRepository.GetJwtAsync(cancellationToken);
            lock (_tokenLock)
            {
                _cachedJwt = jwt;
                _cachedJwtExpiresAtMs = ParseJwtExpiryMillis(jwt) ?? (now + 10 * 60 * 1000);
            }
            return jwt;
        }
        catch (AuthException error)
        {
            throw new SyncException(error.Message, error.IsNetwork);
        }
    }

    private string? BuildUrl(string path, IEnumerable<KeyValuePair<string, string>>? query)
    {
        if (_baseUrl == null) return null;
        var url = _baseUrl + "/" + path.TrimStart('/');
        if (query == null) return url;
        var pairs = query.ToList();
        if (pairs.Count == 0) return url;
        var queryString = string.Join(
            "&",
            pairs.Select(pair =>
                $"{Uri.EscapeDataString(pair.Key)}={Uri.EscapeDataString(pair.Value)}")
        );
        return url + "?" + queryString;
    }

    private static string ErrorMessageFor(DataResponse response)
    {
        var root = ParseJsonObject(response.Body);
        var serverMessage = root.HasValue ? StringValue(root.Value, "message") : null;
        if (!string.IsNullOrWhiteSpace(serverMessage))
        {
            return $"Sync request failed ({response.Code}): {serverMessage}";
        }
        return $"Sync request failed ({response.Code})";
    }

    private static List<JsonElement> ParseArray(string raw)
    {
        var trimmed = raw.Trim();
        if (trimmed.Length == 0 || trimmed == "null") return new List<JsonElement>();
        try
        {
            using var document = JsonDocument.Parse(trimmed);
            if (document.RootElement.ValueKind != JsonValueKind.Array)
            {
                throw new SyncException("Unexpected response from the cloud sync server.");
            }
            return document.RootElement.EnumerateArray()
                .Select(item => item.Clone())
                .ToList();
        }
        catch (SyncException)
        {
            throw;
        }
        catch
        {
            throw new SyncException("Unexpected response from the cloud sync server.");
        }
    }

    private static List<SyncTrackRow> ParseTrackRows(List<JsonElement> array)
    {
        var rows = new List<SyncTrackRow>();
        var seen = new HashSet<string>(StringComparer.Ordinal);
        foreach (var item in array)
        {
            var trackId = StringValue(item, "track_id");
            if (trackId == null || !seen.Add(trackId)) continue;
            var rawTitle = StringValue(item, "title") ?? "";
            var rawArtist = StringValue(item, "artist") ?? "";
            rows.Add(new SyncTrackRow(
                trackId,
                rawTitle.Length == 0 ? "Unknown title" : rawTitle,
                rawArtist.Length == 0 ? "Unknown artist" : rawArtist
            ));
        }
        return rows;
    }

    private static JsonElement? ParseJsonObject(string? raw)
    {
        var text = raw?.Trim() ?? "";
        if (text.Length == 0 || text == "null") return null;
        try
        {
            using var document = JsonDocument.Parse(text);
            if (document.RootElement.ValueKind != JsonValueKind.Object) return null;
            return document.RootElement.Clone();
        }
        catch
        {
            return null;
        }
    }

    private static string? StringValue(JsonElement item, string key)
    {
        if (item.ValueKind != JsonValueKind.Object) return null;
        if (!item.TryGetProperty(key, out var raw)) return null;
        string? text = raw.ValueKind switch
        {
            JsonValueKind.String => raw.GetString(),
            JsonValueKind.Number => raw.GetRawText(),
            JsonValueKind.True => "true",
            JsonValueKind.False => "false",
            _ => null,
        };
        if (text == null) return null;
        var trimmed = text.Trim();
        return trimmed.Length == 0 ? null : trimmed;
    }

    private static long? IdLong(JsonElement item, string key)
    {
        if (item.ValueKind != JsonValueKind.Object) return null;
        if (!item.TryGetProperty(key, out var raw)) return null;
        if (raw.ValueKind == JsonValueKind.Number && raw.TryGetInt64(out var number))
        {
            return number;
        }
        if (raw.ValueKind == JsonValueKind.String)
        {
            var trimmed = (raw.GetString() ?? "").Trim();
            if (trimmed.Length == 0) return null;
            if (long.TryParse(trimmed, out var numeric)) return numeric;
            return CloudSyncIds.StableNegativeSyncId("remote-playlist:" + trimmed);
        }
        return null;
    }

    private static int? IntValue(JsonElement item, string key)
    {
        if (item.ValueKind != JsonValueKind.Object) return null;
        if (!item.TryGetProperty(key, out var raw)) return null;
        if (raw.ValueKind == JsonValueKind.Number && raw.TryGetInt32(out var number))
        {
            return number;
        }
        if (raw.ValueKind == JsonValueKind.String)
        {
            return int.TryParse((raw.GetString() ?? "").Trim(), out var parsed) ? parsed : null;
        }
        return null;
    }

    private static long? ParseJwtExpiryMillis(string jwt)
    {
        var parts = jwt.Split('.');
        if (parts.Length < 2) return null;
        var payload = parts[1]
            .Replace('-', '+')
            .Replace('_', '/');
        var remainder = payload.Length % 4;
        if (remainder > 0)
        {
            payload += new string('=', 4 - remainder);
        }
        try
        {
            var data = Convert.FromBase64String(payload);
            using var document = JsonDocument.Parse(data);
            if (document.RootElement.ValueKind != JsonValueKind.Object) return null;
            if (!document.RootElement.TryGetProperty("exp", out var exp)) return null;
            long seconds;
            if (exp.ValueKind == JsonValueKind.Number && exp.TryGetInt64(out var numeric))
            {
                seconds = numeric;
            }
            else if (exp.ValueKind == JsonValueKind.String &&
                     long.TryParse(exp.GetString(), out var parsed))
            {
                seconds = parsed;
            }
            else
            {
                return null;
            }
            return seconds > 0 ? seconds * 1000 : null;
        }
        catch
        {
            return null;
        }
    }

    private static long CurrentMillis() =>
        DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    private static string? NormalizeBaseUrl(string rawValue)
    {
        var trimmed = rawValue.Trim();
        if (trimmed.Length == 0) return null;
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var parsed) ||
            (parsed.Scheme != Uri.UriSchemeHttp && parsed.Scheme != Uri.UriSchemeHttps) ||
            string.IsNullOrWhiteSpace(parsed.Host))
        {
            return null;
        }
        var segments = parsed.AbsolutePath
            .Split('/', StringSplitOptions.RemoveEmptyEntries)
            .ToList();
        var hasRestV1 = segments.Count >= 2 &&
            segments[^2] == "rest" &&
            segments[^1] == "v1";
        if (!hasRestV1)
        {
            segments.Add("rest");
            segments.Add("v1");
        }
        var builder = new UriBuilder(parsed)
        {
            Path = "/" + string.Join("/", segments),
            Query = "",
            Fragment = "",
        };
        return builder.Uri.ToString().TrimEnd('/');
    }
}
