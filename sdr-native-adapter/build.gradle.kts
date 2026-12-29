plugins {
    kotlin("jvm")
    application
    kotlin("plugin.serialization") version "1.9.24"
}

kotlin { jvmToolchain(21) }

application {
    mainClass.set("com.cometalert.gateway.sdr.MainKt")
}

dependencies {
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("io.ktor:ktor-server-core-jvm:2.3.12")
    implementation("io.ktor:ktor-server-netty-jvm:2.3.12")
    implementation("io.ktor:ktor-server-websockets-jvm:2.3.12")
    implementation("io.ktor:ktor-server-content-negotiation-jvm:2.3.12")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:2.3.12")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("ch.qos.logback:logback-classic:1.5.6")
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }
