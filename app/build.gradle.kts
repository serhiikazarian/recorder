import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties
import java.util.zip.ZipFile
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
        versionCode = 347
        versionName = "5.41"

        // The app speaks English and Ukrainian; leave out the libraries' other translations.
        resourceConfigurations += listOf("en", "uk")

        // The GitHub updater (Check for updates); off in the Google Play build.
        buildConfigField("boolean", "SELF_UPDATE", "true")

        // YAMNet's engine (LiteRT) is native code: only for 64-bit phones (the emulator's is left out, see packaging).
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // YAMNet's model is read straight from the APK, so it stays as it is, uncompressed (see Yamnet.open).
    androidResources { noCompress += "tflite" }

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
        // YAMNet's link to Play services for the 64-bit emulator (1.4 MB): the phone test and the app there go
        // without tags (Yamnet.open), as before 4.81.
        jniLibs {
            excludes += setOf(
                "lib/x86_64/liblitert_jni.so",
                "lib/x86_64/liblitert_compiledmodel_gms_client.so",
                "lib/x86_64/libtensorflowlite_jni_gms_client.so",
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

// YAMNet, Google's sound recogniser (Apache-2.0, AudioSet's 521 kinds of sound), for SoundTags and the overdub's voice
// check: fetched when the app is built rather than kept in git, checked against its known hash, and its names of
// sounds taken from inside it (a .tflite carries them as a zip at its end). Kept in the build cache, so CI fetches
// it once, not in every job; a server that stalls fails the build in half a minute rather than hanging it.
@CacheableTask
abstract class FetchYamnet : DefaultTask() {
    @get:Input abstract val url: Property<String>

    @get:Input abstract val sha256: Property<String>

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val connection = URI(url.get()).toURL().openConnection().apply {
            connectTimeout = 30_000
            readTimeout = 30_000
        }
        val bytes = connection.getInputStream().use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hash = digest.joinToString("") { "%02x".format(it) }
        check(hash == sha256.get()) { "YAMNet's model is not the one expected: sha256 $hash" }
        val dir = outputDir.get().asFile.apply { mkdirs() }
        val model = File(dir, "yamnet.tflite").apply { writeBytes(bytes) }
        val labels = ZipFile(model).use { zip ->
            val entry = zip.entries().asSequence().firstOrNull { it.name.endsWith(".txt") }
                ?: throw GradleException("YAMNet's model carries no names of sounds")
            zip.getInputStream(entry).bufferedReader().readText()
        }
        File(dir, "yamnet_labels.txt").writeText(labels)
    }
}

val fetchYamnet = tasks.register<FetchYamnet>("fetchYamnet") {
    url.set(
        "https://huggingface.co/litert-community/MediaPipe-AudioClassifier-YAMNet/resolve/" +
            "fcd63e19bd0a7a0d3d8c9c070af1898f7dd29675/yamnet.tflite",
    )
    sha256.set("4d8b4a53282dc83ef04e3e7dbc4fbc98082e34e44ed798e16c3a0cdd4c584faf")
    outputDir.set(layout.buildDirectory.dir("generated/yamnet"))
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(fetchYamnet, FetchYamnet::outputDir) }
}

// The unit tests check SoundTag's names of sounds against YAMNet's own. The screen pictures are drawn in a test run
// too, whose default 512 MB broke down mid-way with no picture changed: room enough for them.
tasks.withType<Test>().configureEach {
    maxHeapSize = "2g"
    val labels = fetchYamnet.flatMap { it.outputDir.file("yamnet_labels.txt") }
    inputs.file(labels)
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dyamnet.labels=${labels.get().asFile}") }
}

dependencies {
    // Runs YAMNet (Yamnet.kt) on Google Play services' own LiteRT engine, so the app carries none (Serj, 4.81).
    // Without its model download from Google Play (AI packs) and the background jobs, boot receiver and
    // permissions that come with it: YAMNet comes with the app.
    implementation("com.google.android.gms:play-services-litert:17.0.0") {
        exclude(group = "com.google.android.play")
        exclude(group = "androidx.work")
    }
    constraints {
        // Play services brings an old Fragment, which breaks activity-compose's result launchers (lint).
        implementation("androidx.fragment:fragment:1.8.9")
    }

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
