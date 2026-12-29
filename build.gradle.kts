buildscript {
    dependencies {
        // AGP 内置 Kotlin，这里指定更新的编译器版本
        classpath(libs.kotlin.gradle.plugin)
    }
    repositories {
        google()
        mavenCentral()
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.compose.compiler) apply false
}
