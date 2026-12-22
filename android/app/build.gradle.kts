import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val versionPropsFile = rootProject.file("version.properties")
val versionProps = Properties()
if (versionPropsFile.exists()) {
    versionPropsFile.inputStream().use { versionProps.load(it) }
}

val versionMajor = versionProps.getProperty("VERSION_MAJOR", "1").toInt()
val versionMinor = versionProps.getProperty("VERSION_MINOR", "1").toInt()
val versionBasePatch = versionProps.getProperty("VERSION_PATCH", "0").toInt()
val baseVersionCode = versionProps.getProperty("BASE_VERSION_CODE", "10").toInt()

val ciBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    ?: System.getenv("CI_BUILD_NUMBER")?.toIntOrNull()
    ?: 1

val computedVersionCode = baseVersionCode + ciBuildNumber
val computedVersionName = "$versionMajor.$versionMinor.${versionBasePatch + ciBuildNumber}"

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties()
if (keystorePropsFile.exists()) {
    keystorePropsFile.inputStream().use { keystoreProps.load(it) }
}

val envKeystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    ?: keystoreProps.getProperty("storeFile")
val envStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    ?: keystoreProps.getProperty("storePassword")
val envKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
    ?: keystoreProps.getProperty("keyAlias")
val envKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    ?: keystoreProps.getProperty("keyPassword")

val hasReleaseSigning = !envKeystorePath.isNullOrBlank() &&
    !envStorePassword.isNullOrBlank() &&
    !envKeyAlias.isNullOrBlank() &&
    !envKeyPassword.isNullOrBlank() &&
    rootProject.file(envKeystorePath).exists()

val fixedDebugProjectFile = rootProject.file("keystore/fixed-debug.jks")
val userHomeDebugFile = File(System.getProperty("user.home"), ".android/debug.keystore")
val resolvedDebugKeystoreFile = when {
    fixedDebugProjectFile.exists() && fixedDebugProjectFile.length() > 0L -> fixedDebugProjectFile
    userHomeDebugFile.exists() && userHomeDebugFile.length() > 0L -> userHomeDebugFile
    else -> null
}

android {
    namespace = "com.rotalucro.app"
    compileSdk = 34

    defaultConfig {
        // NUNCA alterar: garante atualização por cima da versão anterior preservando dados
        applicationId = "com.rotalucro.app"
        minSdk = 26
        targetSdk = 34
        versionCode = computedVersionCode
        versionName = computedVersionName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(envKeystorePath!!)
                storePassword = envStorePassword
                keyAlias = envKeyAlias
                keyPassword = envKeyPassword
                enableV1Signing = true
                enableV2Signing = true
            }
        }
        getByName("debug") {
            if (resolvedDebugKeystoreFile != null) {
                storeFile = resolvedDebugKeystoreFile
                storePassword = envStorePassword?.takeIf { it.isNotBlank() } ?: "android"
                keyAlias = envKeyAlias?.takeIf { it.isNotBlank() } ?: "androiddebugkey"
                keyPassword = envKeyPassword?.takeIf { it.isNotBlank() } ?: "android"
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // Mantém o mesmo applicationId para não duplicar o aplicativo
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.osmdroid:osmdroid-android:6.1.18")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
