import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    wasmJs { browser() }
    sourceSets.wasmJsMain.dependencies {
        api(project(":gui-service"))
        implementation(libs.kotlinx.coroutines.core)
    }
}

// Kotlin 2.5 emits an invalid branch type in ktoml. Recompute it for the browser test as in gui-worker.
tasks.withType<BinaryenExec>().configureEach {
    if (name == "compileTestDevelopmentExecutableKotlinWasmJsOptimize") {
        binaryenArguments.set(
            listOf(
                "--enable-gc", "--enable-reference-types", "--enable-exception-handling",
                "--enable-bulk-memory", "--enable-nontrapping-float-to-int",
                "--enable-multivalue", "--enable-sign-ext", "--vacuum", "--no-validation",
            )
        )
    }
}
