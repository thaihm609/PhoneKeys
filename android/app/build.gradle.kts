plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "vn.phonekeys"
    compileSdk = 34

    defaultConfig {
        applicationId = "vn.phonekeys"
        minSdk = 28          // BluetoothHidDevice cần Android 9+
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Ký bằng khoá debug để cài thẳng được. Muốn phát hành thì thay khoá riêng.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Không dùng thư viện ngoài: chỉ Android SDK thuần.
dependencies {}
