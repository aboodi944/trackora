package com.example.data

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Firestore adapter for [FeatureSync]: `trackoraV2/{uid}/records`, server reads only. */
internal class FirestoreRecordStore(private val store: FirebaseFirestore, private val stillValid: () -> Boolean) : RemoteRecordStore {
    private fun records(uid: String) = store.collection("trackoraV2").document(uid).collection("records")

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnCompleteListener { task ->
            if (cont.isActive) when {
                task.isCanceled -> cont.cancel()
                task.isSuccessful -> cont.resume(task.result)
                else -> cont.resumeWithException(task.exception ?: java.io.IOException())
            }
        }
    }

    override suspend fun list(uid: String): List<RemoteRecord>? {
        if (!stillValid()) return null
        val snapshot: QuerySnapshot = try {
            records(uid).whereEqualTo("ownerUid", uid).get(Source.SERVER).await()
        } catch (e: FirebaseFirestoreException) {
            return null // Rules not published yet, offline, or signed out: try again next pass.
        }
        if (!stillValid() || snapshot.metadata.isFromCache) return null
        return snapshot.documents.mapNotNull { doc ->
            val data = doc.data ?: return@mapNotNull null
            val table = data["table"] as? String ?: return@mapNotNull null
            val deleted = data["deleted"] as? Boolean ?: return@mapNotNull null
            val json = data["json"] as? String ?: return@mapNotNull null
            val updatedAt = (data["updatedAt"] as? Number)?.toLong() ?: return@mapNotNull null
            if (data["ownerUid"] != uid || data["id"] != doc.id) return@mapNotNull null
            RemoteRecord(doc.id, table, json, deleted, updatedAt)
        }
    }

    override suspend fun put(uid: String, record: RemoteRecord): Boolean {
        if (!stillValid()) return false
        val fields = mapOf(
            "id" to record.id, "ownerUid" to uid, "table" to record.table, "json" to record.json,
            "deleted" to record.deleted, "updatedAt" to record.updatedAt,
            "updatedByDevice" to java.util.UUID.randomUUID().toString(),
            "serverUpdatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            records(uid).document(record.id).set(fields).await()
            true
        } catch (_: FirebaseFirestoreException) {
            false
        }
    }
}
