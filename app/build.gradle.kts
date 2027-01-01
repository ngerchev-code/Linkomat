plugins {
    id("com.android.application")
}

// Every build gets a higher number, so a newer APK always installs over the older one.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
val ytdl = "0.18.1"
// Raise shell-version.txt whenever Java code, the manifest or a library changes: only then phones fetch a new APK.
val shell = rootProject.file("shell-version.txt").readText().trim()
// Only for the emulator test: a local update server and an extra processor type.
val testServer: String? = System.getenv("TEST_SERVER")

android {
    namespace = "com.ngerchev.linkomat"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ngerchev.linkomat"
        minSdk = 29
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // Phones only (64-bit and older 32-bit ARM); leaving out x86 keeps the APK smaller.
        ndk { abiFilters += if (testServer == null) listOf("arm64-v8a", "armeabi-v7a") else listOf("x86_64") }
        buildConfigField("int", "SHELL", shell)
        buildConfigField("String", "UPDATE_BASE", "\"${testServer ?: "https://raw.githubusercontent.com/ngerchev-code/Linkomat/web/"}\"")
        manifestPlaceholders["cleartext"] = testServer != null
    }

    // One fixed key for every build, so each new version installs over the previous one.
    signingConfigs {
        create("fixed") {
            storeFile = rootProject.file("app/linkomat.keystore")
            storePassword = "android"
            keyAlias = "linkomat"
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
