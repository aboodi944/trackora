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
