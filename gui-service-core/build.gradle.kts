plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvm {
        testRuns.named("test") {
            executionTask.configure { useJUnitPlatform() }
        }
    }
    wasmJs { nodejs() }

    sourceSets {
        commonMain.dependencies {
            api(project(":gui-service"))
            api(project(":mct"))
        }
        jvmTest.dependencies {
            implementation(libs.bundles.kotest)
            implementation(libs.kotest.runner.junit5)
        }
    }
}
