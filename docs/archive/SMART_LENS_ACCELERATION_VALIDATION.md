# Veyra View Smart Lens 가속화 검증

- 작업 시작 시 원격 `main`은 `abcef378790a44d15f9accb4f1cdcf53a65cf874`였다.
- 해당 커밋의 `MediaViewer.kt`에 문자열 `…1051 tokens truncated…`가 소스로 들어 있어 debug/release 컴파일이 실패했다. 직전 정상 소스 `868ed7a`에서 잘린 페이저 블록을 되살린 `c1465ef`를 Android 비교용 기준으로 삼았다.
- APK 소스는 `072d2c2d0cd3b9c2f47813085f6a5fb788a2be02`다. 두 작업 커밋은 로컬에 있다.

## 적용 및 채택 판정

| 항목 | 결과 | 상태 |
|---|---|---|
| Fast 제품 모델 | QuickSRNet Large 3×, 128/halo 16. Real-ESRGAN 부하 및 품질 비교 결과로 교체 보류 | 채택 기준 미충족 |
| Ultra 제품 모델 | 기존 Swin2SR Real-World x4 BSRGAN-PSNR, 64/halo 16, 모델 파일 SHA-256 동일 | 모델 유지 |
| 모델 파일 준비 | 기존 임시 복사/삭제에서 모델별 SHA-256 캐시로 변경. 같은 크기의 손상도 검출하고 임시 파일 검증 후 동일 디렉터리에서 원자적으로 교체 | 구현 · Android 실행 NOT VERIFIED |
| CPU 세션 | 모델/백엔드/스레드가 같으면 한 세션 재사용. 5초 idle, 512 MiB headroom, 열 상태 LIGHT 이하에서만 유지. Adaptive LUT 사용, 화면 이탈, trim, 열 상승 시 기존 뷰어 추론 잠금 아래 해제 | 구현 · TTL 성능 및 PSS NOT VERIFIED |
| 타일 / 표시 | 기존 모델별 shape/halo, 원형 feather, 원자적 최종 합성 및 이미지/일시정지 프레임 경로 유지. 타일별 리소스 확인과 RunOptions 취소 수명 유지 | Android 실행 NOT VERIFIED |
| 대체 경로 | 제품은 ORT CPU. 계측에서 XNNPACK을 명시적으로 고르고 허용된 경우 ORT 오류 시 화면 버퍼를 비운 뒤 CPU로 한 번 재시도. 취소 확인 후 재시도 여부 결정 | 기기에서 초기화/오류/취소 NOT VERIFIED |
| XNNPACK | ORT Android 1.22.0 Maven AAR의 네 ABI에 XNNPACK native 구현 문자열 및 Java API 확인. ORT 스레드 1, XNNPACK 내부 스레드 분리. Android 계측은 프로필에 실제 실행 노드를 기록 | AAR 포함 확인 · 실제 할당/성능 NOT VERIFIED |
| QNN HTP / LiteRT GPU | 배포 APK에 가속기 런타임 없음. Qualcomm에서 동일 모델의 128×128 ONNX/TFLite 등 별도 포맷 및 장치별 결과 제공. 배포 권한 및 앱과 동일한 엔진/입력/정규화/품질을 검증할 필요가 있음 | 이번 APK N/A · 후보 NOT VERIFIED |
| NNAPI | 비교 대상으로도 실행하지 않음 | N/A |

TTL 5초는 짧은 재적용을 지원하는 임시값이다. warm 결과와 PSS 데이터로 조정 여부를 판단한다. 화면 표시 지연과 GPU 렌더 완료는 Android 계측 값과도 따로 확인해야 한다.

## 모델과 라이선스

