plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "tw.videodl"
    compileSdk = 35

    defaultConfig {
        applicationId = "tw.videodl"
        minSdk = 29
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 近年手機都是 arm64；模擬器可用 -Pabi=x86_64
        ndk { abiFilters += (project.findProperty("abi") as String? ?: "arm64-v8a") }
    }
    buildTypes {
        release {
            // 自用安裝，直接用本機的 debug 金鑰簽署
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // yt-dlp 的執行檔必須解壓縮到手機才能執行
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
