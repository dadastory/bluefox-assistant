plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "ai.bluefox"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "ai.bluefox"
        minSdk = 31; targetSdk = 35; versionCode = 2; versionName = "0.1.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        getByName("debug") { applicationIdSuffix = ".assistant" }
        getByName("release") { applicationIdSuffix = ".assistant" }
        create("preview") {
            applicationIdSuffix = ".fresh"
            isDebuggable = false
            // Preserve the signing identity of the original, locally installed preview.
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/DEPENDENCIES") }
}
dependencies {
    implementation("com.shuhart.stepview:stepview:1.5.1")
    implementation(platform("androidx.compose:compose-bom:2026.03.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("com.google.adk:google-adk-kotlin-core:2.1.0")
    implementation("com.google.adk:google-adk-kotlin-integrations-openai:2.1.0")
    implementation(fileTree("libs") { include("*.aar") })
    testImplementation("junit:junit:4.13.2")
}
