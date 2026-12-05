import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Secrets lus dans local.properties (non versionné) en local, et dans les variables
// d'environnement en CI (GitHub Actions, alimentées par les secrets du dépôt).
// Jamais dans le dépôt.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun secret(localKey: String, envKey: String): String? =
    localProps.getProperty(localKey)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

// Token de l'API Radio France (https://developers.radiofrance.fr) : radiofrance.token=xxxxxxxx-...
val radioFranceToken: String = secret("radiofrance.token", "RADIOFRANCE_TOKEN")
    ?: providers.gradleProperty("radiofrance.token").orNull
    ?: ""

// Clé de signature de production (voir .github/workflows/release.yml).
val releaseStoreFile = secret("release.storeFile", "RELEASE_STORE_FILE")
val releaseStorePassword = secret("release.storePassword", "RELEASE_STORE_PASSWORD")
val releaseKeyAlias = secret("release.keyAlias", "RELEASE_KEY_ALIAS") ?: "fip"
val releaseKeyPassword = secret("release.keyPassword", "RELEASE_KEY_PASSWORD") ?: releaseStorePassword
val isCi = System.getenv("CI") == "true"

android {
    namespace = "com.github.bertrandgorge.fipnative"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.github.bertrandgorge.fipnative"
        minSdk = 26
        targetSdk = 35
        // En CI, numéro de build et nom de version viennent du workflow (tag vX.Y.Z).
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME")?.removePrefix("v") ?: "0.1.0"
        buildConfigField("String", "RADIOFRANCE_TOKEN", "\"$radioFranceToken\"")
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                releaseStoreFile != null -> signingConfigs.getByName("release")
                // En CI, pas de repli : un APK mal signé ne pourrait pas mettre à jour l'appli.
                isCi -> error("Clé de signature absente : définir les secrets RELEASE_* du dépôt.")
                // En local sans clé configurée : clé de debug, pour pouvoir tester un build release.
                else -> signingConfigs.getByName("debug")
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
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.media3.cast)
    implementation(libs.androidx.mediarouter)
    implementation(libs.play.services.cast.framework)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
}
