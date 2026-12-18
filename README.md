# Daniels Music

<img src="docs/icon.png" width="112" alt="Daniels Music app icon" align="right" />

A native Android music player built with Kotlin and Jetpack Compose.

## Features

- **Local library** — lists songs from the device's MediaStore with title, artist, album, duration, and album art.
- **Search & discovery** — instant search across local titles, artists, and albums, plus a shortcut to search the open internet from any query; sort by title, artist, album, duration, or recently added.
- **Favorites** — heart songs to save them, filter the library to favorites only, and keep them across launches.
- **Account & cloud sync** — required Neon Managed Better Auth sign-in with email/password sign-up (including password confirmation and a 6-digit verification-code page), password sign-in confirmed by a 6-digit email code, “Email me a code” passwordless sign-in, and password reset with a 6-digit email code. On launch, the sign-in page is shown until an account is signed in, with a link to create one. Sessions are stored in Android Keystore encrypted storage. Favorites, playlists, and finished online downloads sync with the Neon Data API using local-first union merge, and saved sessions keep working offline.
- **Restore your library** — signed-in users can review synced online downloads and re-download missing tracks by ID with per-track progress. Local-only files are never uploaded.
- **Smart playback** — Media3 ExoPlayer with play/pause, next/previous, seek bar, 10/20/30-second rewind and fast-forward, shuffle (including shuffle all), and repeat (off / all / one).
- **Queue management** — view Up Next, jump to any track, reorder tracks, and remove tracks.
- **Play next / Add to queue** — per-song actions to line up music without interrupting playback.
- **Playlists** — create, rename, delete, play, shuffle, and remove songs from custom playlists.
- **Internet Search (online)** — a dedicated **Internet** tab and **Internet** chip in the library. The default **Songs** view turns any query into a list of matching tracks, each with a one-tap download button and a play control, followed by a **Related songs** section for more tracks to download. A **Web** toggle opens the in-app browser for general web search and direct audio downloads: tap an HTTPS audio download link, or pick an audio file detected on the current page, to save it into the Music library; finished web downloads also sync and can be restored from their encoded source URL. Mdundo stays one tap away from the Library filter row and the Internet Search bar, with YouTube, YouTube Music, Mdundo, and MusicBrainz also available in the Library menu.
- **In-app YouTube search** — search and play YouTube or YouTube Music in an in-app browser without leaving Daniels Music.
- **Mdundo** — search Mdundo in a dedicated page, stream full songs inside Daniels Music with the main player, and download them to your Music library with the download button.
- **Sharing** — send any song to another app with a single tap.
- **Playback speed** — 0.5x to 2x adjustable from the Now Playing screen.
- **Sleep timer** — automatically pauses playback after 5, 10, 15, 30, or 60 minutes, with a smooth 10-second volume fade-out.
- **Background playback** — Media3 `MediaSessionService` keeps music playing with notification and lock screen controls, plus embedded artwork.
- **Now Playing screen** — blurred artwork backdrop, swipe left/right to change tracks, favorite toggle, queue access, and full playback controls.
- **Bottom navigation** — 4-tab bar for Library, Playlists, Internet, and Downloads, with the mini player docked above it.
- **Mini player** — docked progress bar with previous, play/pause, and next controls at the bottom of the library and other screens.
- **Themes** — system / dark / light modes plus Material You dynamic color on Android 12+.
- **Professional app icon** — gradient adaptive icon with safe-zone artwork, legacy PNG fallbacks, Android 13 themed/monochrome icon, and a branded aurora splash screen (system splash on Android 12+ plus a matching animated in-app splash on every version).
- **Permissions** — asks for audio access at runtime with a friendly explanation screen and a shortcut to app settings if access is denied.
- **Persistence** — favorites, playlists, sort/filter choices, theme, dynamic color, and playback speed are saved on device.

## Tech stack

| Component | Version |
| --- | --- |
| Android Gradle Plugin | 8.13.2 |
| Kotlin | 2.3.21 |
| Gradle wrapper | 8.13 |
| Compose BOM | 2026.06.01 |
| Material 3 | via Compose BOM |
| Media3 (ExoPlayer / Session) | 1.9.4 |
| min / target / compile SDK | 24 / 35 / 35 |

