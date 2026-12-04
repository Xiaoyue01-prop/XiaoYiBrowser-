pluginManagement {
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "org.jetbrains.kotlin.android") {
                // Resolve the implementation on Maven Central directly, without a plugin marker.
                requested.version?.let { useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:$it") }
            }
        }
    }
    repositories {
        google {
            content {
                excludeGroup("org.jetbrains.kotlin")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "Summit"
include(":app")
