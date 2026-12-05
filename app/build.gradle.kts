plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Kontakt pre User-Agent mapových serverov – nastav v gradle.properties: appContact=tvoj@email.sk
val appContact = (project.findProperty("appContact") as String?) ?: "kontakt@tvojadomena.sk"

// Release build sa nepodarí zostaviť s predvoleným kontaktom
gradle.taskGraph.whenReady {
    val release = allTasks.any { it.name.contains("Release") && (it.name.startsWith("assemble") || it.name.startsWith("bundle")) }
    if (release && appContact.contains("tvojadomena")) {
        throw GradleException("Nastav vlastný kontakt: do gradle.properties pridaj riadok appContact=tvoj@email.sk")
    }
}

android {
    namespace = "com.example.wifimanager"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.wifimanager"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "1.9"
        buildConfigField("String", "CONTACT", "\"$appContact\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("org.osmdroid:osmdroid-android:6.1.18")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.zxing:core:3.5.3")
}
