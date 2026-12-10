# Veyra View (v1.0)

<p align="left">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="96" height="96" alt="Veyra View 앱 아이콘" />
</p>

폴더별로 사진과 영상을 탐색하고, 원본 파일을 그대로 둔 채 화면에서 색감과 선명도를 조절하는 Android 갤러리예요.

## APK 다운로드

[**최신 v1.0.5 모델 다운로드 테스트 APK 바로 받기**](https://github.com/cjftya/veyra_view/releases/download/v1.0.5-model-download-test/Veyra_View_Model_Download_Test.apk)

- **HDRNet·SVDLUT** — 뷰어에서 **자동 보정**을 켜고 HDRNet 또는 SVDLUT를 선택한 뒤 **모델 다운로드**를 눌러요. 앱이 주소 입력 없이 약 53MB를 한 번 내려받아 두 모델을 설치해요. 설치 후에는 오프라인에서도 쓸 수 있어요.
- **화질 보정** — QuickSRNet Fast가 포함돼요. **시작**을 누르면 실행하고, **다시 시작**을 누르면 원본에서 다시 처리해요.
- **설치** — v1.0.4·v1.0.3 테스트 APK와 서명이 달라 덮어 설치할 수 없어요.

<details>
<summary>이전 테스트 APK</summary>

- [v1.0.4 화질 보정 테스트 APK](https://github.com/cjftya/veyra_view/releases/download/v1.0.4-quality-test/Veyra_View_Quality_Enhancement_Test.apk)
- [v1.0.3 HDR 테스트 APK](https://github.com/cjftya/veyra_view/releases/download/v1.0.3-hdr-photo-test/Veyra_View_HDR_Photo_Debug.apk) — HDRNet·SVDLUT 모델이 내장된 버전이에요.
- [v1.0.2 테스트 APK](https://github.com/cjftya/veyra_view/releases/download/v1.0.2-media-info-test/Veyra_View_Media_Info_Debug.apk)

</details>

소스에서 빌드하려면 [빌드 및 실행](#빌드-및-실행)을 참고하세요.

## 주요 기능

- **폴더 탐색** — 사진과 영상을 폴더별로 모아 보여줘요. 폴더는 이름순으로, 앨범 안의 미디어는 촬영 시각이 최신인 순으로 정렬해요. 촬영 시각은 파일 메타데이터에서 보완하고, 확인할 수 없으면 파일 수정 시각을 사용해요.
- **빠른 스크롤** — 긴 앨범은 하단 스크롤 바를 드래그해 원하는 구간으로 바로 이동할 수 있어요. 스크롤 중에는 날짜와 현재 위치가 표시돼요. 폴더 목록은 기기의 미디어 변경을 감지해 자동으로 갱신해요.
- **사진·영상 뷰어** — 사진은 최대 10배까지 확대할 수 있고, 영상은 재생 위치와 음소거를 조절할 수 있어요. 지원되는 모션포토는 뷰어에서 재생할 수 있어요. 뷰어를 닫으면 마지막으로 본 항목 쪽으로 돌아가요.
- **화면 보정** — 자동 보정 알고리즘과 강도를 선택하거나 밝기·대비·감마·암부·명부를 직접 조절할 수 있어요. **원본**으로 보정 전후를 비교할 수 있어요.
- **노이즈 개선** — 기기에서 QuickSRNet Fast로 전체 이미지를 처리하고, 뷰어에서 적용 강도를 조절해요.

## 사용 방법

1. 앱을 처음 열면 사진·영상 접근 권한을 선택해요. Android 14 이상에서 일부 항목만 허용하면 선택한 미디어를 탐색할 수 있어요.
2. 폴더를 열고 가로로 사진과 영상을 탐색해요. 긴 앨범에서는 하단의 빠른 스크롤 바로 이동해요.
3. 썸네일을 눌러 뷰어를 열어요. 좌우로 넘기면 앞뒤 항목을 볼 수 있어요. 뷰어의 뒤로가기 버튼이나 시스템 뒤로가기를 사용하고, 확대하지 않은 상태에서는 아래로 드래그해서도 닫을 수 있어요.
4. 색감이나 선명도를 조절하려면 뷰어의 **보정**을 열어요. 앱 버전과 미디어 접근 권한은 폴더 화면의 **더보기 → 설정 → 앱 정보**에서 확인할 수 있어요.

## 뷰어 보정

Android 13 이상에서 하드웨어 가속이 켜진 상태로 보정을 사용할 수 있어요. 뷰어 하단의 **보정** 버튼을 열고, 항목을 고른 뒤 다이얼을 좌우로 움직여 강도를 조절해요. **자동 보정**을 길게 누르면 알고리즘을 선택할 수 있어요. **원본**을 누르는 동안 원본을 표시하고, **초기화**를 누르면 모든 보정이 기본값으로 돌아가요.

**노이즈 개선**은 첫 선택 시 100%로 시작해요. 강도를 0~100% 사이에서 바꿀 때 같은 미디어의 추론 결과를 재사용해요. SDR sRGB 사진, 일시정지한 SDR 동영상·모션포토, 정지된 애니메이션 이미지에 적용할 수 있어요. 추론 결과는 원본 파일에 저장되지 않아요.

## 개발 환경

| 항목 | 저장소 설정 |
| --- | --- |
| 언어·UI | Kotlin, Jetpack Compose, Material 3 |
| 최소 Android 버전 | Android 7.0 / API 24 |
| Compile SDK / Target SDK | API 37 / API 37 |
| Gradle / Android Gradle Plugin | 9.6.0 / 9.4.1 |
| Gradle 데몬 JDK | 25 |
| Java 소스·타깃 호환성 | 11 |
| 미디어 재생·모델 추론 | AndroidX Media3 ExoPlayer, ONNX Runtime Android |

## 빌드 및 실행

### Android Studio

1. 저장소를 복제해요.

   ```sh
   git clone https://github.com/cjftya/veyra_view.git
   cd veyra_view
   ```

2. Android SDK 37과 JDK 25를 준비하고, 프로젝트의 Android Gradle Plugin 버전을 지원하는 Android Studio에서 프로젝트를 열어요.
3. Gradle Sync를 실행한 뒤 API 24 이상 기기나 에뮬레이터에서 `app`을 실행해요.

### 명령줄과 APK 설치

Android SDK 경로는 `ANDROID_HOME` 또는 `local.properties`의 `sdk.dir`로 설정해요.

**Linux / macOS**

```sh
bash ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

**Windows PowerShell**

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

디버그 APK는 `app/build/outputs/apk/debug/app-debug.apk`에 생성돼요. 기기에 파일을 복사해 설치하거나, ADB로 연결한 뒤 아래 명령으로 설치할 수 있어요.

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 코드 구조

앱 소스는 `app/src/main/java/com/core/veyraview/`에 있어요.

| 경로 | 역할 |
| --- | --- |
| `MainActivity.kt` | 미디어 접근 권한과 MediaStore 변경 감지 |
| `data/` | MediaStore 조회, 촬영일 추출, 앨범 페이징과 순위 인덱스 |
| `ui/gallery/` | 폴더 목록, 앨범 레이아웃, 페이지 로딩과 빠른 스크롤 |
| `ui/viewer/` | 사진·영상 뷰어, 제스처, 화면 보정과 노이즈 개선 |
| `ui/settings/` | 설정, 앱 정보, 권한 안내와 제3자 고지 |
| [`devtool/`](devtool/README.md) | 화면 보정을 검증하는 별도 실험 앱 |

단위 테스트는 `app/src/test/`, 기기 테스트는 `app/src/androidTest/`에 있어요. 대용량 앨범 처리 방식은 [미디어 페이징과 인덱스 문서](docs/LARGE_MEDIA_OPTIMIZATION.md)에 정리했어요.

## 라이선스 및 법적 고지

**더보기 → 설정 → 라이선스 및 법적 고지**에서 AI 모델이나 오픈소스 라이브러리를 선택하면 라이선스, 저작권 고지, 출처와 포함된 버전을 확인할 수 있어요. 라이선스와 고지 원문은 앱에 포함되어 오프라인에서도 열려요.

```sh
bash ./gradlew :app:assembleRelease :app:bundleRelease
```

릴리즈 빌드는 모델·라이브러리 목록과 실제 APK/AAB에 포함된 고지 파일을 함께 검증해요. 별도 고지 문서가 필요한 배포 채널에는 같은 원문으로 생성한 `app/build/reports/license-notices/THIRD_PARTY_NOTICES.txt`를 첨부할 수 있어요. [제3자 라이선스 배포 검토](docs/THIRD_PARTY_LICENSE_AUDIT.md)
