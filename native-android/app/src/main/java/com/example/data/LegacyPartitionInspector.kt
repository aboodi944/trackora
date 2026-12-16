package com.example.data

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import java.util.concurrent.CancellationException

data class LegacyPreflightResult(
    val assetsJson: String,
    val licensesJson: String,
    val outboxJson: String,
    val ownerRecovery: Boolean,
    val legacyReviewNeeded: Boolean
) {
    override fun toString() = "LegacyPreflightResult(redacted)"
}

/** Read-only snapshot. The caller must freeze legacy writers before committing any import. */
class LegacyPartitionInspector(
    private val reader: (String) -> String?,
    private val verifiedUid: String?
) {
    private val id = Regex("[A-Za-z0-9_-]{1,128}")
    private fun validAccount(value: String) = value != "local" && id.matches(value)

    init {
        require(verifiedUid == null || validAccount(verifiedUid)) { "Invalid partition identity" }
    }

    fun inspect(): LegacyPreflightResult = try {
        snapshot()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Neither parser diagnostics nor storage errors are safe to propagate.
        throw IllegalStateException("Legacy data could not be verified. Preserve the original records.")
    }

    internal fun guestSuffix(): String {
        check(verifiedUid == null)
        val raw = reader("trackora_guest_route_v1") ?: return ""
        return ":" + readRoute(raw).first
    }

    private fun snapshot(): LegacyPreflightResult {
        val observed = linkedMapOf<String, String?>()
        fun capture(key: String) = reader(key).also { observed[key] = it }
        val route = capture("trackora_guest_route_v1")?.let(::readRoute) ?: (0L to false)
        val suffix = if (route.first == 0L) "" else ":${route.first}"
        fun collection(kind: String): String {
            val key = if (verifiedUid == null) "trackora_local_${kind}_v1$suffix"
                      else "trackora_acct_${kind}_v1_$verifiedUid"
            return (capture(key) ?: "[]").also { validate(it, queue = false) }
        }
        val assets = collection("assets")
        val licenses = collection("licenses")
        val outbox = capture("trackora_sync_outbox_v2_" + (verifiedUid ?: "local$suffix")) ?: "[]"
        validate(outbox, queue = true)
        val adopted = capture("trackora_legacy_adopted_v1")
        val legacy = listOf("assetpulse_fleet_v1", "assetpulse_licenses_v1", "trackora_sync_outbox_v1")
            .map(::capture)
        check(observed.all { (key, raw) -> reader(key) == raw })
        return LegacyPreflightResult(assets, licenses, outbox, route.second, adopted == null && legacy.any { it != null })
    }

    private fun readRoute(raw: String): Pair<Long, Boolean> = parse(raw) { json ->
        var active = 0L
        var hasPending = false
        var recovery = false
        val generations = mutableSetOf<Long>()
        json.fields { name ->
            when (name) {
                "active" -> active = json.integer()
                "pending" -> {
                    hasPending = true
                    json.beginArray()
                    while (json.hasNext()) {
                        var uid = ""
                        var generation = -1L
                        json.fields { field ->
                            when (field) {
                                "uid" -> uid = json.string()
                                "generation" -> generation = json.integer()
                                else -> json.skipValue()
                            }
                        }
                        check(validAccount(uid) && generation >= 0 && generations.add(generation))
                        if (uid == verifiedUid) recovery = true
                    }
                    json.endArray()
                }
                else -> json.skipValue()
            }
        }
        check(active in 1L..9007199254740991L && hasPending && generations.all { it < active })
        active to recovery
    }

    private fun validate(raw: String, queue: Boolean) = parse(raw) { json ->
        val seen = hashSetOf<String>()
        json.beginArray()
        while (json.hasNext()) {
            check(seen.add(if (queue) operation(json) else record(json)))
        }
        json.endArray()
    }

    private fun record(json: JsonReader, queued: Boolean = false): String {
        var key = ""
        var owner: String? = null
        json.fields { name ->
            when (name) {
                "id" -> key = json.string()
                "version" -> if (queued) check(json.integer() in 1L..9_007_199_254_740_991L) else json.skipValue()
                "ownerUid" -> if (json.peek() == JsonToken.NULL) json.nextNull() else owner = json.string()
                else -> json.skipValue()
            }
        }
        check(id.matches(key) && owner == verifiedUid)
        return key
    }

    private fun operation(json: JsonReader): String {
        var key = ""
        var type = ""
        var action = ""
        var entity = ""
        var payload: String? = null
        json.fields { name ->
            when (name) {
                "opKey" -> key = json.string()
                "entityType" -> type = json.string()
                "action" -> action = json.string()
                "entityId" -> entity = json.string()
                "payload" -> payload = record(json, queued = true)
                // Older entries may omit metadata. Never round or reset a supplied build 43 value.
                "baseVersion", "queuedAt", "retryCount", "lastAttemptAt", "nextRetryAt" ->
                    check(json.integer() in 0L..9_007_199_254_740_991L)
                else -> json.skipValue()
            }
        }
        check(entity == payload && key == "$type:$entity")
        check(type == "asset" || type == "license")
        check(action == "upsert" || action == "delete")
        return key
    }

    private fun JsonReader.fields(visit: (String) -> Unit) {
        beginObject()
        val keys = hashSetOf<String>()
        while (hasNext()) {
            val key = nextName()
            check(keys.add(key))
            visit(key)
        }
        endObject()
    }

    private fun JsonReader.string(): String {
        check(peek() == JsonToken.STRING)
        return nextString()
    }

    private fun JsonReader.integer(): Long {
        check(peek() == JsonToken.NUMBER)
        return nextString().toLong()
    }

    private fun <T> parse(raw: String, read: (JsonReader) -> T): T =
        JsonReader(StringReader(raw)).use { json ->
            json.isLenient = false
            val result = read(json)
            check(json.peek() == JsonToken.END_DOCUMENT)
            result
        }
}
