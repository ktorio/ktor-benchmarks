import allocations.createAllocationBaselineProvider
import allocations.createJavaAgentProvider

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    id("test-server")
}

group = "io.ktor"
version = "0.0.1"

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.jetty.jakarta)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.tomcat.jakarta)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.network.tls.certificates)
    implementation(libs.logback.classic)

    testImplementation(libs.ktor.client.core)
    testImplementation(libs.ktor.client.cio)
    testImplementation(libs.ktor.client.apache)
    testImplementation(libs.ktor.client.okhttp)
    testImplementation(libs.ktor.client.java)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.client.encoding)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.jupiter.params)

    implementation(libs.instrumenter)

    implementation(libs.kotlinx.serialization.json)
}

tasks.test {
    filter {
        exclude("**/*ServerCallAllocationTest*")
        exclude("**/*ClientCallAllocationTest*")
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgumentProviders.add(createAllocationBaselineProvider(libs.versions.ktor))
}


val instrumenterAgentProvider = createJavaAgentProvider("instrumenter", libs.instrumenter)
val saveReports = providers.gradleProperty("saveReports")
    .map { it.toBooleanStrict() }
    .orElse(false)

fun Project.registerAllocationTestTask(target: String): TaskProvider<Test> {
    return tasks.register<Test>("${target}Tests") {
        group = "verification"
        description = "Run $target allocation tests."
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        jvmArgumentProviders.add(instrumenterAgentProvider)
        systemProperty("kotlinx.coroutines.debug", "off")
        systemProperty("SAVE_REPORT", saveReports.get())

        filter {
            val capitalizedTarget = target.replaceFirstChar { it.uppercase() }
            // HTTP/1.1 and HTTP/2 variants, e.g. ServerCallAllocationTest and Http2ServerCallAllocationTest
            include("**/*${capitalizedTarget}CallAllocationTest*")
        }
    }
}

val serverTests = registerAllocationTestTask("server")
val clientTests = registerAllocationTestTask("client")

val allocationTests = tasks.register("allocationTests") {
    group = "verification"
    description = "Run all allocation tests."
    dependsOn(serverTests, clientTests)
}

tasks.check {
    dependsOn(allocationTests)
}

tasks.register<JavaExec>("reportServer") {
    group = "verification"
    description = "Run a small server to show allocation reports."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass = "benchmarks.ReportServerKt"
}
