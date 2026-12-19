import java.util.Properties

// Kotlin is built into AGP 9: no separate Kotlin plugin is applied.
plugins {
    id("com.android.application")
}

// Release signing: a real key from keystore.properties if one exists (kept out
// of git), otherwise the machine's debug key, so the release APK still installs.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.mizu.nativeapp"
    compileSdk = 37

    defaultConfig {
        // Its own id, so it installs next to the web-wrapper app (com.mizu.watercup)
        applicationId = "com.mizu.nativeapp"
        // Android 11+: the full-screen and inset APIs the app uses arrived in 11 (on 10 it crashed at launch)
        minSdk = 30
        targetSdk = 37
        versionCode = 9
        versionName = "3.0.4"
    }

    buildFeatures { resValues = true }

    // Mizu is in English only: leave out the other languages AppCompat and Material bring
    androidResources { localeFilters += listOf("en") }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            resValue("bool", "test_hooks", "false")
        }
        debug {
            resValue("bool", "test_hooks", "true")
        }
        // A release build (R8, not debuggable) that still takes the FAKE_SPEED and PERF test
        // broadcasts, for measuring performance as users get it: gradlew assembleProfile
        create("profile") {
            initWith(getByName("release"))
            resValue("bool", "test_hooks", "true")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Material 3 (Material Components for Android): brings AppCompat, Activity and the rest of AndroidX it needs
    implementation("com.google.android.material:material:1.14.0")
    testImplementation("junit:junit:4.13.2")
}
