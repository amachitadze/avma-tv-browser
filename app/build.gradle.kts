import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val repo = System.getenv("GITHUB_REPOSITORY") ?: "amachitadze/avma-tv-browser"
val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 2
val verName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "2.$run"
val fbKey = System.getenv("FIREBASE_API_KEY") ?: ""
val fbProject = System.getenv("FIREBASE_PROJECT_ID") ?: ""

// Release signing. The key is never stored in the repository:
//  - CI: secrets TVB_KEYSTORE_BASE64, TVB_STORE_PASSWORD, TVB_KEY_ALIAS, TVB_KEY_PASSWORD
//  - local: a keystore.properties file (ignored by git) with storeFile, storePassword, keyAlias, keyPassword
val localProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(env: String, key: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }
val ksPath = secret("TVB_KEYSTORE_FILE", "storeFile")

android {
    namespace = "com.example.tvbrowser"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.tvbrowser" + (System.getenv("TVB_ID_SUFFIX") ?: "")
        minSdk = 22
        targetSdk = 35
        versionCode = run + 100
        versionName = verName
        buildConfigField("String", "UPDATE_REPO", "\"$repo\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"$fbKey\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"$fbProject\"")
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (ksPath != null) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = secret("TVB_STORE_PASSWORD", "storePassword")
                keyAlias = secret("TVB_KEY_ALIAS", "keyAlias")
                keyPassword = secret("TVB_KEY_PASSWORD", "keyPassword")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.core:core:1.12.0")
    implementation("androidx.webkit:webkit:1.12.1")
}