- Real-ESRGAN 원본 모델 코드는 `a4abfb2979a7bbff3f69f58f58ae324608821e27`의 SRVGGNetCompact를 사용했다. 원본 코드 라이선스는 BSD-3-Clause다. 공식 `v0.2.5.0` 릴리스의 FP32 `params`를 SHA-256으로 고정했다. 보간식은 `strength × general + (1 − strength) × weak`다.
- FP32 기준은 batch 1, planar NCHW RGB, sRGB 채널을 [0, 1]로 정규화, FP32 입출력, native 4×, ONNX opset 17이다. 참조 도구는 PyTorch 2.8.0+cpu, ONNX 1.19.0, ORT 1.22.0이다.
- FP32 최대 절대 오차 허용치는 0.00025이며 128 입력에서 weak 0.000150741, 0.5 보간 0.000005305, general 0.000003934였다. 동일한 0.5 보간 가중치로 64·192·256 고정 shape 내보내기와 참조값 비교를 통과했다. shape 간 Android 성능, 동일 입력의 타일 경계 일치, Swin2SR 128 재내보내기는 NOT VERIFIED다.
- FP16 내부 연산·FP32 입출력 후보는 호스트에서 0.005 한도를 초과해 FAIL이다. 첫 랜덤 입력에서 최대 절대 오차가 0.006384였다. INT8은 대표 보정 데이터 및 앱 화질 검증이 없어 NOT VERIFIED다.
- 제품 APK에는 Real-ESRGAN 가중치, 변환 도구, QNN 또는 LiteRT가 들어가지 않는다. Qualcomm 최적화 바이너리의 별도 배포 권한은 확인하지 못했다. 기존 Fast/Ultra LICENSE·NOTICE 및 앱 라이선스 목록은 기존 제품 구성에 적용된다.
- 비교 이미지 원본은 scikit-image 0.25.2의 NASA Eileen Collins 사진(퍼블릭 도메인)과 Stefan van der Walt의 Chelsea(CC0)다. 테스트 사진과 비교표는 APK에 들어가지 않는다.

| 128 타일 | 바이트 | SHA-256 |
|---|---:|---|
| general 체크포인트 | 4,885,111 | `8dc7edb9ac80ccdc30c3a5dca6616509367f05fbc184ad95b731f05bece96292` |
| weak 체크포인트 | 4,885,111 | `1641f8c4464b9f097c9fdda5589273713f67cf59f3d909e0bd688f0cee269dca` |
| FP32 strength 0 | 4,866,409 | `c425e6e345754075ef5ed323749089385845ade7417c7c48c19149d7b0235911` |
| FP32 strength 0.5 | 4,866,409 | `84bf251eed80c6fc4eb7290810e52a08790d0e745fe291e575e4589fa9c26b16` |
| FP32 strength 1 | 4,866,409 | `bae359e759ad606365c9fa542e95f5f05ccb3580553c181b3a6080fae2cd5799` |

