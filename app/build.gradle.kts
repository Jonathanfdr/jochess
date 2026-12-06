import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing: keystore.properties (not versioned) points to the keystore used for all updates.
val signingFile = rootProject.file("keystore.properties")
val signing = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use { load(it) } }

// Releases pass -PversionName=X.Y.Z (the Git tag). versionCode is derived from it so it only grows.
val appVersion = (findProperty("versionName") as String?) ?: "1.3.0"
val versionParts = appVersion.split('.').map { it.toIntOrNull() ?: error("Versão inválida: $appVersion (use X.Y.Z)") }
require(versionParts.size in 2..3 && versionParts.drop(1).all { it in 0..99 }) { "Versão inválida: $appVersion (use X.Y.Z)" }
val appVersionCode = versionParts[0] * 10000 + versionParts[1] * 100 + versionParts.getOrElse(2) { 0 }

android {
    namespace = "br.com.jochess.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "br.com.jochess"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (signingFile.exists()) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
    // The engine is an executable and must be extracted to the native library directory.
    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf(
            "META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
            "META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties",
        )
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources { generateLocaleConfig = false }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":core"))
    implementation(project(":chess-engine"))
    implementation(project(":chessboard"))
    implementation(project(":library"))
    implementation(project(":exercises"))
    implementation(project(":spaced-repetition"))
    implementation(project(":training"))
    implementation(project(":analytics"))
    implementation(project(":personal-coach"))
    implementation(project(":game-analysis"))
    implementation(project(":content-importer"))
    implementation(project(":persistence"))
    implementation(project(":backup-sync"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation.compose)
    implementation(libs.core.ktx)
    implementation(libs.work.runtime)
    implementation(libs.documentfile)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.pdfbox)
    implementation(libs.mlkit.text)
    implementation(libs.mlkit.translate)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
}
