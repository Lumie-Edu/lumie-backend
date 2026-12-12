import com.github.jk1.license.filter.LicenseBundleNormalizer
import com.github.jk1.license.render.InventoryHtmlReportRenderer
import com.github.jk1.license.render.JsonReportRenderer
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    java
    jacoco
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.spring.dependency.mgmt) apply false
    alias(libs.plugins.dependency.license.report)
    alias(libs.plugins.spotless) apply false
    alias(libs.plugins.errorprone) apply false
}

// Version-catalog accessors are only available in the root script's own
// scope (and the plugins {} block) — NOT inside allprojects/subprojects
// closures, where `libs` resolves to a per-subproject extension lookup that
// doesn't exist. Capture the values here, reference them below.
val javaLanguageVersion = libs.versions.java.get()
val springBootBomVersion = libs.versions.spring.boot.get()
val flywayVersion = libs.versions.flyway.get()
val errorproneCoreDep = libs.errorprone.core
val lombokDep = libs.lombok
val springdocDep = libs.springdoc.openapi.webmvc

allprojects {
    group = "com.lumie"
    version = "0.1.0"

    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java")
    apply(plugin = "jacoco")
    apply(plugin = "net.ltgt.errorprone")
    apply(plugin = "io.spring.dependency-management")

    // :modules and :libs are implicit aggregate projects created by Gradle
    // for nested project paths. Do not let Spotless rooted at those directories
    // traverse child build outputs (including concurrently generated JaCoCo
    // reports); configure formatting only on actual leaf projects.
    if (childProjects.isEmpty()) {
        apply(plugin = "com.diffplug.spotless")
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(javaLanguageVersion.toInt()))
        }
    }

    // Spring Boot BOM available to every subproject. Modules with extra BOMs
    // (Spring AI, Spring Modulith) layer them additively in their own
    // dependencyManagement {} blocks.
    configure<io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension> {
        imports {
            mavenBom("org.springframework.boot:spring-boot-dependencies:$springBootBomVersion")
        }
        dependencies {
            dependency("org.flywaydb:flyway-core:$flywayVersion")
            dependency("org.flywaydb:flyway-database-postgresql:$flywayVersion")
        }
    }

    dependencies {
        "errorprone"(errorproneCoreDep)

        // Lombok: universal across every subproject (incl. libs/internal-api,
        // which gets compile-only annotations cost-free).
        "compileOnly"(lombokDep)
        "annotationProcessor"(lombokDep)
        "testCompileOnly"(lombokDep)
        "testAnnotationProcessor"(lombokDep)

        // springdoc (swagger annotations) compile-only & universal: response DTOs
        // across modules carry @Schema(nullable = …) so the generated FE client
        // types nullable fields correctly. Runtime springdoc lives on :app only.
        "compileOnly"(springdocDep)

        // Spring Boot test starter: universal (JUnit5 + AssertJ + Mockito).
        "testImplementation"("org.springframework.boot:spring-boot-starter-test")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-parameters"))
        options.errorprone {
            // Ramping mode: all checks report as WARN until the baseline 36
            // violations are cleaned. Flip to errors per-rule afterward.
            isEnabled.set(true)
            allErrorsAsWarnings.set(true)
            disable(
                "UnusedVariable",        // covered by IDE
                "MissingSummary",        // Javadoc style noise
                "EmptyCatch",            // intentional in many places
                "InlineMeSuggester",     // library-author concern
            )
        }
    }

    // Integration tests (TestContainers + Spring `@SpringBootTest`) are
    // tagged `@Tag("integration")`. Default `test` skips them so dev builds
    // stay fast; CI or explicit `./gradlew integrationTest` runs the full
    // suite. Opt into a single combined run via `-Pintegration`.
    val runIntegration = project.hasProperty("integration")
    val ciVerification = providers.gradleProperty("ciVerification").isPresent
    // Match the existing CI integration scope; ordinary check keeps all unit suites.
    val ciIntegrationModule = path in setOf(
        ":modules:ai", ":modules:assignment", ":modules:auth", ":modules:class",
        ":modules:content", ":modules:exam", ":modules:file", ":modules:staff",
        ":modules:student", ":modules:tenant",
    )

    tasks.withType<Test>().configureEach {
        jvmArgs("-Xshare:off")
        useJUnitPlatform {
            if (!runIntegration && name == "test") {
                excludeTags("integration")
            }
        }
    }

    val testSourceSet = extensions.getByType<SourceSetContainer>().getByName("test")
    tasks.register<Test>("integrationTest") {
        description = "Runs @Tag(\"integration\") tests (TestContainers + Spring boot slice)."
        group = "verification"
        testClassesDirs = testSourceSet.output.classesDirs
        classpath = testSourceSet.runtimeClasspath
        filter {
            // Some modules have no integration-tagged tests.
            isFailOnNoMatchingTests = false
            excludeTestsMatching("com.lumie.app.security.bdd.StaffApiBddTest")
            excludeTestsMatching("com.lumie.app.security.bdd.StaffApiAtddTest")
        }
        dependsOn(tasks.named("testClasses"))
        useJUnitPlatform { includeTags("integration") }
        shouldRunAfter("test")
    }

    if (childProjects.isEmpty()) {
        // Spotless: hygiene-only (no full Google-Java-Format reflow yet).
        // Strips unused imports, normalizes whitespace + line endings, removes tabs.
        // Ramp to googleJavaFormat() when ready for the larger diff.
        configure<com.diffplug.gradle.spotless.SpotlessExtension> {
            java {
                // Root the target and exclusions in owned sources, never volatile compiler output.
                target(fileTree("src") {
                    include("**/*.java")
                    exclude("**/generated/**")
                })
                removeUnusedImports()
                trimTrailingWhitespace()
                endWithNewline()
                indentWithSpaces(4)
            }
            kotlinGradle {
                target("*.gradle.kts")
                trimTrailingWhitespace()
                endWithNewline()
            }
        }

        tasks.named("check") {
            dependsOn("spotlessCheck")
        }
    }

    // JaCoCo: coverage report generated after every test run. The 30%
    // verification rule is defined but intentionally NOT wired into `check`
    // yet — same ramp philosophy as errorprone (allErrorsAsWarnings) and
    // spotless (hygiene-only): introduce the tooling without breaking builds
    // while module coverage climbs from ~0%. Run explicitly via
    // `./gradlew jacocoTestCoverageVerification`; promote it onto `check`
    // alongside the CI informational-gate flip once baseline modules clear 30%.
    tasks.named<JacocoReport>("jacocoTestReport") {
        dependsOn(tasks.named<Test>("test"))
        if (ciVerification && ciIntegrationModule) {
            dependsOn(tasks.named("integrationTest"))
            executionData(layout.buildDirectory.file("jacoco/integrationTest.exec"))
        }
        if (ciVerification && path == ":app:jacocoTestReport") {
            dependsOn("semanticMaintenanceIntegrationTest")
            executionData(layout.buildDirectory.file("jacoco/semanticMaintenanceIntegrationTest.exec"))
        }
        reports {
            xml.required.set(true)
            html.required.set(!ciVerification)
        }
    }

    tasks.named<Test>("test") {
        if (!ciVerification) finalizedBy(tasks.named("jacocoTestReport"))
    }

    tasks.named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
        if (ciVerification) {
            dependsOn(tasks.named("jacocoTestReport"))
            if (ciIntegrationModule) executionData(layout.buildDirectory.file("jacoco/integrationTest.exec"))
            if (project.path == ":app") executionData(layout.buildDirectory.file("jacoco/semanticMaintenanceIntegrationTest.exec"))
        }
        violationRules {
            rule {
                limit {
                    minimum = "0.30".toBigDecimal()
                }
            }
        }
    }
}

