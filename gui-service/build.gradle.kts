plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvm()
    wasmJs { nodejs() }

    sourceSets {
        wasmJsMain.dependencies {
            api(libs.kotlinx.serialization.cbor)
            api(kotlinWrappers.browser)
        }
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
            api(project(":cli"))
            api(project(":extra"))
            api(project(":mct"))
        }
    }
}
