plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.aichatarchiver"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.aichatarchiver"
        manifestPlaceholders["appLabel"] = "AI Chat Archiver"
        minSdk = 29
        targetSdk = 35
        versionCode = 14
        versionName = "1.7.0"
    }
    buildTypes {
        debug {
            if (providers.gradleProperty("parallelInstall").isPresent) {
                applicationIdSuffix = ".media"
                manifestPlaceholders["appLabel"] = "AI Chat Archiver 1.7"
            }
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.google.code.gson:gson:2.12.1")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    implementation("org.commonmark:commonmark-ext-task-list-items:0.24.0")
    testImplementation("junit:junit:4.13.2")
}
