# Veyra View GPU 보정 PoC 검증 보고서

검증일 2026-12-03 KST · 기준 커밋 `48074a992d0478be21cc74d10ea5f266730cd82f`

## 저장소 및 모듈 구조

기준 브랜치는 `main`이고 복제 직후 작업 트리는 깨끗했어요. 기존 앱은 `:app` 하나이며 `com.core.veyraview`, Compose, minSdk 24, compile/target SDK 37을 사용해요. 루트 Gradle은 version catalog의 AGP 9.4.1 및 Compose 플러그인 2.2.10, Gradle Wrapper 9.6.0, Gradle 데몬 JDK 25를 사용해요.

devtool의 화면은 Native View로 구성해 ImageView에 RenderEffect를 직접 걸고 Media3 PlayerView와 같은 표시 영역을 사용해요. 기존 파일의 변경은 `settings.gradle.kts`에 추가한 `include(":devtool")` 한 줄이에요. 독립 앱 `com.core.veyraview.devtool`은 API 33부터 지원하며 Media3 1.11.1과 Coroutines 1.10.2를 모듈 내부에 선언해요. `beforeVariants`로 devtool release 변형을 비활성화했어요. 작업 범위는 로컬 복제본이에요.

## 구현 판단

- **이미지**는 화면 크기에 맞춘 sRGB 디코딩 결과 하나를 표시해요. 동시 디코딩 1개와 변당 2048px 상한을 사용해요. AGSL 소스는 한 번 컴파일하고 uniform과 RenderEffect를 갱신해요. 알파가 있는 픽셀은 보정 전후에 premultiplied RGB를 풀고 복구해요.
- **영상**은 기본 MediaCodec 구현에 Media3 효과 그래프를 연결해요. 표시에는 SurfaceView를 사용하며, GL 프로그램 한 개가 immutable 보정값의 최신 스냅샷을 읽어요. Effect OFF는 동일 그래프 안에서 수식을 건너뛰므로 OFF/ON 성능 비교는 보정 연산의 추가 비용을 보여줘요.
- **일시정지**는 Media3 1.11.1 소스에서 기본 그래프의 replay cache가 꺼져 있음을 확인하고, devtool의 렌더러 팩터리에서 켰어요. 100ms 디바운스 뒤 `REDRAW`로 캐시된 프레임을 다시 처리해요. 외부 seek 호출이나 play 호출은 없어요. Media3의 캐시는 텍스처 두 장으로 제한돼요. SDR RGBA8 텍스처 2장을 단순 환산하면 1080p 약 15.8MiB, 4K 약 63.3MiB예요. 이 값은 드라이버 정렬·다른 패스·디코더 버퍼를 제외한 계산값이에요.
- **Auto**는 짧은 변까지 비례 축소한 최대 192px 샘플로 5/50/95 percentile을 구해요. 이미지 분석 결과는 해당 이미지가 표시되는 동안 재사용해요. 비디오는 현재 위치 근처의 키프레임을 별도로 한 번 추출하고 고정값을 적용해요. 실시간 GPU readback과 EMA는 후속 실험이에요.

