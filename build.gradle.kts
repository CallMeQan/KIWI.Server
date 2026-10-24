plugins {
    id("java")
    id("application")
}

group = "com.callmeqan"
version = "1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

application {
    mainClass = "com.callmeqan.KiwiServer"
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // Google libraries
    implementation("com.google.code.gson:gson:2.14.0")

    // Jetty libraries
    implementation("org.eclipse.jetty:jetty-server:12.0.40")
    implementation("org.eclipse.jetty.websocket:jetty-websocket-jetty-server:12.0.40")

    // Logging libraries
    runtimeOnly("org.slf4j:slf4j-jdk14:2.0.17")
}

tasks.test {
    useJUnitPlatform()
}