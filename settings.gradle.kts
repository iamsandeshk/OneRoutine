pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }

// SESL (One UI) libraries are on GitHub Packages, which needs a token even for public packages.
fun credential(name: String, vararg env: String): String? =
    providers.gradleProperty(name).orNull ?: env.firstNotNullOfOrNull { providers.environmentVariable(it).orNull }

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        for (repo in listOf("sesl-androidx", "sesl-material-components-android")) maven("https://maven.pkg.github.com/tribalfs/$repo") {
            content { includeGroupByRegex("sesl\\..*") }
            credentials {
                username = credential("ghUsername", "GH_USERNAME", "GITHUB_ACTOR") ?: "token"
                password = credential("ghAccessToken", "GH_ACCESS_TOKEN", "GITHUB_TOKEN")
            }
        }
    }
}
rootProject.name = "OneRoutine"
include(":app")
