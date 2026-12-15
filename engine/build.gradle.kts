plugins { kotlin("jvm") }

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "skipped", "failed") }
}

tasks.register("compilerVersion") {
    doLast {
        configurations.getByName("kotlinCompilerClasspath").resolvedConfiguration.resolvedArtifacts
            .filter { it.name == "kotlin-compiler-embeddable" }
            .forEach { println("Compilador Kotlin engine: ${it.moduleVersion.id}") }
    }
}
