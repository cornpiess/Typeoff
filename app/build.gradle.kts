plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.voiceime"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.voiceime"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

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
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
}
