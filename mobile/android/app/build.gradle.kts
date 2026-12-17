buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("com.google.gms:google-services:4.4.2")
    }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// `file()` is not available inside the plugins block, so the optional
// google-services plugin is applied here instead — only when the Firebase
// config file is present (CI injects it from a secret).
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.gantilo.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gantilo.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.9"
    }

    buildTypes {
        debug {
            // Android emulator reaches the dev server on the host via 10.0.2.2.
            buildConfigField("String", "BASE_URL", "\"http://10.0.2.2:5000/\"")
        }
        release {
            buildConfigField("String", "BASE_URL", "\"https://gantilo.com/\"")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // Installable production-URL build signed with the debug key (for
        // sideload testing on a real phone; Play Store needs a real keystore).
        create("prod") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "BASE_URL", "\"https://gantilo.com/\"")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.core:core-ktx:1.13.1")
}
