pluginManagement {
    repositories {
        google { content { includeGroupByRegex("com[.]android.*"); includeGroupByRegex("androidx[.].*"); includeGroupByRegex("com[.]google[.]testing.*") } }
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { includeGroupByRegex("androidx[.].*"); includeGroupByRegex("com[.]android.*"); includeGroupByRegex("com[.]google[.](android|testing).*") } }
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroup("com.github.marain87") } }
    }
}
rootProject.name = "personal-reader-phone"
include(":app")
