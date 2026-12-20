package com.example

import com.example.data.DriveBackupClient
import com.example.data.DriveException
import com.example.data.DriveTransport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLDecoder

/** In-memory stand-in for the parts of the Drive v3 API Trackora uses. */
private class FakeDrive : DriveTransport {
    data class F(val id: String, val name: String, val mime: String, val parent: String?, var trashed: Boolean = false,
                 val body: String = "", val time: String)
    val files = mutableListOf<F>()
    val calls = mutableListOf<String>()
    var nextStatus: Int? = null
    private var clock = 0

    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, ByteArray> {
        calls += "$method ${url.substringBefore('?')}"
        nextStatus?.let { nextStatus = null; return it to "{}".toByteArray() }
        assertEquals("Bearer token-1", headers["Authorization"])
        val path = url.substringBefore('?')
        val query = url.substringAfter('?', "").split('&').filter { it.contains('=') }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        fun json(f: F) = JSONObject().put("id", f.id).put("name", f.name).put("modifiedTime", f.time).put("size", f.body.length.toString())
        return when {
            method == "GET" && path.endsWith("/files") -> {
                val q = query.getValue("q")
                val match = files.filter { !it.trashed }.filter { f ->
                    if (q.contains("in parents")) q.contains("'${f.parent}' in parents") && f.mime == "application/json"
                    else f.mime == "application/vnd.google-apps.folder" && q.contains("name = '${f.name}'")
                }.sortedByDescending { it.time }
                200 to JSONObject().put("files", JSONArray(match.map(::json))).toString().toByteArray()
            }
            method == "POST" && !path.contains("/upload/") && path.endsWith("/drive/v3/files") -> {
                val meta = JSONObject(String(body!!))
                val f = F("folder${files.size}", meta.getString("name"), meta.getString("mimeType"), null, time = stamp())
                files += f
                200 to json(f).toString().toByteArray()
            }
            method == "POST" && path.contains("/upload/") -> {
                val text = String(body!!)
                val parts = text.split(Regex("--trackora-[^\r\n-]+[^\r\n]*\r\n"))
                val meta = JSONObject(parts[1].substringAfter("\r\n\r\n").substringBeforeLast("\r\n"))
                val content = parts[2].substringAfter("\r\n\r\n").substringBefore("\r\n--")
                val f = F("file${files.size}", meta.getString("name"), "application/json",
                    meta.getJSONArray("parents").getString(0), body = content, time = stamp())
                files += f
                200 to json(f).toString().toByteArray()
            }
            method == "GET" && query["alt"] == "media" -> {
                val f = files.first { path.endsWith("/" + it.id) }
                200 to f.body.toByteArray()
            }
            method == "PATCH" -> {
                files.first { path.endsWith("/" + it.id) }.trashed = JSONObject(String(body!!)).getBoolean("trashed")
                200 to "{}".toByteArray()
            }
            else -> 404 to ByteArray(0)
        }
    }

    private fun stamp() = String.format(java.util.Locale.ROOT, "2026-12-20T10:%02d:00Z", clock++)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveBackupClientTest {
    @Test fun uploadCreatesOneFolderAndListsNewestFirst() {
        val drive = FakeDrive()
        val client = DriveBackupClient("token-1", drive)
        assertTrue(client.list().isEmpty())
        client.upload("a.json", """{"n":1}""")
        client.upload("b.json", """{"n":2}""")
        assertEquals(1, drive.files.count { it.mime == "application/vnd.google-apps.folder" })
        val folder = drive.files.first { it.mime == "application/vnd.google-apps.folder" }
        assertEquals(DriveBackupClient.FOLDER, folder.name)
        assertEquals(listOf("b.json", "a.json"), client.list().map { it.name })
        assertTrue(drive.files.filter { it.mime == "application/json" }.all { it.parent == folder.id })
    }

    @Test fun downloadReturnsTheUploadedBackup() {
        val client = DriveBackupClient("token-1", FakeDrive())
        val file = client.upload("x.json", """{"format":"trackora-2-backup","é":"ü"}""")
        assertEquals("""{"format":"trackora-2-backup","é":"ü"}""", client.download(file.id))
        assertNull(client.download(file.id, limit = 5))
    }

    @Test fun pruneKeepsOnlyTheNewestTen() {
        val drive = FakeDrive()
        val client = DriveBackupClient("token-1", drive)
        repeat(13) { client.upload("b$it.json", "{}") }
        assertEquals(3, client.prune())
        val kept = client.list().map { it.name }
        assertEquals(10, kept.size)
        assertEquals("b12.json", kept.first())
        assertTrue("oldest are trashed, not deleted", drive.files.count { it.trashed } == 3)
    }

    @Test fun permissionErrorsSurfaceAsDriveException() {
        val drive = FakeDrive().apply { nextStatus = 403 }
        try {
            DriveBackupClient("token-1", drive).list()
            fail("expected DriveException")
        } catch (e: DriveException) {
            assertEquals(403, e.status)
        }
    }

    @Test fun fileNameIsDatedAndStablePerWorkspace() {
        val a = DriveBackupClient.fileName("2026-12-20", "account_abc")
        assertTrue(a.startsWith("trackora-backup-2026-12-20-") && a.endsWith(".json"))
        assertEquals(a, DriveBackupClient.fileName("2026-12-20", "account_abc"))
    }
}
