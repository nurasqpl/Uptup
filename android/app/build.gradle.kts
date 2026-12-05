plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.ps2recomp.upandroid"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "org.ps2recomp.upandroid"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "2.3"

        ndk {
            abiFilters.clear()
            abiFilters.add("arm64-v8a")
        }
    }

    // One fixed key for every build (android/signing/upandroid.p12, a sideload key kept in the repository). The debug key
    // of a build machine is made anew on each machine, and an APK signed with another key does not install over this one.
    signingConfigs {
        create("upandroid") {
            storeFile = file("../signing/upandroid.p12")
            storePassword = "upandroid-sideload"
            keyAlias = "upandroid"
            keyPassword = "upandroid-sideload"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("upandroid")
        }
        release {
            isDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("upandroid")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        viewBinding = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