// Testcontainers stack: only modules that hit Postgres in integration tests.
// libs/internal-api (pure interfaces) and libs/messaging (AMQP wiring) skip.
configure(subprojects.filter {
    it.path.startsWith(":modules:") || it.path == ":libs:common"
}) {
    dependencies {
        "testImplementation"("org.springframework.boot:spring-boot-testcontainers")
        "testImplementation"("org.testcontainers:junit-jupiter")
        "testImplementation"("org.testcontainers:postgresql")
    }
}

// License compliance — fail build on disallowed licenses (AGPL, GPL, etc.).
// Allowed list lives in config/allowed-licenses.json.
licenseReport {
    outputDir = "$projectDir/build/reports/dependency-license"
    renderers = arrayOf(
        InventoryHtmlReportRenderer("report.html"),
        JsonReportRenderer("licenses.json", false),
    )
    filters = arrayOf(LicenseBundleNormalizer())
    allowedLicensesFile = file("$projectDir/config/allowed-licenses.json")
    excludeBoms = true
    projects = subprojects.toTypedArray()
}

tasks.named("check") {
    dependsOn("checkLicense")
}

tasks.register<Exec>("lumieLint") {
    description = "Runs Lumie backend repository lint sweeps."
    group = "verification"
    commandLine("bash", "scripts/lumie-lint/sweep.sh", "backend", "--paths", "*")
}

tasks.named("check") {
    dependsOn("lumieLint")
}

tasks.register("verifyModuleProjectDependencies") {
    description = "Reject direct production dependencies between backend modules."
    group = "verification"
    val scopes = listOf("api", "implementation", "compileOnly", "runtimeOnly")
    val violations = subprojects
        .filter { it.path.startsWith(":modules:") }
        .flatMap { module ->
            scopes.flatMap { scope ->
                module.configurations.findByName(scope)
                    ?.dependencies
                    ?.withType(org.gradle.api.artifacts.ProjectDependency::class.java)
                    ?.mapNotNull { dependency ->
                        val target = dependency.path
                        if (target.startsWith(":modules:") && target != module.path) {
                            "${module.path} ${scope} -> ${target}"
                        } else {
                            null
                        }
                    }
                    .orEmpty()
            }
        }
        .sorted()
    inputs.property("violations", violations)
    doLast {
        val recordedViolations = inputs.properties["violations"] as List<*>
        if (recordedViolations.isNotEmpty()) {
            throw GradleException(
                "Backend modules must depend on libs/internal-api rather than other modules:\n"
                    + recordedViolations.joinToString("\n")
            )
        }
    }
}

