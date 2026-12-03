plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "app.codeeditor"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.codeeditor"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.0.4"
    }
    buildFeatures {
        buildConfig = true
    }
    signingConfigs {
        create("release") {
            storeFile = System.getenv("CODEEDITOR_KEYSTORE")?.let { file(it) }
            storePassword = System.getenv("CODEEDITOR_STOREPASS")
            keyAlias = System.getenv("CODEEDITOR_KEYALIAS") ?: "nullstacks"
            keyPassword = System.getenv("CODEEDITOR_STOREPASS")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (System.getenv("CODEEDITOR_KEYSTORE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
