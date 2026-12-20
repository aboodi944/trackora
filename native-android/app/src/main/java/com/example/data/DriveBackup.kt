package com.example.data

import android.content.Context
import com.example.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Builds the same backup document as the manual "Create backup file" action. */
object WorkspaceBackupFile {
    fun build(context: Context, workspaceId: String, now: Long = System.currentTimeMillis()): JSONObject =
        WorkspaceBackup.document(workspaceId, now, BuildConfig.VERSION_NAME, mapOf(
            "inventory" to WorkspaceBackup.dump(AppDatabase.getDatabase(context).openHelper.readableDatabase, workspaceId),
            "people" to WorkspaceBackup.dump(PeopleDatabase.get(context).openHelper.readableDatabase, workspaceId),
            "audits" to WorkspaceBackup.dump(AuditDatabase.get(context).openHelper.readableDatabase, workspaceId)
        ))
}

data class DriveFile(val id: String, val name: String, val modifiedTime: String, val size: Long)

/** Minimal HTTP seam so the Drive client can be tested without a network. */
fun interface DriveTransport {
    /** Returns the HTTP status code and the response body. */
    fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, ByteArray>
}

class DriveException(val status: Int, message: String) : Exception(message)

/**
 * Google Drive REST client limited to the `drive.file` scope: it can only see and change files and
 * folders Trackora created. Backups go into one "Trackora backups" folder.
 */
class DriveBackupClient(
    private val accessToken: String,
    private val transport: DriveTransport = UrlConnectionTransport
) {
    private fun call(method: String, url: String, body: ByteArray? = null, contentType: String? = null): ByteArray {
        val headers = buildMap {
            put("Authorization", "Bearer $accessToken")
            if (contentType != null) put("Content-Type", contentType)
        }
        val (status, response) = transport.send(method, url, headers, body)
        if (status !in 200..299) throw DriveException(status, "Drive request failed ($status)")
        return response
    }

    private fun q(text: String) = URLEncoder.encode(text, "UTF-8")

    private fun files(query: String, order: String = "modifiedTime desc", pageSize: Int = 100): List<DriveFile> {
        val url = "$API?q=${q(query)}&orderBy=${q(order)}&pageSize=$pageSize&spaces=drive" +
            "&fields=${q("files(id,name,modifiedTime,size)")}"
        val array = JSONObject(String(call("GET", url), Charsets.UTF_8)).optJSONArray("files") ?: JSONArray()
        return (0 until array.length()).map { i ->
            val f = array.getJSONObject(i)
            DriveFile(f.getString("id"), f.optString("name"), f.optString("modifiedTime"), f.optString("size").toLongOrNull() ?: 0L)
        }
    }

    fun folderId(create: Boolean): String? {
        files("name = '$FOLDER' and mimeType = '$FOLDER_MIME' and trashed = false", "createdTime").firstOrNull()?.let { return it.id }
        if (!create) return null
        val meta = JSONObject().put("name", FOLDER).put("mimeType", FOLDER_MIME).toString().toByteArray()
        return JSONObject(String(call("POST", "$API?fields=id", meta, "application/json; charset=UTF-8"))).getString("id")
    }

    fun list(): List<DriveFile> {
        val folder = folderId(create = false) ?: return emptyList()
        return files("'$folder' in parents and trashed = false and mimeType = 'application/json'")
    }

    fun upload(name: String, json: String): DriveFile {
        val folder = requireNotNull(folderId(create = true))
        val boundary = "trackora-" + java.util.UUID.randomUUID().toString()
        val meta = JSONObject().put("name", name).put("mimeType", "application/json")
            .put("parents", JSONArray().put(folder)).put("description", "Trackora 2.0 workspace backup")
        val body = ByteArrayOutputStream().apply {
            write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n".toByteArray())
            write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray())
            write(json.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary--".toByteArray())
        }.toByteArray()
        val f = JSONObject(String(call("POST", "$UPLOAD?uploadType=multipart&fields=${q("id,name,modifiedTime,size")}",
            body, "multipart/related; boundary=$boundary"), Charsets.UTF_8))
        return DriveFile(f.getString("id"), f.optString("name"), f.optString("modifiedTime"), f.optString("size").toLongOrNull() ?: 0L)
    }

    fun download(id: String, limit: Int = MAX_BYTES): String? {
        val bytes = call("GET", "$API/${q(id)}?alt=media")
        return if (bytes.size > limit) null else String(bytes, Charsets.UTF_8)
    }

    /** Keeps the newest [keep] backups made by Trackora and moves older ones to the Drive trash. */
    fun prune(keep: Int = KEEP): Int {
        val old = list().drop(keep)
        old.forEach { call("PATCH", "$API/${q(it.id)}", JSONObject().put("trashed", true).toString().toByteArray(), "application/json") }
        return old.size
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val FOLDER = "Trackora backups"
        const val KEEP = 10
        const val MAX_BYTES = 64 * 1024 * 1024
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val API = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        fun fileName(today: String, workspaceId: String): String =
            "trackora-backup-$today-${workspaceId.hashCode().toUInt().toString(16)}.json"
    }
}

object UrlConnectionTransport : DriveTransport {
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            if (method == "PATCH") {
                conn.requestMethod = "POST"
                conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            } else conn.requestMethod = method
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > DriveBackupClient.MAX_BYTES + 1) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: ByteArray(0)
            return status to bytes
        } finally {
            conn.disconnect()
        }
    }
}

enum class DriveBackupStatus { NONE, OK, NEEDS_PERMISSION, FAILED }

/** Per-device settings for automatic Drive backup. Only one Google account workspace is backed up. */
class DriveBackupSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("trackora2_drive_backup", Context.MODE_PRIVATE)
    val enabled: Boolean get() = prefs.getBoolean("enabled", false)
    val workspaceId: String? get() = prefs.getString("workspace", null)
    val email: String? get() = prefs.getString("email", null)
    val lastSuccess: Long get() = prefs.getLong("last_success", 0L)
    val status: DriveBackupStatus get() =
        runCatching { DriveBackupStatus.valueOf(prefs.getString("status", "NONE")!!) }.getOrDefault(DriveBackupStatus.NONE)

    fun enable(workspaceId: String, email: String) =
        prefs.edit().putBoolean("enabled", true).putString("workspace", workspaceId).putString("email", email).apply()
    fun disable() = prefs.edit().putBoolean("enabled", false).apply()
    fun record(status: DriveBackupStatus, now: Long = System.currentTimeMillis()) {
        val edit = prefs.edit().putString("status", status.name)
        if (status == DriveBackupStatus.OK) edit.putLong("last_success", now)
        edit.apply()
    }
}
