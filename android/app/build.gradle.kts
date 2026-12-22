import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val abis = (findProperty("abis") as String? ?: "arm64-v8a").split(",")

android {
    namespace = "dev.cpchobby.emulator"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "dev.cpchobby.emulator"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += abis }
    }
    externalNativeBuild { ndkBuild { path = file("src/main/cpp/Android.mk") } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
