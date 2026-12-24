plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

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
        create("play") {
            dimension = "dist"
            applicationIdSuffix = ".play"
        }
    }

    signingConfigs {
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
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
