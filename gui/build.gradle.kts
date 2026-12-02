@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.shadow)
}

val portableDesktopPlatforms = configurations.create("portableDesktopPlatforms") {
    isCanBeConsumed = false
    description = "Desktop platforms the portable fat jar carries in addition to the host's"
    exclude(group = "org.jetbrains.skiko", module = "skiko-awt-runtime-all")
}

configurations.matching { it.name.startsWith("desktop") }.configureEach {
    exclude(group = "org.jetbrains.skiko", module = "skiko-awt-runtime-all")
}

kotlin {
    // Named `desktop` (not the default `jvm`) so the source set is `desktopMain`; Compose binds by
    // target type, keeping the task names.
    jvm("desktop") {
        mainRun {
            mainClass.set("mct.gui.MainKt")
        }
    }

    android {
        namespace = "mct.gui"
        compileSdk = 36
        // 26, not 24: mordant's JVM interface is dexed only from API 26 and the CLI runs in process.
        minSdk = 26
        // Must match the other modules' JVM 25: their bytecode cannot inline lower.
        compilerOptions { jvmTarget.set(JvmTarget.JVM_25) }
        // Supplies API 26+ `java.time` and atomic classes down to minSdk.
        enableCoreLibraryDesugaring = true
    }

    sourceSets {
        // Plain `srcDir`, not a hierarchy group: the AGP Kotlin target skips the hierarchy template,
        // which would orphan `androidMain` and leave its `expect`s unresolved.
        getByName("desktopMain").kotlin.srcDir("src/jvmSharedMain/kotlin")
        getByName("androidMain").kotlin.srcDir("src/jvmSharedMain/kotlin")

        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.material.icons.extended)
            implementation(libs.adaptive.navigation.suite)
            implementation(libs.navigation3.runtime)
            implementation(libs.navigation3.ui)
            implementation(project(":mct"))
            implementation(project(":extra"))
            implementation(project(":cli"))
            implementation(libs.filekit.dialogs.compose)
            implementation(libs.koin.core)
            implementation(libs.koin.compose)
            implementation(libs.material.kolor)
            implementation(libs.kmpalette.core)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json.okio)
        }

        getByName("desktopMain").dependencies {
            // Host-only: a distribution runs on the platform it was packaged for.
            implementation(compose.desktop.currentOs)
            implementation(libs.kiteimage)
            implementation(libs.kiteimage.compose)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.bundles.jna)
        }

        getByName("androidMain").dependencies {
            implementation(libs.kiteimage)
            implementation(libs.kiteimage.compose)
            implementation(libs.kotlinx.coroutines.android)
        }
    }
}

dependencies {
    // Needed on the compile classpath too, although the target above enables desugaring.
    add("coreLibraryDesugaring", libs.com.android.desugar.jdk.libs)

    val composeVersion = libs.versions.compose.get()
    listOf(
        "windows-x64",
        "linux-arm64",
        "linux-x64",
        "macos-arm64",
    ).forEach { platform ->
        portableDesktopPlatforms("org.jetbrains.compose.desktop:desktop-jvm-$platform:$composeVersion")
    }
}

compose.desktop {
    application {
        mainClass = "mct.gui.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.AppImage, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "mct"
            packageVersion = "0.0.1"
        }

        jvmArgs("--enable-native-access=ALL-UNNAMED")

        buildTypes.release {
            proguard {
                version = libs.versions.proguard
                configurationFiles.from(project.file("proguard-rules.pro"))
                optimize = true
                obfuscate = true
                joinOutputJars = true
            }
        }
    }
}

tasks.withType<ShadowJar>().configureEach {
    duplicatesStrategy = DuplicatesStrategy.INCLUDE

    val desktopTarget = kotlin.targets.getByName("desktop")
    from(desktopTarget.compilations.getByName("main").output)

    configurations = listOf(
        project.configurations.getByName("desktopRuntimeClasspath"),
        portableDesktopPlatforms
    )

    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("libskiko-macos-x64.dylib", "libskiko-macos-x64.dylib.sha256")
    exclude("skiko-windows-arm64.dll", "skiko-windows-arm64.dll.sha256")
    configurations.add(portableDesktopPlatforms)
}



