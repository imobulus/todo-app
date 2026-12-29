plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.todo"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.todo"
        minSdk = 26
        targetSdk = 36
        versionCode = 58
        versionName = providers.gradleProperty("releaseName").getOrElse("6.9") // ./release sets it
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    // Those of res/values*. Without it, a phone in a language that only the libraries have would mix it with English.
    androidResources { localeFilters += listOf("en", "de", "es", "fr", "it", "pl", "pt", "uk", "ru", "zh", "ja") }
    signingConfigs {
        // Began as this machine's debug key, hence the names. It must stay the same, or updates cannot install.
        create("release") {
            storeFile = file("${providers.systemProperty("user.home").get()}/.android/todo-release.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        // A separate app, because the emulator tests uninstall what they tested.
        debug { applicationIdSuffix = ".debug" }
        release { signingConfig = signingConfigs.getByName("release") }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
