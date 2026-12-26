pluginManagement { repositories { google { content { includeGroupByRegex("com[.]android.*"); includeGroupByRegex("androidx[.].*"); includeGroupByRegex("com[.]google[.]testing.*"); includeGroup("com.google.android.material") } }; maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google { content { includeGroupByRegex("com[.]android.*"); includeGroupByRegex("androidx[.].*"); includeGroupByRegex("com[.]google[.]testing.*"); includeGroup("com.google.android.material") } }; mavenCentral() }
}
rootProject.name = "Torrent"
include(":app", ":family")
