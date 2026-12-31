plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = System.getenv("NOTESX_KEYSTORE_PATH")
val releaseStorePassword = System.getenv("NOTESX_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("NOTESX_KEY_ALIAS")
val releaseKeyPassword = System.getenv("NOTESX_KEY_PASSWORD")
val releaseBuildRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}

if (releaseBuildRequested && listOf(
        releaseKeystorePath,
        releaseStorePassword,
        releaseKeyAlias,
        releaseKeyPassword
    ).any { it.isNullOrBlank() }
) {
    throw GradleException(
        "Release signing belum dikonfigurasi. Isi NOTESX_KEYSTORE_PATH, " +
            "NOTESX_KEYSTORE_PASSWORD, NOTESX_KEY_ALIAS, dan NOTESX_KEY_PASSWORD."
    )
}

android {
    namespace = "com.krdrx.notesx"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.krdrx.notesx"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            storeFile = file(releaseKeystorePath ?: "missing-release-keystore.jks")
            storePassword = releaseStorePassword ?: ""
            keyAlias = releaseKeyAlias ?: ""
            keyPassword = releaseKeyPassword ?: ""
        }
    }

    buildTypes {
        create("perf") {
            initWith(getByName("release"))
            applicationIdSuffix = ".perf"
            isDebuggable = false
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
