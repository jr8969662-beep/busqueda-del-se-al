plugins {
    id("com.android.application")
}

android {
    namespace = "ar.buscasenal.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ar.buscasenal.app"
        minSdk = 26          // Android 8 en adelante
        targetSdk = 34
        // GitHub pasa el número en cada compilación
        versionCode = (project.findProperty("appVersion") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("appVersion") as String?) ?: "1"
    }

    // Misma firma siempre: cada APK nuevo se instala encima del anterior
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // El relieve se lee directo del APK, sin descomprimirlo entero
    androidResources {
        noCompress += "bin"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
