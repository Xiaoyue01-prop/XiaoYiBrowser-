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
        // Prefer Google's HTTPS mirror to reduce Maven Central rate-limit failures in CI.
        maven {
            name = "GoogleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        // Prefer Google's HTTPS mirror to reduce Maven Central rate-limit failures in CI.
        maven {
            name = "GoogleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        exclusiveContent {
            forRepository {
                maven { url = uri("https://jitpack.io") }
            }
            filter { includeModule("com.github.Dimezis", "BlurView") }
        }
    }
}
rootProject.name = "Summit"
include(":app")
