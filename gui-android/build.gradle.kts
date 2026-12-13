plugins {
    // AGP 9 registers the `kotlin` extension; applying `org.jetbrains.kotlin.android` too would fail.
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "io.github.iakariak.mct"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.iakariak.mct"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "snapshot"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        // L8 runs at app dex time, so the app module carries the desugared runtime.
        isCoreLibraryDesugaringEnabled = true
        // Must match the Kotlin level: shared Compose code compiled at JVM 25 cannot inline lower.
        sourceCompatibility = JavaVersion.toVersion(25)
        targetCompatibility = JavaVersion.toVersion(25)
    }

    buildTypes {
        release {
            // Mirrors the desktop release rules.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                file("proguard-rules.pro"),
            )
            // Debug key on purpose: the APK is sideloaded from CI, not distributed through a store.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25)
        freeCompilerArgs = listOf("-Xskip-prerelease-check")
    }
}

dependencies {
    implementation(project(":gui"))
    implementation(libs.androidx.activity.compose)
    coreLibraryDesugaring(libs.com.android.desugar.jdk.libs)
}
