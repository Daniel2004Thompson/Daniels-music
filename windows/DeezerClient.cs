using System.Net.Http;
using System.Text.Json;

namespace DanielsMusic;

public static class DeezerClient
{
    private static readonly HttpClient Http = CreateClient();

    private static HttpClient CreateClient()
    {
        var client = new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(20),
        };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("DanielsMusic/14.0.1");
        client.DefaultRequestHeaders.Accept.ParseAdd("application/json");
        return client;
    }

    public static async Task<List<OnlineTrack>> SearchAsync(
        string query,
        CancellationToken cancellationToken = default)
    {
        var trimmed = query.Trim();
        if (trimmed.Length == 0) return new List<OnlineTrack>();

        var url = "https://api.deezer.com/search?limit=25&q=" +
            Uri.EscapeDataString(trimmed);
        using var response = await Http.GetAsync(url, cancellationToken);
        response.EnsureSuccessStatusCode();
        var json = await response.Content.ReadAsStringAsync(cancellationToken);
        using var document = JsonDocument.Parse(json);

        var results = new List<OnlineTrack>();
        if (!document.RootElement.TryGetProperty("data", out var data) ||
            data.ValueKind != JsonValueKind.Array)
        {
            return results;
        }

        foreach (var item in data.EnumerateArray())
        {
            var track = ParseTrack(item);
            if (track != null) results.Add(track);
        }
        return results;
    }

    public static async Task<OnlineTrack?> GetTrackAsync(
        long trackId,
        CancellationToken cancellationToken = default)
    {
        if (trackId <= 0) return null;
        var url = $"https://api.deezer.com/track/{trackId}";
        using var response = await Http.GetAsync(url, cancellationToken);
        response.EnsureSuccessStatusCode();
        var json = await response.Content.ReadAsStringAsync(cancellationToken);
        using var document = JsonDocument.Parse(json);
        if (document.RootElement.ValueKind != JsonValueKind.Object) return null;
        return ParseTrack(document.RootElement);
    }

    private static OnlineTrack? ParseTrack(JsonElement item)
    {
        if (item.ValueKind != JsonValueKind.Object) return null;
        var preview = GetString(item, "preview");
        if (string.IsNullOrWhiteSpace(preview) ||
            !preview.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            return null;
        }
        var id = item.TryGetProperty("id", out var idElement) &&
            idElement.TryGetInt64(out var parsedId)
            ? parsedId
            : 0L;
        if (id <= 0) return null;
        var artist = "Unknown artist";
        if (item.TryGetProperty("artist", out var artistElement) &&
            artistElement.ValueKind == JsonValueKind.Object)
        {
            artist = GetString(artistElement, "name") ?? artist;
        }
        var album = "Unknown album";
        if (item.TryGetProperty("album", out var albumElement) &&
            albumElement.ValueKind == JsonValueKind.Object)
        {
            album = GetString(albumElement, "title") ?? album;
        }
        var durationSeconds = 30;
        if (item.TryGetProperty("duration", out var durationElement) &&
            durationElement.TryGetInt32(out var parsedDuration))
        {
            durationSeconds = parsedDuration;
        }
        return new OnlineTrack
        {
            Id = id,
            Title = GetString(item, "title") ?? "Unknown title",
            Artist = artist,
            Album = album,
            DurationMs = durationSeconds * 1000L,
            PreviewUrl = preview,
        };
    }

    public static async Task DownloadAsync(
        string url,
        string destinationPath,
        CancellationToken cancellationToken = default)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) ||
            !string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
        {
            throw new InvalidOperationException("Only HTTPS downloads are supported.");
        }
        using var response = await Http.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, cancellationToken);
        response.EnsureSuccessStatusCode();
        await using var source = await response.Content.ReadAsStreamAsync(cancellationToken);
        await using var destination = System.IO.File.Create(destinationPath);
        await source.CopyToAsync(destination, cancellationToken);
    }

    private static string? GetString(JsonElement element, string property)
    {
        if (!element.TryGetProperty(property, out var value)) return null;
        if (value.ValueKind != JsonValueKind.String) return null;
        var text = value.GetString()?.Trim();
        return string.IsNullOrWhiteSpace(text) ? null : text;
    }
}
