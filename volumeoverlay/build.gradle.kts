plugins {
    id("com.android.application")
}

// Couche (overlay) pour l'interface système de l'autoradio : met son réglage « enable_volume_ui » sur non,
// ce qui retire la grande barre de volume d'Android (Koackpit affiche la sienne). Aucune ligne de code.
android {
    namespace = "com.koala.koackpit.volume"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.koala.koackpit.volume"
        minSdk = 28
        targetSdk = 28
        versionCode = 1
        versionName = "1"
    }

    signingConfigs {
        create("release") {
            storeFile = file("../app/koackpit.jks")
            storePassword = "koackpit"
            keyAlias = "koackpit"
            keyPassword = "koackpit"
        }
    }

    // Couche pour l'autoradio (Android 9) : pas de Play Store, on garde la cible 28
    lint { checkReleaseBuilds = false; abortOnError = false }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
}
