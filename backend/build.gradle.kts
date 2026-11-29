plugins {
    kotlin("jvm")
    application
}

kotlin.jvmToolchain(17)

application {
    mainClass.set("ru.investnavigator.backend.MainKt")
    // WSL forwards native IPv4 loopback listeners to the Windows Android emulator.
    applicationDefaultJvmArgs = listOf("-Djava.net.preferIPv4Stack=true")
}

val ktorVersion = "3.1.3"
val flywayVersion = "11.20.2"
dependencies {
    implementation(project(":api-client"))
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
    implementation("io.ktor:ktor-server-status-pages:$ktorVersion")
    implementation("io.ktor:ktor-server-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-gson:$ktorVersion")
    implementation("com.zaxxer:HikariCP:6.3.0")
    implementation("org.postgresql:postgresql:42.7.7")
    implementation("org.flywaydb:flyway-core:$flywayVersion")
    runtimeOnly("org.flywaydb:flyway-database-postgresql:$flywayVersion")
    runtimeOnly("ch.qos.logback:logback-classic:1.5.18")
    runtimeOnly("org.webjars:swagger-ui:5.20.0")
    testImplementation(kotlin("test"))
}

tasks.processResources {
    from(rootProject.layout.projectDirectory.file("openapi/openapi.yaml"))
}
