plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":analytics"))
    api(project(":training"))
    api(project(":game-analysis"))
    // Optional AI layer; used only when the student configures their own key.
    implementation("com.anthropic:anthropic-java:3.17.0")
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}
