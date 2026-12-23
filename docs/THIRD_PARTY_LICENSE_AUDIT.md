# 제3자 라이선스 배포 검토

> 현재 소스에서는 QuickSRNet 화질 보정 모델과 해당 고지를 제거했어요. 아래 QuickSRNet 관련 내용은 기존 v1.0.9 배포본의 기록이며, 남아 있는 Adaptive 3D LUT와 ONNX Runtime 배포 고지는 계속 적용돼요.

2026-12-05 기준 로컬과 원격 `main`의 시작 커밋은 `0a10407ea54b9b7b637b251ca8180b828c3d3c2e`입니다. 검토 대상은 `app`의 Android 릴리즈입니다.

## v1.0.9 Release 구성

- Android ARM64 Release는 ONNX Runtime Android QNN 1.29.0과 Qualcomm QNN Runtime 2.42.0을 사용해요. QuickSRNet의 가속 경로는 QNN HTP이며, 라이선스 검증에서 실제 AAR의 해시와 APK의 네이티브 파일 목록을 대조해요. [ONNX Runtime Android QNN](https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime-android-qnn/1.29.0) · [Qualcomm QNN Runtime](https://central.sonatype.com/artifact/com.qualcomm.qti/qnn-runtime/2.42.0)
- QNN AAR에 동봉된 Qualcomm AI Stack License 1항의 앱 내 바이너리 배포 조건을 적용해요. 원본 PDF와 고지는 APK에 포함돼요. ONNX Runtime의 MIT 라이선스와 v1.29.0 제3자 고지, Adaptive 3D LUT와 QuickSRNet의 기존 고지도 함께 제공해요. [배포 의존성 및 고지 목록](../app/license-notices/manifest.json)
- 아래는 이전 버전의 검증 기록이에요. v1.0.9의 배포 항목과 해시는 현재 매니페스트와 의존성 목록을 기준으로 확인해요. [의존성 해시 목록](../app/license-notices/runtime-artifacts.txt)

## 구성 요소와 고지

[런타임 아카이브 목록](../app/license-notices/runtime-artifacts.txt)에 `releaseRuntimeClasspath`가 제공한 AAR/JAR 82개의 좌표와 SHA-256을 기록했습니다. 앱 목록에는 81개를 표시합니다. Guava의 빈 `listenablefuture` 충돌 방지 아티팩트는 변경을 감지할 수 있도록 기준 목록에 남겨 두었습니다. BOM, 소스·Javadoc 아카이브, 디버그 및 테스트 전용 의존성, `devtool`은 앱 목록에서 제외합니다. R8 최적화 전 릴리즈 런타임 아카이브가 모듈 목록의 기준입니다.

| 앱 목록의 라이브러리 | 모듈 수 | 확인한 고지 |
| --- | ---: | --- |
| AndroidX | 48 | Apache-2.0. Graphics Path 1.0.1의 AAR에 있는 네이티브 라이브러리 4개를 ABI별로 등록했습니다. [AndroidX 소스](https://android.googlesource.com/platform/frameworks/support/+/ed87badd2501c7392a31380dde53ce844dab075b/graphics/graphics-path/src/main/cpp/PathIterator.cpp) |
| Jetpack Compose | 17 | Apache-2.0 및 아카이브 고지. [AndroidX 소스](https://github.com/androidx/androidx) |
| Media3 | 7 | Apache-2.0. `media3-common:1.11.1` 소스 JAR의 `Sonic.java`에서 Bill Cox와 AOSP 저작권 고지를 확인했습니다. [Media3 LICENSE](https://github.com/androidx/media/blob/release/LICENSE) |
| Kotlin 표준 라이브러리 | 1 | Apache-2.0. GWT와 Guava에서 가져온 코드의 저작권과 ThreeTen Backport의 BSD-3-Clause 전문을 포함했습니다. [Kotlin 2.2.10 고지](https://github.com/JetBrains/kotlin/blob/v2.2.10/license/README.md) |
| kotlinx | 3 | Apache-2.0. Coroutines Android/Core와 Serialization Core입니다. [Coroutines](https://github.com/Kotlin/kotlinx.coroutines), [Serialization](https://github.com/Kotlin/kotlinx.serialization) |
| Guava | 2 | Apache-2.0. Guava와 FailureAccess입니다. [Guava](https://github.com/google/guava) |
| JetBrains Annotations | 1 | Apache-2.0. [JetBrains Annotations](https://github.com/JetBrains/java-annotations) |
| JSpecify | 1 | Apache-2.0. [JSpecify 1.0.0](https://central.sonatype.com/artifact/org.jspecify/jspecify/1.0.0) |
| ONNX Runtime Android | 1 | MIT 및 공급자가 제공한 제3자 고지 전문. Maven AAR와 NuGet 패키지에 있는 Android AAR가 바이트 단위로 일치합니다. [Maven 1.22.0](https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime-android/1.22.0), [NuGet 1.22.0](https://www.nuget.org/packages/Microsoft.ML.OnnxRuntime/1.22.0) |

ONNX Runtime AAR에는 4개 ABI 각각에 `libonnxruntime.so`와 `libonnxruntime4j_jni.so`가 있습니다. Maven과 NuGet AAR의 동일한 SHA-256은 `04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2`입니다. NuGet의 `LICENSE`와 `ThirdPartyNotices.txt`는 앱 고지 원문과 일치하며, Maven 소스 JAR의 Java 저작권 고지도 함께 제공합니다.

앱 아이콘 및 폴더 로고는 프로젝트의 리소스 이력에서 확인했습니다. 외부 폰트와 셰이더 파일은 `app/src/main`에서 확인되지 않았습니다. 공개 배포 전 개발자가 제품 아이콘과 로고의 사용 권한, 앱 자체의 저작권자와 이용조건을 확정해야 합니다.

## AI 모델

| 모델 | 출처 및 원본 | 변환 및 검토 결과 |
| --- | --- | --- |
| Noise Reduction (Fast) | AIMET Model Zoo `1bd2bf5b17cdda9251437c444009b29e1a25054b`. `fast.properties`에 기록된 FP32 체크포인트 SHA-256은 `e732c4f72b47335cdc85c28da307fcb5adb96b24f3328a68efe53f52a3947879`입니다. [원본 라이선스](https://github.com/quic/aimet-model-zoo/blob/1bd2bf5b17cdda9251437c444009b29e1a25054b/LICENSE.md), [체크포인트 릴리즈](https://github.com/quic/aimet-model-zoo/releases/tag/phase_2_january_artifacts) | `scripts/export_quality_enhancement_fast.py`로 128×128 고정 입력 FP32 ONNX를 생성했습니다. 프로젝트의 BSD-3-Clause LICENSE가 앱의 `fast.LICENSE`와 일치하고, 원본 저장소의 `NOTICE.txt`도 포함됩니다. Qualcomm AI Hub가 해당 3× 모델을 BSD-3-Clause로 명시하고, 공식 로더가 동일한 FP32 파일을 사용합니다. `VERIFIED` [Qualcomm 모델 카드](https://aihub.qualcomm.com/models/quicksrnetlarge), [공식 로더](https://github.com/qualcomm/ai-hub-models/blob/main/src/qai_hub_models/models/quicksrnetlarge/model.py) |
| 자동 색상 보정 | Image-Adaptive 3DLUT `b491f6df64a588864739a157db271e5c848e1805`. 다운로드한 `classifier.pth`의 SHA-256은 `bae9865395625ecae58cfe86147e521093bb1e29e7b2544e02adb238b8035021`, `LUTs.pth`의 SHA-256은 `c1bb2bc4b7239c1a7e96159f5923123ba796b1fceb0b8c3132b423ea825b821a`입니다. [sRGB 체크포인트](https://github.com/HuiZeng/Image-Adaptive-3DLUT/tree/b491f6df64a588864739a157db271e5c848e1805/pretrained_models/sRGB), [원본 라이선스](https://github.com/HuiZeng/Image-Adaptive-3DLUT/blob/b491f6df64a588864739a157db271e5c848e1805/LICENSE) | `scripts/convert_adaptive_lut.py`로 ONNX 분류기와 little-endian FP32 LUT를 생성했습니다. 앱의 LICENSE와 원본 Apache-2.0 문서가 일치합니다. 작성자인 Hui Zeng이 저장소 라이선스 문의에 Apache 라이선스를 명시했다고 답했습니다. LICENSE를 추가한 시점에 동일한 두 sRGB 가중치가 저장소에 이미 포함돼 있었으며, 사용한 리비전과 Git blob이 일치합니다. APK에는 변환 가중치와 고지를 포함합니다. FiveK 학습 이미지에는 별도 조건이 있으며 APK에 포함하지 않습니다. `VERIFIED` [작성자 답변](https://github.com/HuiZeng/Image-Adaptive-3DLUT/issues/42#issuecomment-925451093), [LICENSE 추가 커밋](https://github.com/HuiZeng/Image-Adaptive-3DLUT/commit/9b59e5db413213ca39ddd7bb5e20b28dc42467bd), [FiveK 고지](https://data.csail.mit.edu/graphics/fivek/) |

앱에 포함된 변환본은 현재 SHA-256을 [매니페스트](../app/license-notices/manifest.json)에 기록했습니다. 변환 설정과 기존 검증 결과는 [초기 화질 보정 실험 기록](archive/SMART_LENS_VALIDATION.md)에 있습니다.

AIMET Model Zoo의 원본 `NOTICE.txt` SHA-256은 `70905c309d9beb01f03e6ddc5040fcfa93fc6f2dc4c27929b9fdfd4033f1bce9`입니다. 앱에는 원문의 잘못 인코딩된 UTF-8 바이트 시퀀스 한 곳을 표준 대체 문자(`�`)로 표시한 전문을 포함했습니다. [원본 NOTICE](https://github.com/quic/aimet-model-zoo/blob/1bd2bf5b17cdda9251437c444009b29e1a25054b/NOTICE.txt)

## 빌드와 패키지 검증

- `generateReleaseLicenseNotices`는 릴리즈 의존성을 해석하고 AAR/JAR의 내장 고지를 수집합니다. 매니페스트의 수동 고지와 변환 모델의 원문을 함께 사용합니다. 고지 생성 중 별도의 웹 조회는 필요하지 않습니다.
- `verifyReleaseLicenses`는 의존성 좌표·버전·해시, 누락된 원문, 네이티브 ABI, 모델 해시 및 재배포 검토 상태를 검사합니다. 새 라이브러리의 실제 라이선스와 원문을 확인한 뒤 목록을 갱신합니다. 기본 허용 범위를 벗어나는 조건은 별도의 검토 근거를 기록합니다.
- `verifyReleaseLicensePackaging`은 배포용 APK/AAB에서 모델과 고지의 바이트 및 네이티브 파일 목록을 대조합니다. APK와 AAB의 각 패키징 검사는 `assembleRelease`와 `bundleRelease`에 연결되어 있습니다. 소스 트리에 별도 릴리즈 CI 정의가 없으므로 같은 Gradle 태스크가 배포 빌드의 진입점입니다.
- `app/build/reports/license-notices/THIRD_PARTY_NOTICES.txt`는 앱 내 고지와 같은 원문에서 생성하는 배포용 문서입니다.

## 검증 결과

| 확인 | 결과 |
| --- | --- |
| `:app:dependencies --configuration releaseRuntimeClasspath` | 성공. 실제 해석된 AAR/JAR를 SHA-256 기준 목록과 대조했습니다. |
| `:app:testDebugUnitTest`, `:app:assembleDebug`, `:app:assembleDebugAndroidTest` | 성공. JVM 테스트 42개 통과, 디버그 및 계측 테스트 APK 생성. |
| 새 디버그 APK 내부 검사 | 3개 모델, 9개 라이브러리 그룹, 81개 라이브러리 모듈, 12개 네이티브 `.so` 및 고지 원문 15개를 확인했습니다. 새로 포함된 고지와 인덱스의 압축 용량은 83,413바이트(약 81.5 KiB)입니다. |
| 실패 모의 검증 | 별도의 테스트 복사본에서 고지 원문 누락, 미등록 의존성, 의존성 버전 변경, 미검토 GPL 조건, 변환 모델 해시 변경을 모두 감지했습니다. APK에서 ONNX Runtime 제3자 고지를 제거했을 때 패키지 검사도 실패했습니다. |
| `:app:assembleRelease :app:bundleRelease` | 의존 관계를 확인했습니다. 최초 실행은 AI 가중치 3종의 재배포 검증 단계에서 차단되었습니다. 새 릴리즈 APK/AAB 내부 검사는 `NOT_RUN`입니다. |
| Android 36 기기 기능 확인 | 별도로 만든 에뮬레이터에서 비행기 모드를 켜고 Wi-Fi를 끈 상태로 테스트했습니다. 라이트 모드와 글자 크기 130%의 다크 모드에서 앱 버전, 목록과 상세 화면 이동, Fast 원문과 ONNX Runtime 제3자 고지, 상세 화면 재생성 후 스크롤 위치 복원, 뒤로 가기를 확인했습니다. 물리 회전 중 화면 복원과 렌더링 지연 시간은 측정하지 않았습니다. |

세 모델의 검토 근거를 위에 기록했습니다. 공개 배포용 APK는 릴리즈 서명과 패키지 검증을 거쳐야 합니다.

### 2026-12-10 라이선스 화면 개편 검증

릴리즈 APK와 AAB의 패키징 검사가 통과했어요. 두 패키지에서 AI 모델 3종, 라이브러리 9개 그룹의 모듈 81개, 고지 원문 15개를 확인했고, 각 원문과 목록 파일은 빌드 입력과 바이트 단위로 일치했어요. 단위 테스트 66개를 통과했고, 새 원문 화면의 탐색 및 복원 계측 테스트는 빌드했어요. 기기에서 새 계측 테스트를 실행하는 검증은 남아 있어요.
