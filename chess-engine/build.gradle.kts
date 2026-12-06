plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "br.com.jochess.engine"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core"))
    implementation(libs.coroutines.android)
}

val checkStockfish by tasks.registering {
    val libs = layout.projectDirectory.dir("src/main/jniLibs/arm64-v8a")
    doLast {
        require(libs.file("libstockfish.so").asFile.exists()) {
            "Stockfish não compilado. Execute tools/build-stockfish.sh antes de construir o aplicativo."
        }
    }
}
tasks.named("preBuild") { dependsOn(checkStockfish) }
