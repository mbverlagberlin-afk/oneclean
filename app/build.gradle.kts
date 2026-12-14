plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "de.onemultimedia.oneclean"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.onemultimedia.oneclean"
        minSdk = 26
        targetSdk = 36
        versionCode = (project.findProperty("appVersionCode") as String? ?: "1").toInt()
        versionName = project.findProperty("appVersionName") as String? ?: "0.1.0"
    }

    flavorDimensions += "dist"
    productFlavors {
        create("direct") { dimension = "dist" }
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
