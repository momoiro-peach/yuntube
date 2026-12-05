# YunTube v0.3.0 spec (autopilot round 3)

## Requests
1. Wi-Fi resume UX: download can wait for Wi-Fi and resume when Wi-Fi connects.
2. YouTube Music URL → MP3 audio download.
3. One UI (Samsung) look & feel; avoid unnecessary/annoying UI.
4. Rename app to YunTube, package com.yuntube.app.
5. Commit, push, build on GitHub Actions, release.

## Design
- Network: download starts with `allowMetered` (false unless user chose "지금 받기" on mobile data).
  Service watches the default network; if the connection is lost or becomes metered while
  `allowMetered` is false, it stops yt-dlp (partial files kept in cacheDir/dl/<id>) and waits
  (Wait.WIFI / Wait.NETWORK). When usable again it re-runs yt-dlp, which resumes `.part` files.
  Waiting notification has "모바일 데이터로 받기" + "취소". Max 10 automatic resumes.
- Mobile-data dialog: 취소 | 지금 받기 | Wi-Fi에서 받기 (queues until Wi-Fi).
- MP3: Quality.MP3 (-x --audio-format mp3 --audio-quality 0 --embed-metadata), saved to
  Music/YunTube via MediaStore.Audio. music.youtube.com links auto-select MP3; selector
  720p | 1080p | MP3 available for every link.
- One UI: big centered collapsing title, rounded 26dp cards on light-grey / black background,
  pill segmented control, bottom tab bar, primary action at the bottom, bottom-anchored dialogs.
  Video info loads automatically (no separate "get info" button).
- Rename: applicationId/namespace com.yuntube.app, folders Movies/YunTube, Music/YunTube,
  APK names YunTube-<ver>-<abi>.apk.

## Assumptions
- Package change makes YunTube a new app: MoaVideo stays installed separately and its saved
  list does not carry over (files stay in Movies/MoaVideo). Reversible only by renaming back.
- GitHub repository name (moavideo) and signing secret names (MOA_*) are kept.
- Album art is not embedded in MP3 (avoids a post-processing failure point); metadata is.
- Android 15 caps dataSync foreground services at 6h/day, so very long Wi-Fi waits can time out;
  the app then shows an error asking to retry.
