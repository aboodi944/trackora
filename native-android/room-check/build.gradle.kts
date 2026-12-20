plugins {
    id("com.android.library") version "8.9.2"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("com.google.devtools.ksp") version "2.1.20-1.0.32"
}

android {
    namespace = "com.trackora.roomcheck"
    compileSdk = 35
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig { minSdk = 24 }
    // Drive backup needs Work and Play Services Auth, which this harness does not carry.
    sourceSets.getByName("main").java.srcDir(layout.buildDirectory.dir("generated/dataCheck"))
    testOptions.unitTests.isIncludeAndroidResources = true
    testOptions.unitTests.all {
        // Use the same Maven Central mirror as the Android Studio project.
        it.systemProperty("robolectric.dependency.repo.url",
            "https://maven-central.storage-download.googleapis.com/maven2")
        it.testLogging {
            events("passed", "failed", "skipped")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}

dependencies {
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    implementation("com.android.billingclient:billing-ktx:8.0.0")
    ksp("androidx.room:room-compiler:2.7.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}

// Copy the app data package without the Drive backup files, which need WorkManager, Play Services and BuildConfig.
val dataCheckSources = tasks.register<Sync>("dataCheckSources") {
    into(layout.buildDirectory.dir("generated/dataCheck/com/example/data"))
    from("../app/src/main/java/com/example/data") { exclude("DriveBackup.kt", "DriveBackupWork.kt") }
}
tasks.matching { it.name.contains("Kotlin") || it.name.startsWith("ksp") || it.name.contains("compile") }.configureEach { dependsOn(dataCheckSources) }

// Compile the real cloud adapters and account lifecycle only in the JVM test variant.
// No Firebase app, live identifiers or signing material are used.
val syncCheckSources = tasks.register<Sync>("syncCheckSources") {
    into(layout.buildDirectory.dir("generated/syncCheck"))
    from("../app/src/main/kotlin")
    from("../app/src/main/java") { include("com/example/ui/AssetViewModel.kt", "com/example/ui/PlayBilling.kt") }
    from("../app/src/test/java") { include("com/example/data/LegacyFirestoreSourceTest.kt") }
    // Exercise the app's restore and identity guard tests on this harness's SDK.
    from("../app/src/test/java") {
        include("com/example/AuthWorkspaceRobolectricTest.kt", "com/example/data/WorkspaceMigrationTest.kt",
            "com/example/data/LegacyAssetReaderTest.kt", "com/example/data/Build43GuestBridgeTest.kt")
        filteringCharset = "UTF-8"
        filter { line: String -> line.replace("@Config(sdk = [36])", "@Config(sdk = [35])") }
    }
}
android.sourceSets.getByName("test").java.srcDir(layout.buildDirectory.dir("generated/syncCheck"))
tasks.matching { it.name.contains("DebugUnitTest") }.configureEach { dependsOn(syncCheckSources) }
dependencies {
    testImplementation("com.google.firebase:firebase-firestore:25.1.4")
    testImplementation("com.google.firebase:firebase-auth:23.2.0")
    testImplementation("androidx.credentials:credentials:1.5.0")
    testImplementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    testImplementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
}
