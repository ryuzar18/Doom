import java.util.Properties
import java.io.FileInputStream
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.ishar.doom"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ishar.doom"
        minSdk = 23
        targetSdk = 35
        versionCode = 15
        versionName = "1.0.14"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Satu flavor saja (tv, 32-bit): TV TCL 32-bit hanya bisa memasang
    // APK armeabi-v7a; tanpa filter, APK membawa .so empat ABI.
    flavorDimensions += "device"
    productFlavors {
        create("tv") {
            dimension = "device"
            ndk {
                abiFilters += "armeabi-v7a"
            }
        }
    }

    val doomKeyProperties = Properties().apply {
    val file = rootProject.file("key.properties")
    if (file.exists()) FileInputStream(file).use { load(it) }
}

signingConfigs {
    create("doom") {
        if (doomKeyProperties.getProperty("storeFile") != null) {
            storeFile = rootProject.file(doomKeyProperties.getProperty("storeFile"))
            storePassword = doomKeyProperties.getProperty("storePassword")
            keyAlias = doomKeyProperties.getProperty("keyAlias")
            keyPassword = doomKeyProperties.getProperty("keyPassword")
        }
    }
}


    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("doom")
        }
        release {
            // Same identity as debug: this is a sideloaded app, and an
            // unsigned release build could not be installed at all.
            signingConfig = signingConfigs.getByName("doom")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    buildFeatures {
        // BuildConfig is off by default in AGP 8: the update check reads
        // VERSION_NAME and the installer reads APPLICATION_ID from it.
        buildConfig = true
        compose = true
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
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.webkit:webkit:1.13.0")
    // Native video handoff (1.0.12): ExoPlayer only, no media3-ui —
    // the player renders into a plain SurfaceView, the app owns keys.
    implementation("androidx.media3:media3-exoplayer:1.4.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")

    androidTestImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
