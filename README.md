# Daniels Music

<img src="docs/icon.png" width="112" alt="Daniels Music app icon" align="right" />

A native Android music player built with Kotlin and Jetpack Compose, with native Windows
(WPF / .NET 8) and iOS (SwiftUI) desktop/mobile ports.

## Features

The Android app includes all features below. The iOS and Windows apps are native reimplementations
that cover the core player experience plus Neon account sign-in, cloud sync, and library restore. Other
Android-only integrations include MediaStore folder access, YouTube/Mdundo/MusicBrainz pages, and the
in-app browser.

- **Local library** — lists songs from the device's MediaStore with title, artist, album, duration, and album art.
- **Search & discovery** — instant search across local titles, artists, and albums, plus a shortcut to search the open internet from any query; sort by title, artist, album, duration, or recently added.
- **Favorites** — heart songs to save them, filter the library to favorites only, and keep them across launches.
- **Account & cloud sync** — required Neon Managed Better Auth sign-in with email/password sign-up (including password confirmation and a 6-digit verification-code page), password sign-in confirmed by a 6-digit email code, and password reset with a 6-digit email code. On launch, the sign-in page is shown until an account is signed in, with a link to create one. Sessions are stored in Android Keystore encrypted storage on Android, the iOS Keychain on iOS, and a Windows DPAPI-protected per-user file on Windows. Favorites, playlists, and finished online downloads sync with the Neon Data API on all three platforms using local-first union merge, and saved sessions keep working offline.
- **Restore your library** — signed-in users on Android, iOS, and Windows can review synced online downloads and re-download missing tracks by ID. Local-only files are never uploaded.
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

windows/                         # Native Windows desktop port (WPF, .NET 8)
├── DanielsMusic.Windows.csproj  # Target, version, injected Neon metadata
├── App.xaml(.cs)                # Startup, account gate, sign-out transitions
├── AuthWindow.xaml(.cs)         # Sign-in/up, email code verification, password reset
├── MainWindow.xaml(.cs)         # Library, playlists, Deezer search, account, player bar
├── Models.cs / LibraryStore.cs  # Song model, scanning, JSON state persistence
├── DeezerClient.cs              # Deezer search, track resolution, HTTPS preview download
├── AuthRepository.cs            # Better Auth client and DPAPI-protected session store
├── CloudSyncManager.cs          # Pending mutation replay, union merge, retries
├── CloudSyncModels.cs           # Sync rows, snapshots, stable IDs
├── CloudSyncStore.cs            # Pending queue and remote download cache
├── NeonDataApiRepository.cs     # JWT-authenticated PostgREST sync client
├── AppConfig.cs                 # Version, user agent, injected auth/API URLs
└── Assets/DanielsMusic.ico

ios/                             # Native iOS port (SwiftUI, AVFoundation)
├── project.yml                  # XcodeGen project definition (bundle id, version, plist)
├── ExportOptions.plist.template # Template used by signed CI exports
└── DanielsMusic/
    ├── DanielsMusicApp.swift    # App entry point
    ├── ContentView.swift        # Tabs, file importer, Now Playing sheet
    ├── LibraryView.swift        # Import, search, sort, favorites, playlists menu
    ├── PlaylistsView.swift      # Playlists + playlist detail
    ├── InternetView.swift       # Deezer search, favorites, playlists, previews, downloads
    ├── AccountView.swift        # Sign-in/up, email code verification, reset, Account tab, restore
    ├── PlayerViews.swift        # Mini player + full Now Playing screen
    ├── MusicModel.swift         # AVPlayer playback, library, persistence, sync bridge
    ├── AuthRepository.swift     # Better Auth client and Keychain session store
    ├── AuthViewModel.swift      # Account state, validation, navigation, sign-out
    ├── CloudSyncManager.swift   # Pending mutation replay, union merge, retries
    ├── CloudSyncModels.swift    # Sync rows, snapshots, stable IDs
    ├── CloudSyncStore.swift     # Pending queue and remote download cache
    ├── NeonDataApiRepository.swift # JWT-authenticated PostgREST sync client
    ├── AppConfig.swift          # Version, user agent, injected auth/API URLs
    ├── DeezerClient.swift       # Deezer search and track Preview client
    ├── Models.swift             # Codable models, persisted state, formatting
    └── Theme.swift              # Shared colors and gradient
