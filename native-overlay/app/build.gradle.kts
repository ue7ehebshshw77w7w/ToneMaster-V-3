plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseStoreFile = System.getenv("TM_RELEASE_STORE_FILE")
val hasProductionSigning = !releaseStoreFile.isNullOrBlank()

android {
    namespace = "com.gininda.tonemaster"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gininda.tonemaster"
        minSdk = 26
        targetSdk = 35
        versionCode = 300
        versionName = "3.0.0-offline"
        buildConfigField("String", "TM_SUPABASE_URL", "\"https://xgxkdyaorhgrisrawxhu.supabase.co\"")
        buildConfigField("String", "TM_SUPABASE_PUBLISHABLE_KEY", "\"sb_publishable_PD4roiPYCa0MPHaLCU3dOQ_YN8E5bo1\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        compose = true
        prefab = true
        buildConfig = true
    }

    signingConfigs {
        create("production") {
            if (hasProductionSigning) {
                storeFile = file(releaseStoreFile!!)
                storePassword = System.getenv("TM_RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("TM_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("TM_RELEASE_KEY_PASSWORD")
            }
        }
    }

    // Debug signing is a fallback for CI test builds only. Configure TM_RELEASE_*
    // secrets to produce an installable production-signed release.
    buildTypes {
        release {
            signingConfig = if (hasProductionSigning) signingConfigs.getByName("production") else signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("com.google.oboe:oboe:1.9.3")
    testImplementation("junit:junit:4.13.2")
}
