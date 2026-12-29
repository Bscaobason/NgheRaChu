pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipeExtractor (lấy luồng audio YouTube/SoundCloud/PeerTube/Bandcamp)
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "NgheRaChu"
include(":app")