공식 문서 및 선택 버전의 소스 · [RuntimeShader](https://developer.android.com/reference/android/graphics/RuntimeShader) · [ExoPlayer](https://developer.android.com/reference/androidx/media3/exoplayer/ExoPlayer) · [Media3 1.11.1 렌더러](https://github.com/androidx/media/blob/1.11.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/video/MediaCodecVideoRenderer.java) · [프레임 캐시](https://github.com/androidx/media/blob/1.11.1/libraries/effect/src/main/java/androidx/media3/effect/ReplayableFrameCacheGlShaderProgram.java) · [AGP 9.4 호환성](https://developer.android.com/build/releases/agp-9-4-0-release-notes).

## 측정 범위

Android 에뮬레이터는 API 35, x86_64, 720×1280, TCG CPU 에뮬레이션과 SwiftShader를 사용했어요. 호스트에는 KVM과 GPU 장치가 없었고 ADB 실기기도 연결돼 있지 않았어요. 호스트 셰이더 수치와 에뮬레이터 수치를 제품의 GPU 성능 수치로 외삽할 수 없어요. 실기기 재생 타이밍과 메모리 예산은 동일 소스와 재생 구간에서 따로 측정해야 해요.

### 셰이더 기준 출력

| 검사 환경 | 입력 및 비교 | 결과 |
|---|---|---|
| Skia 144.1 호스트 래스터 | AGSL에 사용하는 동일한 셰이더 문자열, 256단계 회색 램프, 불투명·반투명·완전 투명 행, 항등과 3개 보정 조합 | 알파 전 픽셀 일치. RGB 채널 오차 최대 1/255 |
| Mesa llvmpipe GLES | 비디오 GL 셰이더 문자열, 4개 RGBA 패치, OFF·항등·감마 상하·조합 보정 | 알파 및 OFF/항등 출력 일치. 조합 보정 채널 오차 최대 1/255 |

호스트 검사는 셰이더와 기준 수식의 일치 정도를 확인해요. Android의 HWUI와 Media3 사이 색공간 및 YUV 변환 일치도는 동일 장면 캡처를 별도로 비교해야 해요.

## 빌드 검증

| 명령·검사 | 결과 |
|---|---|
| `:devtool:assembleDebug` | PASS · `devtool/build/outputs/apk/debug/devtool-debug.apk` 생성 |
| `:devtool:testDebugUnitTest` | PASS · 7개 실행, 실패·오류·건너뜀 각각 0 |
| `:devtool:tasks --all` | PASS · debug 빌드·테스트 태스크 확인, release 빌드 변형 없음 |
| debug APK 검사 | PASS · 서명 v2 검증, 패키지 `com.core.veyraview.devtool`, minSdk 33, targetSdk 37 |

다운로드용 APK의 SHA-256은 `f2fb12b44e67dbc479a43ca1165196b4f9925d11d73f59abcc3c9269530d1e84`예요. 에뮬레이터 계측에는 같은 소스를 Android SDK 도구와 Kotlin으로 조립한 시험용 APK를 사용했어요. 사용자에게 제공하는 APK는 Gradle 산출물이에요.

초기 실행에서는 네트워크와 SDK 패키지 인식 때문에 Gradle 태스크 실행이 막혔어요. 임시 작업 영역에 공식 Gradle 배포판과 SDK를 설치하고 패키지 메타데이터를 등록한 뒤 다시 빌드했어요. 의존성 다운로드 중 사용한 환경 설정과 임시 미디어 제공자는 제품 저장소 변경에 포함하지 않았어요.

## 검증 결과

| 항목 | 상태 | 증거 | 남은 검증 |
|---|---|---|---|
| 이미지 수동 보정 | PASS | API 35 에뮬레이터에서 밝기 변경 및 OFF 픽셀 확인. 호스트 셰이더에서 감마·대비·알파 확인 | 실기기 슬라이더 지연과 AGSL 색 정확도 |
| 비디오 수동 보정 | PARTIAL | GLES 셰이더 출력 및 MediaCodec 초기화 확인. Android 영상 출력 비교를 마치지 못했어요 | 실기기 재생, 보정 OFF/ON, seek·loop |
| 일시정지 중 보정 | NOT RUN | 캐시 활성화와 Media3 REDRAW 호출 경로 구현. 화면 캡처 전 에뮬레이터 종료 | 고정 위치·동일 프레임에서 픽셀과 디코더 카운터 비교 |
| 이미지 자동 보정 | PASS | 어두운 JPEG에서 관측 픽셀 76 → 117. 균일·정상 노출·밝은 샘플은 단위 테스트 | 실사진 여러 장과 노출별 시각 비교 |
| 비디오 실시간 자동 보정 | NOT RUN | 키프레임 기반 고정 Auto 구현. 실시간 분석과 고정 Auto의 Android 출력 시험은 미완료 | GPU readback 비용·시간적 평활화 |
| 100장 반복 메모리 | PARTIAL | 100장 한 회차와 두 번째 회차 50번째까지 프레임 커밋. 동시 디코딩 최대 1개. 300장 완료와 종료 안정화는 미확인 | 실제 GPU 메모리, 50MP 및 백그라운드·회전 반복 |
| 영상 재생 성능 | NOT RUN | 1080p 30fps 입력 형식은 확인했어요. 동일 구간 OFF/ON 비교와 4K 시험은 미완료 | 실기기에서 dropped frame, UI jank, 입력 지연 각각 비교 |
| 제품 release 격리 | PASS | 제품 release APK/AAB 빌드 및 내용 검사. 제품 classpath, DEX, 매니페스트·리소스·에셋에서 devtool 부재 | 검사 범위 완료 |

### 에뮬레이터 실행

별도 테스트 APK의 읽기 전용 콘텐츠 제공자로 생성 미디어를 전달했어요. 이미지 100장 중 10장은 4000×3000 JPEG, 90장은 1920×1080 JPEG예요. 영상은 프레임 번호를 넣은 1920×1080, H.264 8-bit, 30fps, AAC 클립이에요. 에뮬레이터에서 `c2.goldfish.h264.decoder`가 초기화됐고 MediaCodecList는 에뮬레이터 내부에서 하드웨어 가속으로 표시했어요. 해당 수치는 실기기 하드웨어 경로의 증거로 사용하지 않았어요. Media3가 받은 형식은 limited range였고 color space와 transfer는 unset으로 기록됐어요.

첫 시험에서 단일 이미지 디코딩은 1920×1080 → 654×368로 완료됐어요. 시스템 UI 응답 지연 및 backing surface 부재 상태에서 PixelCopy와 프레임 제출이 막혔어요. 비디오는 디코더 초기화와 입력 형식 로그까지 남았고, 표시 프레임은 기다리는 시간 내에 관측되지 않았어요. 순차 시험은 첫 이미지의 frame commit 타임아웃으로 중단했어요.

| 첫 시험 지점 | Java 사용 KiB | Native 할당 KiB | PSS KiB | Graphics 요약 KiB | 표시 Bitmap B | 활성 / 최대 디코드 |
|---|---:|---:|---:|---:|---:|---:|
| 100×3 시작 전 | 8559 | 10511 | 30929 | 0 | 0 | 0 / 1 |
| 첫 프레임 타임아웃 후 해제 | 8687 | 11422 | 32288 | 0 | 0 | 0 / 1 |
| 이미지 해제 후 안정화 측정 | 8687 | 11423 | 32565 | 0 | 0 | 0 / 1 |

Graphics 요약의 0은 이 환경에서 기록된 값이에요. GPU 할당이 없었다는 근거로 사용하지 않았어요. 이 시험에는 회차 간 비교가 가능한 표본이 없어요.

표시 장치 상태를 깨우고 devtool 창의 포커스를 확인한 재시도에서는 아래 결과를 얻었어요.

| 항목 | 관측 결과 |
|---|---|
| 이미지 수동 보정 | 같은 픽셀의 red 채널이 76 → 152로 변경됐고 Effect OFF 후 76으로 돌아왔어요. 밝기 슬라이더 100단계 범위도 확인했어요. |
| 이미지 Auto | 같은 픽셀이 76 → 117로 변했어요. 이 재시도는 어두운 JPEG 한 장을 사용했어요. |
| 비디오 | 에뮬레이터 호스트가 H.264 출력 중 유효하지 않은 color buffer를 여러 번 보고했고, 영상 시험 중 에뮬레이터 프로세스가 종료 코드 137로 중단됐어요. 일시정지 프레임 캡처와 성능 비교 결과는 생성되지 않았어요. |

실제 SAF 파일 선택기도 시도했지만 에뮬레이터의 System UI 응답 지연과 에뮬레이트 저장소 오류 때문에 자동 검증은 시험용 콘텐츠 제공자 URI로 수행했어요. 시험용 APK는 이 입력을 앱의 선택 결과 처리 경로에 전달했어요.

### 순차 이미지 시험

영상과 분리한 720×1280 에뮬레이터 시험에서 100장 한 회차와 두 번째 회차의 50번째 프레임 커밋까지 확인했어요. 시험 하네스의 실행 시간 제한이 먼저 도달했어요. 첫 회차 끝 PSS는 57,170KiB, 두 번째 10번째는 32,375KiB, 50번째는 37,873KiB였어요. 완료한 150장 구간에서 동시 디코딩은 최대 1개였고 표시 Bitmap은 체크포인트에서 최대 962,688B였어요. 추가 장시간 시험에서는 에뮬레이터에 시험용 APK를 다시 설치하는 중 ADB 연결이 끊겨 렌더링을 시작하지 못했어요. 3회 완료와 종료 후 안정화 판정은 보류했어요.

| 지점 | Java 사용 KiB | Native 할당 KiB | PSS KiB | Graphics 요약 KiB | 표시 Bitmap B | 활성 디코드 | 최대 동시 디코드 |
|---|---:|---:|---:|---:|---:|---:|---:|
| stress-before | 2958 | 16727 | 27578 | 0 | 0 | 0 | 0 |
| pass-1-image-1 | 3118 | 17569 | 29462 | 0 | 722752 | 0 | 1 |
| pass-1-image-10 | 3118 | 26120 | 37176 | 0 | 962688 | 0 | 1 |
| pass-1-image-25 | 3246 | 39884 | 50835 | 0 | 962688 | 0 | 1 |
| pass-1-image-50 | 3051 | 32834 | 43403 | 0 | 962688 | 0 | 1 |
| pass-1-image-100 | 3087 | 46579 | 57165 | 0 | 962688 | 0 | 1 |
| pass-1-end | 3087 | 46579 | 57170 | 0 | 962688 | 0 | 1 |
| pass-2-image-1 | 3119 | 47291 | 57884 | 0 | 722752 | 0 | 1 |
| pass-2-image-10 | 2931 | 21780 | 32375 | 0 | 962688 | 0 | 1 |
| pass-2-image-25 | 3027 | 35485 | 46045 | 0 | 962688 | 0 | 1 |
| pass-2-image-50 | 2959 | 27217 | 37873 | 0 | 962688 | 0 | 1 |

## 제품 release 격리

기존 설정의 제품 `:app:assembleRelease`와 `:app:bundleRelease`가 성공했어요. 같은 Gradle 실행에 `:app:dependencies --configuration releaseRuntimeClasspath`가 포함됐고, 제품 의존성 트리에서 devtool 프로젝트와 Media3가 발견되지 않았어요. R8 중간 DEX의 클래스 1,630개도 `dexdump`로 확인했어요. devtool 및 Media3 클래스는 0개였어요.

| 산출물 | 검사 | 결과 |
|---|---|---|
| `app/build/outputs/apk/release/app-release-unsigned.apk` | DEX, AAPT2 매니페스트, 리소스 테이블 및 res/assets 검사 | 패키지 `com.core.veyraview`, minSdk 24. devtool·Media3 클래스 및 devtool 매니페스트·리소스·에셋 항목 0개 |
| `app/build/outputs/bundle/release/app-release.aab` | base DEX, Bundletool 매니페스트·번들 검증, 리소스 테이블 및 res/assets 검사 | 패키지 `com.core.veyraview`, minSdk 24. devtool·Media3 클래스 및 devtool 매니페스트·리소스·에셋 항목 0개 |

같은 검사로 devtool debug APK의 devtool 및 Media3 패키지와 리소스 식별자가 검출되는 것을 확인했어요. 제품 APK와 AAB의 SHA-256과 검사 결과는 source/evidence ZIP의 `evidence/release-artifacts-inspection.log`에 있어요.

## 제품 적용 판단

AGSL 이미지 경로는 다음 제품 검증에 사용할 가치가 있어요. 현재 이미지 한 장을 유지하고 보정 시 디코딩을 반복하지 않는 구조가 Veyra View의 뷰어 요구사항에 맞아요. 제품 반영 기준으로는 동일 사진에서 슬라이더를 연속 변경하며 decode counter가 고정되는지, 100장×3회 마지막 회차와 화면 종료 후 native/PSS 및 GPU 지표가 안정화되는지 확인해야 해요. 2048px 제한은 이번 실험의 상한이므로 제품의 고해상도 확대 품질과 함께 별도로 정해야 해요.

Media3의 기본 디코더와 단일 GL 효과도 다음 후보로 유지할 만해요. 일시정지 프레임 편집을 제품에서 적용할지는 대표 실기기에서 동일 프레임 재처리와 지연을 확인하고, replay cache의 비용까지 측정한 뒤 결정하는 게 적절해요.

| 일시정지 경로 대안 | 판단 기준 |
|---|---|
| Media3 replay cache | 플레이어 위치를 유지하며 프레임을 다시 처리하는 구현이에요. 현재 API는 불안정 API이고 프레임 복사 패스와 최대 두 장의 텍스처가 필요해요. 버전 변경 시 seek·loop·재처리 회귀를 확인해야 해요. |
| 일시정지 위치로 명시적 seek | 구현 변경은 적지만 디코더 작업과 프레임 재선택이 발생할 수 있어요. 키프레임 간격, 정확도와 반응 지연을 함께 봐야 해요. |
| 별도 고정 프레임 합성 | 보정된 표시를 독립적으로 갱신할 수 있어요. Surface/텍스처 소유권, 색 변환과 복사 비용까지 구현·검증해야 해요. |
