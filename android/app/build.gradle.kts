plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.trackpulse.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.trackpulse.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 19
        // v1.0.0 full-bleed redesign: reference layouts, 2-mode live, travel + timeline cards.
        versionName = "1.0.0"

        // Google Maps API key: -PMAPS_API_KEY=... > $MAPS_API_KEY env > gradle.properties.
        // Empty is allowed (app builds + runs; the map shows a setup hint).
        val mapsKey: String =
            (project.findProperty("MAPS_API_KEY") as String?)
                ?.takeIf { it.isNotBlank() }
                ?: System.getenv("MAPS_API_KEY")
                ?: ""
        manifestPlaceholders["MAPS_API_KEY"] = mapsKey
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsKey\"")
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"https://trackpulse.giggty.com\"")
        // The app is EN/FR/AR (see Lang.kt); drop other library translations.
        resourceConfigurations.addAll(listOf("en", "fr", "ar"))
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    // Persistent release keystore (~/.android/trackpulse-signing.properties).
    // Falls back to debug signing when the properties file is absent (CI).
    val signingPropsFile = File(System.getProperty("user.home"), ".android/trackpulse-signing.properties")
    val hasReleaseKey = signingPropsFile.isFile
    if (hasReleaseKey) {
        val signingProps = mutableMapOf<String, String>()
        signingPropsFile.readLines().forEach { line ->
            val t = line.trim()
            if (t.isNotEmpty() && !t.startsWith("#") && t.contains("=")) {
                signingProps[t.substringBefore("=").trim()] = t.substringAfter("=").trim()
            }
        }
        signingConfigs {
            create("release") {
                storeFile = file(signingProps.getValue("storeFile"))
                storePassword = signingProps.getValue("storePassword")
                keyAlias = signingProps.getValue("keyAlias")
                keyPassword = signingProps.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            // Debug stays unshrunk for fast incremental builds.
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.7.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Networking: REST + WebSocket live stream
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Maps: Google Maps SDK + Compose wrapper + device location
    implementation("com.google.android.gms:play-services-maps:18.2.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.maps.android:maps-compose:4.3.3")

    // Free maps fallback: OpenStreetMap (osmdroid, no key / no billing)
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
