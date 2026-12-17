plugins {
    id("com.android.application") version "8.9.1"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

val launcherVersion = providers.fileContents(rootProject.layout.projectDirectory.file("VERSION"))
    .asText.get().trimEnd('\n')
val versionParts = launcherVersion.split(".")
require(Regex("""(0|[1-9][0-9]{0,2})(\.(0|[1-9][0-9]{0,2})){2}""").matches(launcherVersion)) {
    "VERSION must use MAJOR.MINOR.PATCH with parts from 0 to 999"
}
val launcherVersionCode = versionParts.fold(0) { code, part -> code * 1_000 + part.toInt() }
require(launcherVersionCode > 0) { "VERSION must be greater than 0.0.0" }

android {
    namespace = "com.pixelkarma.pklauncher"
    compileSdk = 35
    defaultConfig {
        minSdk = 29
        targetSdk = 35
        versionCode = launcherVersionCode
        versionName = launcherVersion
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/catalog"))
android.sourceSets["main"].res.srcDir(layout.buildDirectory.dir("generated/artwork"))

val bundleCatalog by tasks.registering(Sync::class) {
    from(rootProject.file("catalog.json"))
    from(rootProject.file("catalog-icons")) { into("catalog-icons") }
    into(layout.buildDirectory.dir("generated/catalog"))
}
val bundleArtwork by tasks.registering(Sync::class) {
    from(rootProject.file("artwork/appicon.png")) {
        into("mipmap-nodpi")
        rename { "pklauncher_artwork.png" }
    }
    into(layout.buildDirectory.dir("generated/artwork"))
}
tasks.named("preBuild") { dependsOn(bundleCatalog, bundleArtwork) }

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.foundation:foundation:1.8.2")
    implementation("androidx.compose.ui:ui:1.8.2")
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
}
