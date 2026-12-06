# v0.5.0 spec — videos found on a web page

## Goal
1. A general web page link: find the videos on the page, list them, the user picks one and downloads it.
2. Video sites suggested earlier (Naver TV, Kakao TV, Chzzk VOD, X, Instagram, Vimeo) download directly.

## Design
- `PageProbe.probe(url)`:
  1. yt-dlp `-J --flat-playlist --no-playlist`. One video → single result (as before). Several entries (generic extractor: <video>, embeds, JSON-LD, og:video) → list.
  2. If yt-dlp finds nothing (Unsupported URL / no formats): fetch the HTML ourselves and scan `<video>/<source>` src, og:video, direct `.mp4/.webm/.mov/.m4v/.m3u8` links (also JSON-escaped), and iframes of known video hosts. Relative URLs resolved against the page; deduped; max 30.
- UI: list card "이 페이지에서 찾은 영상 N개". Tap a row to select it; the preview and format cards then apply to it. One entry → selected automatically.
- Downloads of a page entry pass `--referer <page>` (many hosts refuse media requests without it).
- Item 2 needs no site-specific code: yt-dlp has extractors for those sites, and v0.4.0 already accepts any link.

## Assumptions
- One video at a time (the download service is single-job); multi-select/queue deferred. Reversible.
- DRM streams stay unsupported (yt-dlp refuses; legal reasons).
- Instagram / X posts that need login fail with the site's error message; no account login is added.
