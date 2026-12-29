import java.net.URI
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val googleWebClientId = providers.gradleProperty("summitGoogleWebClientId")
    .orElse(providers.environmentVariable("SUMMIT_GOOGLE_WEB_CLIENT_ID").filter { it.isNotBlank() })
    .orElse("630194752242-s02r0s4kp7dl0uktp0iprkgac4i50nf4.apps.googleusercontent.com")
    .get()
    .trim()
require(googleWebClientId.isEmpty() || googleWebClientId.matches(Regex("[A-Za-z0-9_-]+\\.apps\\.googleusercontent\\.com"))) {
    "Set summitGoogleWebClientId to the Google OAuth Web Client ID."
}

val liveSenseWorkerBaseUrl = providers.gradleProperty("summitLiveSenseWorkerBaseUrl")
    .orElse("https://summit-live-sense-experiment.cestmalune.workers.dev")
    .get()
    .trim()
val liveSenseWorkerOrigin = URI(liveSenseWorkerBaseUrl)
require(liveSenseWorkerOrigin.scheme == "https" && !liveSenseWorkerOrigin.host.isNullOrBlank() &&
    liveSenseWorkerOrigin.rawUserInfo == null && liveSenseWorkerOrigin.rawQuery == null &&
    liveSenseWorkerOrigin.rawFragment == null && liveSenseWorkerOrigin.rawPath in listOf("", "/")) {
    "Set summitLiveSenseWorkerBaseUrl to the HTTPS origin of the Live Sense Worker."
}

// Keep release credentials outside source control. Blank values count as missing.
fun releaseSigningValue(name: String): String? = providers.gradleProperty(name)
    .filter { it.isNotBlank() }
    .orElse(providers.environmentVariable(name).filter { it.isNotBlank() })
    .orNull

val releaseKeystorePath = releaseSigningValue("SUMMIT_RELEASE_KEYSTORE_PATH")
val releaseKeystorePassword = releaseSigningValue("SUMMIT_RELEASE_KEYSTORE_PASSWORD")
val releaseKeyAlias = releaseSigningValue("SUMMIT_RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseSigningValue("SUMMIT_RELEASE_KEY_PASSWORD")
// Explicit local opt-in only. Keep variant artifacts and signing separate.
val privacyTrial = providers.gradleProperty("summitPrivacyTrial").orNull == "true"
val menuTabsTrial = providers.gradleProperty("summitMenuTabsTrial").orNull == "true"
if (menuTabsTrial) layout.buildDirectory.set(layout.projectDirectory.dir("build-menu-tabs-trial"))
// R3.2 thumbnail reuse trial: debug-only opt-in. Release always compiles the OFF source set.
val thumbnailReuseTrial = providers.gradleProperty("summitThumbnailReuseTrial").orNull == "true"
val releaseSigningConfigured = !menuTabsTrial && listOf(releaseKeystorePath, releaseKeystorePassword,
    releaseKeyAlias, releaseKeyPassword).all { it != null }

abstract class GenerateReleaseEdgeScript : Exec() {
    @get:OutputDirectory
    abstract val assetsDir: DirectoryProperty
}

abstract class GeneratePublicSuffixIndex : Exec() {
    @get:OutputDirectory
    abstract val assetsDir: DirectoryProperty
}

val publicSuffixSource = layout.projectDirectory.file("src/main/assets/public_suffix_list.dat")
val publicSuffixCompiler = rootProject.layout.projectDirectory.file("tools/public-suffix/GeneratePublicSuffixIndex.java")
val publicSuffixOutput = layout.buildDirectory.dir("generated/publicSuffix")
val generatePublicSuffixIndex = tasks.register<GeneratePublicSuffixIndex>("generatePublicSuffixIndex") {
    inputs.files(publicSuffixSource, publicSuffixCompiler)
    assetsDir.set(publicSuffixOutput)
    val javaName = if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java"
    executable = File(System.getProperty("java.home"), "bin/$javaName").absolutePath
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(publicSuffixCompiler.asFile.absolutePath, publicSuffixSource.asFile.absolutePath,
            assetsDir.file("public_suffix_index.bin").get().asFile.absolutePath,
            assetsDir.file("public_suffix_platform.dat").get().asFile.absolutePath)
    })
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(generatePublicSuffixIndex, GeneratePublicSuffixIndex::assetsDir)
}

tasks.withType<Test>().configureEach {
    dependsOn(generatePublicSuffixIndex)
    systemProperty("summit.publicSuffixAssets", publicSuffixOutput.get().asFile.absolutePath)
}

val minifierDir = rootProject.layout.projectDirectory.dir("tools/edge-release")
val installEdgeMinifier = tasks.register<Exec>("installEdgeMinifier") {
    workingDir(minifierDir.asFile)
    inputs.files(minifierDir.file("package.json"), minifierDir.file("package-lock.json"))
    outputs.dir(minifierDir.dir("node_modules"))
    val npm = if (System.getProperty("os.name").startsWith("Windows")) "npm.cmd" else "npm"
    commandLine(npm, "ci", "--ignore-scripts", "--no-audit", "--no-fund")
}

