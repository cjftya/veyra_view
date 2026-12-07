# Veyra View (v1.0)

<p align="left">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="96" height="96" alt="Veyra View 앱 아이콘" />
</p>

폴더별로 사진과 영상을 탐색하고, 원본 파일을 그대로 둔 채 화면에서 색감과 선명도를 조절하는 Android 갤러리예요.

## APK 다운로드

[**Veyra View Smart Lens Ultra 2스레드 APK 다운로드**](https://github.com/cjftya/veyra_view/releases/download/v1.0.1-startup-test/Veyra_View_Smart_Lens_Ultra2_Debug.apk)

**Veyra View Ultra 2**로 따로 설치되는 비교용 디버그 APK예요. 앱에서 Ultra를 선택하면 기기 자원에 여유가 있을 때 타일 내부 연산을 2스레드로 실행해요. 발열이나 메모리 상태에 따라 1스레드로 낮추며, Fast는 1스레드예요.

[기존 Smart Lens 1스레드 APK 다운로드](https://github.com/cjftya/veyra_view/releases/download/v1.0.1-startup-test/Veyra_View_Smart_Lens_Debug.apk)

같은 사진과 렌즈 범위에서 Ultra를 적용하면 두 빌드를 비교할 수 있어요.

소스에서 빌드하려면 [빌드 및 실행](#빌드-및-실행)을 참고하세요.

## 주요 기능

- **폴더 탐색** — 사진과 영상을 폴더별로 모아 보여줘요. 폴더는 이름순으로, 앨범 안의 미디어는 촬영 시각이 최신인 순으로 정렬해요. 촬영 시각은 파일 메타데이터에서 보완하고, 확인할 수 없으면 파일 수정 시각을 사용해요.
- **빠른 스크롤** — 긴 앨범은 하단 스크롤 바를 드래그해 원하는 구간으로 바로 이동할 수 있어요. 스크롤 중에는 날짜와 현재 위치가 표시돼요. 폴더 목록은 기기의 미디어 변경을 감지해 자동으로 갱신해요.
- **사진·영상 뷰어** — 사진은 최대 10배까지 확대할 수 있고, 영상은 재생 위치와 음소거를 조절할 수 있어요. 지원되는 모션포토는 뷰어에서 재생할 수 있어요. 뷰어를 닫으면 마지막으로 본 항목 쪽으로 돌아가요.
- **화면 보정** — 자동 보정 알고리즘과 강도를 선택하거나 밝기·대비·감마·암부·명부를 직접 조절할 수 있어요. **원본**으로 보정 전후를 비교할 수 있어요.
- **Smart Lens** — Fast(선명도 향상)와 Ultra(정밀 복원)로 선택한 영역의 화질을 개선해요. 모델 추론은 기기에서 실행하고, 결과는 감상 화면에 적용해요.

## 사용 방법

1. 앱을 처음 열면 사진·영상 접근 권한을 선택해요. Android 14 이상에서 일부 항목만 허용하면 선택한 미디어를 탐색할 수 있어요.
2. 폴더를 열고 가로로 사진과 영상을 탐색해요. 긴 앨범에서는 하단의 빠른 스크롤 바로 이동해요.
3. 썸네일을 눌러 뷰어를 열어요. 좌우로 넘기면 앞뒤 항목을 볼 수 있어요. 뷰어의 뒤로가기 버튼이나 시스템 뒤로가기를 사용하고, 확대하지 않은 상태에서는 아래로 드래그해서도 닫을 수 있어요.
4. 색감이나 선명도를 조절하려면 뷰어의 **보정 옵션**을 열어요. 앱 버전과 미디어 접근 권한은 폴더 화면의 **더보기 → 설정 → 앱 정보**에서 확인할 수 있어요.

## 보정과 Smart Lens 지원 범위

화면 보정과 Smart Lens는 Android 13 이상에서 하드웨어 가속이 켜진 뷰어에서 사용할 수 있어요. 보정 방식에 따라 사진 전용이거나 SDR sRGB 미디어에서만 지원될 수 있어요.

Smart Lens를 사용하려면 **보정 옵션 → AI 화질 개선**에서 Fast 또는 Ultra를 선택해요. **스마트 렌즈** 모드에서 원 안쪽을 드래그해 이동하고, 테두리 손잡이를 드래그해 크기를 조절한 뒤 **적용**을 눌러요. 같은 항목에서 영역을 움직이는 동안 이전 결과를 계속 볼 수 있고, 다시 적용하면 새 결과로 바뀌어요. **전체 화면** 모드에서는 현재 뷰어에 보이는 이미지 영역을 처리해요.

정지 사진은 열린 상태에서 적용할 수 있어요. 영상, 모션포토의 영상 부분, 애니메이션 이미지는 일시정지한 프레임에서 사용할 수 있어요. HDR·광색역·투명 이미지 등에서는 원본 표시 위에 디테일 개선을 적용해요. 모델 출처와 지원 범위는 [Smart Lens 검증 보고서](SMART_LENS_VALIDATION.md)에 기록했어요.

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
| `ui/viewer/` | 사진·영상 뷰어, 제스처, 화면 보정과 Smart Lens |
| `ui/settings/` | 설정, 앱 정보, 권한 안내와 제3자 고지 |
| [`devtool/`](devtool/README.md) | 화면 보정을 검증하는 별도 실험 앱 |

단위 테스트는 `app/src/test/`, 기기 테스트는 `app/src/androidTest/`에 있어요. 대용량 앨범 처리 방식은 [미디어 페이징과 인덱스 문서](docs/LARGE_MEDIA_OPTIMIZATION.md)에 정리했어요.

## 라이선스 및 법적 고지

앱에 포함된 라이브러리와 모델의 고지 원문은 **더보기 → 설정 → 라이선스 및 법적 고지**에서 볼 수 있어요. Gradle 고지 검증은 런타임 라이브러리, 모델, 고지 파일과 배포 검토 상태를 확인해요.

```sh
bash ./gradlew :app:generateReleaseLicenseNotices :app:verifyReleaseLicenses
```

배포용 고지는 `app/build/reports/license-notices/`에 생성돼요. 릴리즈 빌드에서는 모델 원본과 변환본에 대한 검토 기록 및 패키지 고지를 검증해요. 자세한 근거와 검증 항목은 [제3자 라이선스 배포 검토](docs/THIRD_PARTY_LICENSE_AUDIT.md)를 참고하세요.
