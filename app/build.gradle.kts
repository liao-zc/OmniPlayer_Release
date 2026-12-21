plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }

// App-hosted integration tests stay in :app, but feature acceptance can run
// only the composition tests owned by that feature.
val appIntegrationTestsByFeature = mapOf(
    "core" to listOf("DisplaySettingsFontTest", "FeatureStorageDirectoriesTest", "UpdateInstallReconcileTest", "UserDataRetentionTest", "SettingsVisualConsistencyTest"),
    "magnet" to listOf("CloudAviPlaybackTest", "CustomSearchSiteAcceptanceTest", "DisplaySettingsFontTest", "FeatureStorageDirectoriesTest", "FullscreenPlaybackControlsTest", "LifecycleAndTaskDeletionTest", "MagnetPlayerPlaybackIntegrationTest", "MagnetSettingsEncodingTest", "RealCiliduoSearchTest", "SettingsVisualConsistencyTest", "UpdateInstallReconcileTest", "UserDataRetentionTest"),
    "live" to listOf("DisplaySettingsFontTest", "FeatureStorageDirectoriesTest", "SettingsVisualConsistencyTest", "UpdateInstallReconcileTest", "UserDataRetentionTest"),
    "movie" to listOf("DisplaySettingsFontTest", "FeatureStorageDirectoriesTest", "MovieDefaultSourcePlaybackAcceptanceTest", "MovieFeatureUiTest", "MoviePlaybackOnlineAcceptanceTest", "SettingsVisualConsistencyTest", "UpdateInstallReconcileTest", "UserDataRetentionTest"),
    "network" to listOf("DisplaySettingsFontTest", "FeatureStorageDirectoriesTest", "SettingsVisualConsistencyTest", "UpdateInstallReconcileTest", "UserDataRetentionTest"),
)
val requestedFeatureAcceptances = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
    .mapNotNull { task -> appIntegrationTestsByFeature.keys.firstOrNull { task == "${it}AcceptanceTest" } }
    .distinct()

android { namespace = "com.omniplayer"; compileSdk = 35
    defaultConfig { applicationId = "com.OmniPlayer"; minSdk = 24; targetSdk = 35; versionCode = 235; versionName = "0.6.41"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (requestedFeatureAcceptances.isNotEmpty()) {
            testInstrumentationRunnerArguments["class"] = requestedFeatureAcceptances
                .flatMap { appIntegrationTestsByFeature.getValue(it) }
                .distinct()
                .joinToString(",") { "com.omniplayer.$it" }
        }
        if ("movie" in requestedFeatureAcceptances) {
            testInstrumentationRunnerArguments["movieOnlineAcceptance"] = "true"
            testInstrumentationRunnerArguments["moviePlaybackAcceptance"] = "true"
        }
        providers.gradleProperty("targetAbi").orNull?.let { requested ->
            require(requested in setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64"))
            ndk { abiFilters += requested }
        }
    }
    val signingPath = System.getenv("FMP_KEYSTORE")
    if (!signingPath.isNullOrBlank()) {
        signingConfigs.create("fmp") {
            storeFile = file(signingPath)
            storeType = "PKCS12"
            storePassword = System.getenv("FMP_STORE_PASSWORD")
            keyAlias = "fmp"
            keyPassword = System.getenv("FMP_STORE_PASSWORD")
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("fmp")
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("fmp")
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    sourceSets.getByName("main").assets.srcDir("../third-party")
}

// The wrapper's 2018 native dependency pauses the session on Android 11+
// when SELinux rejects its netlink route socket. Upgrade Java and every ABI
// together; mixing JNI and Java versions is unsupported.
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(project(":core"))
    implementation(project(":media"))
    implementation(project(":magnet"))
    implementation(files("../magnet/libs/ed2k-engine.aar"))
    implementation(project(":live"))
    implementation(project(":network"))
    implementation(project(":movie"))
    implementation("org.jsoup:jsoup:1.18.3")
    androidTestImplementation(project(":core"))
    androidTestImplementation(project(":magnet"))
    androidTestImplementation(project(":live"))
    androidTestImplementation(project(":network"))
    androidTestImplementation(project(":movie"))
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.webkit:webkit:1.12.1")
}

// Run a feature's unit and device tests from the App project without moving
// feature-owned test code back into app/src/androidTest.
val featureAcceptanceTasks = mapOf(
    "Core" to listOf(":core:testDebugUnitTest"),
    // Magnet playback uses shared Core gesture policies. Run their JVM suite
    // from the Magnet acceptance entry so the split tests stay in its route.
    "Magnet" to listOf(":core:testDebugUnitTest", ":magnet:testDebugUnitTest", ":magnet:connectedDebugAndroidTest"),
    "Live" to listOf(":core:testDebugUnitTest", ":live:testDebugUnitTest", ":live:connectedDebugAndroidTest"),
    "Movie" to listOf(":core:testDebugUnitTest", ":movie:testDebugUnitTest", ":movie:connectedDebugAndroidTest"),
    "Network" to listOf(":core:testDebugUnitTest", ":network:testDebugUnitTest", ":network:connectedDebugAndroidTest"),
)
val featureInstrumentationTasks = featureAcceptanceTasks.mapValues { (_, taskPaths) ->
    taskPaths.filter { it.endsWith(":connectedDebugAndroidTest") }
}

featureAcceptanceTasks.forEach { (feature, taskPaths) ->
    tasks.register("${feature.replaceFirstChar(Char::lowercase)}AcceptanceTest") {
        group = "verification"
        description = "Run $feature feature unit and Android instrumentation tests."
        dependsOn(taskPaths)
        if (feature.lowercase() in appIntegrationTestsByFeature) dependsOn("connectedDebugAndroidTest")
    }
}

featureInstrumentationTasks.forEach { (feature, taskPaths) ->
    tasks.register("connected${feature}FeatureAndroidTest") {
        group = "verification"
        description = "Run $feature feature instrumentation tests on the connected emulator."
        dependsOn(taskPaths)
    }
}

tasks.register("connectedAllFeatureAndroidTests") {
    group = "verification"
    description = "Run every feature module instrumentation suite on the connected emulator."
    dependsOn(featureInstrumentationTasks.values.flatten())
}

tasks.register("featureAcceptanceTest") {
    group = "verification"
    description = "Run unit and Android instrumentation tests for every feature module."
    dependsOn(featureAcceptanceTasks.values.flatten())
}

tasks.register("assembledAppAcceptanceTest") {
    group = "verification"
    description = "Run App composition instrumentation tests."
    dependsOn("connectedDebugAndroidTest")
}

tasks.register("fullAcceptanceTest") {
    group = "verification"
    description = "Run all feature tests and complete App composition instrumentation tests."
    dependsOn("featureAcceptanceTest", "assembledAppAcceptanceTest")
}

tasks.register("connectedFullAcceptanceTest") {
    group = "verification"
    description = "Run App composition and every feature instrumentation suite on the connected emulator."
    dependsOn("connectedDebugAndroidTest", "connectedAllFeatureAndroidTests")
}
