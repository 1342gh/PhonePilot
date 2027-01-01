import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val signingDir = File(System.getenv("PHONEPILOT_SIGN_DIR") ?: "D:/签名/签名2")
val signingProperties = Properties()
val signingPropertiesFile = File(signingDir, "keystore.properties")
if (signingPropertiesFile.isFile) {
    signingPropertiesFile.inputStream().use { signingProperties.load(it) }
}
val signingStoreFile = signingProperties.getProperty("storeFile")
    ?.let { File(signingDir, it) }
    ?.takeIf { it.isFile }
val hasExternalSigning = signingStoreFile != null

android {
    namespace = "com.phonepilot.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.phonepilot.android"
        minSdk = 30
        targetSdk = 35
        versionCode = 63
        versionName = "0.30.0"
        vectorDrawables { useSupportLibrary = true }
        ndk {
            // Keep the sideloaded APK smaller: target phone is arm64-v8a. FFmpegKit also
            // ships x86_64 for emulators; add it back here only if emulator support is needed.
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (hasExternalSigning) {
            create("phonepilot") {
                storeFile = signingStoreFile
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = if (hasExternalSigning) {
                signingConfigs.getByName("phonepilot")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasExternalSigning) {
                signingConfig = signingConfigs.getByName("phonepilot")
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
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.ffmpeg.kit.full)
    // FFmpegKit's maintained POM omits its Java exception helper (required by FFmpegKitConfig).
    // Maven Central was rate-limiting this host, so the two tiny BSD jars are vendored in libs/.
    implementation(files("libs/smart-exception-java-0.2.1.jar", "libs/smart-exception-common-0.2.1.jar"))
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation("org.apache.commons:commons-compress:1.21")
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // Xposed/LSPosed API is provided by the framework in the target process, never bundle it.
    // Local jar extracted from the official api-102.0.0.aar (Maven Central was blocked here).
    compileOnly(files("libs/libxposed-api-102.0.0.jar"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
