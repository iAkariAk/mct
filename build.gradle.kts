import nl.littlerobots.vcu.plugin.resolver.VersionSelectors
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.fus.internal.isCiBuild

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.beryx.runtime) apply false
    alias(libs.plugins.buildkonfig) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.powerassert) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotest) apply false
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.goncalossilva.resources) apply false
    alias(libs.plugins.graalvm.native) apply false
    alias(libs.plugins.catelog.update)
}

if (isCiBuild()) {
    allprojects {
        configurations.all {
            resolutionStrategy.cacheDynamicVersionsFor(0, "minutes")
        }
    }
}

subprojects {
    group = "io.github.iakariak.mct"
    version = "0.0-SNAPSHOT"

    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        val kotlin = extensions.getByType<KotlinMultiplatformExtension>()
        kotlin.jvmToolchain(25)
        kotlin.compilerOptions {
            freeCompilerArgs.addAll(
                "-Xcontext-parameters",
                "-Xcollection-literals",
                "-Xcontext-sensitive-resolution",
                "-Xintrinsic-const-evaluation",
                "-Xcompanion-blocks-and-extensions",
                "-Xstrict-equality-for-structural-classes",
                "-Xwarning-level=NOTHING_TO_INLINE:disabled,EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING:disabled"
            )
            optIn.addAll(
                "kotlinx.coroutines.FlowPreview",
                "kotlinx.coroutines.ExperimentalCoroutinesApi",
                "arrow.core.raise.ExperimentalRaiseAccumulateApi",
                "kotlin.contracts.ExperimentalContracts",
                "net.benwoodworth.knbt.OkioApi",
                "net.benwoodworth.knbt.ExperimentalNbtApi",
                "androidx.compose.material3.ExperimentalMaterial3Api",
                "kotlinx.serialization.InternalSerializationApi"
            )
        }

        kotlin.testableTargets.forEach { target ->
            target.compilations.configureEach {
                compileTaskProvider.configure {
                    compilerOptions {
                        freeCompilerArgs.addAll(
                            "-Xwarning-level=ReplacePrintlnWithLogging:disabled"
                        )
                    }
                }
            }
        }
    }
}

versionCatalogUpdate {
    versionSelector(VersionSelectors.STABLE)
}

