# Veyra DevTool

Android API 33 이상에서 실행하는 Veyra View GPU 보정 PoC입니다. 제품 앱과 함께 설치할 수 있는 별도 debug 앱이며 패키지명은 `com.core.veyraview.devtool`입니다.

## 빌드 및 설치

저장소의 JDK 25, Gradle 9.6.0, AGP 9.4.1과 Android SDK API 37, Build Tools 36.0.0을 사용합니다. Android Studio에서 `devtool` 실행 구성을 선택하거나 저장소 루트에서 다음을 실행합니다. Windows에서는 `gradlew.bat`를 사용합니다.

```sh
bash ./gradlew :devtool:assembleDebug :devtool:testDebugUnitTest
adb install -r devtool/build/outputs/apk/debug/devtool-debug.apk
adb shell am start -n com.core.veyraview.devtool/.DevToolActivity
```

## 화면 조작

- **Image / Video**에서 시스템 파일 선택기로 로컬 SDR 미디어를 엽니다. 영상에는 Play/Pause, Loop, 탐색 막대와 재생 위치가 표시됩니다.
- **Effect**는 현재 위치에서 항등값으로 비교합니다. 수동값은 보관하며, **Reset**은 수동값과 Auto를 초기화합니다.
- **Auto**는 이미지의 축소본에서 히스토그램을 구합니다. 영상의 **Still auto on**은 클릭 시점에 가까운 키프레임을 한 번 분석하고 이후 프레임에도 고정값을 적용합니다. 슬라이더를 움직이면 Auto를 끄고 기존 수동값에서 해당 슬라이더 항목을 바꿉니다.
- **100 × 3**에서 서로 다른 URI 100개 이상을 선택합니다. 선택 목록의 첫 100개를 3회 순차 표시하고 화면 프레임 커밋을 기다립니다. AGSL을 포함해 측정하려면 실행 전에 밝기 등 수동값을 변경하고 Effect를 켭니다.
- **Cancel**은 미디어를 닫고 진행 중인 작업을 취소합니다. 화면 회전이나 백그라운드에서는 활성 렌더러를 해제하고 포그라운드 복귀 시 일반 미디어를 다시 엽니다. 스트레스 시험과 Auto는 다시 시작해야 합니다.

## 검증 절차

```sh
adb logcat -v threadtime -s VeyraGpuPoc
adb shell dumpsys meminfo com.core.veyraview.devtool
```

| 항목 | 재현 방법과 판정 |
|---|---|
| 이미지 수동 | SDR 회색 램프, 컬러 패치, 투명 PNG를 사용합니다. 각 슬라이더와 OFF/ON, Reset을 비교하고 **Measure**에서 `decodeCalls`, `shaderPrograms`가 추가 증가하지 않는지 확인합니다. |
| 일시정지 | 영상에서 일정 위치에 Pause한 뒤 **Measure**와 화면 캡처를 남깁니다. 밝기를 변경하고 100ms 이상 뒤 다시 기록합니다. 같은 재생 위치에서 픽셀이 바뀌고 GL draw가 늘며, player/decoder/GL program 생성 횟수가 같은지 확인합니다. 영상 구간을 바꾸어 paused seek 직후와 루프 경계에서도 반복합니다. |
| 순차 메모리 | 서로 다른 100개 JPEG 및 12MP/50MP 묶음을 준비합니다. 실행 전과 각 회차 1/10/25/50/100장, 회차 끝, 이미지 해제와 3초 후 지점을 비교합니다. 취소 직후 다시 실행하고 백그라운드/회전을 반복합니다. `peakDecodes=1`, `bitmapCacheBytes=0`, 크래시 없음, 워밍업 이후 회차마다 지속 상승하지 않는지 확인합니다. `summary.graphics`가 0인 기기에서는 GPU 할당 측정에 Perfetto 또는 기기 GPU 프로파일러를 사용합니다. |
| 재생 성능 | 같은 기기와 클립으로 1080p30 및 지원되는 4K30/60을 각 3회 비교합니다. OFF/ON별 동일 구간 전후 **Measure**를 눌러 영상 dropped/rendered 카운터 차이와 UI deadline 초과를 기록합니다. 슬라이더 입력 → 실제 픽셀 변화 지연은 Perfetto 또는 고속 촬영으로 별도 측정합니다. |
| Auto | 정상 노출ㆍ어두운 사진ㆍ밝은 사진ㆍ저대비 사진ㆍ투명 PNG를 비교합니다. 영상은 현재 위치로 키프레임 고정값이 갱신되는지 확인합니다. |

`Measure`의 UI 프레임 지표는 직전 측정 이후 창의 `FrameMetrics` 값입니다. 영상 카운터는 디코더 인스턴스의 누계이므로 같은 인스턴스에서 차이를 내세요. OFF는 보정 수식을 건너뛰고 Media3 효과 그래프는 유지합니다. 따라서 OFF/ON 차이는 해당 그래프에서 수식의 추가 비용을 비교하는 값입니다. 그래프 및 프레임 캐시 자체의 비용은 효과 미등록 플레이어를 비교군으로 두고 별도 측정해야 합니다.

## 구현 및 범위

- `ImageRenderer`는 `ImageDecoder`에서 EXIF·종횡비를 처리하고 sRGB로 축소 디코딩합니다. 표시 영역과 2048px 변 상한으로 4바이트/픽셀 Bitmap 기준 최대 16MiB를 목표로 합니다. 디코더 내부 메모리, HWUI 버퍼, 전환 중 이전 프레임은 별도입니다. 처리 중인 디코드는 하나이며 보정용 Bitmap 캐시는 없습니다.
- 이미지 AGSL은 하나의 `RuntimeShader`에 uniform을 갱신합니다. `RenderEffect`는 최신 uniform을 캡처하도록 다시 생성합니다. 보정식 전후에 premultiplied alpha를 풀고 복구합니다.
- 비디오는 Media3의 기본 MediaCodec 경로, SurfaceView, 단일 커스텀 GL 프로그램을 사용합니다. GL 스레드가 보정값 스냅샷을 참조합니다. 1.11.1의 렌더러 그래프 구성에서 replay cache를 켜고 일시정지 입력은 100ms 디바운스한 뒤 `REDRAW`를 호출합니다.
- AGSL은 기본 창 색공간 및 sRGB 입력을 사용합니다. Media3 기본 SDR 작업 공간은 Android의 sRGB/SMPTE 170M 취급을 따릅니다. 색상 패치로 두 경로의 디코더·매트릭스·디스플레이 차이를 검증해야 합니다. HDR의 보정 및 색 정확도는 범위 밖입니다.
- 비디오 실시간 히스토그램, GPU readback 지연, EMA는 구현 범위에서 남아 있습니다. 고정 Auto의 키프레임 추출 비용과 실제 키프레임 시점은 디코더에 따라 달라집니다.

## 제품 release 검사

```sh
bash ./gradlew :app:assembleRelease :app:bundleRelease
bash ./gradlew :app:dependencies --configuration releaseRuntimeClasspath
bash ./gradlew :devtool:tasks --all
```

제품 runtime 그래프에서 `project :devtool`, `androidx.media3`가 없는지 확인합니다. APK/AAB에서 DEX의 `com/core/veyraview/devtool` 및 `androidx/media3` 패키지, manifest의 devtool 패키지 및 Activity, 리소스 테이블의 `devtool_app_name` 및 `devtool_player`, devtool 에셋 부재를 확인합니다. `:devtool`의 release 변형은 비활성화되어 있습니다.

실행 결과는 [POC_REPORT.md](POC_REPORT.md)에 있습니다.
