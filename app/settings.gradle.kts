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
        // rustls-platform-verifier Android (Kotlin) component — version must match
        // the rustls-platform-verifier-android crate in the bridge's Cargo.lock (0.2.0).
        maven {
            url = uri("https://github.com/rustls/rustls-platform-verifier/raw/maven-archive/android-release-support/maven/")
        }
        // youtube-dl-android (yt-dlp + ffmpeg) is published via JitPack, built
        // from the yausername/youtubedl-android GitHub tags.
        maven {
            url = uri("https://jitpack.io")
        }
    }
}
rootProject.name = "mdm-android"
