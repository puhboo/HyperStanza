import java.util.Properties

plugins { alias(libs.plugins.android.application) }

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(key: String, env: String): String? =
    keystoreProperties.getProperty(key) ?: System.getenv(env)

val releaseStorePath = signingValue("storeFile", "SIGNING_STORE_FILE")

android {
    namespace = "com.os4.alive"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.puhboo.hyperstanza"
        minSdk = 35
        targetSdk = 37
        versionCode = (findProperty("stanzaVersionCode") as String?)?.toInt() ?: 8
        versionName = (findProperty("stanzaVersionName") as String?) ?: "0.1.7-alpha"
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (releaseStorePath != null) create("release") {
            storeFile = rootProject.file(releaseStorePath)
            storePassword = signingValue("storePassword", "SIGNING_STORE_PASSWORD")
            keyAlias = signingValue("keyAlias", "SIGNING_KEY_ALIAS")
            keyPassword = signingValue("keyPassword", "SIGNING_KEY_PASSWORD")
        }
    }
    buildTypes { release {
        isMinifyEnabled = false
        signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
