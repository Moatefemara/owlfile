// The app's own screens on the JVM, with Android's framework and drawing code, for machines without an emulator.
plugins { kotlin("jvm") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }; sourceSets["main"].kotlin.srcDir("../app/src/main/kotlin") }
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11; sourceSets["main"].java.srcDir("build/r") }
val dir = providers.gradleProperty("frame").get()
val frame = files(fileTree(dir) { include("android-all-16*.jar") })
dependencies {
    compileOnly(frame)
    implementation(project(":core"))
    testCompileOnly(frame); testRuntimeOnly(frame)
    val junit = providers.gradleProperty("junit")
    if (junit.isPresent) testImplementation(files(junit.get().split(","))) else testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17") { exclude(group = "androidx.test"); exclude(group = "androidx.test.espresso"); exclude(module = "nativeruntime-dist-compat"); exclude(group = "junit") }
    testRuntimeOnly(files(fileTree(dir) { include("nativeruntime*.jar") }))
}
// Robolectric looks here for the app's packed resources.
val told = tasks.register("told") { val f = layout.buildDirectory.file("told/com/android/tools/test_config.properties"); outputs.file(f); doLast { f.get().asFile.apply { parentFile.mkdirs(); writeText("android_custom_package=com.owlfile.app\nandroid_merged_manifest=$rootDir/build/chk/m.xml\nandroid_resource_apk=$rootDir/build/chk/base.apk\nandroid_merged_assets=\n") } } }
sourceSets["test"].runtimeOnlyClasspath()
fun SourceSet.runtimeOnlyClasspath() { runtimeClasspath += files(layout.buildDirectory.dir("told")).builtBy(told) }
tasks.test {
    environment("LC_ALL", "C.UTF-8")
    maxHeapSize = "3g"; testLogging { showStandardStreams = true }; outputs.upToDateWhen { false }; maxParallelForks = 3
    systemProperty("robolectric.offline", "true"); systemProperty("robolectric.usePreinstrumentedJars", "false"); systemProperty("robolectric.dependency.dir", dir); systemProperty("robolectric.graphicsMode", "NATIVE"); systemProperty("robolectric.conscryptMode", "OFF"); systemProperty("robolectric.sqliteMode", "LEGACY"); systemProperty("out", "$rootDir/build/robo")
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED", "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.util=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED", "--add-opens=java.base/java.net=ALL-UNNAMED", "--add-opens=java.base/java.nio=ALL-UNNAMED", "--add-opens=java.base/java.text=ALL-UNNAMED", "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED")
}
