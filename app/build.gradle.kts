import java.nio.file.Files

plugins {
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

dependencyManagement {
    imports {
        mavenBom(libs.spring.modulith.bom.get().toString())
        mavenBom("org.junit:junit-bom:5.14.2")
    }
}

dependencies {
    implementation(project(":libs:common"))
    implementation(project(":libs:internal-api"))
    implementation(project(":libs:messaging"))

    implementation(project(":modules:tenant"))
    implementation(project(":modules:auth"))
    implementation(project(":modules:billing"))
    implementation(project(":modules:student"))
    implementation(project(":modules:staff"))
    implementation(project(":modules:exam"))
    implementation(project(":modules:content"))
    implementation(project(":modules:class"))
    implementation(project(":modules:assignment"))
    implementation(project(":modules:ai"))
    implementation(project(":modules:notification"))
    implementation(project(":modules:file"))

    implementation("org.springframework.boot:spring-boot-starter-amqp")

    // Spring Boot (needed for app module's own classes)
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    developmentOnly("org.springframework.boot:spring-boot-devtools")

    // Spring Modulith — transactional outbox for cross-module domain events.
    // Replaces hand-rolled @TransactionalEventListener(AFTER_COMMIT) so events
    // survive pod restarts and listener exceptions.
    // JDBC (not JPA) store: bypasses Hibernate schema-multitenancy and pins
    // event_publication to a fixed schema (see spring.modulith.events.jdbc.schema).
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.springframework.modulith:spring-modulith-starter-jdbc")

    // ShedLock — distributed lock for @Scheduled methods. JDBC provider pins the
    // shedlock table to the public schema (cross-tenant). DDL in Flyway V14.
    implementation(libs.shedlock.spring)
    implementation(libs.shedlock.provider.jdbc)

    // springdoc-openapi — exposes /v3/api-docs (OpenAPI 3.0 JSON) and
    // /swagger-ui. The JSON spec is the contract source of truth that
    // lumie-frontend consumes via orval codegen. Capture a fresh snapshot with
    // `./gradlew snapshotOpenApi` (see task below).
    implementation(libs.springdoc.openapi.webmvc)

    // Bucket4j — token-bucket rate limiter (in-memory per pod).
    // Future enhancement: redis-backed distributed bucket for accurate
    // multi-pod limits; for now per-pod limits are deliberate (a single
    // attacker IP hitting one pod is bounded).
    implementation(libs.bucket4j.core)

    // Runtime
    runtimeOnly("org.postgresql:postgresql")

    // Lombok
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)

    // Test
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:postgresql")
    testImplementation("io.cucumber:cucumber-java:7.34.9")
    testImplementation("io.cucumber:cucumber-spring:7.34.9")
    testImplementation("io.cucumber:cucumber-junit-platform-engine:7.34.9")
    testImplementation("org.junit.platform:junit-platform-suite")
    testImplementation("org.junit.platform:junit-platform-launcher")
    testImplementation("org.testcontainers:minio")
    testImplementation(libs.minio)
    // Flyway Java API for the migration-chain integration test. Present at
    // runtime transitively (Spring Boot Flyway autoconfig); declared here so
    // it is on the test *compile* classpath too. Versions via Spring Boot BOM.
    testImplementation("org.flywaydb:flyway-core")
    testImplementation("org.flywaydb:flyway-database-postgresql")

    // ArchUnit — cross-module architecture invariants (e.g. every /v1/** mutation
    // controller wires IdempotencyService and routes through executeOnce).
    // Lives in app/ so the test classpath sees every module's adapter/in/web.
    testImplementation(libs.archunit.junit5)
}

tasks.bootJar {
    archiveFileName.set("lumie-backend.jar")
}

val ciVerification = providers.gradleProperty("ciVerification").isPresent

