import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The Hermes server address defaults come from local.properties (gitignored),
// so a checked-out repo never contains anyone's real server, and each developer
// points the app at their own machine. A runtime setting dialog can override
// these per-install without rebuilding.
fun localProp(key: String, default: String): String {
    val f = rootProject.file("local.properties")
    if (!f.exists()) return default
    val p = Properties()
    f.inputStream().use { p.load(it) }
    return p.getProperty(key, default)
}

val hermesHost = localProp("hermes_host", "192.168.0.100")
val hermesPort = runCatching { localProp("hermes_port", "9119").toInt() }.getOrDefault(9119)

android {
    namespace = "app.hermes.remote"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.hermes.remote"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "DEFAULT_HOST", "\"$hermesHost\"")
        buildConfigField("int", "DEFAULT_PORT", hermesPort.toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

// The app runtime stays dependency-free (platform WebView only).
// Test infrastructure is androidTest-only and never ships in the app APK.
dependencies {
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
