plugins {
    id("com.android.application"); id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose"); id("com.google.devtools.ksp")
}
android {
    namespace = "ca.fairway"; compileSdk = 35
    defaultConfig { applicationId = "ca.fairway"; minSdk = 35; targetSdk = 35
        // Each GitHub build gets a higher version number, shown as 0.1.<build> in the phone's app info.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build; versionName = "0.1.$build" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    // The GitHub build signs every APK with the same key (from repository secrets), so each new
    // version installs over the old one and keeps your rounds. Without the key, Android's usual
    // debug key is used.
    val keystore = System.getenv("FAIRWAY_KEYSTORE")
    if (keystore != null) {
        signingConfigs.create("fairway") {
            storeFile = file(keystore); storeType = "pkcs12"
            storePassword = System.getenv("FAIRWAY_KEYSTORE_PASSWORD"); keyPassword = storePassword
            keyAlias = System.getenv("FAIRWAY_KEY_ALIAS")
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("fairway")
    }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    testImplementation("junit:junit:4.13.2")
    listOf("camera2", "lifecycle", "video", "view").forEach { implementation("androidx.camera:camera-$it:1.4.1") }
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.room:room-ktx:2.6.1"); ksp("androidx.room:room-compiler:2.6.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
}
