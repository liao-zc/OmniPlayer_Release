plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.omniplayer.movie"
    compileSdk = 35
    defaultConfig { minSdk = 24; targetSdk = 35; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

tasks.withType<Test>().configureEach {
    if (providers.gradleProperty("networkOnlineAcceptance").orNull == "true") {
        systemProperty("omni.network.onlineAcceptance", "true")
        systemProperty("omni.movie.searchQuery", providers.gradleProperty("movieSearchQuery").orNull.orEmpty())
        systemProperty("omni.movie.expectedTitleFragment", providers.gradleProperty("movieExpectedTitleFragment").orNull.orEmpty())
    }
}

tasks.matching { it.name == "connectedDebugAndroidTest" }.configureEach {
    doNotTrackState("Android Test Orchestrator creates transient locked result files on Windows.")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":media"))
    implementation("io.github.taoweiji.quickjs:quickjs-android:1.4.6")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-datasource:1.5.1")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
