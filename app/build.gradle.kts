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

/**
 * Every build gets a strictly increasing versionCode so a new APK can be
 * installed directly over an older copy without uninstalling it first.
 * Seconds since 2024-01-01 stay within Android's Int limit until 2092.
 */
fun autoVersionCode(): Int {
    val override = System.getenv("VERSION_CODE")?.trim()?.toIntOrNull()
    if (override != null) return override
    val secondsSinceBase = System.currentTimeMillis() / 1000L - 1_704_067_200L
    return secondsSinceBase.coerceAtLeast(1L).toInt()
}

android {
    namespace = "com.daniel.danielsmusic"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daniel.danielsmusic"
        minSdk = 24
        targetSdk = 35
        versionCode = autoVersionCode()
        versionName = "14.1.0"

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
