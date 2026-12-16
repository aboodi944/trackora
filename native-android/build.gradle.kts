// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.google.services) apply false
}

// The streamed com.example preview must not consume the standalone app's OAuth registration.
project(":app") {
  if (providers.gradleProperty("trackoraStandalone").orNull != "true") {
    afterEvaluate {
      val previewOutput = layout.buildDirectory.dir("generated/res/trackora-preview/debug")
      tasks.withType<com.google.gms.googleservices.GoogleServicesTask>().configureEach {
        if (name == "processDebugGoogleServices") {
          outputDirectory.set(previewOutput)
          enabled = false
        }
      }
    }
  }
}

// Independent JVM checks for the standalone UI. Reuse the app's debug test classpath
// (including the merged Android resources) without changing testDebugUnitTest's filters.
project(":app") {
  if (providers.gradleProperty("trackoraStandalone").orNull == "true") {
    val verifyOfflineUi = tasks.register<Test>("verifyOfflineUi") {
      group = "verification"
      description = "Exercise the Compose inventory and sync states with in-memory Room and fake auth."
      val debugTests = tasks.named<Test>("testDebugUnitTest").get()
      // API 36 Robolectric runs on JDK 21. Keep Gradle and the compiler on the CI default.
      providers.environmentVariable("JAVA_HOME_21_X64").orNull?.let { jdk ->
        executable = file("$jdk/bin/java").absolutePath
      }
      testClassesDirs = debugTests.testClassesDirs
      classpath = debugTests.classpath
      systemProperty("robolectric.dependency.repo.url",
        "https://maven-central.storage-download.googleapis.com/maven2")
      filter {
        includeTestsMatching("com.example.TrackoraUiRobolectricTest")
        includeTestsMatching("com.example.FreshWorkspaceUiTest")
        includeTestsMatching("com.example.RequestCancellationTest")
        includeTestsMatching("com.example.ScanToFindRobolectricTest")
        isFailOnNoMatchingTests = true
      }
      testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
      }
    }
    // The existing CI release check installs the complete SDK and runs lint without signing.
    if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
      tasks.matching { it.name == "lintRelease" }.configureEach { dependsOn(verifyOfflineUi) }
    }
  }
}
