import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinJsBinaryMode
import org.jetbrains.kotlin.gradle.targets.js.ir.ExecutableWasm
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val developmentArgs = listOf(
    "--enable-gc", "--enable-reference-types", "--enable-exception-handling",
    "--enable-bulk-memory", "--enable-nontrapping-float-to-int",
    "--enable-multivalue", "--enable-sign-ext", "--vacuum",
)

kotlin {
    wasmJs {
        browser { commonWebpackConfig { outputFileName = "worker.js" } }
        binaries.executable()
        // Kotlin 2.5 emits an overly broad branch type in ktoml 0.7.1's TomlMainEncoder.
        // Let Binaryen recompute it before the browser validates the module.
        binaries.filterIsInstance<ExecutableWasm>().forEach { binary ->
            val development = binary.mode == KotlinJsBinaryMode.DEVELOPMENT
            binary.optimizeTask.configure {
                if (development) binaryenArguments.set(developmentArgs)
                binaryenArguments.add("--no-validation")
            }
            if (development) binary.linkSyncTask.configure {
                from.setFrom(binary.optimizeTask.flatMap { it.outputDirectory })
            }
        }
    }
    sourceSets.wasmJsMain.dependencies {
        implementation(project(":gui-service"))
        implementation(project(":gui-service-core"))
        implementation(project(":extra"))
        implementation(libs.ktor.client.js)
        implementation(kotlinWrappers.browser)
        implementation(kotlinWrappers.js)
    }
}

tasks.withType<BinaryenExec>().configureEach {
    if (name == "compileTestDevelopmentExecutableKotlinWasmJsOptimize") {
        binaryenArguments.set(developmentArgs + "--no-validation")
    }
}
