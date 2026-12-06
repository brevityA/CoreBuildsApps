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
        versionCode = 4
        versionName = "0.3.0"
    }

    testOptions {
        unitTests {
            // The screen tests run the real activities under Robolectric,
            // which needs the merged resources.
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
                // Where the screen tests write their 1920 x 1080 renders.
                test.systemProperty("launcher.screens.dir", layout.buildDirectory.dir("screens").get().asFile.absolutePath)
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".xgimi" // private XGIMI build; sits beside the older .debug install
            versionNameSuffix = "-private"
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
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
        }
        // The public test build on GitHub: the private build under its own
        // package, so testers' installs never collide with the XGIMI one.
        create("beta") {
            initWith(getByName("private"))
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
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
    // Test-only; nothing here ships in the APK. Same versions as coreeq/.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.test:core:1.6.1")
}
