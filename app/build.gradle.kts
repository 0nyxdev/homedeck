plugins {
    // Kotlin is built into AGP 9; the compose and serialization plugins still apply on top.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Gradle property or environment variable. Secrets stay out of the repo.
fun secret(name: String): String? =
    (findProperty(name) ?: System.getenv(name))?.toString()?.takeIf { it.isNotBlank() }

// Returns trimmed git output, or null when git or the repo is unavailable.
// A failing git (no tags yet, say) is a null, not an error, so the configuration cache can store it.
fun gitOut(vararg args: String): String? = runCatching {
    val run = providers.exec { commandLine("git", *args); isIgnoreExitValue = true }
    run.standardOutput.asText.get().trim().takeIf { run.result.get().exitValue == 0 }
}.getOrNull()?.takeIf { it.isNotEmpty() }

// Release signing: HOMEDECK_KEYSTORE (path), HOMEDECK_KEYSTORE_PASSWORD,
// HOMEDECK_KEY_ALIAS, HOMEDECK_KEY_PASSWORD. Any missing piece means unsigned.
val keystorePath = secret("HOMEDECK_KEYSTORE")
val keystoreFile = keystorePath?.let { file(it) }
val releaseSigningReady = keystoreFile?.exists() == true &&
    secret("HOMEDECK_KEYSTORE_PASSWORD") != null &&
    secret("HOMEDECK_KEY_ALIAS") != null &&
    secret("HOMEDECK_KEY_PASSWORD") != null
if (!releaseSigningReady) {
    logger.lifecycle("HomeDeck: release signing not configured; release APK will be unsigned.")
}

android {
    namespace = "com.homedeck"
    // Compose 1.13 needs API 37.1 or later to compile against.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.homedeck"
        minSdk = 30
        // Pinned to 30 per spec; revisit for Android 11 foreground service/alarm behaviour.
        targetSdk = 30
        // Versions: -Phomedeck.versionCode / -Phomedeck.versionName override git
        // (commit count; nearest tag without the leading "v"), else 0.1.0.
        versionCode = (findProperty("homedeck.versionCode") as String?)?.toIntOrNull()
            ?: gitOut("rev-list", "--count", "HEAD")?.toIntOrNull()
            ?: 1
        versionName = (findProperty("homedeck.versionName") as String?)
            ?: gitOut("describe", "--tags", "--abbrev=0", "--match", "v*")?.removePrefix("v")
            ?: "0.1.0"
        testInstrumentationRunner = if (providers.gradleProperty("homedeck.mockLibreLinkUp").orNull == "true") {
            "com.homedeck.glucose.MockLibreLinkUpRunner"
        } else "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = keystoreFile
                storePassword = secret("HOMEDECK_KEYSTORE_PASSWORD")
                keyAlias = secret("HOMEDECK_KEY_ALIAS")
                keyPassword = secret("HOMEDECK_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    lint {
        // targetSdk 30 is deliberate per spec; not a Play-upload target yet.
        disable += "ExpiredTargetSdkVersion"
        // Lint the app, not its tests: test code ships nowhere, and analysing it was a third of lint's time.
        ignoreTestSources = true
        // CI's lint job already gates every release. This second pass inside assembleRelease took as long as R8.
        checkReleaseBuilds = false
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":link"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    // When repeating calendar events happen.
    implementation(libs.lib.recur)

    testImplementation(libs.okhttp.tls)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.okhttp.tls)
}

// Read by ContractTest, so a change to one runs the tests again.
tasks.withType<Test>().configureEach { inputs.dir(rootProject.file("contract")) }
