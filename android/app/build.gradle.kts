import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}
val appApiKey = (localProps.getProperty("APP_API_KEY") ?: "").replace("\"", "\\\"")
val azureSpeechKey = (localProps.getProperty("AZURE_SPEECH_KEY") ?: "").replace("\"", "\\\"")
val azureSpeechRegion = (localProps.getProperty("AZURE_SPEECH_REGION") ?: "").replace("\"", "\\\"")
val releaseBackendUrl = (localProps.getProperty("RELEASE_BACKEND_URL") ?: "https://interpreter-backend.azurecontainerapps.io")
    .replace("\"", "\\\"")

android {
    namespace = "com.example.interpreter"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.interpreter"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "APP_API_KEY", "\"$appApiKey\"")
        buildConfigField("String", "AZURE_SPEECH_KEY", "\"$azureSpeechKey\"")
        buildConfigField("String", "AZURE_SPEECH_REGION", "\"$azureSpeechRegion\"")
    }

    buildTypes {
        debug {
            buildConfigField("String", "DEFAULT_BACKEND_URL", "\"http://127.0.0.1:8000\"")
        }
        release {
            isMinifyEnabled = false
            buildConfigField("String", "DEFAULT_BACKEND_URL", "\"$releaseBackendUrl\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.azure.speech.sdk)
    implementation(libs.androidx.datastore.preferences)

    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
}
