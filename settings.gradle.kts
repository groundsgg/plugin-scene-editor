pluginManagement {
    repositories {
        maven {
            url = uri("https://maven.pkg.github.com/groundsgg/*")
            credentials {
                username =
                    providers.gradleProperty("github.user").orNull
                        ?: System.getenv("GITHUB_USER")
                        ?: System.getenv("GITHUB_ACTOR")
                        ?: ""
                password =
                    providers.gradleProperty("github.token").orNull
                        ?: System.getenv("GITHUB_TOKEN")
                        ?: ""
            }
        }
        gradlePluginPortal()
    }
}

rootProject.name = "plugin-scene-editor"

include("common", "paper")

providers.gradleProperty("cinematicLibrary").orNull?.let { includeBuild(it) }
