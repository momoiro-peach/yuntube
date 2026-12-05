# MoaVideo — spec (MVP)

## Goal
Android app: paste a YouTube URL, pick 720p or 1080p, download an MP4 to the phone.

## Scope (MVP)
- One screen (Jetpack Compose, Material 3).
- URL field + paste button, "정보 가져오기" shows title / thumbnail / duration.
- Quality toggle: 720p / 1080p (falls back to the best available at or below that height).
- Download with progress %, ETA, cancel.
- Output: MP4 (video+audio merged with bundled ffmpeg) saved to `Movies/MoaVideo` (MediaStore on Android 10+, direct file + legacy permission on 8–9).
- yt-dlp self-update on app start (YouTube breaks old yt-dlp builds often).

## Tech
- Kotlin 2.0, AGP 8.7, compileSdk/targetSdk 35, minSdk 26.
- `io.github.junkfood02.youtubedl-android:library` + `:ffmpeg` 0.18.1 (yt-dlp + Python + ffmpeg bundled).
- ABI splits (arm64-v8a, armeabi-v7a, x86_64) + universal APK.
- Release signing from a keystore held in GitHub Actions secrets.

## Distribution
- GitHub Actions: build on push; on tag `v*` publish a GitHub Release with the APKs.

## Out of scope (discuss later)
Share-sheet intake from the YouTube app, background/foreground-service downloads, playlists, audio-only (MP3), subtitles, download history, more resolutions, dark theme tweaks.

## Assumptions
- Personal-use tool distributed via GitHub Releases, not Play Store (Play policy forbids YouTube downloaders). Reversible.
- Download runs while the app is alive (no foreground service yet). Reversible.
