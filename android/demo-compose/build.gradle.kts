plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val pilot = providers.gradleProperty("vendguardDesignPilot").orNull == "true"
val pilotUrl = if (pilot) providers.gradleProperty("vendguardPilotBaseUrl").orNull.orEmpty() else ""
require(pilotUrl.none { it.isISOControl() }) { "vendguardPilotBaseUrl must be a single URL" }
val pilotUrlLiteral = "\"" + pilotUrl.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val serverUrl = providers.gradleProperty("vendguardBaseUrl").orElse("https://vendguard.example.com/").get()
require(serverUrl.none { it.isISOControl() }) { "vendguardBaseUrl must be a single URL" }
val serverLiteral = "\"" + serverUrl.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.vendguard.demo.compose"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vendguard.demo.compose"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "2.0.0"
        manifestPlaceholders["vendguardDemoLabel"] = "VendGuard Compose Demo"
        buildConfigField("boolean", "VG_UI_PILOT", "false")
        buildConfigField("String", "VG_PILOT_BASE_URL", serverLiteral)
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        debug {
            if (pilot) {
                applicationIdSuffix = ".uipilot"
                manifestPlaceholders["vendguardDemoLabel"] = "VendGuard Pilot"
                buildConfigField("boolean", "VG_UI_PILOT", "true")
                buildConfigField("String", "VG_PILOT_BASE_URL", pilotUrlLiteral)
            }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":vendguard-sdk"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.compose.ui:ui:1.9.3")
    implementation("androidx.compose.ui:ui-tooling-preview:1.9.3")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling:1.9.3")
}

