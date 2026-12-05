plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(ktorLibs.plugins.ktor)
}

group = "com.taskflow"
version = "3.0.0"

application {
    mainClass = "io.ktor.server.tomcat.jakarta.EngineMain"
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(ktorLibs.server.config.yaml)
    implementation(ktorLibs.server.core)
    implementation(ktorLibs.server.tomcat)
    implementation(ktorLibs.server.contentNegotiation)
    implementation(ktorLibs.serialization.kotlinx.json)
    implementation(ktorLibs.server.statusPages)
    implementation(ktorLibs.server.callLogging)
    implementation(ktorLibs.server.auth.asProvider())
    implementation(ktorLibs.server.auth.jwt)
    implementation(ktorLibs.server.websockets)
    implementation(ktorLibs.server.cors)
    implementation(ktorLibs.server.forwardedHeader)
    implementation(libs.logback.classic)
    implementation(libs.hikari)
    implementation(libs.postgresql)
    implementation(libs.bcrypt)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgresql)
    runtimeOnly(libs.swagger.ui)

    testImplementation(kotlin("test-junit"))
    testImplementation(ktorLibs.server.testHost)
    testImplementation(ktorLibs.client.websockets)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.swagger.parser)
}

tasks.processResources {
    val swaggerUiVersion = libs.versions.swagger.ui.get()
    inputs.property("swaggerUiVersion", swaggerUiVersion)
    filesMatching("documentation/index.html") {
        expand("swaggerUiVersion" to swaggerUiVersion)
    }
}

tasks.named<org.gradle.jvm.tasks.Jar>("shadowJar") {
    archiveFileName.set("taskflow-all.jar")
}

// The integration suite uses JUnit 4 class lifecycle hooks for its shared PostgreSQL container.
tasks.test {
    useJUnit()
}
