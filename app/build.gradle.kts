import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val releaseKeystorePath = providers.environmentVariable("CUMULO_KEYSTORE_PATH").orNull
val releaseKeyAlias = providers.environmentVariable("CUMULO_KEY_ALIAS").orNull
val releaseKeystorePassword = providers.environmentVariable("CUMULO_KEYSTORE_PASSWORD").orNull
val releaseKeyPassword = providers.environmentVariable("CUMULO_KEY_PASSWORD").orNull
val releaseSigningValues = listOf(
    releaseKeystorePath,
    releaseKeyAlias,
    releaseKeystorePassword,
    releaseKeyPassword,
)
val hasReleaseSigning = releaseSigningValues.all { !it.isNullOrBlank() }
require(releaseSigningValues.all { it.isNullOrBlank() } || hasReleaseSigning) {
    "Set all CUMULO_KEYSTORE_PATH, CUMULO_KEY_ALIAS, CUMULO_KEYSTORE_PASSWORD, and CUMULO_KEY_PASSWORD values to sign a release."
}
val releaseKeystoreFile = releaseKeystorePath?.let(::File)
if (hasReleaseSigning) {
    require(releaseKeystoreFile?.isAbsolute == true && releaseKeystoreFile.isFile) {
        "CUMULO_KEYSTORE_PATH must point to an existing absolute PKCS#12 file."
    }
    require(!requireNotNull(releaseKeystoreFile).canonicalFile.toPath().startsWith(rootProject.projectDir.canonicalFile.toPath())) {
        "Keep the release keystore outside the repository."
    }
}

android {
    namespace = "app.cumulo.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.cumulo.mobile"
        minSdk = 34
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        resourceConfigurations += listOf("zh", "en")
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("localRelease") {
                storeFile = requireNotNull(releaseKeystoreFile)
                storeType = "PKCS12"
                keyAlias = requireNotNull(releaseKeyAlias)
                storePassword = requireNotNull(releaseKeystorePassword)
                keyPassword = requireNotNull(releaseKeyPassword)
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

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("localRelease")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    lint {
        disable += "MissingTranslation"
    }

}

dependencies {
    implementation(project(":core-domain"))
    implementation(project(":data"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.work.runtime.ktx)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)

    testImplementation(libs.junit4)

}
