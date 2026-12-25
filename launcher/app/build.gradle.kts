import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

android {
    namespace = "tv.corebuilds.launcher"
    compileSdk = 37

    defaultConfig {
        // Distinct from any eventual public package so this can sit beside
        // another launcher build during private testing.
        applicationId = "tv.corebuilds.launcher.prototype"
        // Android 11 (API 30) to the latest: the supported range the owner set
        // for 0.2.0. Every screen is opened on API 30-35 in ScreensOpenTest.
        minSdk = 30
        targetSdk = 37
        versionCode = 27
        versionName = "0.13.3-rc1"
    }

    testOptions {
        unitTests {
            // The screen tests run the real activities under Robolectric,
            // which needs the merged resources.
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
                // Each class starts from HomeHarness.prepareTv(), so they can run side by side.
                test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 3)
                // Where the screen tests write their 1920 x 1080 renders.
                test.systemProperty("launcher.screens.dir", layout.buildDirectory.dir("screens").get().asFile.absolutePath)
            }
        }
    }

    // The suite's release key, the one the icon pack and Core EQ ship with, from
    // the release workflow's secrets. Without it (a local build) the beta falls
    // back to the debug key and its in-app updates would be refused by Android.
    val suiteKey = System.getenv("KEYSTORE_PATH")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        create("suite") {
            if (suiteKey != null) {
                storeFile = suiteKey
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".xgimi" // private XGIMI build; sits beside the older .debug install
            versionNameSuffix = "-private"
            manifestPlaceholders["appLabel"] = "Core Builds Launcher · Private"
            // en-XA (40% longer, accented) and ar-XB (right to left) for layout checks; debug only.
            isPseudoLocalesEnabled = true
        }
        release {
            manifestPlaceholders["appLabel"] = "Core Builds Launcher"
            // R8 shrinks code and resources but never renames (core-rules.pro). 0.4.3 beta: 3.6 MB -> 0.9 MB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), rootProject.file("core-rules.pro"))
        }
        // The XGIMI build as it should run day to day: the same package and
        // signing key as debug, so it installs over it and keeps its settings
        // and accessibility service, but not debuggable. A debuggable app runs
        // in ART's slow interpreter: the app scan took 18 s on the projector.
        create("private") {
            initWith(getByName("release"))
            applicationIdSuffix = ".xgimi"
            versionNameSuffix = "-private"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            manifestPlaceholders["appLabel"] = "Core Builds Launcher · Private"
        }
        // The public test build on GitHub: the private build under its own
        // package, so testers' installs never collide with the XGIMI one, and
        // signed with the suite key so each beta installs over the last
        // (Updates.kt offers them in the app).
        create("beta") {
            initWith(getByName("private"))
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
            // What testers see in their app list: not "Private".
            manifestPlaceholders["appLabel"] = "Core Builds Launcher"
            if (suiteKey != null) signingConfig = signingConfigs.getByName("suite")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
        }
    }
}

dependencies {
    // The one runtime library: installs src/main/baseline-prof.txt so Android compiles
    // Core's Home code ahead of time, rather than after days of slow interpreted starts.
    // Monet ships the same library. No network, no UI, no permissions.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // Test-only; nothing here ships in the APK. Same versions as coreeq/.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.test:core:1.6.1")
}
