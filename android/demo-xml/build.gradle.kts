plugins {
    id("com.android.application")
}

val serverUrl = providers.gradleProperty("vendguardBaseUrl").orElse("https://impromptu-resilient-army.ngrok-free.dev/").get()
require(serverUrl.none { it.isISOControl() }) { "vendguardBaseUrl must be a single URL" }
val serverLiteral = "\"" + serverUrl.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    buildFeatures { buildConfig = true }
    namespace = "com.vendguard.demo.xml"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vendguard.demo.xml"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "2.0.0"
        buildConfigField("String", "VG_BASE_URL", serverLiteral)
    }

    buildTypes {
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
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}

