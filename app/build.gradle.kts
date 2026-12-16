plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.jetbrainsKotlinAndroid)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "si.tianze.dotvoice"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "si.tianze.dotvoice"
        minSdk = 24
        targetSdk = 36
        versionCode = 12
        versionName = "0.4.7-en-test.1"
    }

    val releaseKeystore = providers.environmentVariable("DOTVOICE_KEYSTORE").orNull
    signingConfigs {
        if (releaseKeystore != null) {
            create("dotVoiceRelease") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("DOTVOICE_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("DOTVOICE_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("DOTVOICE_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("dotVoiceRelease")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.aidl)
    implementation(libs.shizuku.provider)
    implementation(libs.livekit.lib)
    implementation(libs.audioswitch)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.gson)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
