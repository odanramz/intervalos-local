plugins {
    kotlin("jvm")
    `java-library`
}
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":engine"))
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("androidx.datastore:datastore-core:1.3.0")
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "skipped", "failed") }
    systemProperty("boxing.project", rootProject.projectDir.absolutePath)
}
