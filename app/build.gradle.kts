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
        versionCode = 43
        versionName = providers.gradleProperty("releaseName").getOrElse("6.7.2") // ./release sets it
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    // Those of res/values*. Without it, a phone in a language that only the libraries have would mix it with English.
    androidResources { localeFilters += listOf("en", "de", "es", "fr", "it", "pl", "pt", "uk", "ru", "zh", "ja") }
    buildTypes {
        // A separate app, because the emulator tests uninstall what they tested.
        debug { applicationIdSuffix = ".debug" }
        release {
            // shortcut: signed with this machine's debug key, make a real key before publishing anywhere
            signingConfig = signingConfigs.getByName("debug")
        }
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
