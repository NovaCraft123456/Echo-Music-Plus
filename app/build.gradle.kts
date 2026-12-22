import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.novacraft.echoplus"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.novacraft.echoplus"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "0.8.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
        debug {
            isMinifyEnabled = false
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

    // LSPosed metadata lives in src/main/resources/META-INF/xposed. Keep it in the APK.
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/*.kotlin_module",
            )
        }
    }

    lint {
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Provided by LSPosed at runtime. Never bundled into the APK.
    compileOnly("io.github.libxposed:api:102.0.0")

    // Framework service client for the module app. Used to write remote preferences.
    // 101.0.0 is the newest service build that compiles with Android SDK 36.
    implementation("io.github.libxposed:service:101.0.0")

    // Media3 is provided by Echo Music at runtime (version 1.7.1 upstream).
    compileOnly("androidx.media3:media3-exoplayer:1.7.1")
    compileOnly("androidx.media3:media3-common:1.7.1")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
