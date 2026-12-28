plugins { kotlin("jvm") }

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }

dependencies {
    // Android ships org.json itself, so the app must not bundle a second copy.
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    implementation("net.lingala.zip4j:zip4j:2.12.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.12")
    implementation("com.github.junrar:junrar:8.1.2")
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation("com.github.mwiede:jsch:2.28.10")
    implementation("org.bouncycastle:bcprov-jdk18on:1.82")
    implementation("commons-net:commons-net:3.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.slf4j:slf4j-nop:2.0.17")
    // -Pjunit=<jars> uses JUnit from this machine instead of downloading it.
    val own = providers.gradleProperty("junit").orNull
    if (own == null) testImplementation(kotlin("test-junit")) else { testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.2.21") { exclude(group = "junit") }; testImplementation(files(own.split(","))) }
}

tasks.test {
    maxParallelForks = 4
    maxHeapSize = "1g"; environment("LC_ALL", "C.UTF-8"); outputs.upToDateWhen { false }
    testLogging { events("failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
