import java.util.Properties

plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "2.0.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20"
}

// Release signing is read from an external properties file that lives OUTSIDE
// this project (../release/keystore.properties, next to the keystore itself)
// so no password or keystore ever enters the source tree. When the file is
// absent (e.g. a fresh clone), the release build type simply stays unsigned
// and debug builds are unaffected.
val releaseKeystoreProps = Properties().apply {
    val f = project.file("../release/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKey = releaseKeystoreProps.getProperty("storeFile") != null

android {
    namespace = "com.sufyan.mdm"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sufyan.mdm"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "1.1.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKeystoreProps.getProperty("storeFile"))
                storePassword = releaseKeystoreProps.getProperty("storePassword")
                keyAlias = releaseKeystoreProps.getProperty("keyAlias")
                keyPassword = releaseKeystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // youtube-dl-android executes its Python/ffmpeg binaries from the
            // extracted native lib dir; pair this with extractNativeLibs=true
            // in the manifest so the .so files are stored uncompressed.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    // Kotlin component required by the bridge's rustls-platform-verifier TLS stack.
    implementation("org.rustls:rustls-platform-verifier:0.2.0")
    // Video downloads: embedded CPython + yt-dlp (library) and ffmpeg for
    // merging separate video/audio streams. arm64-v8a only via the
    // abiFilters above, which also strips the other ABIs from these AARs.
    // Fix Round 1: 0.18.1 comes from Maven Central and embeds Python 3.12
    // with yt-dlp 2025.11.12 — the old JitPack 0.14.0 embedded Python 3.8,
    // which current yt-dlp refuses to run on. The app never auto-updates
    // yt-dlp at runtime (see MdmApplication), so the bundled pair is what
    // runs, exactly as upstream shipped it.
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")

    // JVM unit tests (Fix Round 1): the snapshot-parsing contract test and
    // the link-routing test. org.json on the JVM stands in for Android's.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
