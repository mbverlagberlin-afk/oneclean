import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 2.4.0 ergibt für den Play Store den Versionscode 20400
fun playCode(v: String) = v.split(".").map { it.toInt() }.let { (a, b, c) -> a * 10000 + b * 100 + c }

android {
    // Paketname und Schlüssel bleiben wie bei OneClean, sonst könnten installierte Apps nicht aktualisiert werden.
    namespace = "de.onemultimedia.oneclean"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.onemultimedia.oneclean"
        minSdk = 26
        targetSdk = 36
        versionCode = (project.findProperty("appVersionCode") as String? ?: "1").toInt()
        versionName = project.findProperty("appVersionName") as String? ?: "2.0.0"
    }

    buildFeatures { buildConfig = true }

    flavorDimensions += "dist"
    productFlavors {
        create("direct") {
            dimension = "dist"
            // Nur für den automatischen Test: eigene Update-Adresse, z. B. http://10.0.2.2:8098/latest.json
            val testApi = project.findProperty("updateApi") as String?
            buildConfigField("String", "UPDATE_API", "\"${testApi ?: "https://api.github.com/repos/mbverlagberlin-afk/oneclean/releases/latest"}\"")
            manifestPlaceholders["cleartext"] = (testApi != null).toString()
        }
        // Google Play: gleiche App, nur die Updates laufen über Googles Update-Funktion
        create("play") {
            dimension = "dist"
            versionName = rootProject.file("VERSION").readText().trim()
            versionCode = playCode(versionName!!)
        }
    }

    signingConfigs {
        create("play") {
            // Eigener Hochlade-Schlüssel für die Play Console, liegt nie im Repository
            val p = Properties().apply { rootProject.file("play-key.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
            if (p.isNotEmpty()) {
                storeFile = rootProject.file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
        create("release") {
            storeFile = rootProject.file("release.keystore")
            storePassword = "oneclean-release"
            keyAlias = "oneclean"
            keyPassword = "oneclean-release"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    productFlavors {
        getByName("direct") { signingConfig = signingConfigs.getByName("release") }
        getByName("play") { signingConfig = signingConfigs.getByName("play").takeIf { it.storeFile != null } }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies { "playImplementation"("com.google.android.play:app-update:2.1.0") }
