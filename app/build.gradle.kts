plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.lite.iptv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lite.iptv"
        minSdk = 21
        targetSdk = 34
        val build = (project.findProperty("verCode") as String?)?.toIntOrNull() ?: 0
        versionCode = 100 + build
        versionName = "1.1.$build"
        buildConfigField("String", "REPO", "\"${project.findProperty("repoSlug") ?: ""}\"")
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        create("rel") {
            val ks = System.getenv("KS_PATH")
            if (ks != null && File(ks).exists()) {
                storeFile = File(ks)
                storePassword = System.getenv("KS_PASS")
                keyAlias = "iptv"
                keyPassword = System.getenv("KS_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Clave fija (secrets de GitHub) para que las actualizaciones se instalen encima; si no hay, usa debug
            signingConfig = if (System.getenv("KS_PATH") != null) signingConfigs.getByName("rel")
                            else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.core:core:1.12.0")
}
