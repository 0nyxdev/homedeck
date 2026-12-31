plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Signed and numbered as app/ is, see app/build.gradle.kts.
fun secret(name: String): String? =
    (findProperty(name) ?: System.getenv(name))?.toString()?.takeIf { it.isNotBlank() }

val keystore = secret("HOMEDECK_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "com.homedeck.phone"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.homedeck.phone"
        minSdk = 30
        // From 37 on, Android asks the user before an app may reach the home network.
        targetSdk = 36
        versionCode = (findProperty("homedeck.versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (findProperty("homedeck.versionName") as String?) ?: "dev"
    }

    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = keystore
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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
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
        disable += "OldTargetApi"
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
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}

// Read by LayoutTest.
tasks.withType<Test>().configureEach { inputs.file(rootProject.file("app/src/main/java/com/homedeck/settings/RemoteSettings.kt")) }
