plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

repositories {
    mavenCentral()
}

val ktorVersion = "3.3.1"

dependencies {
    implementation(project(":proxy-core"))
    runtimeOnly(project(":codex-proxy-ui"))

    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host:$ktorVersion")
    testImplementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("skillbench.proxy.MainKt")
}

tasks.test {
    useJUnitPlatform()
}

tasks.named<JavaExec>("run") {
    workingDir(rootProject.projectDir)
    standardInput = System.`in`
}
