import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

fun envBuildConfigString(name: String): String =
    (System.getenv(name) ?: "")
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

android {
    namespace = "com.daniel.danielsmusic"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daniel.danielsmusic"
        minSdk = 24
        targetSdk = 35
        versionCode = 25
        versionName = "7.2.0"

        buildConfigField(
            "String",
            "NEON_AUTH_URL",
            "\"${envBuildConfigString("NEON_AUTH_URL")}\"",
        )
        buildConfigField(
            "String",
            "NEON_DATA_API_URL",
            "\"${envBuildConfigString("NEON_DATA_API_URL")}\"",
        )
        buildConfigField(
            "String",
            "JAMENDO_CLIENT_ID",
            "\"${envBuildConfigString("JAMENDO_CLIENT_ID")}\"",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)
}