자료: [Real-ESRGAN 코드 및 라이선스](https://github.com/xinntao/Real-ESRGAN/tree/a4abfb2979a7bbff3f69f58f58ae324608821e27) · [모델 릴리스](https://github.com/xinntao/Real-ESRGAN/releases/tag/v0.2.5.0) · [Qualcomm 모델 카드](https://huggingface.co/qualcomm/Real-ESRGAN-General-x4v3) · [ORT XNNPACK](https://onnxruntime.ai/docs/execution-providers/Xnnpack-ExecutionProvider.html) · [ORT QNN](https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html) · [LiteRT Android](https://developers.google.com/edge/litert/android) · [사진 출처](https://scikit-image.org/docs/0.25.x/api/skimage.data.html)

## 호스트 품질 및 지연

AMD EPYC 9V74 x86-64에서 ORT 1.22.0 CPU를 사용했다. 128/halo 16, 입력 96×96 → 출력 384×384 및 입력 256×256 → 출력 1,024×1,024를 모델별로 같은 크기로 맞췄다. cold 3회와 같은 세션의 warm 10회를 분리했다. cold는 세션 생성부터 이미지 합성까지, warm은 전처리·추론·합성 및 출력 리사이즈까지다. 비교 이미지는 RGB 모델 출력이며 Veyra의 detail-only 화면 합성은 적용하지 않았다. Android 디코드, APK 자산 복사, 화면 표시, PSS 및 발열은 범위 밖이다. 공유 호스트의 수치는 ARM 실기기 결과에 해당하지 않는다.

| 입력 | 모델 | 타일 | 세션 생성 p50 (ms) | cold p50 (ms) | warm p50 / p95 (ms) | warm 타일 p50 (ms) |
|---|---|---:|---:|---:|---:|---:|
| 96² | QuickSRNet | 1 | 3.2 | 149.9 | 144.9 / 161.3 | 140.5 |
| 96² | Real-0 | 1 | 5.9 | 450.5 | 448.8 / 531.3 | 446.7 |
| 96² | Real-0.5 | 1 | 6.3 | 452.4 | 460.4 / 556.0 | 457.7 |
| 96² | Real-1 | 1 | 11.0 | 490.5 | 507.0 / 589.6 | 504.1 |
| 256² | QuickSRNet | 9 | 2.8 | 1359.2 | 1426.9 / 1529.9 | 154.5 |
| 256² | Real-0 | 9 | 8.7 | 4465.6 | 4554.6 / 4848.4 | 480.9 |
| 256² | Real-0.5 | 9 | 9.4 | 4384.6 | 4609.1 / 4657.6 | 480.3 |
| 256² | Real-1 | 9 | 6.3 | 4836.2 | 4517.0 / 5018.5 | 482.2 |

아래는 합성 열화 입력에서 깨끗한 참조와 비교한 RGB PSNR(dB)이다. 지표는 비교 JPEG로 저장하기 전에 계산했다.

| 입력 | Bicubic | QuickSRNet | Real 0 | Real 0.5 | Real 1 |
|---|---:|---:|---:|---:|---:|
| astronaut/clean | 24.11 | 27.08 | 22.85 | 22.78 | 22.67 |
| astronaut/jpeg | 20.04 | 20.09 | 20.52 | 20.45 | 19.98 |
| astronaut/low_light | 31.31 | 29.45 | 31.20 | 31.91 | 31.83 |
| chelsea/clean | 29.99 | 31.12 | 28.63 | 28.85 | 28.55 |
| chelsea/jpeg | 25.72 | 25.62 | 25.51 | 25.77 | 25.56 |
| chelsea/low_light | 33.27 | 29.96 | 33.65 | 35.70 | 35.99 |

Real-ESRGAN 0.5는 JPEG 인물의 헬멧 경계와 저조도 고양이의 색 노이즈를 개선했다. JPEG 인물의 얼굴과 천 패치, 고양이의 약한 털 결은 일부 매끈해지거나 뭉개졌다. 두 clean 입력에서 PSNR이 QuickSRNet보다 낮았고, 0.5 보간 모델은 256² 입력의 warm p50이 약 3.2배 길었다. 현재 후보는 Fast 기본값으로 채택하기에 품질·시간 근거가 부족하다. 풍경, 작은 문자, 원래 12MP 사진, HDR/HEIC, 투명 PNG, EXIF 미러 방향, 일시정지 영상 및 SSIM은 NOT VERIFIED다.

같은 96² 입력의 Swin2SR은 64/halo 16, ORT CPU 2스레드, 9타일이었다. 세션 생성 p50 1,182.9ms, cold p50 20,589.2ms, warm p50/p95 19,968.2/22,015.2ms, warm 타일 p50 2,212.7ms였다. 이 호스트 조건에서는 타일 추론이 큰 비중을 차지했다. 세션 재사용에 따른 Android 처리 시간 개선 폭은 NOT VERIFIED다.

0.5 모델의 256² 입력에서 고정 타일 64/128/192/256을 같은 halo 16으로 비교했다. 128과 192의 warm 중앙값 차이는 0.4% 수준이었다. 이 호스트 수치만으로 제품 타일 크기를 바꿀 근거는 부족하다.

| 타일 | 호출 수 | cold p50 (ms) | warm p50 / p95 (ms) | warm 타일 p50 (ms) |
|---|---:|---:|---:|---:|
| 64 | 64 | 7,479.9 | 7,698.6 / 8,719.4 | 117.3 |
| 128 | 9 | 4,306.3 | 4,125.4 / 4,554.0 | 450.3 |
| 192 | 4 | 4,634.4 | 4,140.5 / 4,317.3 | 1,030.7 |
| 256 | 4 | 7,815.3 | 7,941.1 / 8,637.0 | 1,931.7 |

ZIP에는 호스트 지연·PSNR 원본 JSON과 비교 이미지를 넣었다.

![같은 사진에서 입력, 참조, QuickSRNet, Real-ESRGAN과 Swin2SR 비교](smart-lens-comparison.jpg)

## 재현 명령

공식 가중치와 고정된 architecture 파일을 받아 FP32 모델을 생성한다. FP16 검사를 재현하려면 `onnxconverter-common==1.16.0`을 설치하고 `--fp16-output realesr-half.onnx`를 추가한다. FP16 오차 초과 시 스크립트가 비정상 종료한다.

```bash
commit=a4abfb2979a7bbff3f69f58f58ae324608821e27
release=https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0
curl -fLO "https://raw.githubusercontent.com/xinntao/Real-ESRGAN/$commit/realesrgan/archs/srvgg_arch.py"
curl -fLO "$release/realesr-general-x4v3.pth"
curl -fLO "$release/realesr-general-wdn-x4v3.pth"
python scripts/export_realesr_general_x4v3.py srvgg_arch.py realesr-general-x4v3.pth \
  realesr-128-0.5.onnx --weak realesr-general-wdn-x4v3.pth --strength 0.5
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
```

Android 13 이상 기기에서 debug APK와 대응하는 계측 APK를 설치한다. 기존 설치와 디버그 키가 다르면 설치가 거부될 수 있다. 제품 APK와 비교 기준 빌드에서 같은 시나리오와 시드, 온도, 입력·출력 크기를 사용한다. 한 번에 장치 한 대를 연결한다.

```bash
adb install -r Veyra_View_Smart_Lens_Debug.apk
adb install -r Veyra_View_Smart_Lens_AndroidTest.apk
adb shell am instrument -w \
  -e class com.core.veyraview.SmartLensPipelineTest \
  com.core.veyraview.test/androidx.test.runner.AndroidJUnitRunner

adb shell am instrument -w \
  -e class 'com.core.veyraview.SmartLensThreadBenchmark#profileBackendAndCompareToCpu' \
  -e smartLensBenchmark true -e smartLensBackend Xnnpack -e smartLensMode Ultra \
  com.core.veyraview.test/androidx.test.runner.AndroidJUnitRunner

adb shell am instrument -w \
  -e class 'com.core.veyraview.SmartLensThreadBenchmark#compareLatency' \
  -e smartLensBenchmark true -e smartLensMode Fast -e smartLensBackend Cpu \
  -e smartLensScenario Viewport -e smartLensSourceEdge 256 -e smartLensDisplayEdge 768 \
  -e smartLensWarmSession true -e smartLensRepetitions 10 -e smartLensSampleMemory true \
  com.core.veyraview.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s SmartLensBenchmark:I SmartLensTest:I
```

`smartLensThreads`로 1/2/4/6 중 각 장치가 허용하는 스레드 수를 지정한다. cold 세션은 `smartLensWarmSession false`로 따로 기록한다. 캐시 파일과 세션 cold의 구분에 유의한다. 백엔드 프로필 실행은 시간 측정과 별도로 수행한다. 비교용 ONNX를 추가하려면 아래와 같이 지정한다. 체크섬은 실제 내보낸 파일의 값을 사용한다.

```bash
adb shell "run-as com.core.veyraview sh -c 'cat > cache/realesr-128-0.5.onnx'" < realesr-128-0.5.onnx
candidate_sha=$(sha256sum realesr-128-0.5.onnx | cut -d ' ' -f 1)
adb shell am instrument -w \
  -e class 'com.core.veyraview.SmartLensThreadBenchmark#profileBackendAndCompareToCpu' \
  -e smartLensBenchmark true -e smartLensBackend Xnnpack -e smartLensMode Fast \
  -e smartLensCandidate realesr-128-0.5.onnx -e smartLensCandidateSha256 "$candidate_sha" \
  com.core.veyraview.test/androidx.test.runner.AndroidJUnitRunner
```

프로필 로그의 `nodes`는 실제 실행 프로바이더별 고유 이벤트 이름 수다. 실행 그래프의 분할 및 최적화 때문에 원본 ONNX 노드 수와 다를 수 있다. CPU와 XNNPACK을 각각 실행해 지연을 비교하고 필요 시 `run-as com.core.veyraview`로 프로필 JSON을 가져온다.

## Android 빌드 및 회귀 검증

| 항목 | 결과 |
|---|---|
| debug 앱 및 계측 APK | 빌드 PASS. 두 파일의 APK v2 서명 검증 및 서명 인증서 일치 확인 |
| JVM 단위 테스트 | 기준 65개, 변경 후 66개 모두 PASS |
| debug 전체 lint | FAIL. 기존 구문 3건(HalfFloat)과 기존 번역 리소스 18건(MissingTranslation)이 오류로 보고됨 |
| release | R8, lintVital, 라이선스 및 패키징 PASS. 배포 서명키 없는 unsigned 빌드 |
| manifest·ABI | `com.core.veyraview`, Veyra View, minSdk 24, targetSdk 37, 동일 권한, arm64-v8a/armeabi-v7a/x86/x86_64 확인 |
| 원본 모델 및 고지문 | 기준/변경 release APK 안의 Smart Lens 자산 9개가 SHA-256 기준 일치 |
| Android 계측 및 출시 초기 실행 | 연결된 장치·AVD 없음. 설치, 첫 실행, InitializationProvider, JNI 로드와 UI 회귀 NOT VERIFIED |
| 실기기 성능 및 안정성 | GPU/NPU, 실제 XNNPACK 노드 할당, CPU fallback, Android cold/warm, 취소·열·PSS·프레임, 30회 반복 NOT VERIFIED |

| APK | 바이트 | SHA-256 |
|---|---:|---|
| 복원 기준 release unsigned | 58,013,906 | `b39932168a707fb229a4c6135f986057703815cac6f15f0509734b27bcf20bac` |
| 변경 release unsigned | 58,022,562 | `e17be9f23db78cddb996331ed8c736f3e425762f9c275cc2d3b20481ecb77f8b` |
| 변경 debug | 73,304,158 | `ef872ae96827488a7bfaab91ed8c181283624d6b9cad5676a4f297fbefc6ae2e` |
| 변경 AndroidTest | 1,413,766 | `7124fe014f44d08b89401b36ac828c99fd262824bd8e182d00460ce8908745c6` |

release APK는 복원 기준 대비 8,656바이트 증가했으며 약 58.02MB다. 배포 서명된 기존 앱에서 업데이트 설치와 최초 실행은 NOT VERIFIED다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `MediaViewer.kt` | 기준 소스의 잘린 페이저 블록 복원 |
| `SmartLensEngine.kt`, `SmartLensInference.kt` | 기존 타일 합성과 추론 세션 실행 분리, 세션 재사용, debug 백엔드 프로필 및 CPU 대체 |
| `SmartLensModel.kt` | 해시 캐시, 원자적 쓰기, 손상 및 부족 공간 정리 |
| `SmartLensSession.kt`, `SmartLensThreadPolicy.kt`, `ViewerAdaptiveLut.kt` | 생명주기와 리소스 상태에 따른 해제 및 LUT와 추론 리소스 공유 |
| `SmartLensMeasurement.kt`, `SmartLensThreadBenchmark.kt` | 백엔드/프로필/세션 재사용과 CPU 기준 비교 기록 |
| `SmartLensPipelineTest.kt`, `SmartLensThreadPolicyTest.kt` | 30회 교대 실행, 동일 크기 손상 복구, idle 유지 자원 기준 검사 |
| `scripts/export_realesr_general_x4v3.py`, `scripts/compare_smart_lens_host.py` | 고정 shape 모델 내보내기와 호스트 측 비교 |

ZIP의 `smart-lens-source.patch`는 작업 시작 SHA에서 `git am smart-lens-source.patch`로 적용할 수 있다.
