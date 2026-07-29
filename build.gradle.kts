plugins {
    java
    application
}

group = "com.mewcode"
version = "0.5.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.22.0"))
    implementation(platform("tools.jackson:jackson-bom:3.2.0"))
    implementation("org.jline:jline:3.26.3")
    implementation("org.yaml:snakeyaml:2.2")
    implementation("com.fasterxml.jackson.core:jackson-databind")
    // MCP 2.0.0 currently requests Jackson 3.0.x. Keep its entire Jackson 3 graph
    // on the reviewed baseline instead of allowing an older transitive constraint.
    implementation("tools.jackson.core:jackson-databind")
    implementation("io.modelcontextprotocol.sdk:mcp:2.0.0")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.18")

    testImplementation(platform("org.junit:junit-bom:5.10.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
}

dependencyLocking {
    lockAllConfigurations()
}

application {
    mainClass = "com.mewcode.MewCode"
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-Xlint:deprecation")
}

tasks.register<Jar>("shadowJar") {
    archiveBaseName = "mewcode"
    archiveVersion = ""
    archiveClassifier = ""
    archiveFileName = providers.gradleProperty("jarName").orElse("mewcode.jar")
    dependsOn(tasks.classes)
    manifest { attributes["Main-Class"] = application.mainClass }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    from({
        configurations.runtimeClasspath.get().map { dependency ->
            if (dependency.isDirectory) dependency else zipTree(dependency)
        }
    })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}
