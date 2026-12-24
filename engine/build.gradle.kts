import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("app.cash.licensee")
}

@Suppress("UNCHECKED_CAST")
licensee {
    (rootProject.extra["permissiveLicences"] as List<String>).forEach { allow(it) }
    // Concentus (pure-Java Opus decoder, used by the chord analysis): its POM names its licence only "LICENSE"; that file
    // (lostromb/concentus, the Opus codec licence) is BSD-3-Clause. Allowed for this exact version only.
    allowDependency("io.github.jaredmdobson", "concentus", "1.0.2") { because("BSD-3-Clause, LICENSE of lostromb/concentus (Opus codec licence)") }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    // pure-Java Opus decoder (BSD-3-Clause): decodes chord-analysis audio in-process at a low rate
    implementation("io.github.jaredmdobson:concentus:1.0.2")

    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    // live tests talk to YouTube; run them with -Plive=true
    systemProperty("auvalys.live", (project.findProperty("live") ?: "false").toString())
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
