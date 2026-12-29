plugins {
    id("com.android.application") version "8.10.1"
    id("org.jetbrains.kotlin.android") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
}
android {
    namespace = "nl.slide.local"
    compileSdk = 36
    defaultConfig {
        applicationId = "nl.slide.local"
        minSdk = 33
        targetSdk = 36
        versionCode = 13
        versionName = "1.3"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }

tasks.named("preBuild") {
    val requiredMatterFiles = listOf(
        "libs/AndroidPlatform.jar",
        "libs/CHIPAppServer.jar",
        "libs/DeviceApp.jar",
        "libs/OnboardingPayload.jar",
        "src/main/jniLibs/arm64-v8a/libDeviceApp.so",
        "src/main/jniLibs/arm64-v8a/libc++_shared.so"
    ).map { layout.projectDirectory.file(it) }
    doFirst {
        val missing = requiredMatterFiles.filterNot { it.asFile.isFile }
        check(missing.isEmpty()) {
            "Build the native Matter SDK first. See README.md. Missing " +
                missing.joinToString { it.asFile.name }
        }
    }
}

dependencies {
    implementation(fileTree("libs") { include("*.jar") })
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
}
