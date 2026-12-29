import java.time.LocalDate
import java.time.ZoneId

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// 版本号带构建序号和日期，例如 0.4.31 (2026-12-29)
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
val buildDate = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()

android {
    namespace = "io.github.cornpiess.typeoff"
    // Android 17 的最新小版本；当前 Compose 要求至少 37.1
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.cornpiess.typeoff"
        minSdk = 36
        targetSdk = 37
        versionCode = buildNumber
        versionName = "0.4.$buildNumber ($buildDate)"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 只发布 64 位；x86_64 仅用于 CI 模拟器测试
        ndk {
            abiFilters += "arm64-v8a"
            if (project.hasProperty("emulatorAbi")) abiFilters += "x86_64"
        }
    }

    buildFeatures { compose = true }
    androidResources { generateLocaleConfig = true }

    // 固定签名来自 CI 的 Secrets；没有时退回调试签名
    val keystore = System.getenv("KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }
    if (keystore != null) {
        signingConfigs.create("fixed") {
            storeFile = keystore
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "lite-keyboard"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
            // 同时带上多种签名格式，兼容对安装包检查较严的系统
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (keystore != null) "fixed" else "debug")
        }
    }

    // 压缩原生库以减小下载体积，代价是安装时需要解压、占用空间更大
    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

configurations.all {
    // 隐私：litertlm 的传递依赖会带入 Google Play 组件和后台任务库，本应用不需要
    exclude(group = "com.google.android.play")
    exclude(group = "com.google.android.gms")
    exclude(group = "androidx.work")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.litertlm)
    // sherpa-onnx 不在 Maven 上，先运行 scripts/fetch-deps.sh
    implementation(files("libs/sherpa-onnx.aar"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.json)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
