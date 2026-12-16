plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}

subprojects {
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        maxHeapSize = "256m"
        jvmArgs("-XX:+UseSerialGC", "-XX:ActiveProcessorCount=2")
    }
}