```

## App icon

The launcher icon is a custom gradient adaptive icon with a safe-zone music mark, Android 13
themed/monochrome support, legacy PNG fallbacks for Android 7–7.1, and a branded Android 12+
splash screen. The splash artwork lives in `app/src/main/res/drawable/ic_splash_icon.xml`
(system splash) and `ic_splash_emblem.xml` (Compose splash). Editable artwork is in
[`docs/icon.svg`](docs/icon.svg), and the Android vector layers live in
`app/src/main/res/drawable/ic_launcher_*.xml`.

## Building and releases

GitHub Actions builds all three platforms automatically. The **Build and Release Daniels Music**
workflow (`.github/workflows/build-apk.yml`, triggered on push and `workflow_dispatch`) publishes one
GitHub Release per run (`v<version>-debug.<run-number>`) containing the same version for every platform:

- `daniels-music-v15.0.0-android.apk` — debug-signed Android APK built with the committed debug keystore, so it installs over older builds without uninstalling first.
- `daniels-music-v15.0.0-windows.exe` — self-contained 64-bit Windows desktop executable.
- `daniels-music-v15.0.0-ios.ipa` — iOS app; signed when the optional Apple signing secrets below are configured, otherwise built as an unsigned IPA.

To use it:

1. Create a new repository on GitHub.
2. Push the `main` branch and open the **Actions** tab.
3. Wait for **Build and Release Daniels Music** to finish, then download the Android `.apk`, Windows `.exe`, or iOS `.ipa` from the **Releases** page (or the workflow artifacts).
4. On Android, install the APK and grant the audio permission. Sign-in requires the Neon secrets described below.

The existing **Build Daniels Music** workflow (`.github/workflows/build.yml`) still uploads an Android-only
debug APK artifact. Version names are read from `app/build.gradle.kts` (`versionName = "15.0.0"`) and
passed to the Windows and iOS builds; the Android `versionCode` increases automatically on every CI build.

### Windows desktop build

Requires the .NET 8 SDK on Windows. Set the Neon URLs before publishing to enable account sign-in and
cloud sync; without them the app still runs as an offline local player:

```powershell
$env:NEON_AUTH_URL = "https://<endpoint>/neondb/auth"
$env:NEON_DATA_API_URL = "https://<endpoint>/neondb/rest/v1"
dotnet publish windows/DanielsMusic.Windows.csproj -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o dist/windows
```

The executable is `dist/windows/DanielsMusic.exe`. The Windows app keeps its favorites, playlists,
downloaded previews, pending sync queue, and cached remote download list in
`%LOCALAPPDATA%\DanielsMusic`; the signed-in session is stored separately in `auth.dat`, encrypted
with Windows DPAPI for the current user. The app includes local library playback, playlists, Deezer
search/preview downloads, online favorites and playlists, Neon account sign-in, cloud sync, library
restore, shuffle/repeat, playback speed, and sleep timer.

### iOS build and signing

Requires macOS with Xcode 15+ and [XcodeGen](https://github.com/yonaskolb/XcodeGen). The app targets
iOS 16+ and uses `AVPlayer` with background audio enabled.

```bash
brew install xcodegen
cd ios
xcodegen generate
open DanielsMusic.xcodeproj
```

The GitHub workflow always generates the project with XcodeGen. If all required Apple signing secrets
are present, it imports the certificate and provisioning profile into a temporary keychain, archives the
app, and exports a signed IPA with manual signing. If they are absent, it builds an unsigned IPA
(`CODE_SIGNING_ALLOWED=NO`) suitable for sideloading/re-signing tools; an unsigned IPA cannot be installed
on a stock device without re-signing.

| Secret | Required | Notes |
| --- | --- | --- |
| `APPLE_CERTIFICATE_BASE64` | Signed IPA | Base64 of an Apple Development or Apple Distribution `.p12` certificate. |
| `APPLE_CERTIFICATE_PASSWORD` | Signed IPA | Password used when exporting the `.p12`. |
| `APPLE_PROVISIONING_PROFILE_BASE64` | Signed IPA | Base64 of the `.mobileprovision` profile for `com.daniel.danielsmusic`. |
| `APPLE_TEAM_ID` | Signed IPA | Apple Developer Team ID. |
| `APPLE_PROVISIONING_PROFILE_SPECIFIER` | Signed IPA | Provisioning profile name or UUID. |
| `APPLE_EXPORT_METHOD` | Optional | `development` (default), `ad-hoc`, `app-store`, or `enterprise`. |
| `APPLE_CODE_SIGN_IDENTITY` | Optional | Defaults to `Apple Development` for `development` and `Apple Distribution` otherwise. |

The iOS app imports audio through the Files picker or the Files app (`UIFileSharingEnabled`), stores
tracks in `Documents/Music`, keeps local favorites/playlists in `Application Support/state.json`, and
stores the Neon session cookies in the iOS Keychain. It supports the same password sign-in with a
6-digit email code, account creation with email verification, and password reset as Android.

### Neon account and sync configuration

Android builds read these environment variables into `BuildConfig`, iOS builds inject them into
`Info.plist` at Xcode build time, and Windows builds embed them as assembly metadata at publish time.
Their values are never committed:

| Variable | Required for | Notes |
| --- | --- | --- |
| `NEON_AUTH_URL` | Accounts | Managed Better Auth base URL, for example `https://<endpoint>/neondb/auth`. |
| `NEON_DATA_API_URL` | Cloud sync | Neon Data API REST URL; `/rest/v1` is appended when omitted. The endpoint must have Managed Better Auth JWTs enabled. |

Add them under the GitHub repository's **Settings → Secrets and variables → Actions** so all build workflows receive them. Sign-in is required on Android and iOS, so configure `NEON_AUTH_URL` before building; if a value is missing or invalid, the sign-in page shows a configuration message and the app stays there. On Windows, a missing or invalid `NEON_AUTH_URL` disables account features and the local player still opens; when configured, the account sign-in window is shown until an account is signed in.

Email verification, sign-in confirmation, and password reset use Managed Better Auth's Email OTP endpoints, so enable **Sign-in with Email** in Neon. If new accounts must verify their address, enable **Verify at Sign-up** and choose the **Verification code** method.

Cloud sync expects `favorites(track_id, title, artist)`, `downloads(track_id, title, artist)`, `playlists(id, name)`, and `playlist_tracks(playlist_id, track_id, title, artist, position)` tables in Neon. None of the Android, iOS, or Windows clients sends `user_id`; configure row-level security on those tables so each signed-in user can only read and write their own rows.

For each sync request, all three clients ask Managed Better Auth for the short-lived JWT with `GET /get-session` using their stored session cookie, read the `set-auth-jwt` response header (falling back to `session.token`), and send it to the Data API as `Authorization: Bearer`. No API key, JWT, or Postgres connection string is stored in the app; enable **Use Neon Auth** when configuring the Data API. Only online-track library data is synced, and local files are never uploaded.
