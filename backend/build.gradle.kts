plugins {
    kotlin("jvm")
    application
}

kotlin.jvmToolchain(17)

application.mainClass.set("ru.investnavigator.backend.MainKt")

val ktorVersion = "3.1.3"
dependencies {
    implementation(project(":api-client"))
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
    implementation("io.ktor:ktor-server-status-pages:$ktorVersion")
    implementation("io.ktor:ktor-server-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-gson:$ktorVersion")
    implementation("com.zaxxer:HikariCP:6.3.0")
    implementation("org.postgresql:postgresql:42.7.7")
    implementation("org.flywaydb:flyway-core:11.9.1")
    runtimeOnly("org.flywaydb:flyway-database-postgresql:11.9.1")
    runtimeOnly("ch.qos.logback:logback-classic:1.5.18")
    runtimeOnly("org.webjars:swagger-ui:5.20.0")
    testImplementation(kotlin("test"))
}

tasks.processResources {
    from(rootProject.layout.projectDirectory.file("openapi/openapi.yaml"))
}
