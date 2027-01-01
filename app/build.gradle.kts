import java.io.File

plugins {
    id("com.android.application") version "9.5.0"
    id("com.google.devtools.ksp") version "2.3.12"
    // CVE scan of the dependency tree: gradle dependencyCheckAnalyze
    // NOTE: run with --no-configuration-cache — the OWASP plugin uses
    // Task.project at execution time, which the configuration cache forbids.
    id("org.owasp.dependencycheck") version "12.1.0"
}

val releaseSigningValues = mapOf(
    "RELEASE_KEYSTORE_FILE" to System.getenv("RELEASE_KEYSTORE_FILE"),
    "RELEASE_KEY_ALIAS" to System.getenv("RELEASE_KEY_ALIAS"),
    "RELEASE_KEY_PASSWORD" to System.getenv("RELEASE_KEY_PASSWORD"),
    "RELEASE_KEYSTORE_PASSWORD" to System.getenv("RELEASE_KEYSTORE_PASSWORD")
)
if (gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }) {
    val missingSigningValues = releaseSigningValues.filterValues { it.isNullOrBlank() }.keys
    check(missingSigningValues.isEmpty()) {
        "Release signing requires these environment variables: ${missingSigningValues.joinToString()}"
    }
}

dependencyCheck {
    // Scan only what the APK actually ships (runtime classpaths). Scanning
    // build-time configurations produced endless filename-heuristic false
    // positives on AGP-embedded Kotlin tooling that never ships.
    scanConfigurations = listOf("debugRuntimeClasspath", "releaseRuntimeClasspath")
    analyzers {
        assemblyEnabled = false
    }
    failBuildOnCVSS = 9.0f
    failOnError = false
    suppressionFile = rootProject.file("owasp-suppressions.xml").absolutePath
    // Free key from https://nvd.nist.gov/developers/request-an-api-key
    // Set via environment; never hardcode it.
    nvd {
        apiKey = System.getenv("NVD_API_KEY") ?: ""
    }
}


// kotlin-stdlib-jdk7/jdk8 are empty compatibility stubs since Kotlin 1.8
// (their content merged into kotlin-stdlib). Exclude the legacy empty jars —
// they trip CVE version-range heuristics without shipping any code.
configurations.all {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
}

android {
    namespace = "dev.schrammel.personal_running_tracker"

    compileSdk = 37

    defaultConfig {
        applicationId = "dev.schrammel.personal_running_tracker"
        minSdk = 33
        targetSdk = 35
        versionCode = 14
        versionName = "0.6.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            storeFile = File(releaseSigningValues.getValue("RELEASE_KEYSTORE_FILE").orEmpty())
            keyAlias = releaseSigningValues.getValue("RELEASE_KEY_ALIAS").orEmpty()
            keyPassword = releaseSigningValues.getValue("RELEASE_KEY_PASSWORD").orEmpty()
            storePassword = releaseSigningValues.getValue("RELEASE_KEYSTORE_PASSWORD").orEmpty()
        }
    }

    buildTypes {
        debug {
            enableUnitTestCoverage = true
            enableAndroidTestCoverage = true
        }
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
            sourceCompatibility = JavaVersion.VERSION_11
            targetCompatibility = JavaVersion.VERSION_11
        }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { task ->
            // Robolectric's MavenArtifactFetcher downloads android-all jars from Maven
            // Central at test runtime (outside Gradle's dependency cache); point it at
            // the Google-hosted mirror so CI runners don't hit HTTP 429 rate limits.
            task.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            task.systemProperty("robolectric.dependency.repo.id", "maven-central-mirror")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity:1.9.3")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime:2.11.0")
    implementation("androidx.lifecycle:lifecycle-process:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("androidx.sqlite:sqlite:2.7.0")
    // Encrypted at-rest preferences for sensitive settings
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // Biometric prompt for faster app-lock re-authentication
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("net.zetetic:sqlcipher-android:4.21.0@aar")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    // Baseline profile for startup optimization
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    testImplementation("androidx.test.ext:junit:1.1.5")
    testImplementation("org.robolectric:robolectric:4.18")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
