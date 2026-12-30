plugins { id("com.android.application"); kotlin("android") }

android {
    namespace = "com.owlfile.app"
    compileSdk = 36
    defaultConfig { applicationId = "com.owlfile.app"; minSdk = 26; targetSdk = 36; versionCode = 2; versionName = "2.0" }
    buildTypes { release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "rules.pro") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    sourceSets["main"].kotlin.srcDir("src/main/kotlin")
    lint { abortOnError = true; checkReleaseBuilds = false; textReport = true; disable += setOf("SetTextI18n", "MissingClass", "GradleDependency", "AndroidGradlePluginVersion", "OldTargetApi", "RtlHardcoded", "NewerVersionAvailable", "ClickableViewAccessibility", "ViewConstructor", "MissingTranslation", "WrongConstant", "WrongThread", "GestureBackNavigation", "MissingSuperCall") }
    packaging { resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/versions/9/OSGI-INF/**", "META-INF/DEPENDENCIES", "META-INF/maven/**", "META-INF/proguard/**", "DebugProbesKt.bin", "OSGI-INF/**", "org/bouncycastle/pqc/**", "org/bouncycastle/x509/**") }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
dependencies { implementation(project(":core")) }
