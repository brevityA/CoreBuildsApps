import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

/*
 * Core Keys: the launcher's optional add-on. Google Play Protect blocks a
 * sideloaded app that declares an accessibility service or a notification
 * listener, so the launcher declares neither and this APK carries both:
 * CoreKeysService (Quick settings over any app, remote buttons, auto-switch,
 * start-up) and MediaListener (Now playing).
 *
 * It is the launcher's own source, compiled again with a manifest that has
 * only those two services; Bridge.kt gives them the launcher's settings.
 * Package = the launcher's package + ".keys", same version, same key.
 */
android {
    namespace = "tv.corebuilds.launcher"
    compileSdk = 37

    defaultConfig {
        applicationId = "tv.corebuilds.launcher.prototype"
        minSdk = 28
        targetSdk = 37
        // Always the launcher's version (tests/test_gradle_envelope.py holds them together).
        versionCode = 33
        versionName = "0.15.1-test1"
    }

    sourceSets {
        getByName("main") {
            java.srcDir("../app/src/main/java")
            // AGP's built-in Kotlin compiles .kt only from kotlin dirs: without this the
            // add-on shipped its manifest and no CoreKeysService (ClassNotFoundException).
            kotlin.srcDir("../app/src/main/java")
            res.srcDir("../app/src/main/res")
        }
    }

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

    // Each launcher build type has its add-on: same package stem, same key.
    buildTypes {
        debug {
            applicationIdSuffix = ".xgimi.keys"
            versionNameSuffix = "-private"
            manifestPlaceholders["launcherId"] = "tv.corebuilds.launcher.prototype.xgimi"
        }
        release {
            applicationIdSuffix = ".keys"
            // R8 shrinks code and resources but never renames (core-rules.pro). 0.4.3 beta: 3.6 MB -> 0.9 MB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), rootProject.file("core-rules.pro"))
            manifestPlaceholders["launcherId"] = "tv.corebuilds.launcher.prototype"
        }
        create("private") {
            initWith(getByName("release"))
            applicationIdSuffix = ".xgimi.keys"
            versionNameSuffix = "-private"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            manifestPlaceholders["launcherId"] = "tv.corebuilds.launcher.prototype.xgimi"
        }
        create("beta") {
            initWith(getByName("private"))
            applicationIdSuffix = ".beta.keys"
            versionNameSuffix = "-beta"
            manifestPlaceholders["launcherId"] = "tv.corebuilds.launcher.prototype.beta"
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
