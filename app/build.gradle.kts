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
        versionCode = 2
        versionName = "1.0.8"

        buildConfigField("boolean", "QUALITY_ENHANCEMENT_QNN_PROBE", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            if (qualityEnhancementQnnProbe.get()) {
                applicationIdSuffix = ".qnnprobe"
                ndk.abiFilters.add("arm64-v8a")
                buildConfigField("boolean", "QUALITY_ENHANCEMENT_QNN_PROBE", "true")
            }
        }
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    if (qualityEnhancementQnnProbe.get()) {
        sourceSets.named("debug") { manifest.srcFile("src/qnnProbe/AndroidManifest.xml") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    packaging {
        // Compress ONNX Runtime in the universal APK while retaining all supported ABIs.
        jniLibs.useLegacyPackaging = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.media3.exoplayer)
    val standardOrt = "com.microsoft.onnxruntime:onnxruntime-android:1.22.0"
    releaseImplementation(standardOrt)
    if (qualityEnhancementQnnProbe.get()) {
        debugImplementation("com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0")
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
