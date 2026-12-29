plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "io.github.voiceime"
    // Android 17 的最新小版本；当前 Compose 要求至少 37.1
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.voiceime"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        // 只发布 64 位
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { compose = true }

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
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