// One isolated owning route for the semantic-v2 BDD/ATDD feature files.
// The tag override is for incremental RED/GREEN work; the default retains every fake-model scenario.
tasks.register<Test>("semanticChatbotAcceptanceTest") {
    group = "verification"
    description = "Runs semantic-v2 API acceptance with migrated restricted databases and real domain services."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    dependsOn(tasks.testClasses)
    filter { includeTestsMatching("com.lumie.app.chatbot.semantic.SemanticChatbotAcceptanceTest") }
    val matchedWorker = providers.gradleProperty("semanticWorkerRoot")
    doFirst {
        if (!matchedWorker.isPresent) throw GradleException("semanticChatbotAcceptanceTest requires -PsemanticWorkerRoot=<absolute-matched-worker-checkout>")
    }
    systemProperty("cucumber.filter.tags", providers.gradleProperty("semanticTags")
        .getOrElse("@semantic_v2 and not @model_evaluation"))
    providers.gradleProperty("semanticWorkerRoot").orNull?.let {
        val workerRoot = file(it)
        systemProperty("lumie.semantic.workerRoot", workerRoot.absolutePath)
        systemProperty("lumie.semantic.workerHelper", "true")
        // Python runs out of process: make its actual source/contract inputs part of test caching.
        inputs.files(
            fileTree(workerRoot.resolve("services/chatbot/src")) { include("**/*.py") },
            fileTree(workerRoot.resolve("services/chatbot/tests/acceptance")) { include("**/*.py") },
            fileTree(workerRoot.resolve("libs/common")) { include("**/*.py") },
            workerRoot.resolve("services/chatbot/main.py"),
            workerRoot.resolve("services/chatbot/pyproject.toml"),
            workerRoot.resolve("services/chatbot/requirements.txt"),
            workerRoot.resolve("services/chatbot/uv.lock"),
            workerRoot.resolve("services/chatbot/.python-version"),
            workerRoot.resolve("uv.lock"),
        ).withPropertyName("semanticWorkerSources")
    }
    if (providers.gradleProperty("semanticRealModel").getOrElse("false").toBoolean()) {
        systemProperty("lumie.semantic.realModel", "true")
    }
    useJUnitPlatform { includeEngines("junit-platform-suite", "cucumber") }
}

tasks.named<Test>("integrationTest") {
    // Each fork owns isolated Spring contexts and Testcontainers fixtures.
    if (ciVerification) maxParallelForks = 2
    // OMR state acceptance runs in the test task's Cucumber engine.
    filter { excludeTestsMatching("com.lumie.app.exam.omracceptance.OmrRegistrationAcceptanceTest") }
    filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticChatbotAcceptanceTest") }
    if (!ciVerification) {
        filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticMaintenanceDatabaseTest") }
    }
    filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticChatbotLoadTest") }
    if (!ciVerification) {
        filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticHttpContractTest") }
    }
}

// This suite has one owning task with its matched Worker and tag policy.
tasks.named<Test>("test") {
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticChatbotAcceptanceTest") }
    filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticMaintenanceDatabaseTest") }
    filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticChatbotLoadTest") }
    filter { excludeTestsMatching("com.lumie.app.chatbot.semantic.SemanticHttpContractTest") }
}
tasks.named("check") {
    dependsOn("semanticChatbotAcceptanceTest")
    // CI runs HTTP and maintenance checks once in the shared integration JVM.
    if (ciVerification) dependsOn("integrationTest")
    else dependsOn("semanticMaintenanceIntegrationTest", "semanticHttpContractTest")
}

tasks.register<Test>("semanticChatbotLoadTest") {
    group = "verification"
    description = "Measures 200 code-only questions at concurrency 20 over real HTTP, Outbox and RabbitMQ."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    dependsOn(tasks.testClasses)
    filter { includeTestsMatching("com.lumie.app.chatbot.semantic.SemanticChatbotLoadTest") }
    val matchedWorker = providers.gradleProperty("semanticWorkerRoot")
    doFirst {
        if (!matchedWorker.isPresent) throw GradleException("semanticChatbotLoadTest requires -PsemanticWorkerRoot=<absolute-matched-worker-checkout>")
    }
    providers.gradleProperty("semanticWorkerRoot").orNull?.let {
        val workerRoot = file(it)
        systemProperty("lumie.semantic.workerRoot", workerRoot.absolutePath)
        inputs.dir(workerRoot.resolve("services/chatbot/src"))
        inputs.dir(workerRoot.resolve("services/chatbot/tests/acceptance"))
        inputs.dir(workerRoot.resolve("libs/common"))
        inputs.file(workerRoot.resolve("services/chatbot/uv.lock"))
        inputs.file(workerRoot.resolve("services/chatbot/.python-version"))
    }
    val report = providers.gradleProperty("semanticLoadReport")
        .getOrElse(layout.buildDirectory.file("reports/semantic-load/result.json").get().asFile.absolutePath)
    systemProperty("lumie.semantic.loadReport", report)
    outputs.file(report)
    outputs.upToDateWhen { false }
    useJUnitPlatform { includeEngines("junit-jupiter") }
}

