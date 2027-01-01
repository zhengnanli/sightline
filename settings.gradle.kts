pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "sightline"
include(":camera", ":brands:nikon", ":brands:canon", ":brands:sony", ":shared", ":androidApp")
