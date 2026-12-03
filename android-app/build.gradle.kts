plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val demoApiUrl = providers.gradleProperty("demoApiUrl").orElse("http://10.0.2.2:18080/")

android {
    namespace = "ru.clarity.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.clarity.app"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        val url = demoApiUrl.get()
        val loopbackUrl = Regex("""http://(?:10\.0\.2\.2|127\.0\.0\.1):([1-9][0-9]{0,4})/""")
        val port = loopbackUrl.matchEntire(url)?.groupValues?.get(1)?.toInt()
        require(port != null && port <= 65535) {
            "demoApiUrl must be an HTTP URL on 10.0.2.2 or 127.0.0.1 with an explicit port and trailing slash"
        }
        buildConfigField("String", "DEMO_API_URL", "\"$url\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin.jvmToolchain(17)

dependencies {
    implementation(project(":api-client"))
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.0")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
