import java.net.URI
import java.util.Properties

// The Android app: MainActivity and the Android-only pieces it hands to App. The UI itself is in composeApp.
plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

// Push notifications need the Firebase project's google-services.json in this directory.
// Without it the app builds and runs as usual, just without push.
if (file("google-services.json").exists()) {
    apply(plugin = libs.plugins.googleServices.get().pluginId)
}

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

/** A `-P` Gradle property, or else the same key in the untracked local.properties. */
fun localSetting(name: String): String? = providers.gradleProperty(name).orNull ?: localProperties.getProperty(name)

val devServerUrl: String = localSetting("drinkwater.serverUrl") ?: "http://10.0.2.2:8080"

// Where release builds connect, e.g. drinkwater.releaseServerUrl=https://drinkwater.example.com in local.properties.
// Set at build time so the domain stays out of the repository; release builds refuse to build without it.
val releaseServerUrl: String = localSetting("drinkwater.releaseServerUrl")?.trim()?.trimEnd('/').orEmpty()

// The app's version, e.g. 1.2.0: from drinkwater.version, which the release workflow sets from the release's tag
// (.github/workflows/release.yml), or else from the newest v1.2.0-style tag in this checkout. Null when neither
// gives one, e.g. in a shallow clone without tags.
val appVersion: String? = localSetting("drinkwater.version")?.removePrefix("v")
    ?: try {
        providers.exec {
            commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*")
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim().removePrefix("v").ifEmpty { null }
    } catch (e: Exception) {
        null
    }

// Android only installs an update with a higher versionCode, so it grows with the version: 1.2.3 is 10203.
// Minor and patch therefore stay below 100.
val appVersionCode: Int? = appVersion?.let { version ->
    val parts = Regex("""^(\d+)\.(\d{1,2})\.(\d{1,2})$""").matchEntire(version)?.destructured?.toList()
        ?: throw GradleException("drinkwater.version must look like 1.2.3, with minor and patch below 100 (got \"$version\").")
    parts[0].toInt() * 10_000 + parts[1].toInt() * 100 + parts[2].toInt()
}

// The release signing key, see "The signing key" in docs/android.md. Without it release builds come out unsigned.
val releaseKeystore: String? = localSetting("drinkwater.signing.storeFile")

android {
    namespace = "org.erbeenjoyers.drinkwater"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "org.erbeenjoyers.drinkwater"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = appVersionCode ?: 1
        versionName = appVersion ?: "0.0.0-dev"

        // The server debug builds start on. 10.0.2.2 is the emulator's alias for the host machine. For a real
        // device, set drinkwater.serverUrl=http://<your-ip>:8080 in local.properties or pass it with -P.
        buildConfigField("String", "DEV_SERVER_URL", "\"$devServerUrl\"")
        buildConfigField("String", "RELEASE_SERVER_URL", "\"$releaseServerUrl\"")
        // Invite links to the release server open the app (AndroidManifest.xml). Builds without a release server, which
        // can't be released, get a host that never resolves.
        manifestPlaceholders["inviteHost"] =
            releaseServerUrl.takeIf { it.isNotEmpty() }?.let { URI(it).host } ?: "drinkwater.invalid"
    }
    buildFeatures {
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = localSetting("drinkwater.signing.storePassword")
                keyAlias = localSetting("drinkwater.signing.keyAlias")
                keyPassword = localSetting("drinkwater.signing.keyPassword")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// A release build that starts on no server is no use to the friends it is given to, so stop before building one.
val checkReleaseServerUrl = tasks.register("checkReleaseServerUrl") {
    description = "Fails release builds without an https:// drinkwater.releaseServerUrl."
    val url = releaseServerUrl
    doLast {
        if (!Regex("^https://[a-z0-9.\\-\\[\\]:]+$", RegexOption.IGNORE_CASE).matches(url)) {
            throw GradleException(
                "Set drinkwater.releaseServerUrl to the server's https:// address, e.g. " +
                    "drinkwater.releaseServerUrl=https://drinkwater.example.com in local.properties " +
                    "(currently \"$url\"). See \"Server address\" in docs/android.md.",
            )
        }
    }
}

// A signed APK is one meant for phones, and without a version it would be versionCode 1, which phones refuse to
// install over anything newer. Unsigned release builds, as in CI's build job, don't need one.
val checkReleaseVersion = tasks.register("checkReleaseVersion") {
    description = "Fails signed release builds without a version."
    val signed = releaseKeystore != null
    val version = appVersion
    doLast {
        if (signed && version == null) {
            throw GradleException(
                "A signed release needs a version: set drinkwater.version=1.2.3, or build in a checkout with a " +
                    "v1.2.3 tag. Releases are normally built by GitHub, see \"Releases\" in docs/android.md.",
            )
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseServerUrl, checkReleaseVersion) }

dependencies {
    implementation(projects.composeApp)
    implementation(projects.shared)
    implementation(libs.compose.runtime)
    implementation(libs.compose.material)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.multiplatform.settings)
    implementation(libs.androidx.activity.compose)
    // Firebase pulls in Fragment 1.1, which breaks registerForActivityResult; it needs 1.3 or later.
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.firebase.messaging)
    debugImplementation(libs.compose.ui.tooling)
}
