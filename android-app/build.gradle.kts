import java.net.URI
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun checkedApiUrl(value: String, debug: Boolean): URI {
    val uri = URI(value)
    require(uri.host != null && uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        uri.port in -1..65535 && uri.port != 0 && value.endsWith('/') &&
        !value.contains('"') && !value.contains('\\')) { "Некорректный базовый адрес API" }
    if (uri.scheme == "https") return uri
    val octets = uri.host.split('.').mapNotNull { it.toIntOrNull()?.takeIf { value -> value in 0..255 } }
    val privateHost = uri.host.count { it == '.' } == 3 && octets.size == 4 && (octets[0] == 10 || octets[0] == 192 && octets[1] == 168 ||
        octets[0] == 172 && octets[1] in 16..31 || uri.host == "127.0.0.1")
    require(debug && uri.scheme == "http" && privateHost && uri.port > 0) {
        "Для сервера требуется HTTPS. В debug допустим HTTP на локальном IPv4 с указанным портом."
    }
    return uri
}

val debugApi = checkedApiUrl(providers.gradleProperty("demoApiUrl").getOrElse("http://10.0.2.2:18080/"), true)
val hostedApi = providers.gradleProperty("hostedApiUrl").orNull?.let { checkedApiUrl(it, false) }

val depthPollMillis = providers.gradleProperty("depthPollMillis").getOrElse("1000").toLong().also {
    require(it in 500L..30_000L) { "depthPollMillis должен быть от 500 до 30000 мс" }
}

abstract class DebugNetworkConfig : DefaultTask() {
    @get:Input abstract val httpHost: Property<String>
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction fun generate() {
        val host = httpHost.get()
        val exception = if (host.isEmpty()) "" else
            "<domain-config cleartextTrafficPermitted=\"true\"><domain includeSubdomains=\"false\">$host</domain></domain-config>"
        val xml = destination.file("xml/network_security_config.xml").get().asFile
        xml.parentFile.mkdirs()
        xml.writeText("<network-security-config><base-config cleartextTrafficPermitted=\"false\"/>$exception</network-security-config>")
    }
}

android {
    namespace = "ru.investnavigator.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.investnavigator.app"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 28
        targetSdk = 35
        buildConfigField("long", "DEPTH_POLL_MILLIS", "${depthPollMillis}L")
        versionCode = 2
        versionName = "0.2.0"
    }

    buildTypes {
        debug { buildConfigField("String", "DEMO_API_URL", "\"${debugApi.toASCIIString()}\"") }
        release { buildConfigField("String", "DEMO_API_URL", "\"${hostedApi?.toASCIIString().orEmpty()}\"") }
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

androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) { variant ->
    val config = tasks.register<DebugNetworkConfig>("generateClarityDebugNetworkConfig") {
        httpHost.set(if (debugApi.scheme == "http") debugApi.host else "")
        destination.set(layout.buildDirectory.dir("generated/clarity/debug/res"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(config, DebugNetworkConfig::destination)
}

tasks.matching { it.name == "packageRelease" || it.name == "bundleRelease" }.configureEach {
    doFirst { require(hostedApi != null) { "Укажите -PhostedApiUrl=https://имя-сервера/ для выпуска APK" } }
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
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
