plugins {
    kotlin("jvm")
    `java-library`
}

repositories {
    mavenCentral()
}

val ktorVersion = "3.3.1"

dependencies {
    api("io.ktor:ktor-server-core:$ktorVersion")
    api("io.ktor:ktor-server-cio:$ktorVersion")
    api("io.ktor:ktor-server-content-negotiation:$ktorVersion")
    api("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.16")
}

kotlin { jvmToolchain(21) }
