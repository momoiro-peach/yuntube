# YunTube

유튜브 링크를 넣으면 영상을 **720p / 1080p** MP4로, 유튜브 뮤직 링크는 **MP3 음원**으로 휴대폰에 저장하는 안드로이드 앱입니다. 화면은 삼성 One UI 스타일입니다.

## 설치
[Releases](../../releases) 페이지에서 APK를 받아 설치하세요.

| 파일 | 대상 |
|---|---|
| `YunTube-<버전>-arm64-v8a.apk` | 대부분의 최신 휴대폰 (권장) |
| `YunTube-<버전>-armeabi-v7a.apk` | 오래된 32비트 휴대폰 |
| `YunTube-<버전>-universal.apk` | 어떤 것을 받을지 모를 때 (용량 큼) |

처음 설치할 때 "출처를 알 수 없는 앱 설치"를 허용해야 합니다. Android 8.0 이상에서 동작합니다.

> v0.3.0부터 앱 이름과 패키지가 MoaVideo(`com.moavideo.app`)에서 YunTube(`com.yuntube.app`)로 바뀌었습니다. 새 앱으로 설치되며, MoaVideo는 따로 삭제하면 됩니다(이미 받은 파일은 `Movies/MoaVideo`에 그대로 남습니다).

## 사용법
- **공유로 바로 받기:** 유튜브·유튜브 뮤직 앱에서 **공유 → YunTube**를 고르면 바로 받기 시작합니다.
- **직접 입력:** 링크 칸의 붙여넣기 아이콘을 누르면 영상 정보가 자동으로 나타납니다. 형식(720p / 1080p / MP3)을 고르고 아래 버튼을 누릅니다.
- 유튜브 뮤직 링크는 자동으로 **MP3**가 선택됩니다. 일반 유튜브 영상도 MP3를 고를 수 있습니다.
- 저장 위치: 영상 `Movies/YunTube`, 음원 `Music/YunTube`
- 선택한 화질이 없는 영상은 그보다 낮은 최고 화질로 저장됩니다.

### Wi-Fi 이어받기
- 모바일 데이터에서 받으려 하면 **취소 / 지금 받기 / Wi-Fi에서 받기**를 묻습니다. *Wi-Fi에서 받기*를 고르면 Wi-Fi에 연결되는 대로 자동으로 시작합니다.
- Wi-Fi로 받다가 연결이 끊기거나 모바일 데이터로 바뀌면 **일시정지**하고, Wi-Fi에 다시 연결되면 **받던 곳부터 이어서** 받습니다. 기다리는 동안 알림에서 *모바일 데이터로 받기*를 누를 수 있습니다.
- Android 15는 백그라운드 작업 시간을 하루 6시간으로 제한하므로, 아주 오래 기다리면 중단될 수 있습니다.

### 보관함
받은 영상·음원이 썸네일, 제목, 날짜와 함께 모입니다. 휴지통 아이콘으로 **파일까지 삭제**하거나 **목록에서만** 지울 수 있습니다.

## 구조
- Kotlin + Jetpack Compose (Material 3, One UI 스타일 테마), minSdk 26 / targetSdk 35
- [youtubedl-android](https://github.com/JunkFood02/youtubedl-android) — yt-dlp, Python, ffmpeg 내장
- 하루 한 번 yt-dlp를 최신 버전으로 업데이트합니다 (유튜브 변경에 대응).

| 파일 (`app/src/main/java/com/yuntube/app/`) | 역할 |
|---|---|
| `YunTubeApp.kt` | 엔진 초기화와 yt-dlp 업데이트 |
| `Downloader.kt` | 정보 조회, 화질/MP3 옵션, 저장(MediaStore) |
| `DownloadService.kt` | 포그라운드 다운로드, 알림, Wi-Fi 대기·이어받기 |
| `MainViewModel.kt` | 화면 상태, 링크 판별, 공유 처리 |
| `DownloadScreen.kt`, `LibraryScreen.kt`, `OneUi.kt` | 화면과 One UI 스타일 컴포넌트 |

## 빌드와 배포
GitHub Actions(`.github/workflows/android.yml`)가 `main`에 푸시할 때마다 APK를 빌드하고, `v*` 태그를 푸시하면 GitHub Release를 만들어 APK를 올립니다.

```
git tag v0.3.0
git push origin v0.3.0
```

서명 키는 저장소 Secrets에 있습니다: `MOA_KEYSTORE_BASE64`, `MOA_KEYSTORE_PASSWORD`, `MOA_KEY_ALIAS`, `MOA_KEY_PASSWORD`. 이 키를 잃어버리면 기존 설치본 위에 업데이트할 수 없으니 키 파일을 안전한 곳에 따로 보관하세요.

로컬 빌드: JDK 17과 Android SDK를 준비한 뒤 `./gradlew assembleRelease` (키가 없으면 디버그 키로 서명됩니다).

## 주의
본인이 권리를 가졌거나 다운로드가 허용된 콘텐츠만 받으세요. 유튜브 약관상 Play 스토어 배포는 불가능하므로 GitHub Releases로만 배포합니다.
