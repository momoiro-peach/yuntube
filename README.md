# MoaVideo

유튜브 주소를 넣으면 영상을 **720p / 1080p** MP4로 휴대폰에 저장하는 안드로이드 앱입니다.

## 설치
[Releases](../../releases) 페이지에서 APK를 받아 설치하세요.

| 파일 | 대상 |
|---|---|
| `MoaVideo-<버전>-arm64-v8a.apk` | 대부분의 최신 휴대폰 (권장) |
| `MoaVideo-<버전>-armeabi-v7a.apk` | 오래된 32비트 휴대폰 |
| `MoaVideo-<버전>-universal.apk` | 어떤 것을 받을지 모를 때 (용량 큼) |

처음 설치할 때 "출처를 알 수 없는 앱 설치"를 허용해야 합니다. 앱은 Android 8.0 이상에서 동작합니다.

## 사용법
1. 유튜브 앱에서 **공유 → 링크 복사**를 누릅니다.
2. MoaVideo를 열고 붙여넣기 아이콘을 누릅니다 (영상 정보가 자동으로 표시됩니다).
3. 화질(720p / 1080p)을 고르고 **다운로드**를 누릅니다.
4. 저장 위치: `내장 저장공간/Movies/MoaVideo`

선택한 화질이 없는 영상은 그보다 낮은 최고 화질로 저장됩니다.

**바로 받기:** 유튜브 앱에서 **공유 → MoaVideo**를 고르면 앱에서 선택된 화질(처음 실행 시 1080p)로 바로 다운로드를 시작합니다.

**삭제:** 보관함에서 휴지통 아이콘을 누르면 휴대폰의 영상 파일까지 지우거나, 목록에서만 지울 수 있습니다. 앱을 다시 설치한 뒤에는 안드로이드가 삭제 허용 여부를 한 번 더 묻습니다.

## 구조
- Kotlin + Jetpack Compose (Material 3), minSdk 26 / targetSdk 35
- [youtubedl-android](https://github.com/JunkFood02/youtubedl-android) — yt-dlp, Python, ffmpeg 내장. 영상·음성을 따로 받아 ffmpeg로 MP4로 합칩니다.
- 앱을 켤 때마다 yt-dlp를 최신 버전으로 업데이트합니다 (유튜브 변경에 대응).

| 파일 | 역할 |
|---|---|
| `app/src/main/java/com/moavideo/app/MoaApp.kt` | 엔진 초기화와 yt-dlp 업데이트 |
| `app/src/main/java/com/moavideo/app/Downloader.kt` | 정보 조회, 화질 선택, 다운로드, 갤러리 저장 |
| `app/src/main/java/com/moavideo/app/MainViewModel.kt` | 화면 상태, 오류 메시지 |
| `app/src/main/java/com/moavideo/app/MainActivity.kt` | Compose UI |

## 빌드와 배포
GitHub Actions(`.github/workflows/android.yml`)가 `main`에 푸시할 때마다 APK를 빌드하고, `v*` 태그를 푸시하면 GitHub Release를 만들어 APK를 올립니다.

```
git tag v0.1.0
git push origin v0.1.0
```

서명 키는 저장소 Secrets에 들어 있습니다: `MOA_KEYSTORE_BASE64`, `MOA_KEYSTORE_PASSWORD`, `MOA_KEY_ALIAS`, `MOA_KEY_PASSWORD`. 이 키를 잃어버리면 기존 설치본 위에 업데이트할 수 없으니 키 파일을 안전한 곳에 따로 보관하세요.

로컬 빌드: JDK 17과 Android SDK를 준비한 뒤 `./gradlew assembleRelease` (키가 없으면 디버그 키로 서명됩니다).

## 주의
본인이 권리를 가졌거나 다운로드가 허용된 영상만 받으세요. 유튜브 약관상 Play 스토어 배포는 불가능하므로 GitHub Releases로만 배포합니다.
