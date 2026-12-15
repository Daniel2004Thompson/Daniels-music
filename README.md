# Daniels Music

A native Android music player built with Kotlin and Jetpack Compose.

## Features

- **Local library** — lists songs from the device's MediaStore with title, artist, duration, and album art.
- **Playback** — Media3 ExoPlayer with play/pause, next/previous, seek bar, shuffle, and repeat (off / all / one).
- **Background playback** — Media3 `MediaSessionService` keeps music playing with notification and lock screen controls, plus embedded artwork.
- **Now Playing screen** — large album art, song details, seek bar, and full playback controls.
- **Mini player** — stays docked at the bottom of the library while a song is loaded.
- **Permissions** — asks for audio access at runtime with a friendly explanation screen and a shortcut to app settings if access is denied.
- **Design** — dark Material 3 theme, edge-to-edge layout.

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
│   ├── PermissionUtils.kt       # Audio permission helpers (API-level aware)
│   ├── MusicRepository.kt       # MediaStore song query
│   └── ArtworkLoader.kt         # Embedded album art loading and cache
├── player/
│   ├── PlaybackService.kt       # MediaSessionService + ExoPlayer
│   ├── PlayerConnection.kt      # MediaController wrapper exposing a StateFlow
│   ├── PlayerUiState.kt         # UI-friendly playback state
│   └── ArtworkBitmapLoader.kt   # Media3 BitmapLoader for notifications/lock screen
├── ui/
│   ├── DanielsMusicApp.kt       # Root navigation and permission flow
│   ├── LibraryScreen.kt         # Song list, loading/empty/error states
│   ├── NowPlayingScreen.kt      # Full player screen
│   ├── MiniPlayer.kt            # Bottom mini player
│   ├── PermissionScreen.kt      # Permission denial / explanation screen
│   ├── AlbumArt.kt              # Album art composable
│   ├── Format.kt                # Duration formatting
│   └── Theme.kt                 # Dark Material 3 theme
└── viewmodel/
    └── MusicViewModel.kt        # Library and playback state
```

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
5. Grant the audio permission on first launch.

The workflow uses JDK 17, the Gradle wrapper, and uploads `app/build/outputs/apk/debug/*.apk`.
