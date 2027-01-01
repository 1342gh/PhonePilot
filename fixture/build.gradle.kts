import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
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
    namespace = "com.phonepilot.fixture"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.phonepilot.fixture"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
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
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
}
