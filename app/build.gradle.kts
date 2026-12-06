plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gtrack.map"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.gtrack.map"
        minSdk = 26
        targetSdk = 34
        versionCode = 20
        versionName = "0.7.11"
        // 官网 Pages 分发用：-Parm64only 只打 arm64（约 20MB，Pages 单文件 25MiB 内）
        if (project.hasProperty("arm64only")) {
            ndk { abiFilters.add("arm64-v8a") }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { viewBinding = true }
}

dependencies {
    implementation("androidx.constraintlayout:constraintlayout:2.0.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.maplibre.gl:android-sdk:11.13.5")
    implementation("org.maplibre.gl:android-plugin-annotation-v9:3.0.2")
}
