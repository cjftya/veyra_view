import com.android.build.api.artifact.SingleArtifact
import groovy.lang.Closure

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

apply(from = rootProject.file("gradle/license-notices.gradle"))

val qualityEnhancementQnnProbe = providers.gradleProperty("qualityEnhancementQnnProbe").map(String::toBoolean).orElse(false)

androidComponents.onVariants { variant ->
    val configureLicenseNotices = extra["configureLicenseNotices"] as Closure<*>
    if (variant.name == "release") {
        configureLicenseNotices.call(
            variant,
            variant.artifacts.get(SingleArtifact.APK),
            variant.artifacts.get(SingleArtifact.BUNDLE),
        )
    } else {
        configureLicenseNotices.call(variant, null, null)
    }
}

android {
    namespace = "com.core.veyraview"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.core.veyraview"
        minSdk = 24
        targetSdk = 37
        versionCode = 3
        versionName = "1.0.9"

        buildConfigField("boolean", "QUALITY_ENHANCEMENT_QNN_ENABLED", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            if (qualityEnhancementQnnProbe.get()) {
                applicationIdSuffix = ".qnnprobe"
                ndk.abiFilters.add("arm64-v8a")
                buildConfigField("boolean", "QUALITY_ENHANCEMENT_QNN_ENABLED", "true")
            }
        }
        release {
            ndk.abiFilters.add("arm64-v8a")
            buildConfigField("boolean", "QUALITY_ENHANCEMENT_QNN_ENABLED", "true")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    sourceSets.named("release") { manifest.srcFile("src/qnn/AndroidManifest.xml") }
    if (qualityEnhancementQnnProbe.get()) {
        sourceSets.named("debug") { manifest.srcFile("src/qnn/AndroidManifest.xml") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    packaging {
        // QNN loads the HTP runtime and DSP skeletons from extracted native libraries.
        jniLibs.useLegacyPackaging = true
        jniLibs.excludes.addAll(setOf("**/libQnnGpu.so", "**/libQnnDsp*.so"))
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.media3.exoplayer)
    val standardOrt = "com.microsoft.onnxruntime:onnxruntime-android:1.22.0"
    val qnnOrt = "com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0"
    releaseImplementation(qnnOrt)
    if (qualityEnhancementQnnProbe.get()) {
        debugImplementation(qnnOrt)
    } else {
        debugImplementation(standardOrt)
    }
    implementation(libs.androidx.exifinterface)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
