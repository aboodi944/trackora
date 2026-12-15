package com.example.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/** Only this installation's own storage. No external URL or JavaScript interface. */
internal object Build43GuestBridge {
    private const val BASE = "https://localhost/"
    private const val ROUTE = "trackora_guest_route_v1"
    private const val ASSETS = "trackora_local_assets_v1"
    private const val LIMIT = 2_000_000
    private val markers = listOf("trackora_legacy_adopted_v1", "assetpulse_fleet_v1",
        "assetpulse_licenses_v1", "trackora_sync_outbox_v1")

    // Neither the Studio preview nor a debuggable build with the Play ID can read guest data.
    fun allowed(packageName: String, flags: Int): Boolean {
        val debuggable = flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        return when (packageName) {
            "com.trackora.itassets.debug" -> debuggable
            "com.trackora.itassets" -> !debuggable
            else -> false
        }
    }

    suspend fun run(context: Context, db: AppDatabase, token: LocalUpgradeGeneration,
        current: () -> LocalUpgradeGeneration?): UpgradeResult {
        if (!allowed(context.packageName, context.applicationInfo.flags) || current() !== token)
            return UpgradeResult.Failed.SESSION
        return try {
            withContext(Dispatchers.Main.immediate) {
                val view = WebView(context.applicationContext)
                try {
                    if (withTimeoutOrNull(8000L) { prepare(view) } != true)
                        return@withContext UpgradeResult.Failed.STORAGE
                    withContext(Dispatchers.Default) {
                        importGuest(db, token, current) { keys ->
                            withContext(Dispatchers.Main.immediate) {
                                check(view.url == BASE)
                                withTimeoutOrNull(5000L) {
                                    suspendCancellableCoroutine<String?> { cont ->
                                        view.evaluateJavascript(script(keys)) { value ->
                                            if (cont.isActive) cont.resume(value)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    view.destroy()
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            UpgradeResult.Failed.STORAGE
        }
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private suspend fun prepare(view: WebView): Boolean = suspendCancellableCoroutine { cont ->
        view.settings.apply {
            allowContentAccess = false
            allowFileAccess = false
            blockNetworkLoads = true
            domStorageEnabled = true
            javaScriptEnabled = true
        }
        var finished = false
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String?) {
                if (!finished && cont.isActive) {
                    finished = true
                    cont.resume(url == BASE && view.url == BASE)
                }
            }
        }
        view.loadDataWithBaseURL(BASE, "<!doctype html><title>Trackora</title>", "text/html", null, BASE)
    }

    // Keys are fixed by the importer. Only presence, never contents, leaves old unscoped stores.
    private fun script(keys: List<String>): String {
        val reads = keys.joinToString(",") { key ->
            val read = "localStorage.getItem(" + JSONObject.quote(key) + ")"
            if (key in markers) "($read === null ? null : 'present')" else read
        }
        return "(() => { if (location.origin !== 'https://localhost') return null;" +
            "const rows = [$reads]; return JSON.stringify(rows).length <= $LIMIT ? rows : null; })()"
    }

    private fun decode(keys: List<String>, raw: String?): Map<String, String?> {
        check(raw != null && raw.length <= LIMIT)
        val values = JSONArray(raw)
        check(values.length() == keys.size)
        return keys.indices.associate { i ->
            val value = values.get(i)
            keys[i] to if (value === JSONObject.NULL) null else (value as String)
        }
    }

    internal suspend fun importGuest(db: AppDatabase, token: LocalUpgradeGeneration,
        current: () -> LocalUpgradeGeneration?, read: suspend (List<String>) -> String?): UpgradeResult {
        return try {
            suspend fun sample(keys: List<String>): Map<String, String?> {
                currentCoroutineContext().ensureActive()
                if (current() !== token) throw SessionChanged()
                val data = read(keys)
                if (current() !== token) throw SessionChanged()
                return decode(keys, data)
            }
            val route = sample(listOf(ROUTE))
            val suffix = try {
                LegacyPartitionInspector(route::get, null).guestSuffix()
            } catch (_: IllegalStateException) {
                return UpgradeResult.Failed.INVALID
            }
            val keys = listOf(ROUTE, ASSETS + suffix, "trackora_local_licenses_v1$suffix",
                "trackora_sync_outbox_v2_local$suffix") + markers
            val snapshot = sample(keys)
            if (snapshot[ROUTE] != route[ROUTE]) return UpgradeResult.Failed.CONFLICT
            // Missing storage is never evidence of a fresh install.
            if (snapshot[ASSETS + suffix] == null) return UpgradeResult.ReviewRequired
            LocalUpgrade(db, current) { key -> snapshot.getValue(key) }.upgrade(token) {
                try {
                    sample(keys) == snapshot
                } catch (_: SessionChanged) {
                    false
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: SessionChanged) {
            UpgradeResult.Failed.SESSION
        } catch (_: Exception) {
            UpgradeResult.Failed.STORAGE
        }
    }

    private class SessionChanged : RuntimeException()
}
