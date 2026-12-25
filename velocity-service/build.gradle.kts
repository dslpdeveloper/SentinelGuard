plugins {
    application
}

group = "com.sentinelguard"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

application {
    mainClass = "com.sentinelguard.velocity.VelocityApplication"
}

dependencies {
    implementation(project(":contracts"))
    implementation(libs.lettuce.core)
    runtimeOnly(libs.grpc.netty)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testImplementation(libs.grpc.inprocess)
    testImplementation(libs.testcontainers.core)
    testRuntimeOnly(libs.junit.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}

tasks.test {
    useJUnitPlatform()
}