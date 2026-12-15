@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://raw.githubusercontent.com/graalvm/native-build-tools/snapshots")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    rulesMode = RulesMode.PREFER_SETTINGS
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    name = "GitHubPackages"
                    url =
                        uri("https://maven.pkg.github.com/iakariak/knbt") // This's my fork who fixed some bugs and added wasm support
                    credentials {
                        username = System.getenv("GITHUB_ACTOR")
                        password = System.getenv("GITHUB_TOKEN")
                    }
                }
            }

            filter {
                includeModuleByRegex("""net\.benwoodworth\.knbt""", """knbt.*?""")
            }
        }
        mavenCentral()
        google()
        mavenLocal()
    }

    versionCatalogs {
        create("kotlinWrappers") {
            val wrappersVersion = "2026.9.3"
            from("org.jetbrains.kotlin-wrappers:kotlin-wrappers-catalog:$wrappersVersion")
        }
    }
}


rootProject.name = "mct"

include(
    "mct",
    "extra",
    "cli",
    "cli-jvm",
    "gui",
    "gui-android",
    "gui-service",
    "gui-service-core",
    "gui-service-web",
    "gui-worker",
)