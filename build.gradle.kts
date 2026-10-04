plugins {
    kotlin("jvm") version "2.2.20"
    kotlin("plugin.serialization") version "2.2.20"
    application
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.charleskorn.kaml:kaml:0.85.0")
    implementation("io.github.oshai:kotlin-logging-jvm:7.0.3")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.16")

    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

// Bundle prompts/ into the jar as resources (e.g. prompts/judge.md → /judge.md on the classpath).
sourceSets {
    main {
        resources.srcDir("prompts")
    }
}

application {
    mainClass.set("skillbench.MainKt")
}

// The output directory is hardcoded to app/ — that's exactly where the Dockerfile copies it from.
tasks.jar {
    archiveFileName.set("skillbench.jar")
    destinationDirectory.set(file("app"))
    manifest {
        attributes["Main-Class"] = "skillbench.MainKt"
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
}

tasks.test {
    useJUnitPlatform()
}
