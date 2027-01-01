import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.security.KeyStore
import java.security.MessageDigest
import java.io.File
import java.io.FileInputStream
import groovy.json.JsonSlurper

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.google.services)
}

// Keep the live backend out of source control. Only the original pair is accepted.
val legacyProject = providers.gradleProperty("trackoraLegacyProject").orNull
val legacyDatabase = providers.gradleProperty("trackoraLegacyDatabase").orNull
val hasBackend = legacyProject != null && legacyDatabase != null
require((legacyProject == null) == (legacyDatabase == null)) { "Supply both legacy identifiers together" }
if (hasBackend) {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("$legacyProject/$legacyDatabase".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    require(digest == "3fdc1d10668cdad901a8462d67b46d05cdd03f2946c015fb08db4e9bca9dd8ec") { "Unexpected legacy backend" }
}
val expectedProject = legacyProject ?: "offline-fixture-project"
val expectedDatabase = legacyDatabase ?: "offline-fixture-db"

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    // Studio streaming emulator applicationId is preserved here so preview installs cleanly.
    // Eventual standalone production ID: com.trackora.itassets
    // Eventual isolated debug ID (outside Studio): com.trackora.itassets.debug (via applicationIdSuffix = ".debug")
    val isStandalone = project.hasProperty("trackoraStandalone") && project.property("trackoraStandalone").toString() == "true"
    applicationId = if (isStandalone) "com.trackora.itassets" else "com.example"
    minSdk = 24
    targetSdk = 36
    versionCode = if (isStandalone) 65 else 1
    versionName = "2.0.0-alpha22"

    buildConfigField("String", "TARGET_PRODUCTION_APP_ID", "\"com.trackora.itassets\"")
    buildConfigField("String", "TARGET_DEBUG_APP_ID", "\"com.trackora.itassets.debug\"")

    buildConfigField("String", "LEGACY_PROJECT", "\"$expectedProject\"")
    buildConfigField("String", "LEGACY_DATABASE", "\"$expectedDatabase\"")
    buildConfigField("boolean", "LEGACY_CONFIGURED", hasBackend.toString())

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      val isStandalone = project.hasProperty("trackoraStandalone") && project.property("trackoraStandalone").toString() == "true"
      if (isStandalone) {
        applicationIdSuffix = ".debug"
      }
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      if (rootProject.file("debug.keystore").isFile) {
        signingConfig = signingConfigs.getByName("debugConfig")
      }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        // The resource-backed Robolectric suite exceeded the default test JVM heap.
        // Bound only the test worker, not the Android app or release compilation.
        it.maxHeapSize = "1g"
        it.systemProperty(
          "robolectric.dependency.repo.url",
          "https://maven-central.storage-download.googleapis.com/maven2"
        )
      }
    }
  }
  // The in-app picker must work offline, independent of the device's installed language splits.
  bundle {
    language {
      enableSplit = false
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

tasks.register("verifyTrackoraDebugFirebase") {
    notCompatibleWithConfigurationCache("Keystore inspection and structural JSON validation")
    val isStandalone = project.hasProperty("trackoraStandalone") && project.property("trackoraStandalone").toString() == "true"
    val jsonAbsPath = rootProject.file("app/src/debug/google-services.json").absolutePath
    val keystoreAbsPath = rootProject.file("debug.keystore").absolutePath

    doLast {
        check(isStandalone) { "Run with -PtrackoraStandalone=true" }
        check(hasBackend) { "Supply the registered legacy backend identifiers" }

        val storeFile = File(keystoreAbsPath)
        if (!storeFile.exists()) {
            throw GradleException("Debug keystore not found at $keystoreAbsPath")
        }
        val storePass = "android"
        val keyAlias = "androiddebugkey"

        val ks = KeyStore.getInstance("PKCS12")
        FileInputStream(storeFile).use { stream ->
            ks.load(stream, storePass.toCharArray())
        }
        val cert = ks.getCertificate(keyAlias) ?: throw GradleException("Debug keystore alias $keyAlias not found")
        val encoded = cert.encoded
        val digest = MessageDigest.getInstance("SHA-1").digest(encoded)
        val actualSha1 = digest.joinToString("") { "%02X".format(it) }.uppercase()

        val validateJsonText = { jsonText: String, expectedSha1: String ->
            val parsed = JsonSlurper().parseText(jsonText) as? Map<*, *>
                ?: throw GradleException("Invalid JSON root")

            val projectInfo = parsed["project_info"] as? Map<*, *>
                ?: throw GradleException("Missing project_info")
            if (projectInfo["project_id"] != expectedProject) {
                throw GradleException("Project ID mismatch")
            }

            val clients = parsed["client"] as? List<*>
                ?: throw GradleException("Missing client list")

            var matchingClientCount = 0
            var validClientFound = false

            for (client in clients) {
                val clientMap = client as? Map<*, *> ?: continue
                val clientInfo = clientMap["client_info"] as? Map<*, *> ?: continue
                val androidClientInfo = clientInfo["android_client_info"] as? Map<*, *> ?: continue
                val pkgName = androidClientInfo["package_name"] as? String

                if (pkgName == "com.trackora.itassets.debug") {
                    matchingClientCount++
                    val oauthClients = clientMap["oauth_client"] as? List<*>
                        ?: throw GradleException("Missing oauth_client list for matching client")

                    var hasWebClient = false
                    var hasMatchingAndroidOauth = false

                    for (oauth in oauthClients) {
                        val oauthMap = oauth as? Map<*, *> ?: continue
                        val clientType = oauthMap["client_type"]?.toString()?.toIntOrNull()
                        val clientId = oauthMap["client_id"]?.toString() ?: oauthMap["oauth_client_id"]?.toString()

                        if (clientType == 3 && !clientId.isNullOrBlank()) {
                            hasWebClient = true
                        }
                        if (clientType == 1) {
                            if (clientId.isNullOrBlank()) {
                                throw GradleException("Type 1 client missing client_id")
                            }
                            val androidInfo = oauthMap["android_info"] as? Map<*, *>
                                ?: throw GradleException("Type 1 client missing android_info")
                            val rawCertHash = androidInfo["certificate_hash"] ?: androidInfo["cert_hash"]
                            val certHash = rawCertHash?.toString()?.replace(":", "")?.uppercase()
                            val oauthPkg = androidInfo["package_name"]?.toString()

                            if (oauthPkg == "com.trackora.itassets.debug" && certHash == expectedSha1) {
                                hasMatchingAndroidOauth = true
                            }
                        }
                    }

                    if (hasWebClient && hasMatchingAndroidOauth) {
                        validClientFound = true
                    }
                }
            }

            if (matchingClientCount != 1 || !validClientFound) {
                throw GradleException("Google-services.json verification failed: expected exactly one client with package com.trackora.itassets.debug containing valid web client and matching debug certificate hash.")
            }
            true
        }

        // 1. Run ephemeral in-memory fixture tests independently without any real file
        val validFixtureJson = """
            {
              "project_info": { "project_id": "$expectedProject" },
              "client": [
                {
                  "client_info": { "android_client_info": { "package_name": "com.trackora.itassets.debug" } },
                  "oauth_client": [
                    { "client_type": 3, "client_id": "web.apps.googleusercontent.com" },
                    { "client_type": 1, "client_id": "android.apps.googleusercontent.com", "android_info": { "package_name": "com.trackora.itassets.debug", "certificate_hash": "$actualSha1" } }
                  ]
                }
              ]
            }
        """.trimIndent()
        validateJsonText(validFixtureJson, actualSha1)

        val wrongPkgJson = """
            {
              "project_info": { "project_id": "$expectedProject" },
              "client": [
                {
                  "client_info": { "android_client_info": { "package_name": "com.wrong.pkg" } },
                  "oauth_client": [
                    { "client_type": 3, "client_id": "web.apps.googleusercontent.com" },
                    { "client_type": 1, "client_id": "android.apps.googleusercontent.com", "android_info": { "package_name": "com.wrong.pkg", "certificate_hash": "$actualSha1" } }
                  ]
                }
              ]
            }
        """.trimIndent()
        var caughtWrongPkg = false
        try { validateJsonText(wrongPkgJson, actualSha1) } catch (e: Exception) { caughtWrongPkg = true }
        if (!caughtWrongPkg) throw GradleException("Fixture test failed: expected wrong package to fail validation.")

        val wrongCertJson = """
            {
              "project_info": { "project_id": "$expectedProject" },
              "client": [
                {
                  "client_info": { "android_client_info": { "package_name": "com.trackora.itassets.debug" } },
                  "oauth_client": [
                    { "client_type": 3, "client_id": "web.apps.googleusercontent.com" },
                    { "client_type": 1, "client_id": "android.apps.googleusercontent.com", "android_info": { "package_name": "com.trackora.itassets.debug", "certificate_hash": "00112233445566778899AABBCCDDEEFF00112233" } }
                  ]
                }
              ]
            }
        """.trimIndent()
        var caughtWrongCert = false
        try { validateJsonText(wrongCertJson, actualSha1) } catch (e: Exception) { caughtWrongCert = true }
        if (!caughtWrongCert) throw GradleException("Fixture test failed: expected wrong cert to fail validation.")

        val webOnlyJson = """
            {
              "project_info": { "project_id": "$expectedProject" },
              "client": [
                {
                  "client_info": { "android_client_info": { "package_name": "com.trackora.itassets.debug" } },
                  "oauth_client": [
                    { "client_type": 1, "client_id": "android.apps.googleusercontent.com", "android_info": { "package_name": "com.trackora.itassets.debug", "certificate_hash": "$actualSha1" } }
                  ]
                }
              ]
            }
        """.trimIndent()
        var caughtWebOnly = false
        try { validateJsonText(webOnlyJson, actualSha1) } catch (e: Exception) { caughtWebOnly = true }
        if (!caughtWebOnly) throw GradleException("Fixture test failed: expected missing web client to fail validation.")

        val emptyOauthJson = """
            {
              "project_info": { "project_id": "$expectedProject" },
              "client": [
                {
                  "client_info": { "android_client_info": { "package_name": "com.trackora.itassets.debug" } },
                  "oauth_client": []
                }
              ]
            }
        """.trimIndent()
        var caughtEmptyOauth = false
        try { validateJsonText(emptyOauthJson, actualSha1) } catch (e: Exception) { caughtEmptyOauth = true }
        if (!caughtEmptyOauth) throw GradleException("Fixture test failed: expected empty oauth to fail validation.")

        // 2. Ensure actual standalone check fails on absent file
        val jsonFile = File(jsonAbsPath)
        if (!jsonFile.exists()) {
            throw GradleException("Verification failed: app/src/debug/google-services.json is missing.")
        }
        validateJsonText(jsonFile.readText(), actualSha1)
    }
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation("com.google.zxing:core:3.5.3")
  implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
  implementation("com.google.android.play:app-update:2.1.0")
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  implementation("com.google.firebase:firebase-firestore:25.1.4")

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation("com.google.android.gms:play-services-auth:21.3.0")
  implementation("androidx.work:work-runtime-ktx:2.10.0")
  implementation("com.android.billingclient:billing-ktx:8.0.0")
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
