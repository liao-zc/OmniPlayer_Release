pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral(); maven { url = uri("https://jitpack.io") }; maven { url = uri("https://dl.frostwire.com/maven") } } }
rootProject.name = "OmniPlayer"
include(":app", ":core", ":magnet", ":live", ":network", ":movie", ":movie-runtime", ":ui-inspector")