androidComponents.onVariants(androidComponents.selector().withBuildType("release")) { variant ->
    val generate = tasks.register<GenerateReleaseEdgeScript>("generate${variant.name.replaceFirstChar { it.uppercase() }}EdgeScript") {
        dependsOn(installEdgeMinifier)
        val template = layout.projectDirectory.file("src/main/assets/edge_script.js")
        val script = minifierDir.file("minify.cjs")
        inputs.files(template, script, minifierDir.file("package-lock.json"))
        assetsDir.set(layout.buildDirectory.dir("generated/edge/${variant.name}"))
        // AGP supplies the final output directory when registering this source.
        argumentProviders.add(CommandLineArgumentProvider {
            listOf(script.asFile.absolutePath, template.asFile.absolutePath,
                assetsDir.file("edge_script.js").get().asFile.absolutePath)
        })
        executable = "node"
    }
    variant.sources.assets?.addGeneratedSourceDirectory(generate, GenerateReleaseEdgeScript::assetsDir)
}

// Trial release APK targets modern ARM phones. Override for other devices without changing CI paths.
val summitReleaseAbi = providers.gradleProperty("summitReleaseAbi").orElse("arm64-v8a").get()
require(summitReleaseAbi in setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal"))

android {
    namespace = "com.example.webedge"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.example.webedge"
        manifestPlaceholders["summitLabel"] = "Summit"
        minSdk = 36
        targetSdk = 36
        testInstrumentationRunner = if (privacyTrial) "com.example.webedge.PrivacyTrialProbe"
            else "com.example.webedge.SecurityInstrumentation"
        versionCode = 8
        versionName = "1.2"
        resValue("string", "google_web_client_id", googleWebClientId)
        resValue("string", "live_sense_worker_base_url", liveSenseWorkerBaseUrl)
    }

    buildFeatures {
        resValues = true
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = rootProject.file(requireNotNull(releaseKeystorePath))
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    sourceSets {
        getByName("debug").java.srcDir(if (privacyTrial) "src/privacyTrial/java" else "src/withoutPrivacyTrial/java")
        getByName("release").java.srcDir("src/withoutPrivacyTrial/java")
        if (privacyTrial) {
            getByName("debug").manifest.srcFile("src/privacyTrial/AndroidManifest.xml")
            getByName("debug").assets.srcDir("src/privacyTrial/assets")
            getByName("androidTest").java.srcDir("src/privacyTrialAndroidTest/java")
            maybeCreate("testDebug").java.srcDir("src/privacyTrialTest/java")
        }
        getByName("debug").java.srcDir("src/withoutMenuTabs/java")
        getByName("debug").java.srcDir(
            if (thumbnailReuseTrial) "src/thumbnailReuseTrial/java" else "src/withoutThumbnailReuseTrial/java"
        )
        getByName("release").java.srcDir(
            if (menuTabsTrial) "src/menuTabsTrial/java" else "src/withoutMenuTabs/java"
        )
        getByName("release").java.srcDir("src/thumbnailReuseTrial/java")
    }

    buildTypes {
        if (privacyTrial) getByName("debug") {
            applicationIdSuffix = ".privacytrial"
            versionNameSuffix = "-Privacy"
            manifestPlaceholders["summitLabel"] = "Summit Privacy"
        }
        release {
            if (menuTabsTrial) {
                applicationIdSuffix = ".menutabstrial"
                versionNameSuffix = "-V7-MenuTabs"
                manifestPlaceholders["summitLabel"] = "Summit Đo Tab"
            }
            if (summitReleaseAbi != "universal") {
                ndk { abiFilters.add(summitReleaseAbi) }
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Trial APKs are signed separately with a dedicated test key.
            if (!menuTabsTrial) signingConfig = signingConfigs.getByName(if (releaseSigningConfigured) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // On-demand models managed by Play Services. No install-time model metadata.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-chinese:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-japanese:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-korean:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")
    implementation("com.google.mlkit:language-id:17.0.6")
    // Translation has no equivalent unbundled engine; language packs are already dynamic.
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-ktx:1.13.0")
    // API 36+ already provides the native Credential Manager.
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.0")
    // Google Identity Services: authorization for the app-private Drive scope.
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    // Credential Manager's biometric library still requests Fragment 1.2.5.
    implementation("androidx.fragment:fragment:1.8.9")
    // Jetpack PiP: tự lo sourceRectHint, đổi cỡ liền mạch cho video, tự vào PiP khi rời app (alpha03 ra 07/2026)
    implementation("androidx.core:core-pip:1.0.0-alpha03")
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
    implementation("com.github.Dimezis:BlurView:version-3.2.0")
    // Coroutines: xử lý mạng không tạo Thread thô
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // lifecycleScope: tự hủy tác vụ khi đóng app
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    // Media3 (bản ổn định mới nhất): MediaSessionService + MediaSession cho media của trang web
    implementation("androidx.media3:media3-session:1.11.1")
    // WebViewCompat.addDocumentStartJavaScript: chạy script ở mọi khung của trang
    implementation("androidx.webkit:webkit:1.18.0")
}
