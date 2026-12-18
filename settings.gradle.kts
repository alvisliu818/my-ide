pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "my-ide"

include(":core")
include(":adapters:pycharm")