tasks.register<Test>("semanticMaintenanceIntegrationTest") {
    group = "verification"
    description = "Checks assistant maintenance with real restricted tenant transactions."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    dependsOn(tasks.testClasses)
    filter { includeTestsMatching("com.lumie.app.chatbot.semantic.SemanticMaintenanceDatabaseTest") }
    useJUnitPlatform { includeEngines("junit-jupiter") }
}

tasks.register<Test>("semanticHttpContractTest") {
    group = "verification"
    description = "Checks signed assistant HTTP binding and validation against the real application."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    dependsOn(tasks.testClasses)
    filter { includeTestsMatching("com.lumie.app.chatbot.semantic.SemanticHttpContractTest") }
    useJUnitPlatform { includeEngines("junit-jupiter") }
}

// The Tilt development image runs the compiled classpath directly rather than
// keeping Gradle's bootRun process alive in the constrained development Pod.
// This keeps DevTools on the runtime classpath while avoiding a second JVM.
tasks.register("writeDevRuntimeClasspath") {
    val runtimeClasspath = sourceSets.main.get().runtimeClasspath
    val outputFile = layout.buildDirectory.file("dev-runtime-classpath")

    outputs.file(outputFile)
    doLast {
        outputFile.get().asFile.writeText(runtimeClasspath.asPath)
    }
}

// Forward -DupdateOpenApiSnapshot to the forked test JVM so OpenApiSnapshotTest can
// regenerate its golden (a plain `-D` only reaches the Gradle daemon JVM otherwise).
tasks.withType<Test>().configureEach {
    systemProperty("updateOpenApiSnapshot",
        providers.systemProperty("updateOpenApiSnapshot").getOrElse("false"))
}

// Capture the live OpenAPI spec into the FE codegen source of truth
// (lumie-frontend/openapi.json), replacing the manual `kubectl exec … wget`
// incantation. Dev runs on the cluster (Tilt), so the spec is pulled from the
// running backend pod rather than a local bootRun (the monolith needs Postgres/
// Redis/RabbitMQ to start). Override the cluster coordinates with project props:
//   ./gradlew snapshotOpenApi -PkubeContext=… -PkubeNamespace=… -PkubeDeploy=…
// After capture, regenerate the client: (cd ../lumie-frontend && npx orval).
tasks.register<Exec>("snapshotOpenApi") {
    group = "documentation"
    description = "Capture /v3/api-docs from the running dev backend pod into lumie-frontend/openapi.json"

    val kubeContext = (project.findProperty("kubeContext") as String?) ?: "lumie-infra.com-lumie-infra.com"
    val kubeNamespace = (project.findProperty("kubeNamespace") as String?) ?: "lumie-dev"
    val kubeDeploy = (project.findProperty("kubeDeploy") as String?) ?: "deploy/lumie-backend"
    val outputFile = rootProject.layout.projectDirectory.file("../lumie-frontend/openapi.json").asFile

    commandLine(
        "kubectl", "--context", kubeContext, "-n", kubeNamespace, "exec", kubeDeploy, "--",
        "sh", "-c", "wget -qO- http://localhost:8080/v3/api-docs",
    )
    doFirst {
        outputFile.parentFile.mkdirs()
        standardOutput = outputFile.outputStream()
    }
    doLast { logger.lifecycle("OpenAPI spec written to ${outputFile.path}") }
}

// Test-owned cleanup metrics use a stable public property rather than Gradle worker internals.
tasks.withType<Test>().configureEach {
    val cleanupReport = layout.buildDirectory.file("reports/context-cleanup/$name.jsonl")
    systemProperty("lumie.test.contextCleanupReport", cleanupReport.get().asFile.absolutePath)
    outputs.file(cleanupReport)
    doFirst { Files.deleteIfExists(cleanupReport.get().asFile.toPath()) }
}