tasks.named("check") {
    dependsOn("verifyModuleProjectDependencies")
}

// Tilt syncs source into the running development Pod. Rebuild every project
// JAR after an incremental compile because the direct development classpath
// contains the module artifacts rather than Gradle's bootRun class directories.
tasks.register("devClasses") {
    dependsOn(subprojects.map { it.tasks.named("classes") })
    dependsOn(subprojects.map { it.tasks.named("jar") })
}

// jk1.license plugin's tasks aren't config-cache compatible (they retain
// Project references). Mark them explicitly so the rest of the build can
// still benefit from the config cache. Until upstream adds support, these
// three tasks always re-execute from scratch.
listOf("checkLicensePreparation", "checkLicense", "generateLicenseReport").forEach { taskName ->
    tasks.named(taskName) {
        notCompatibleWithConfigurationCache(
            "jk1.license plugin retains Project references (upstream issue)."
        )
    }
}

// Combine current owning API/maintenance execution with the affected domain unit suites.
tasks.register<JacocoReport>("semanticChatbotCoverageReport") {
    group = "verification"
    description = "Reports assistant coverage across real API and affected domain unit tests."
    val owners = listOf(":app", ":modules:ai", ":modules:auth", ":modules:student",
        ":modules:class", ":modules:exam", ":modules:assignment", ":libs:internal-api")
    // Include the real app unit/contract producer tests as well as domain suites.
    val unitOwners = owners
    dependsOn(unitOwners.map { "$it:test" })
    dependsOn(":app:semanticChatbotAcceptanceTest", ":app:semanticMaintenanceIntegrationTest", ":app:semanticHttpContractTest")
    val mainSources = owners.map { project(it).extensions.getByType<SourceSetContainer>().named("main") }
    classDirectories.from(mainSources.map { it.get().output.classesDirs })
    sourceDirectories.from(mainSources.map { it.get().allJava.srcDirs })
    executionData.from(unitOwners.map { project(it).layout.buildDirectory.file("jacoco/test.exec") })
    executionData.from(project(":app").layout.buildDirectory.file("jacoco/semanticChatbotAcceptanceTest.exec"),
        project(":app").layout.buildDirectory.file("jacoco/semanticMaintenanceIntegrationTest.exec"),
        project(":app").layout.buildDirectory.file("jacoco/semanticHttpContractTest.exec"))
    reports {
        xml.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco/semantic-chatbot/coverage.xml"))
        html.required.set(true)
        html.outputLocation.set(layout.buildDirectory.dir("reports/jacoco/semantic-chatbot/html"))
    }
}

// Ordering constraints do not propagate failures like dependsOn: --continue can
// still execute later, independent suites after an earlier phase fails.
if (providers.gradleProperty("ciVerification").isPresent) {
    val staticChecks = allprojects.map { owner ->
        owner.tasks.matching { it.name in setOf("spotlessCheck", "lumieLint", "verifyModuleProjectDependencies") }
    }
    val compilationTasks = allprojects.map { owner -> owner.tasks.withType<JavaCompile>() }
    val unitTests = allprojects.map { owner -> owner.tasks.withType<Test>().matching { it.name == "test" } }
    val integrationTests = allprojects.map { owner ->
        owner.tasks.withType<Test>().matching {
            it.name in setOf("integrationTest", "semanticMaintenanceIntegrationTest", "semanticHttpContractTest")
        }
    }
    val workerTests = allprojects.map { owner ->
        owner.tasks.withType<Test>().matching { it.name == "semanticChatbotAcceptanceTest" }
    }
    allprojects {
        tasks.withType<JavaCompile>().configureEach { mustRunAfter(staticChecks) }
        tasks.withType<Test>().configureEach {
            mustRunAfter(staticChecks)
            mustRunAfter(compilationTasks)
            when (name) {
                "integrationTest", "semanticMaintenanceIntegrationTest", "semanticHttpContractTest" -> mustRunAfter(unitTests)
                "semanticChatbotAcceptanceTest" -> {
                    mustRunAfter(unitTests)
                    mustRunAfter(integrationTests)
                }
            }
        }
        tasks.withType<JacocoReport>().configureEach { mustRunAfter(workerTests) }
        tasks.withType<JacocoCoverageVerification>().configureEach { mustRunAfter(workerTests) }
    }
    listOf("checkLicensePreparation", "generateLicenseReport", "checkLicense").forEach { licenseTask ->
        tasks.named(licenseTask) { mustRunAfter(staticChecks) }
    }
}