Versions are pinned in [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

## Project layout

```
app/src/main/java/com/daniel/danielsmusic/
├── MainActivity.kt              # Edge-to-edge Compose host activity
├── data/
│   ├── Song.kt                  # Song model
│   ├── Playlist.kt              # Playlist model
│   ├── PermissionUtils.kt       # Audio permission helpers (API-level aware)
│   ├── MusicRepository.kt       # MediaStore song query
│   ├── DeezerRepository.kt      # Deezer public API search, charts, and previews
│   ├── MusicBrainz.kt           # Dedicated MusicBrainz recording search
│   ├── MdundoRepository.kt      # Dedicated Mdundo search and full-song matching
│   ├── OnlineTrack.kt           # Online and web-audio track models
│   ├── OnlineDownloader.kt      # Online downloads through MediaStore
│   ├── LibraryPreferences.kt    # Persisted favorites, playlists, theme, speed
│   ├── ArtworkLoader.kt         # Embedded album art loading and cache
│   ├── auth/                    # Managed Better Auth client, encrypted session store
│   └── sync/                    # Neon Data API sync queue, manager, and models
├── player/
│   ├── PlaybackService.kt       # MediaSessionService + ExoPlayer
│   ├── PlayerConnection.kt      # MediaController wrapper exposing a StateFlow
│   ├── PlayerUiState.kt         # UI-friendly playback state
│   └── ArtworkBitmapLoader.kt   # Media3 BitmapLoader for notifications/lock screen
├── ui/
│   ├── DanielsMusicApp.kt       # Root navigation and permission flow
│   ├── SplashScreen.kt          # Animated aurora launch screen
│   ├── LibraryScreen.kt         # Search, sort, filters, playlists, sharing
│   ├── OnlineScreen.kt          # Internet Song search with downloads + Web browser tab
│   ├── AccountScreen.kt         # Account, email verification, password reset, restore library
│   ├── NowPlayingScreen.kt      # Full player, speed and sleep timer
│   ├── QueueScreen.kt           # Up Next queue with reorder/remove
│   ├── PlaylistsScreen.kt       # Playlist list, create/rename/delete
│   ├── PlaylistDetailScreen.kt  # Playlist songs and playback actions
│   ├── MdundoScreen.kt          # In-app Mdundo search and playback
│   ├── MiniPlayer.kt            # Bottom mini player with progress
│   ├── MainNavigation.kt        # 4-tab bottom navigation and mini-player dock
│   ├── PermissionScreen.kt      # Permission denial / explanation screen
│   ├── AlbumArt.kt              # Album art composable
│   ├── Format.kt                # Duration formatting
│   └── Theme.kt                 # Dark/light Material 3 + dynamic color
└── viewmodel/
    ├── MusicViewModel.kt        # Library, playback, sync bridge, restore
    └── AuthViewModel.kt         # Account, verification, and password reset UI state
```

## App icon

The launcher icon is a custom gradient adaptive icon with a safe-zone music mark, Android 13
themed/monochrome support, legacy PNG fallbacks for Android 7–7.1, and a branded Android 12+
splash screen. The splash artwork lives in `app/src/main/res/drawable/ic_splash_icon.xml`
(system splash) and `ic_splash_emblem.xml` (Compose splash). Editable artwork is in
[`docs/icon.svg`](docs/icon.svg), and the Android vector layers live in
`app/src/main/res/drawable/ic_launcher_*.xml`.

## Building the APK

This project is not compiled on a phone or in Termux. Instead, GitHub Actions builds it automatically:

1. Create a new repository on GitHub.
2. Add it as a remote and push the `main` branch:

   ```bash
   git remote add origin https://github.com/<your-username>/<repo-name>.git
   git push -u origin main
   ```

3. Open the repository's **Actions** tab and wait for the **Build Daniels Music** workflow to finish (it also runs on manual `workflow_dispatch`).
4. Download the `daniels-music-debug-apk` artifact, extract it, and install the `.apk` on your Android device. Each successful build also publishes a GitHub Release (`debug-build-<run-number>`) with the APK attached, so you can grab it directly from the **Releases** page.
5. Sign in or create an account, then grant the audio permission.

The workflow uses JDK 17, the Gradle wrapper, and uploads `app/build/outputs/apk/debug/*.apk`.

### Neon account and sync configuration

Builds read these environment variables into `BuildConfig` and never commit their values:

| Variable | Required for | Notes |
| --- | --- | --- |
| `NEON_AUTH_URL` | Accounts | Managed Better Auth base URL, for example `https://<endpoint>/neondb/auth`. |
| `NEON_DATA_API_URL` | Cloud sync | Neon Data API REST URL; `/rest/v1` is appended when omitted. The endpoint must have Managed Better Auth JWTs enabled. |

Add them under the GitHub repository's **Settings → Secrets and variables → Actions** so both build workflows receive them. Sign-in is required, so configure `NEON_AUTH_URL` before building; if a value is missing or invalid, the sign-in page shows a configuration message and the app stays there.

Email verification, sign-in confirmation, and password reset use Managed Better Auth's Email OTP endpoints, so enable **Sign-in with Email** in Neon. If new accounts must verify their address, enable **Verify at Sign-up** and choose the **Verification code** method.

Cloud sync expects `favorites(track_id, title, artist)`, `downloads(track_id, title, artist)`, `playlists(id, name)`, and `playlist_tracks(playlist_id, track_id, title, artist, position)` tables in Neon. The Android client never sends `user_id`; configure row-level security on those tables so each signed-in user can only read and write their own rows.

For each sync request, the app asks Managed Better Auth for the short-lived JWT with `GET /get-session` using its stored session cookie, reads the `set-auth-jwt` response header (falling back to `session.token`), and sends it to the Data API as `Authorization: Bearer`. No API key, JWT, or Postgres connection string is stored in the app; enable **Use Neon Auth** when configuring the Data API. Only online-track library data is synced, and local files are never uploaded.
