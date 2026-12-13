plugins {
    id("java-library")
}

dependencies {
    implementation(project(":libs:common"))
    implementation(project(":libs:internal-api"))

    // Spring Boot
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-security")

    // Apache POI for Excel bulk import
    implementation(libs.apache.poi.ooxml)

    // Observability
    implementation("io.micrometer:micrometer-registry-prometheus")

    testRuntimeOnly("org.postgresql:postgresql")
}

// Cached Spring contexts own their containers. External Ryuk cleanup waits for
// JVM exit; the disabled-Ryuk JVM hook can race Spring's destruction callbacks.
tasks.withType<Test>().configureEach {
    environment("TESTCONTAINERS_RYUK_DISABLED", "false")
}
