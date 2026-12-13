# Veyra View Smart Lens 구현 및 검증

기준일은 2026-12-05입니다. 원격 `main`과 변경 전 로컬 HEAD는 모두 `6b7a2247eb3f413025d24c34a19e21cfcf919be4`였습니다. 초기 작업 트리는 깨끗했습니다.

## 정지 미디어 지원 확대

- 정지 사진의 MIME 제한을 해제했습니다. JPEG·PNG·WebP는 영역 디코딩을 우선하고, HEIC·HEIF 등은 플랫폼 디코더에서 최대 1,048,576픽셀로 제한해 읽습니다.
- HDR·광색역·반투명 이미지와 정지 애니메이션은 모델 입력을 SDR로 준비합니다. 모델 출력과 입력의 명암 차이만 보조 비트맵에 저장합니다. 화면에서는 원래 렌더링의 선형 RGB에 이 디테일을 적용하고 원래 알파를 유지합니다. 모델 자체의 HDR 추론이나 확장 밝기 재생성은 제공하지 않습니다.
- 일반 영상과 모션포토의 영상 부분은 사용자 일시정지와 표시 프레임 안정 조건이 충족될 때만 추론합니다. GIF 등 애니메이션은 일시정지 버튼으로 현재 프레임을 고정합니다. 재생 요청 시 활성 추론을 취소하고 종료 후 재생합니다.
- 동영상은 기존 Android `TextureView` 표시 경로를 사용합니다. Android가 이 경로에서 HDR 영상을 SDR로 톤 매핑할 수 있습니다. 정지 영상에 대한 모델 적용을 확인하더라도 원본 HDR 휘도 보존까지 검증되는 것은 아닙니다. [Android HDR 재생](https://developer.android.com/media/grow/hdr-playback)

확대 버전의 Universal Release APK는 57,749,029바이트, Debug APK는 73,583,258바이트입니다. Release 빌드와 lint가 성공했고, JVM 단위 테스트 42개가 통과했습니다. Android 16 x86_64 에뮬레이터에서 Ultra HDR JPEG의 적용 후 HDR 창 설정, 투명 PNG와 HEIC의 적용, 일반 영상·GIF·내장 모션포토의 일시정지 적용 및 재생 재개 시 해제를 확인했습니다. 기존 사진 뷰어의 화면 캡처 기반 회귀 테스트는 첫 실행에서 PixelCopy 시간 초과가 발생했고 재실행에서 통과했습니다.

BT.2020/HLG 정보를 명시한 AV1 Main 10 합성 MP4도 일시정지 적용, HDR 창 설정과 재생 재개 시 해제를 통과했습니다. HEVC Main 10 테스트 파일은 에뮬레이터의 `c2.goldfish.hevc.decoder`에서 재생 중 오류가 났습니다. HDR 디스플레이의 실제 휘도와 색역, 실기기별 HEVC·Dolby Vision 재생과 일시정지 캡처는 미검증입니다.

아래 첫 구현의 테스트와 용량 기록은 비교 기준입니다.

변경 전 사진 뷰어는 `ImageDecoder`와 구형 Android용 `BitmapFactory`로 크기가 제한된 표시 비트맵을 만들었습니다. Compose가 최대 10배 확대와 이동을 담당하고, SDR 사진은 `BitmapShader`와 AGSL `RuntimeShader`, 영상은 Media3 `TextureView`와 화면 렌더 효과를 사용했습니다. 기존 Adaptive LUT는 ORT 1.22.0 분류 세션을 지연 초기화했습니다. 내장 모션포토 영상은 별도 Media3 데이터 소스를 사용했습니다. 새 기능은 이 제품 경로에 연결했습니다.

## 제품 경로

- `MediaViewer.kt`와 `ViewerAdjustmentPanel.kt`에 모델, 범위, 적용, 취소 UI를 연결했습니다. 현재 뷰어의 확대·이동을 사용하며, 전체 화면 모드는 제스처가 끝난 뒤 새 뷰포트를 처리합니다.
- `SmartLensGeometry.kt`와 `SmartLensSource.kt`는 화면의 표시 영역을 원본 좌표로 변환합니다. JPEG는 EXIF 회전·미러를 반영해 파일 디스크립터에서 영역만 읽습니다. 입력은 SDR sRGB RGB, NCHW, 0–1입니다.
- `SmartLensEngine.kt`는 문맥을 포함한 타일을 단일 ONNX 세션으로 처리합니다. 타일 중앙을 잘라 화면 해상도에 맞춰 합성하고 렌즈 테두리를 페더링합니다. `ViewerBitmapRenderer.kt`와 `ViewerAdjustment.kt`는 이 결과를 원본 좌표에 놓고 기존 GPU 보정을 적용합니다.
- `ViewerVideo.kt`와 `SmartLensControls.kt`는 사용자가 직접 일시정지한 상태를 추적합니다. READY, 첫 프레임 표시, SDR 및 안정된 TextureView 타임스탬프를 확인하고, 탐색·재생 재개·화면 이탈에서 결과를 무효화합니다. Media3 상태 확인과 TextureView 읽기는 메인 스레드에서 수행합니다. 캡처의 긴 변과 픽셀 수는 소스 프레임, 표시 영역 및 메모리 한도를 따릅니다. 처리 데이터는 기기에 머뭅니다.

## 메모리 정책

최대 786,432 출력 픽셀과 긴 변 2,048픽셀을 사용합니다. 화면용 ARGB8888 결과의 상한은 3,145,728바이트입니다. 동영상 읽기는 524,288픽셀, 약 2MiB를 상한으로 잡았습니다. 현재 결과 한 개를 유지하며 화면 밖 결과는 저장하지 않습니다. GPU가 사용하는 텍스처와 ORT 중간 활성화 텐서는 이 비트맵 상한에 별도로 더해집니다.

ORT 1.22.0 CPU EP의 연산 스레드를 하나로 제한하고 CPU arena 및 memory pattern을 해제했습니다. 기존 Adaptive LUT와 새 엔진이 같은 추론 잠금을 사용합니다. 새 작업은 기존 LUT 세션을 닫은 다음 모델을 준비하고, 작업이 끝나면 새 세션을 닫습니다. 모델은 앱 캐시로 스트리밍하면서 해시를 검증한 뒤 경로로 로딩합니다. 정상 작업에서는 최대 26,797,413바이트의 임시 모델 파일 한 개를 사용합니다. 시스템의 메모리와 발열 수준을 타일 사이에 검사합니다. 256MiB 여유 메모리 조건은 보수적인 시작 기준이며 기기별 검증이 필요합니다.

UI는 취소 즉시 이전 결과를 숨깁니다. 실행 중인 타일에는 ORT `RunOptions.setTerminate`를 요청하고, 네이티브 호출이 반환한 다음 세션을 정리합니다. 미디어·모드·렌즈가 바뀌거나 앱이 백그라운드로 이동하면 이전 작업의 결과를 버립니다.

## 모델 검증

### Fast

- AI Hub의 v0.68.0 Float ONNX ZIP은 다운로드 자료에서 3× 체크포인트로 소개되지만 실제 그래프가 `[1,3,128,128] → [1,3,512,512]`인 4×였습니다. ZIP 1,638,739바이트, ONNX 73,194바이트와 외부 가중치 1,739,520바이트입니다. 이 파일은 배포 대상에서 제외했습니다. [Qualcomm AI Hub 모델 정보](https://aihub.qualcomm.com/models/quicksrnetlarge) · [공식 Float ONNX ZIP](https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/quicksrnetlarge/releases/v0.68.0/quicksrnetlarge-onnx-float.zip)
- Qualcomm의 공식 QuickSRNet Large 3× FP32 체크포인트에서 고정 128×128 입력의 자체 포함 ONNX를 생성했습니다. 원본 체크포인트는 5,113,129바이트이며 SHA-256은 `e732c4f72b47335cdc85c28da307fcb5adb96b24f3328a68efe53f52a3947879`입니다. 변환본은 opset 17, 1,702,813바이트이며 SHA-256은 `a48aff00a278b166543e24aecd3f6a36910e0977d2f88c128dc85356b3c4c5af`입니다. `image`와 `upscaled_image`는 FP32이며 출력은 `[1,3,384,384]`입니다. 합성 입력 3개의 공식 PyTorch 대비 최대 절대 오차는 0.0000028611 이내였습니다. [고정 upstream 구현](https://github.com/quic/aimet-model-zoo/tree/1bd2bf5b17cdda9251437c444009b29e1a25054b/aimet_zoo_torch/quicksrnet) · [공식 3× 체크포인트](https://github.com/quic/aimet-model-zoo/releases/download/phase_2_january_artifacts/quicksrnet_large_3x_checkpoint_float32.pth.tar)
- Qualcomm은 이 모델에 BSD-3-Clause를 명시합니다. APK의 `fast.LICENSE`와 `fast.NOTICE`에 공식 라이선스와 출처를 포함했습니다. 독립 ONNX 변환 절차는 `scripts/export_smart_lens_fast.py`입니다. [모델 라이선스 명시](https://aihub.qualcomm.com/models/quicksrnetlarge) · [BSD-3-Clause 전문](https://github.com/quic/aimet-model-zoo/blob/1bd2bf5b17cdda9251437c444009b29e1a25054b/LICENSE.md)

### Ultra

- Swin2SR Real-World x4 BSRGAN-PSNR의 직접 개발 주체는 뷔르츠부르크 대학교 CAIDAS와 MegaStudyEdu입니다. 선행 기술에는 Swin Transformer V2, SwinIR, KAIR 및 BSRGAN이 포함됩니다. 원본 프로젝트와 CAIDAS 체크포인트에는 Apache-2.0이 명시되어 있습니다. [고정 upstream 구현과 라이선스](https://github.com/mv-lab/swin2sr/tree/6f25d7689813f7dd12c5a212b638066fa71bc9e6) · [CAIDAS 체크포인트](https://huggingface.co/caidas/swin2SR-realworld-sr-x4-64-bsrgan-psnr)
- Xenova FP16은 `68bd058056a2194cdc87991c4f11f6abc792d75a`의 32,357,522바이트 ONNX입니다. SHA-256은 `492b744c779e549212b5e10ab6eb0dacbb53566bc8b55cb608f47cbfcfd29d7d`입니다. 변환본은 opset 11이며 `pixel_values`와 `reconstruction`의 입출력은 FP32이고 내부에 FP16 가중치가 있습니다. 원본 동적 형상은 높이와 너비의 심볼을 입출력에 공유해 ORT 1.22 CPU의 `/Slice_1`에서 실패했습니다. [고정 FP16 파일](https://huggingface.co/Xenova/swin2SR-realworld-sr-x4-64-bsrgan-psnr/blob/68bd058056a2194cdc87991c4f11f6abc792d75a/onnx/model_fp16.onnx)
- 가중치와 연산을 유지하고 그래프 입출력 메타데이터만 `[1,3,64,64] → [1,3,256,256]`으로 고정했습니다. 이 후보는 32,357,458바이트이며 SHA-256은 `bdfcd6b099639ef1b0fc24571adbd9d690490eab1bc4dce8b3830f96d76efe2f`입니다. 모델 윈도 크기는 8입니다. 64는 이번 검증용 타일 크기이며 원본 모델의 유일한 입력 크기를 뜻하지 않습니다.
- 호스트 ORT 1.22 CPU에서 노이즈·램프·어두운 평면·RGB 평면 모두 유한 출력이었습니다. FP32 ONNX 대비 최고 MAE는 0.00025280, 최대 절대 오차는 0.00266770, 최대 절대 채널 편향은 0.00020389였습니다. 공식 PyTorch 체크포인트(`2b7afb6ba8c076f7a4987001c142b7bc5f23bf229125775eee599faf5bf7c40e`)에 대해 같은 노이즈 입력의 FP32 ONNX 최대 절대 오차는 0.000002444였습니다. 검증 절차는 `scripts/verify_smart_lens_ultra.py`입니다. [공식 PyTorch 릴리스](https://github.com/mv-lab/swin2sr/releases/tag/v0.0.1)
- 배포본은 Xenova 변환본의 별도 배포 조건에 의존하지 않도록 Apache-2.0 공식 체크포인트에서 직접 내보냈습니다. 같은 가중치의 Swin2SR x4이며, 64×64 RGB FP32 입력과 256×256 RGB FP32 출력, FP16 내부 가중치, opset 17입니다. 26,797,413바이트로 Xenova 수정 후보보다 5,560,045바이트 작습니다. SHA-256은 `26b5b9272cccc16e168df34813ae1b1b77ccfacb3fbe4919c028810f6f7c0ffc`입니다. APK에 공식 Apache-2.0 전문과 변환 고지를 포함했습니다. [공식 Apache-2.0 전문](https://github.com/mv-lab/swin2sr/blob/6f25d7689813f7dd12c5a212b638066fa71bc9e6/LICENSE)
- 배포 FP16 대 자체 FP32 비교에서 최고 MAE는 0.000308407, 최대 절대 오차는 0.003327787, 최대 절대 채널 편향은 0.000200595였습니다. 모든 출력이 유한했습니다. 자체 FP32와 Xenova FP32의 노이즈 입력 최대 절대 오차는 0.000002504였습니다. Windows 호스트 CPU에서 64×64 FP16 세션 생성은 2,288ms, 1타일은 6,306–10,893ms였습니다. 이 수치는 기기 지연과 다릅니다. 제품 APK에는 FP32 참조 모델을 넣지 않았습니다.

## 호스트 합성 화질 비교

자체 생성한 256×256 정답 이미지를 64×64로 줄여 동일 영역을 비교했습니다. GPU 열은 앱의 SDR 수식과 같은 대비 1.1, 감마 1.05 설정을 호스트에서 재현한 값입니다. 기기 GPU 렌더링 실측값은 별도 검증 사항입니다. Fast 출력은 중앙의 대응 영역을 256×256으로 다시 보간했습니다. 두 모델 모두 APK에 포함한 최종 가중치로 실행했습니다. 값은 RGB PSNR(dB)입니다.

| 합성 입력 | Bicubic | GPU 보정 + Bicubic | Fast | Ultra |
| --- | ---: | ---: | ---: | ---: |
| 문자 | 21.22 | 20.63 | 26.44 | 24.95 |
| 직물 모사 | 33.50 | 32.61 | 29.60 | 17.97 |
| 어두운 문자 | 29.54 | 26.38 | 32.73 | 32.32 |
| JPEG 품질 15 문자 | 18.54 | 18.02 | 17.85 | 19.79 |

이 비교에서는 Ultra가 JPEG 손상에서 가장 높은 값을 냈고, 직물 모사에서는 두 모델이 보간보다 낮았습니다. 결과의 적용 범위는 표에 사용한 합성 데이터입니다. 비교 이미지는 `build/smart-lens-models/quality-comparison.png`에 있습니다.

## 실행 환경 및 재현

- 빌드와 JVM 테스트는 Windows, Android SDK 37, 기존 Gradle Wrapper 및 ONNX Runtime Android 1.22.0을 사용했습니다. APK 비교 조건은 동일한 universal ABI 및 동일한 변형의 서명 구성입니다.
- Android 계측은 Android 16 API 36 Google Play 시스템 이미지의 x86_64 에뮬레이터에서 실행했습니다. AVD 메모리는 3,048,400KiB이며 화면은 1080×1920입니다. 신규 모델 계측 시 에뮬레이터 Wi-Fi와 모바일 데이터를 껐습니다.
- 동영상 계측용 `smart-lens-test-pattern.mp4`는 FFmpeg `testsrc2`로 생성한 8초 H.264 BT.709 합성 영상으로, 계측 APK에만 포함합니다.

```powershell
./gradlew.bat --offline :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
adb -s emulator-5560 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5560 install --no-streaming -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5560 shell am instrument -w -r -e class com.core.veyraview.SmartLensPipelineTest com.core.veyraview.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5560 shell am instrument -w -r -e class 'com.core.veyraview.ViewerBitmapInteractionTest#videoLensRequiresUserPauseAndClearsOnResume' com.core.veyraview.test/androidx.test.runner.AndroidJUnitRunner
```

## 검증 범위

| 검사 | 결과 |
| --- | --- |
| JVM 단위 테스트 | PASS. 41개 성공. 기존 뷰어와 신규 좌표 역변환, 파노라마 타일 한도, 작은 이미지 패딩, generation, 메모리와 영상 상태 게이트를 포함합니다. |
| 기존 뷰어 Android 회귀 | PASS. 계측 9개. GPU 비트맵, Adaptive LUT, 모션포토 데이터 소스, HDR 창, 썸네일 전환·확대·미디어 변경을 확인했습니다. |
| 제품 APK 가중치의 Android 실추론 | PASS. Fast와 Ultra 각각 한 타일을 실제 ORT 1.22 CPU로 처리해 결과 크기, 진행 수치, 페더 안팎의 알파를 검사했습니다. 같은 빌드에서 EXIF 회전·미러 JPEG 영역 디코드와 Fast 사진 뷰어 적용 및 끄기도 통과했습니다. |
| 최종 동영상 UI | PASS. 재생 전에는 일시정지 안내가 표시됐습니다. 사용자가 재생 중 일시정지한 후 Fast 렌즈를 적용했고, 재생을 재개하자 렌즈가 사라졌습니다. 합성 H.264 영상의 단일 흐름이며 피부·색상이나 픽셀 단위 프레임 일치 검사는 별도입니다. |
| Fast·Ultra 교대 세션 | PASS. AVD에서 모드별 10회, 총 20회 한 타일 추론과 세션 종료를 실행했습니다. 임시 모델 파일이 모두 정리됐고, 계측 실행 시간은 307.441초였습니다. |
| 미수정 Xenova FP16 후보 | FAIL. 호스트 ORT 1.22 CPU 첫 호출에서 `Slice`의 버퍼 형상 충돌을 재현했습니다. |
| Xenova 형상 수정 후보 | PASS. 호스트 FP32 비교와 AVD에서 실제 단일 타일 추론 및 렌즈 페더를 확인했습니다. 배포용 모델은 공식 체크포인트의 자체 변환본을 선택했습니다. |

전체 클래스 자동 검색으로 실행한 초기 계측 두 번은 에뮬레이터의 앱 프로세스 시작 ANR로 중단되었습니다. 대상 클래스를 명시해 재실행했습니다. 첫 사진 UI 검사에서는 조절 버튼 탐색이 실패해 뷰어 준비를 기다리는 조건을 보완했습니다. 원시 계측 및 빌드 로그는 `build/smart-lens-models`에 있습니다.

첫 동영상 UI 검사는 프레임 캡처 전에 Media3가 작업 스레드 접근을 거부해 실패했습니다. 상태 확인과 TextureView 읽기를 `Dispatchers.Main.immediate`로 옮기고, 소스보다 큰 캡처를 방지했습니다.

에뮬레이터에서 단일 타일 계측 함수의 총 실행 시간은 Fast 약 15.0초, Ultra 약 162.0초였습니다. 빌드와 동시에 실행되어 모델 복사, 로딩, 추론, 합성 및 계측 오버헤드를 모두 포함합니다. 이 숫자는 모델 단독 추론이나 기기 실측 대신 사용할 수 없습니다.

### 반복 실행 메모리 실측

24×24 합성 프레임의 한 타일씩을 Fast와 Ultra로 교대 처리했습니다. 각 타일이 끝났을 때 샘플링한 값으로, 중간 활성화나 텍스처의 순간 피크는 포함 범위 밖입니다.

| 항목 | 시작 전 | 타일 종료 시점 최대 | 20회 종료 직후 |
| --- | ---: | ---: | ---: |
| Java 힙 사용량 | 3,508,592바이트 | 7,679,360바이트 | 2,304,576바이트 |
| 네이티브 힙 할당량 | 5,661,264바이트 | 71,781,536바이트 | 12,179,520바이트 |
| 프로세스 PSS | 103,083,008바이트 | 225,969,152바이트 | 135,195,648바이트 |

20회가 모두 끝났고 임시 모델 파일 수는 0개였습니다. 처리 후 PSS는 시작 전보다 32,112,640바이트 높았습니다. 이 계측이 검증한 범위는 단일 에뮬레이터의 짧은 단일 타일 세션 반복입니다. 샘플 로그는 `build/smart-lens-models/android-memory-samples.log`입니다.

### 미검증 항목

- ARM 실기기의 모델별 지연, GPU 메모리, 순간 피크 PSS·RSS, 장시간 누적, 저메모리·발열·trim 신호의 실측.
- 1–48MP 실제 사진과 파노라마의 뷰포트 이동 및 경계 비교, 전체 화면 확대·이동의 Android UI 계측, 다양한 실제 사진 및 영상 정지 영상에서의 화질 비교.
- 사용자 렌즈 드래그와 다양한 확대 및 디스플레이 비율의 픽셀 정합성, 영상 탐색 반복, 미디어 50회 연속 전환, 네이티브 취소 응답 시간과 ANR 장시간 계측.
- 첫 구현에서는 알파 PNG, HEIF, 광색역, HDR, GIF 및 모션포토 재생 프레임의 Smart Lens를 검증하지 않았습니다. 보호 콘텐츠와 기기별 영상 코덱 조합의 정지 프레임도 검증 범위 밖이었습니다.

## APK 실측

| 빌드 | 변경 전 | 최종 | 차이 |
| --- | ---: | ---: | ---: |
| Universal Release, 미서명 | 33,588,975바이트 | 57,739,301바이트 | +24,150,326바이트 |
| Universal Debug | 48,256,008바이트 | 73,583,258바이트 | +25,327,250바이트 |
| Android 계측 | — | 1,139,109바이트 | — |

Release의 Fast ONNX 압축 항목은 1,589,015바이트, Ultra ONNX 압축 항목은 22,481,128바이트입니다. ZIP 항목에서 두 모델의 해시와 출처·라이선스 파일을 검증했습니다. ORT는 `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`를 포함하며, 기존 Adaptive LUT 분류 모델도 포함합니다. 최종 패키지 권한 목록에 `android.permission.INTERNET`은 없습니다.

- Release APK는 `app/build/outputs/apk/release/app-release-unsigned.apk`입니다.
- 설치 가능한 Debug APK는 `app/build/outputs/apk/debug/app-debug.apk`입니다.
- Android 계측 APK는 `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`입니다.
