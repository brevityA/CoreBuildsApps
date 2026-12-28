import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
}

// Core Builds Glyphs — the icon pack's square twin, for launcher auto-apply.
//
// Launchers read an icon pack's appfilter out of the pack's own APK, so one
// package can only ever auto-apply one art style. The icon pack (:app) maps
// every component to its 16:9 banner, the default since 1.9.5; this package
// maps the same components to the same app's square glyph. The
// Banners/Glyphs toggle in :app chooses which package the launcher is told
// to apply, and installs this one from the matching GitHub release the first
// time Glyphs is picked.
//
// Deliberately thin:
//   * No Kotlin, no library dependencies. Framework Java only: a translucent
//     activity carrying the discovery intent filters, the home screen, and a
//     small picker that answers single-icon picks when no icon pack is
//     installed to forward them to.
//   * No duplicated catalog art in git. Glyphs and fallback furniture come
//     from :app's generated drawable-nodpi at build time (see copyGlyphArt), so
//     there is exactly one committed copy of each art file and the two
//     packages cannot drift apart.
//   * No version of its own. versionCode/versionName are read from
//     app/build.gradle.kts: the companion is released with the icon pack,
//     attached to the same v* release, and :app asks for exactly its own
//     version, so the two always ship and install as a pair.

val appGradle = rootProject.file("app/build.gradle.kts").readText()
val packVersionCode = Regex("""versionCode\s*=\s*(\d+)""").find(appGradle)
    ?.groupValues?.get(1)?.toInt()
    ?: error("versionCode not found in app/build.gradle.kts")
val packVersionName = Regex("""versionName\s*=\s*"([^"]+)"""").find(appGradle)
    ?.groupValues?.get(1)
    ?: error("versionName not found in app/build.gradle.kts")

val generatedRes = layout.buildDirectory.dir("generated/glyph-art/res")
val playGeneratedRes = layout.buildDirectory.dir("generated/glyph-art-play/res")

// Icons the Google Play build leaves out: tools/build_play_overlay.py filters
// the lists in src/play, and copyGlyphArtPlay below leaves their art behind.
// Nothing shrinks this module, so art that is copied is art that ships.
@Suppress("UNCHECKED_CAST")
val playExcluded = (JsonSlurper().parse(rootProject.file("tools/play_excluded.json"))
    as Map<String, Map<String, String>>).getValue("icons").keys.toSet()

// The art this package ships, copied rather than committed twice. Glyphs
// are what the appfilter maps to; cb_back_*/cb_mask/cb_upon are the fallback
// furniture the appfilter names for apps the catalog does not cover. The
// launcher icon and TV banner are NOT copied: this app has its own
// (src/main/res, written by tools/build_glyphs_branding.py). With the pack's,
// the TV row showed two banners both reading "Core Builds Icon Pack", and a
// copied cb_banner here would now collide with the committed one.
val copyGlyphArt = tasks.register<Sync>("copyGlyphArt") {
    from(rootProject.file("app/src/main/res/drawable-nodpi")) {
        include("*.webp")
        // The square set only; banners are the icon pack's own art.
        exclude("*_banner.webp")
        into("drawable-nodpi")
    }
    // Identical glyphs ship once via aliases; without this file the
    // companion names drawables that resolve nowhere.
    from(rootProject.file("app/src/main/res/values")) {
        include("aliases.xml")
        into("values")
    }
    into(generatedRes)
}

val copyGlyphArtPlay = tasks.register<Sync>("copyGlyphArtPlay") {
    from(copyGlyphArt) {
        exclude(playExcluded.map { "drawable-nodpi/$it.webp" })
        // An excluded name can also be an alias of another excluded icon.
        filesMatching("values/aliases.xml") {
            filter { line: String ->
                if (playExcluded.any { "name=\"$it\"" in line }) "" else line
            }
        }
    }
    into(playGeneratedRes)
}

android {
    namespace = "tv.corebuilds.iconpack.glyphs"
    compileSdk = 37

    defaultConfig {
        applicationId = "tv.corebuilds.iconpack.glyphs"
        minSdk = 21
        targetSdk = 37
        versionCode = packVersionCode
        versionName = packVersionName
        // The icon pack this twin forwards picks to and opens; GlyphsActivity
        // derives the same id from its own package name at runtime.
        manifestPlaceholders["iconPackId"] = "tv.corebuilds.iconpack"
        // Where a pick falls back to when that pack is missing.
        manifestPlaceholders["otherIconPackId"] = "tv.corebuilds.iconpack.play"
    }

    signingConfigs {
        // The Google Play upload key, as in :app.
        create("play") {
            val ksPath = System.getenv("PLAY_KEYSTORE_PATH")
            if (ksPath != null && file(ksPath).exists()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("PLAY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PLAY_KEY_ALIAS")
                keyPassword = System.getenv("PLAY_KEY_PASSWORD")
            }
        }
        create("release") {
            // Same keystore as :app. :app refuses to install a companion whose
            // signing certificate differs from its own.
            val ksPath = System.getenv("KEYSTORE_PATH")
            if (ksPath != null && file(ksPath).exists()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Every drawable is resolved by name at runtime by a launcher.
            isMinifyEnabled = false
            isShrinkResources = false
            val ks = System.getenv("KEYSTORE_PATH")
            if (ks != null && file(ks).exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // The Play twin of the Play icon pack (tv.corebuilds.iconpack.play):
        // tv.corebuilds.iconpack.glyphs.play, Play upload key, and a TV
        // launcher entry (src/play/AndroidManifest.xml) because Play only
        // offers an app on Android TV when it has one.
        create("play") {
            initWith(getByName("release"))
            applicationIdSuffix = ".play"
            manifestPlaceholders["iconPackId"] = "tv.corebuilds.iconpack.play"
            manifestPlaceholders["otherIconPackId"] = "tv.corebuilds.iconpack"
            val playKs = System.getenv("PLAY_KEYSTORE_PATH")
            signingConfig = if (playKs != null && file(playKs).exists()) {
                signingConfigs.getByName("play")
            } else {
                null
            }
        }
    }

    sourceSets {
        // Per build type, not in main: a build type can add to main but never
        // take a file away from it.
        listOf("debug", "release").forEach {
            // AGP 9 refuses a Provider here: "You cannot add Provider instances
            // to the Android SourceSet API". Resolving it eagerly costs only
            // the laziness, not correctness - copyGlyphArt already writes this
            // directory and preBuild depends on it either way.
            getByName(it).res.srcDir(generatedRes.get().asFile)
        }
        getByName("play").res.srcDir(playGeneratedRes.get().asFile)
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += listOf("png")
    }
}

tasks.named("preBuild") { dependsOn(copyGlyphArt, copyGlyphArtPlay) }
