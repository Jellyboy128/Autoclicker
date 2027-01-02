plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.autoclicker"
    compileSdk = 35
    signingConfigs {
        create("shared") {
            storeFile = file("debug.p12")
            storePassword = "android"
            keyAlias = "autoclicker"
            keyPassword = "android"
            storeType = "pkcs12"
        }
    }
    defaultConfig {
        applicationId = "com.example.autoclicker"
        minSdk = 30
        targetSdk = 35
        versionCode = 2 + (System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 0)
        versionName = "0.2"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("shared")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
}
