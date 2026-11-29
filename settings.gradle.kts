pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        kotlin("jvm") version "2.1.21"
        kotlin("android") version "2.1.21"
        id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
        id("com.android.application") version "8.9.2"
        id("org.openapi.generator") version "7.14.0"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "invest-navigator"
include(":api-client", ":backend")
if (!providers.gradleProperty("backendOnly").map(String::toBoolean).getOrElse(false)) {
    include(":android-app")
}
