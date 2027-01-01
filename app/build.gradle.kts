plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    sourceSets["main"].java.srcDirs("../core/src-core", "../core/src-compose")
    namespace = "de.oejendorferdamm.dammboard"
    compileSdk = 34

    defaultConfig {
        // Test-Einstiege (Startparameter für die Emulator-Prüfung) – nur Debug und „pruefung“, nie im Release
        buildConfigField("boolean", "TESTEINSTIEGE", "false")
        applicationId = "de.oejendorferdamm.dammboard"
        minSdk = 26
        targetSdk = 34
        // Version = Datum des Releases: Jahr.Monat.Tag (zweites Release am selben Tag: .1 dahinter)
        versionName = "27.1.1"
        versionCode = versionName!!.split(".").map { it.toInt() }.let { p -> p[0] * 1_000_000 + p[1] * 10_000 + p[2] * 100 + p.getOrElse(3) { 0 } }
        resourceConfigurations += listOf("de") // Oberfläche ist deutsch; spart die ~80 Übersetzungen der Bibliotheken
    }

    // Wird nur in CI über Umgebungsvariablen gesetzt (siehe .github/workflows/release.yml);
    // lokal/im normalen Debug-Build bleibt der Release-Build dadurch einfach unsigniert.
    val releaseKeystorePfad = System.getenv("RELEASE_KEYSTORE_PATH")
    signingConfigs {
        if (releaseKeystorePfad != null) {
            create("release") {
                storeFile = file(releaseKeystorePfad)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        release {
            // R8: schrumpft vor allem Compose/Bibliotheken – kleiner, startet schneller
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Tafeln sind ARM (alte CTOUCH armeabi-v7a, neue Clevertouch arm64) – x86-Kamera-Bibliotheken fallen weg
            ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
            if (releaseKeystorePfad != null) signingConfig = signingConfigs.getByName("release")
        }
        // Wie Release (gleiche R8-Schrumpfung), aber mit Debug-Schlüssel und den Test-Einstiegen – für die Emulator-Prüfung
        getByName("debug") { buildConfigField("boolean", "TESTEINSTIEGE", "true") }
        create("pruefung") {
            initWith(getByName("release"))
            buildConfigField("boolean", "TESTEINSTIEGE", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            ndk { abiFilters += listOf("x86_64", "x86") }
        }
    }
    sourceSets["pruefung"].apply {
        java.srcDir("src/debug/java")
        assets.srcDir("src/debug/assets")
        if (file("src/debug/AndroidManifest.xml").exists()) manifest.srcFile("src/debug/AndroidManifest.xml")
    }

    packaging { resources { excludes += "okhttp3/internal/publicsuffix/**" } } // nur für Cookies gebraucht, hier gibt es keine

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
    implementation(platform("androidx.compose:compose-bom:2024.09.02"))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Dokumentenkameras direkt per USB (UVC) – für Boards, die USB-Kameras nicht als „externe Kamera“ an Apps weiterreichen
    implementation("com.herohan:UVCAndroid:1.0.13")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // echtes org.json in den Tests (Android liefert nur Attrappen)
}
