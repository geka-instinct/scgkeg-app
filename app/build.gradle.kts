plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.geka.scgkeg"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.geka.scgkeg"
        minSdk = 26
        targetSdk = 34
        versionCode = 19
        versionName = "0.3.15"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    buildFeatures {
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // Engine scripts are read from assets and extracted at runtime; keep
    // them uncompressed so extraction is a plain copy.
    androidResources {
        noCompress += listOf("sh", "txt", "html", "prop")
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
