import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// --- Version -----------------------------------------------------------------------------------
// The app has the same version as the server: it is defined in ../gradle.properties. versionCode is derived
// from it and must grow with every update: MAJOR * 10000 + MINOR * 100 + PATCH (3.0.0 -> 30000).
val appVersion: String = Properties().apply {
    load(providers.fileContents(rootProject.layout.projectDirectory.file("../gradle.properties")).asText.get().reader())
}.getProperty("version")
val appVersionCode = appVersion.split(".").map(String::toInt).let { (major, minor, patch) ->
    require(minor < 100 && patch < 100) { "minor and patch must be < 100" }
    major * 10_000 + minor * 100 + patch
}

// --- Release signing -----------------------------------------------------------------------------
// The key lives in android/signing/ (gitignored, the repo is public). Every release must be signed with
// the same key, otherwise Android refuses the update. Without signing/ the release build is unsigned.
val releaseSigningFile = rootProject.file("signing/keystore.properties")
val releaseSigning = releaseSigningFile.takeIf { it.exists() }?.let { file ->
    Properties().apply { file.inputStream().use { load(it) } }
}

android {
    namespace = "com.tfassbender.todo"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.tfassbender.todo"
        minSdk = 31
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion

        // The server address is entered at the first start; this only prefills the field.
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"https://\"")
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = rootProject.file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // A separate app next to the real one: own ID, own name, own storage.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["appLabel"] = "TODO (Debug)"
            // Local dev server (./gradlew quarkusDev in the repo root). 10.0.2.2 is the host machine
            // as seen from the emulator; on a real device use `adb reverse tcp:4711 tcp:4711` and
            // -PdevServerUrl=http://localhost:4711/. Plain HTTP only works for these local hosts.
            val devServerUrl = providers.gradleProperty("devServerUrl").getOrElse("http://10.0.2.2:4711/")
            buildConfigField("String", "DEFAULT_SERVER_URL", "\"$devServerUrl\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (releaseSigning != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // Plain JVM unit tests may touch android.* classes (e.g. Log) without crashing.
        unitTests.isReturnDefaultValues = true
    }
}

// The unit tests read the server's line type rules (../src/main/resources/line-types.json), so the app is
// tested against the same examples as the backend. Integration tests: -Dtodo.it.baseUrl=http://localhost:4711/
tasks.withType<Test>().configureEach {
    systemProperty("todo.lineTypesFile", rootProject.file("../src/main/resources/line-types.json").absolutePath)
    System.getProperty("todo.it.baseUrl")?.let { systemProperty("todo.it.baseUrl", it) }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging.interceptor)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
