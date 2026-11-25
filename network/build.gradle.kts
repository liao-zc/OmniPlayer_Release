plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.omniplayer.network"
    compileSdk = 35
    defaultConfig { minSdk = 24 }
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
    }
    providers.gradleProperty("networkSite").orNull?.let { systemProperty("omni.network.site", it) }
    providers.gradleProperty("networkProxyPort").orNull?.let { port ->
        require(port.toIntOrNull() in 1..65535) { "Invalid -PnetworkProxyPort=$port" }
        systemProperty("omni.search.testProxyPort", port)
    }
    providers.gradleProperty("networkQuery").orNull?.let { queryKey ->
        val query = mapOf(
            "boy-detective" to "少年包青天",
            "singer" to "我是歌手",
            "voice" to "中国好声音"
        )[queryKey]
        requireNotNull(query) { "Unknown -PnetworkQuery=$queryKey" }
        systemProperty("omni.network.query", query)
    }
}

dependencies {
    implementation(project(":core"))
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
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jsoup:jsoup:1.18.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
