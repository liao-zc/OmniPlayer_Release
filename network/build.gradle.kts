plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.omniplayer.network"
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
    val onlineAcceptance = providers.gradleProperty("networkOnlineAcceptance").orNull == "true"
    val site = providers.gradleProperty("networkSite").orNull.orEmpty()
    val proxyPort = providers.gradleProperty("networkProxyPort").orNull.orEmpty()
    val query = providers.gradleProperty("networkQuery").orNull.orEmpty()
    inputs.property("networkOnlineAcceptance", onlineAcceptance)
    inputs.property("networkSite", site)
    inputs.property("networkProxyPort", proxyPort)
    inputs.property("networkQuery", query)
    if (onlineAcceptance) {
        systemProperty("omni.network.onlineAcceptance", "true")
    }
    if (site.isNotBlank()) systemProperty("omni.network.site", site)
    if (proxyPort.isNotBlank()) {
        require(proxyPort.toIntOrNull() in 1..65535) { "Invalid -PnetworkProxyPort=$proxyPort" }
        systemProperty("omni.search.testProxyPort", proxyPort)
    }
    if (query.isNotBlank()) {
        systemProperty("omni.network.query", query)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":media"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-database:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jsoup:jsoup:1.18.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
