plugins {
    kotlin("jvm")
    id("org.openapi.generator")
}

kotlin.jvmToolchain(17)

val contract = rootProject.layout.projectDirectory.file("openapi/openapi.yaml")
val generatedClient = layout.buildDirectory.dir("generated/openapi")

openApiValidate {
    inputSpec.set(contract.asFile.absolutePath)
}

openApiGenerate {
    inputSpec.set(contract.asFile.absolutePath)
    outputDir.set(generatedClient.map { it.asFile.absolutePath })
    cleanupOutput.set(true)
    generatorName.set("kotlin")
    library.set("jvm-retrofit2")
    packageName.set("ru.investnavigator.api")
    configOptions.set(
        mapOf(
            "dateLibrary" to "java8",
            "serializationLibrary" to "gson",
            "useCoroutines" to "true",
            "useResponseAsReturnType" to "true"
        )
    )
    globalProperties.set(
        mapOf(
            "apis" to "",
            "models" to "",
            "supportingFiles" to "",
            "apiDocs" to "false",
            "modelDocs" to "false",
            "apiTests" to "false",
            "modelTests" to "false"
        )
    )
}

kotlin.sourceSets.main {
    kotlin.srcDir(generatedClient.map { it.dir("src/main/kotlin") })
}

tasks.named("compileKotlin") { dependsOn(tasks.openApiGenerate) }
tasks.named("check") { dependsOn(tasks.openApiValidate) }

dependencies {
    api("com.squareup.retrofit2:retrofit:2.11.0")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("com.google.code.gson:gson:2.13.1")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.retrofit2:converter-scalars:2.11.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    testImplementation(kotlin("test"))
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
