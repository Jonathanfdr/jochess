plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":library"))
    implementation(libs.coroutines.core)
}

application { mainClass.set("br.com.jochess.pipeline.MainKt") }

tasks.named<JavaExec>("run") { workingDir = rootProject.projectDir }
