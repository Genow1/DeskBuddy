plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.deskbuddy.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.deskbuddy.app"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // One fixed key (from the GitHub secrets), so every new build installs over the old app.
    val keystore = file("deskbuddy.keystore")
    val keyPassword = System.getenv("DESKBUDDY_KEY_PASSWORD")
    val hasKey = keystore.exists() && !keyPassword.isNullOrEmpty()
    if (hasKey) {
        signingConfigs {
            create("deskbuddy") {
                storeFile = keystore
                storePassword = keyPassword
                keyAlias = "deskbuddy"
                this.keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasKey) signingConfig = signingConfigs.getByName("deskbuddy")
        }
        release {
            isMinifyEnabled = false
            if (hasKey) signingConfig = signingConfigs.getByName("deskbuddy")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    // Only used to render screenshots of the screens on GitHub (not part of the app)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
