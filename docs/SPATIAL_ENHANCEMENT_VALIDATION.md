# HDRNet 및 SVDLUT 개발 검증

기준은 Veyra View `main`의 `0e80f71e11b93d1b909650ac189bd207d043a255`예요. `codex/spatial-ai-enhancement`에서 구현했고, 테스트 APK에 대한 사용자 확인 후 코드의 `main` 반영을 진행했어요. 아래에는 수행한 검증과 남은 기기별 성능 측정 항목을 기록했어요.

## 구현 구조

- **7종 자동 보정.** Legacy, Adaptive Gamma, Shadow Enhancement, Local Contrast, AI Adaptive 3D LUT, HDRNet, SVDLUT를 기존 플로팅 메뉴에서 선택해요. 기본값은 AI Adaptive 3D LUT예요. 모델 초기화, 분석 대기, 모델 설치 필요, 처리 지연을 표시해요. 강도와 원본 비교는 렌더링만 갱신하고, 기존 수동 보정은 자동 보정 뒤에 적용해요. 노이즈 보정의 별도 상태와 렌더링을 유지하고 추론 잠금만 공유해요.
- **HDRNet.** `HDRNetCurves` 체크포인트의 TF 평가 그래프에서 256×256 RGB 입력부터 16×16×8 bilateral grid 출력까지 추출했어요. RGB 출력당 4개 affine 계수를 추론하고, GPU에서 학습된 CCM·piecewise guide, 깊이 보간 및 공간 보간, affine 색 변환을 적용해요. 변환 범위는 SDR RGB용 `HDRNetCurves`예요. PointwiseNNGuide, Gaussian pyramid 및 선형 RAW용 HDR+ 체크포인트는 별도 이식이 필요해요. [원본과 모델 설명](https://github.com/google/hdrnet/tree/e9a5bf59a232ee7562d02a6cf4dc5cef6191b6c6)
- **SVDLUT.** 공식 FiveK sRGB CNN이 3개 17×17 공간 그리드 평면과 3개 33×33 색상 LUT 평면 및 바이어스를 생성해요. 학습된 선형 가중치를 계수에 접어 GPU에서 `(x,y), (x,C), (y,C)` 공간 조회와 `RG, RB, GB` 색상 조회를 합산해요. 업스트림의 CPU·CUDA forward kernel은 정수형 `x_`, `y_`를 정수 분모로 나눠 대부분의 좌표를 0으로 만들어요. 앱은 논문의 정규화된 실수 좌표를 사용해요. LUT와 grid의 bin width는 원본과 동일하게 `1 / (edge - 1)`이에요. XYZ·PPR10K 변종은 이식 범위 밖이에요. [원본 코드](https://github.com/WontaeaeKim/SVDLUT/tree/4759030cb6a51641a97f4031f56bc21e032e5cea) · [논문과 수식](https://arxiv.org/abs/2508.16121)
- **공통 추론 및 이미지 렌더링.** 기존 ONNX Runtime CPU와 `AdjustmentRenderer`/RuntimeShader를 사용해요. 분석은 워커에서 실행하고 부호 있는 FP16 계수 텍스처를 GPU에 전달해요. 확대한 사진은 원본 비트맵 좌표로 계산해요. SDR sRGB 정적 사진과 호환 SDR 영상에서 사용해요. HDR·광색역 영상 및 사진에는 SDR 전용 모델을 적용하지 않아요. AGSL은 앱의 기존 요건과 동일하게 Android 13/API 33 이상 및 하드웨어 가속이 필요해요.
- **Media3 영상.** 기존 ExoPlayer/TextureView를 유지해요. 32×32 프레임으로 장면 변화와 블록별 RGB 이동을 비교하고, 256×256 분석 요청은 하나만 처리해요. 탐색과 장면 전환에서 계수를 폐기하고, 위치가 맞는 프레임의 계수만 시간 평활할 수 있어요. 움직임이 있는 프레임은 계수 재사용 시간을 제한해요. 해상도, FPS, CPU 코어 수, 추론 및 readback 시간, Media3 드롭, Window GPU 프레임 시간, 발열과 저메모리 상태로 분석 주기를 조절해요. 과부하 시 보정을 해제하고 메뉴에서 AI Adaptive 3D LUT를 선택할 수 있어요. 작은 readback은 기존 TextureView의 동기 API를 사용하므로 실제 기기에서 이 비용을 측정해야 해요.
- **수명 주기.** 선택한 모델만 열고, 기존 뷰어 추론 잠금 안에서 세션을 교체해요. 같은 선택의 영상 샘플 간에는 세션을 재사용해요. 페이지 전환, 자동 보정 해제, 뷰어 종료 및 백그라운드 전환 시 작업을 취소하고 세션을 닫아요. 영상은 두 readback 비트맵을 재사용하고 마지막 워커 종료 후 회수해요. 현재 보정이 해제되면 셰이더에서 계수 텍스처 참조를 놓아요. 모델 오류, 잘못된 shape, 메모리 부족 및 셰이더 생성 오류는 자동 보정 상태로 표시해요.

## 모델 설치와 변환

Git 소스에는 모델 파일을 넣지 않아요. 기본 빌드에는 모델을 따로 설치하고, HDR 사전 릴리즈 APK는 변환 모델을 포함해 제공해요. Python 3.12 기준 HDRNet 검증은 `tensorflow-cpu==2.18.1`, `tf2onnx==1.16.1`, `numpy==1.26.4`, `onnx==1.17.0`, `onnxruntime==1.22.1`, Pillow를 사용했어요. SVDLUT는 CPU `torch==2.8.0`, `torchvision==0.23.0`, NumPy, Pillow, ONNX, ONNX Runtime을 사용했어요. SVDLUT 원본 커널 대조에는 C++ 컴파일러가 필요해요.

1. [HDRNet 연구 프로젝트](https://groups.csail.mit.edu/graphics/hdrnet/)의 [체크포인트 ZIP](https://data.csail.mit.edu/graphics/hdrnet/pretrained_models.zip)에서 `pretrained_models/experts/experts_cm1/expertC/`를 풀어요. 해당 체크포인트의 `.data`, `.index`, `.meta`가 필요해요.
2. [SVDLUT 원본 저장소](https://github.com/WontaeaeKim/SVDLUT/tree/4759030cb6a51641a97f4031f56bc21e032e5cea)의 `pretrained/fiveK_sRGB.pth`를 써요.
3. 아래 명령은 모델을 프로젝트 밖의 로컬 디렉터리에 생성해요. `--image`를 반복 지정하면 같은 입력에서 원본과 변환 계수를 대조해요.

```sh
python scripts/export_hdrnet.py \
  --checkpoint ../pretrained_models/experts/experts_cm1/expertC/upgraded_from_sig2017.ckpt-0 \
  --output ../spatial-models --image ../test-srgb.jpg

python scripts/export_svdlut.py \
  --upstream ../SVDLUT --checkpoint ../SVDLUT/pretrained/fiveK_sRGB.pth \
  --output ../spatial-models --reference-kernel --image ../test-srgb.jpg
```

### 앱에서 다운로드

각 모델의 파일을 ZIP의 최상위에 넣어요. 파일을 폴더로 감싸지 말고, 알고리즘별로 ZIP을 따로 만들어요.

```sh
cd ../spatial-models
zip hdrnet-model.zip hdrnet.onnx hdrnet-guide.f32
zip svdlut-model.zip svdlut.onnx
```

권한이 있는 HTTPS 저장소에 ZIP을 올린 뒤, 뷰어에서 자동 보정을 켜고 알고리즘을 선택해요. **모델 다운로드**에 해당 ZIP의 직접 링크를 붙여 넣으면 앱이 모델을 확인하고 내부 저장소에 설치해요. 공개 기본 다운로드 URL은 제공하지 않아요. 설치한 모델은 이후 오프라인에서도 사용할 수 있어요.

### 디버그 앱에 ADB로 설치

디버그 앱을 기기에 설치하고, 모델 파일을 앱 전용 디렉터리에 넣어요. 모델을 교체할 때는 뷰어를 먼저 닫아요.

```sh
adb shell run-as com.core.veyraview mkdir -p files/spatial_enhancement
for spatial_model_file in hdrnet.onnx hdrnet-guide.f32 svdlut.onnx; do
  adb shell -T "run-as com.core.veyraview sh -c 'cat > files/spatial_enhancement/${spatial_model_file}'" \
    < "../spatial-models/${spatial_model_file}"
done
```

| 검증 입력 | SHA-256 |
| --- | --- |
| HDRNet 연구 프로젝트의 체크포인트 ZIP | `098872f83b995b870bb1544b5e100ed5479f52bcbcc6f0b555d6cc2612712ccb` |
| HDRNet Expert C CM1 체크포인트의 데이터 파일 | `e84026b9875dc7f73579e0ecc3bd8bb4254ce0ba2c486ffcac0e3cc631cc6f63` |
| SVDLUT FiveK sRGB 체크포인트 | `d4db6c5db125c271c71592c629375da92e4d6c975dbc5b8d637a3c66091bb6b1` |

## 검증 결과

| 항목 | 결과 |
| --- | --- |
| HDRNet 공식 Expert C CM1 변환 | TensorFlow 대비 ONNX 계수 최대 절대 오차 0.00000048. 학습된 가이드 오차 0.00000012. 호스트에서 Google의 JAX slicing과 대조한 RGB 오차 0.00000024 이하. FP16 atlas 전환 RGB 오차 0.000395 이하. |
| HDRNet 공식 Local Laplacian Normal 변환 | 계수 오차 0.00000054 이하, 가이드 오차 0.00000024 이하. |
| SVDLUT 공식 FiveK sRGB 변환 | PyTorch 대비 ONNX 계수 오차 0.00000058 이하. 좌표 나눗셈만 수정한 원본 CPU 커널 대비 RGB 오차 0.00000097 이하, FP16 atlas 전환 시 0.000154 이하. 수정 전 커널과는 주간 사진 0.20133, 인물 사진 0.31102 평균 절대 RGB 차이를 확인했어요. |
| 데스크톱 Skia | 두 제품 SkSL 셰이더가 컴파일됐고, 합성 테스트 atlas에서 같은 입력색을 서로 다른 위치에 그려 다른 출력을 얻었어요. Android GPU 드라이버, 버퍼 정밀도, 앱 확대 및 영상 경로는 기기 검증이 필요해요. |
| CPU·NPU | 데스크톱 ONNX Runtime CPU 추론 확인. Android ORT CPU 경로의 앱 실기기 검증과 기기별 NPU 연산자 지원 검증은 남아 있어요. |
| 시간 안정화 | 단위 테스트에서 동일 히스토그램의 공간 이동, 큰 장면 변화 및 안정 구간 계수 평활을 확인했어요. Media3 통합에서 실제 영상 프레임, 탐색·일시정지, 장면 전환 및 모션 잔상은 기기 검증이 필요해요. |

동일한 입력을 세 모델에 넣어 호스트에서 비교했어요. RGB 값은 0~1 범위예요. 원본 대비 평균 절대 RGB 변화는 보정 강도를 보여줘요. 같은 RGB 패치의 결과 차이는 공간 의존성을 보여줘요. 끝값 채널 비율은 RGB 채널별 0과 1 근방의 표본을 센 값이에요.

| 항목 | 원본 | AI Adaptive 3D LUT | HDRNet Expert C | SVDLUT FiveK sRGB |
| --- | ---: | ---: | ---: | ---: |
| 주간 사진의 평균 RGB 변화 | 0 | 0.08400 | 0.06136 | 0.20029 |
| 인물 사진의 평균 RGB 변화 | 0 | 0.05083 | 0.04258 | 0.29036 |
| 모의 저조도의 평균 RGB 변화 | 0 | 0.18095 | 0.14947 | 0.55187 |
| 같은 RGB 패치를 좌우에 배치했을 때 출력 차이 | 0 | 0 | 0.01272 | 0.09427 |
| 인물 사진의 끝값 채널 비율 | 11.16% | 15.55% | 16.57% | 2.98% |
| 8비트 회색 램프 출력 단계 수 | 256 | 220 | 234 | 127 |

이번 샘플에서 HDRNet은 밝기·조명이 다른 위치에서 전역 LUT와 차이를 보였어요. SVDLUT는 위치별 색 변화가 더 컸고, 모의 저조도 보정이 강하며 그라데이션 계조가 크게 줄었어요. **SVDLUT는 원본 가중치의 연속 좌표 사용 시 보정 품질을 추가 검증해야 해요.** 세 알고리즘의 시각적 우열, 여러 인물의 피부색 및 옷감, 실제 야간·역광, 확대와 광색역 출력은 추가 검증 항목이에요.

모델 크기는 HDRNet ONNX 1,943,156 B와 가이드 448 B, SVDLUT ONNX 660,197 B예요. 계수 bitmap의 이론상 픽셀 데이터는 HDRNet 64 KiB, SVDLUT 약 39 KiB예요. 이는 버퍼 규모이며 실행 시 peak 메모리 측정값과는 달라요. 기본 빌드에서 라이선스 원문 4개의 압축 추가분은 디버그 APK 9,562 B와 릴리즈 APK/AAB 각 8,599 B예요.

같은 호스트에서 2스레드 ONNX Runtime의 초기화 시간은 Adaptive 3D LUT 9.07ms, HDRNet 10.19ms, SVDLUT 7.75ms였어요. 256×256 입력 추론 중앙값/p95는 각각 1.63/2.76ms, 0.96/1.53ms, 0.82/1.16ms였어요. 이 측정은 데스크톱 CPU의 모델 실행을 비교하며 Android readback, GPU와 영상 디코딩 시간은 포함하지 않아요.

## 기기 검증 범위

동일한 SDR sRGB 원본과 강도로 원본, Adaptive 3D LUT, HDRNet, SVDLUT를 비교해요. 이미지에선 야간·역광·인물 및 옷감·고대비·회색 램프·고해상도 확대를 확인해요. 영상은 1080p·4K에서 각 30/60 FPS, 빠른 팬과 피사체 이동, 빠른 컷, 어두움에서 밝음으로 전환, 일시정지와 탐색, 연속 영상 및 배경 전환을 확인해요. HDR·BT.2020·Dolby Vision 사용 불가 상태도 확인해요.

`ViewerEnhancement` 로그와 Perfetto/FrameTimeline, `adb shell dumpsys meminfo com.core.veyraview` 및 기기 전력·발열 측정으로 초기화, 추론, GPU 처리 시간, FPS, 드롭·프레임 시간 분포, 최고 메모리와 반복 사용 시 누적, 발열·전력을 수집해요. 이번 검증에는 연결된 Android 기기가 없었어요.

## 라이선스 및 패키징

- HDRNet과 SVDLUT의 Apache-2.0 라이선스 전문 및 변경 고지를 앱 설정의 오픈소스 라이선스 화면에 등록했어요. 고정 리비전에서 별도의 업스트림 NOTICE 파일은 발견되지 않았고, HDRNet 저작권 및 논문 저자를 고지에 기록했어요. 기본 소스 및 기본 패키지에서 모델 가중치는 별도로 관리해요. HDR 사전 릴리즈 APK에는 두 모델의 변환본이 포함돼요. HDRNet Expert C CM1 가중치에는 별도 재배포 허가를 명시한 문서를 확인하지 못했어요. [HDRNet 소스](https://github.com/google/hdrnet/tree/e9a5bf59a232ee7562d02a6cf4dc5cef6191b6c6) · [SVDLUT 소스](https://github.com/WontaeaeKim/SVDLUT/tree/4759030cb6a51641a97f4031f56bc21e032e5cea)
- FiveK 사진의 연구용 이용 조건은 체크포인트와 별개예요. PPR10K은 학습 샘플·가중치 범위 밖이며 별도 검토가 필요해요. [FiveK 이용 조건](https://data.csail.mit.edu/graphics/fivek/) · [PPR10K](https://github.com/csjliang/PPR10K)
- 기존 AI Adaptive 3D LUT의 sRGB 가중치 라이선스는 작성자 답변과 기존 저장소 검토 기록을 다시 확인했고, 번들된 classifier 및 LUT basis의 SHA-256을 기존 매니페스트와 대조했어요. [작성자 답변](https://github.com/HuiZeng/Image-Adaptive-3DLUT/issues/42#issuecomment-925451093) · [기존 제3자 라이선스 검토](THIRD_PARTY_LICENSE_AUDIT.md)

| 검증 빌드 | 결과 | 기준 커밋 대비 크기 |
| --- | --- | ---: |
| `:app:testDebugUnitTest` | 67개 통과 | — |
| `:app:assembleDebug` | 성공 및 새 고지 확인 | +630,482 B |
| `:app:assembleDebugAndroidTest` | 계측 테스트 APK 빌드 성공. 기기에서 테스트 실행은 남아 있어요. | — |
| `:app:assembleRelease` | 릴리즈 lint, R8 및 APK 라이선스 패키징 검사 통과 | +42,030 B |
| `:app:bundleRelease` | AAB 라이선스 패키징 검사 통과 | +40,306 B |

기본 디버그 APK, 서명 없는 릴리즈 APK, AAB의 spatial enhancement 자산은 두 프로젝트의 라이선스 2개와 변경 고지 2개예요. 별도로 배포하는 HDR 사전 릴리즈는 모델 자산까지 검증했고, 다운로드 링크는 [README](../README.md#apk-다운로드)에 있어요.

## SVDLUT 실기기 피드백 후 출력 보정

실기기 테스트에서 HDRNet이 적용되고 SVDLUT에서 화면 깨짐이 발생했다는 피드백을 받았어요. 호스트에서 이전 SVDLUT 렌더링을 다시 실행해 회색 그라데이션의 계조 손실과 밝기 역전을 재현했어요. 이 체크포인트는 연속 공간 좌표를 적용했을 때 공식 커널의 정수 좌표 출력에서 큰 폭으로 벗어났어요.

SVDLUT의 2D 색상 LUT와 공간 그리드 구성을 유지하면서, 공식 커널의 내부 픽셀이 주로 사용하는 공간 좌표를 기준으로 그리드 차이를 계산해요. 세 공간 평면에서 합산되는 최대 RGB 변화가 0.12를 넘으면 공통 비율로 줄인 뒤 FP16 atlas를 만들어요. 셰이더는 원본 대비 큰 색 변화가 검정·흰색 경계에 닿기 전에 부드럽게 완화해요. ONNX와 학습 가중치는 동일해요. 이 두 처리는 앱의 출력 보정이며, 위의 원본 커널 일치 시험은 출력 보정 전 계수와 픽셀을 대조한 결과예요.

| 같은 입력의 호스트 FP16 결과 | 초기 SVDLUT | 수정 후 |
| --- | ---: | ---: |
| 주간 사진 평균 RGB 변화 | 0.20029 | 0.06143 |
| 인물 사진 평균 RGB 변화 | 0.29036 | 0.02659 |
| 모의 저조도 평균 RGB 변화 | 0.55187 | 0.14928 |
| 같은 RGB 좌우 패치의 출력 차이 | 0.09427 | 0.00681 |
| 회색 램프 8비트 출력 단계 | 127 | 238 |
| 회색 램프에서 0.5/255를 넘게 감소한 구간 | 199 | 16 |

Skia에서 실제 ONNX FP16 atlas를 수정된 셰이더로 렌더링했을 때 237단계가 남았어요. 공간 차이의 상한과 기준 좌표 및 색상 LUT 보존을 단위 테스트로 확인했어요. 디버그 APK와 계측 APK를 빌드했고, 단위 테스트 69개를 통과했어요. 수정된 APK에서 사용자 기기의 깨짐이 재현되는지는 다시 확인해야 해요.

## HDR 사진 자동 보정과 알고리즘 메뉴

지원하는 HDR 정적 사진에서 자동 보정 7종을 선택할 수 있어요. Ultra HDR은 게인맵과 함께 원본을 그리는 Android BitmapShader를 사용해요. sRGB와 Display P3 게인맵 사진의 보정 기준은 동일한 픽셀 좌표의 SDR 베이스예요. PQ·HLG 정적 사진은 저해상도 확장 선형 sRGB를 밝기 순서를 보존하는 곡선으로 SDR에 사상한 뒤 분석해요. 다른 ICC 프로필의 게인맵 사진은 sRGB로 변환한 SDR 베이스를 분석하고, 화면 셰이더에서는 HDR 픽셀의 밝기를 제한된 범위로 투영해 비교해요. [Android Ultra HDR 표시](https://developer.android.com/media/grow/ultra-hdr/display) · [Android 14 BitmapShader 구현](https://github.com/aosp-mirror/platform_frameworks_base/blob/android14-release/libs/hwui/jni/Shader.cpp)

모델은 SDR 입력으로 처리하고, 결과와 SDR 기준 사이의 RGB 이득을 HDR 원본에 적용해요. 장면의 밝은 부분으로 갈수록 자동 보정 이득을 낮춰 최대 채널 선형값 1.4 이상에서는 원본 하이라이트를 보존해요. 사진의 렌더링은 원본 비트맵과 동일한 좌표를 사용하고, 이전의 플로팅 수동 보정 및 원본 비교와 함께 사용할 수 있어요. HDR 동영상은 기존 보정 범위를 사용해요.

자동 보정 토글 오른쪽에 48dp 크기의 알고리즘 메뉴 버튼을 추가했어요. 한 번 탭하면 목록이 열리고, 열린 상태에서 화살표 방향이 바뀌어요. 기존 길게 누르기 동작도 되며, 메뉴 열기와 자동 보정 토글은 각각 별도 동작이에요.

- 단위 테스트 71개를 통과했고 디버그 및 계측 APK를 빌드했어요. 계측 테스트에는 Ultra HDR JPEG에서 화살표로 감마를 선택하고 보정이 적용되며 원본 비교와 HDR 창 모드가 유지되는 시나리오가 있어요.
- 데스크톱 Skia에서 HDR 셰이더 5종을 컴파일했어요. FP32 테스트 표면에서 감마 보정 후 어두운 샘플이 밝아지고, 1.0을 넘는 하이라이트 채널은 이전 값으로 유지되는 것을 확인했어요. Android 기기의 실제 화면 밝기, 게인맵/PQ/HLG 사진의 결과 및 확대 시 색 보정은 기기 확인이 필요해요.
