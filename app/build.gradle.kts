import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * The git commit this APK is built from, stamped into BuildConfig.GIT_SHA so every screen,
 * report and recording can be traced to exact code. "-dirty" = uncommitted changes were
 * included; "nogit" = built outside a git checkout.
 */
fun git(vararg args: String): String? = try {
    providers.exec { commandLine("git", *args); isIgnoreExitValue = true }.standardOutput.asText.get().trim()
} catch (_: Exception) { null }

val gitSha: String = git("rev-parse", "--short=7", "HEAD")?.takeIf { it.isNotEmpty() }?.let { sha ->
    if (git("status", "--porcelain", "--untracked-files=no").isNullOrEmpty()) sha else "$sha-dirty"
} ?: "nogit"

/**
 * Release signing. The key never lives in the repo: GitHub Actions decodes it from repository
 * secrets into a temporary file and passes these four environment variables (see
 * .github/workflows/build.yml). Without them a release build is simply left unsigned.
 */
val releaseKeystore: String? = System.getenv("AADEBUG_KEYSTORE")?.takeIf { it.isNotBlank() && file(it).exists() }

android {
    namespace = "com.aadebug.recorder"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aadebug.recorder"
        minSdk = 33
        targetSdk = 36
        versionCode = 17
        versionName = "0.3.2"
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
    }

    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = file(releaseKeystore)
            storePassword = System.getenv("AADEBUG_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("AADEBUG_KEY_ALIAS")
            keyPassword = System.getenv("AADEBUG_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Only for FileProvider (sharing session files). Everything else is plain framework APIs.
    implementation("androidx.core:core:1.13.1")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for JVM unit tests (android.jar only has stubs).
    testImplementation("org.json:json:20240303")
}
