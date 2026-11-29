plugins {
    `java-library`
    `maven-publish`
}

group = "dev.vintem"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
    withSourcesJar()
    withJavadocJar()
}

repositories {
    mavenCentral()
}

dependencies {
    api(platform("com.fasterxml.jackson:jackson-bom:2.21.4"))
    api("com.fasterxml.jackson.core:jackson-databind")
    api("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")

    testImplementation(platform("org.junit:junit-bom:5.14.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    // Tests read ../openapi and ../fixtures relative to this project directory.
    workingDir = projectDir
    systemProperty("vintem.repoRoot", rootDir.parentFile.absolutePath)
    // The end-to-end suite needs a running vintem; it gets its own task.
    exclude("**/E2eTest*")
}

tasks.javadoc {
    (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:none", true)
}

publishing {
    publications {
        create<MavenPublication>("vintem-sdk") {
            artifactId = "vintem-sdk"
            from(components["java"])
        }
    }
    // Only publishToMavenLocal is meant to be used; no remote repository is configured.
}

/** The end-to-end suite: needs VINTEM_E2E_BASE_URL pointing at a running vintem (see scripts/e2e.sh). */
val e2eTest by tasks.registering(Test::class) {
    description = "Runs E2eTest against a running vintem."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    include("**/E2eTest*")
    outputs.upToDateWhen { false }
}
