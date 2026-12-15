package com.example.data

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.platform.app.InstrumentationRegistry
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.coroutines.resume

/** Real WebView storage in a fresh offline CI sandbox. No Google account or network. */
class GuestStorageEmulatorTest {
    @Test fun importTwicePreservesGuestSerialAndQueue() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolated") == "yes")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(BuildConfig.DEBUG)
        assertFalse(BuildConfig.LEGACY_CONFIGURED)
        assertEquals("com.trackora.itassets.debug", context.packageName)
        assertTrue(android.os.Build.FINGERPRINT.contains("emulator") ||
            android.os.Build.MODEL.contains("sdk", ignoreCase = true) ||
            android.os.Build.HARDWARE == "ranchu")
        val raw = """[{"id":"emu43","ownerUid":null,"tag":"جهاز-١","manufacturer":"Lab","model":"Guest",
            "serialNumber":"00035","location":"Lab","category":"desktop","status":"available",
            "version":1,"updatedAt":100,"deleted":false}]"""
        val origin = "https://localhost/"
        withContext(Dispatchers.Main) {
            val web = WebView(context)
            try {
                web.settings.apply {
                    allowContentAccess = false
                    allowFileAccess = false
                    blockNetworkLoads = true
                    domStorageEnabled = true
                    javaScriptEnabled = true
                }
                val inserted = withTimeout(20000L) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        web.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String?) {
                                if (!cont.isActive || url != origin || web.url != origin) return
                                val seed = """(() => {
                                    if (location.origin !== 'https://localhost' || localStorage.length !== 0) return false;
                                    localStorage.setItem('trackora_local_assets_v1', ${JSONObject.quote(raw)});
                                    return localStorage.getItem('trackora_local_assets_v1') === ${JSONObject.quote(raw)};
                                })()"""
                                web.evaluateJavascript(seed) { if (cont.isActive) cont.resume(it == "true") }
                            }
                        }
                        web.loadDataWithBaseURL(origin, "<!doctype html><title>Fixture</title>", "text/html", null, origin)
                    }
                }
                assertTrue("Expected an empty isolated WebView profile", inserted)
            } finally {
                web.destroy()
            }
        }
        val db = AppDatabase.getDatabase(context)
        val dao = db.assetDao()
        val guest = WorkspaceScope.DEFAULT.id
        val before = dao.workspaceAssetCount(guest)
        val queue = dao.pendingByVersion(guest)
        val token = LocalUpgradeGeneration()
        assertEquals(UpgradeResult.Success(1, 0), Build43GuestBridge.run(context, db, token) { token })
        assertEquals(UpgradeResult.Success(0, 1), Build43GuestBridge.run(context, db, token) { token })
        val restored = requireNotNull(dao.getAssetById(guest, "emu43"))
        assertEquals("جهاز-١", restored.assetTag)
        assertEquals("00035", restored.serialNumber)
        assertEquals(before + 1, dao.workspaceAssetCount(guest))
        assertEquals(queue, dao.pendingByVersion(guest))
    }

    // The runner installed native build 44 directly over the build 43 debug app.
    // Do not seed WebView here. All guest data must survive the package update.
    @Test fun upgradeFromCapacitorPreservesRecords() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("isolated") == "yes" && args.getString("upgrade43") == "yes")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(BuildConfig.DEBUG)
        assertFalse(BuildConfig.LEGACY_CONFIGURED)
        assertEquals("com.trackora.itassets.debug", context.packageName)
        assertEquals(44, BuildConfig.VERSION_CODE)
        val db = AppDatabase.getDatabase(context)
        val dao = db.assetDao()
        val guest = WorkspaceScope.DEFAULT.id
        assertEquals(0, dao.workspaceAssetCount(guest))
        val token = LocalUpgradeGeneration()
        assertEquals(UpgradeResult.Success(2, 0), Build43GuestBridge.run(context, db, token) { token })
        assertEquals(UpgradeResult.Success(0, 2), Build43GuestBridge.run(context, db, token) { token })
        val first = requireNotNull(dao.getAssetById(guest, "previous43"))
        val second = requireNotNull(dao.getAssetById(guest, "previous43b"))
        assertEquals("TR-043", first.assetTag)
        assertEquals("000043", first.serialNumber)
        assertEquals("جهاز-٤٣", second.assetTag)
        assertEquals("مختبر", second.location)
        assertEquals(2, dao.workspaceAssetCount(guest))
        assertTrue(dao.pendingByVersion(guest).isEmpty())
        assertEquals(0, dao.workspaceAssetCount(WorkspaceScope.Account("another").id))
    }
}
