pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // The pinned parser artifact uses the same JitPack coordinate as Kotatsu-Redo.
        maven("https://jitpack.io") {
            content { includeGroup("com.github.clquwu") }
        }
    }
}
rootProject.name = "Sakura"
include(":app", ":plugin-runtime")
