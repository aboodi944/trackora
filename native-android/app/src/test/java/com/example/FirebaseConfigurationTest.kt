package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.firebase.FirebaseOptions
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirebaseConfigurationTest {
    @Test
    fun firebaseResourcesAndGoogleSignInMatchBuildMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val options = FirebaseOptions.fromResource(context)
        val names = listOf("google_app_id", "google_api_key", "project_id", "default_web_client_id")
        val resources = names.associateWith { name ->
            val id = context.resources.getIdentifier(name, "string", context.packageName)
            if (id == 0) null else context.getString(id)
        }
        val module = generateSequence(java.io.File(System.getProperty("user.dir"))) { it.parentFile }
            .flatMap { sequenceOf(it, it.resolve("app")) }
            .first { it.resolve("src/main/AndroidManifest.xml").isFile && it.resolve("build.gradle.kts").isFile }
        val standalone = BuildConfig.APPLICATION_ID == "com.trackora.itassets.debug"
        val configuredFile = module.resolve("src/debug/google-services.json").isFile
        if (!standalone || !configuredFile) {
            assertNull("Unconfigured variant unexpectedly initialized Firebase", options)
            assertTrue("Unconfigured variant includes partial Firebase settings", resources.values.all { it == null })
            return
        }
        assertEquals("com.trackora.itassets.debug", context.packageName)
        val configured = requireNotNull(options) { "Missing Firebase options in configured debug APK" }
        resources.forEach { (name, value) -> assertFalse("Missing resource: $name", value.isNullOrBlank()) }
        assertTrue("Application ID mismatch", configured.applicationId == resources["google_app_id"])
        assertTrue("API key mismatch", configured.apiKey == resources["google_api_key"])
        assertTrue("Project ID mismatch", configured.projectId == resources["project_id"])
        val webId = requireNotNull(resources["default_web_client_id"])
        assertTrue("Invalid web client", webId.endsWith(".apps.googleusercontent.com"))
        val option = GetSignInWithGoogleOption.Builder(webId).build()
        assertTrue("Web client mismatch", option.serverClientId == webId)
    }
}
