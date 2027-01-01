plugins {
    id("com.android.application")
}

// Every build gets a higher number, so a newer APK always installs over the older one.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
val ytdl = "0.18.1"

android {
    namespace = "com.ngerchev.link2media"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ngerchev.link2media"
        minSdk = 29
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // Phones only (64-bit and older 32-bit ARM); leaving out x86 keeps the APK smaller.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // One fixed key for every build, so each new version installs over the previous one.
    signingConfigs {
        create("fixed") {
            storeFile = rootProject.file("app/link2media.keystore")
            storePassword = "android"
            keyAlias = "link2media"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    packaging {
        // The engine is run as a program from the native library folder, so it must be unpacked on install.
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("io.github.junkfood02.youtubedl-android:library:$ytdl")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$ytdl")
    implementation("org.jetbrains.kotlin:kotlin-stdlib:1.9.24")
}
