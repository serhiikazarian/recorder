import java.util.Base64
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.android.compose.screenshot")
    id("org.jlleitschuh.gradle.ktlint")
}

// Release signing. The key never lives in this (public) repo; see SIGNING.md.
// Each value is read from an environment variable first, then from a properties file:
// the one named by RECORDER_KEYSTORE_PROPERTIES, else the git-ignored
// keystore.properties in the project root.
//   RECORDER_KEYSTORE_FILE     / storeFile      path to the .p12/.jks file
//   RECORDER_KEYSTORE_BASE64   / storeBase64    the keystore itself, base64 (for cloud builds)
//   RECORDER_KEYSTORE_PASSWORD / storePassword
//   RECORDER_KEY_ALIAS         / keyAlias       (default "recorder")
//   RECORDER_KEY_PASSWORD      / keyPassword    (default: the store password)
// Without a key, release builds fall back to the local debug key and print a warning.
// Pass -Precorder.requireReleaseKey to make that fallback an error instead.
val keystoreProps = Properties().apply {
    val named = System.getenv("RECORDER_KEYSTORE_PROPERTIES")?.trim()?.takeIf { it.isNotEmpty() }
    val file = if (named != null) rootProject.file(named) else rootProject.file("keystore.properties")
    if (named != null) check(file.isFile) { "RECORDER_KEYSTORE_PROPERTIES points to a missing file: $file" }
    if (file.isFile) file.inputStream().use { load(it) }
}

fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName)?.trim()?.takeIf { it.isNotEmpty() }
        ?: keystoreProps.getProperty(propName)?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile: File? = run {
    val path = signingValue("RECORDER_KEYSTORE_FILE", "storeFile")
    val base64 = signingValue("RECORDER_KEYSTORE_BASE64", "storeBase64")
    when {
        path != null -> rootProject.file(path.replaceFirst(Regex("^~(?=/|$)"), System.getProperty("user.home")))
        base64 != null -> layout.buildDirectory.file("signing/release.keystore").get().asFile.apply {
            parentFile.mkdirs()
            writeBytes(Base64.getMimeDecoder().decode(base64))
        }
        else -> null
    }
}
val releaseStorePassword = signingValue("RECORDER_KEYSTORE_PASSWORD", "storePassword")

if (releaseStoreFile != null) {
    check(releaseStoreFile.isFile) { "Release keystore not found: $releaseStoreFile" }
    checkNotNull(releaseStorePassword) {
        "Release keystore is set but its password is not (RECORDER_KEYSTORE_PASSWORD or storePassword)"
    }
} else if (providers.gradleProperty("recorder.requireReleaseKey").isPresent) {
    throw GradleException("No release key configured (recorder.requireReleaseKey is set). See SIGNING.md.")
}

android {
    namespace = "io.github.serhiikazarian.recorder"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.serhiikazarian.recorder"
        minSdk = 31
        targetSdk = 36
        versionCode = 266
        versionName = "4.60"

        // The app speaks English and Ukrainian; leave out the libraries' other translations.
        resourceConfigurations += listOf("en", "uk")

        // The GitHub updater (Check for updates); off in the Google Play build.
        buildConfigField("boolean", "SELF_UPDATE", "true")
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = signingValue("RECORDER_KEY_ALIAS", "keyAlias") ?: "recorder"
                keyPassword = signingValue("RECORDER_KEY_PASSWORD", "keyPassword") ?: releaseStorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: run {
                logger.warn("Recorder: no release key configured, signing release with the debug key. See SIGNING.md.")
                signingConfigs.getByName("debug")
            }
        }
        // Google Play: the release without the GitHub updater (Play alone may update an app) and without the
        // direct battery prompt (Play allows it only to a few kinds of app); manifest and words in src/play.
        // Its bundle: ./gradlew bundlePlay
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "SELF_UPDATE", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Size: no Play-store dependency report and no library metadata nobody reads on a phone.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/*.version",
                "/META-INF/*.kotlin_module",
                "/kotlin/**",
                "/DebugProbesKt.bin",
            )
        }
    }

    // Renders the @PreviewTest composables in src/screenshotTest to PNG files.
    experimentalProperties["android.experimental.enableScreenshotTest"] = true

    // Lint checks the code that ships: not the unit tests, and not again while building a release
    // (the Check has already run it on the same commit).
    lint {
        ignoreTestSources = true
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Code style, checked on every push: ./gradlew ktlintCheck, fixed with ./gradlew ktlintFormat.
// The rules are in .editorconfig.
ktlint {
    version.set("1.5.0")
    android.set(true)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.04.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.core:core-ktx:1.17.0")

    // Debug builds only: watches for leaked screens and services and reports them in a
    // separate "Leaks" app. Release builds (what goes on the phone) never include it.
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")

    testImplementation("junit:junit:4.13.2")

    screenshotTestImplementation("com.android.tools.screenshot:screenshot-validation-api:0.0.1-alpha12")
    screenshotTestImplementation("androidx.compose.ui:ui-tooling")
}
