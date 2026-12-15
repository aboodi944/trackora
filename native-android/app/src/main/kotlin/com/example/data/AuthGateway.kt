package com.example.data

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private val accountIdPattern = Regex("[A-Za-z0-9_-]{1,128}")

// Cached identity may open local data offline. Cloud operations still require a fresh proof.
internal fun eligibleAccountUid(uid: String?, verified: Boolean, anonymous: Boolean, google: Boolean): String? =
    uid?.takeIf { verified && !anonymous && google && it != "local" && accountIdPattern.matches(it) }

private fun com.google.firebase.auth.FirebaseUser.accountUid(): String? =
    eligibleAccountUid(uid, isEmailVerified, isAnonymous,
        providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID })

interface AuthGateway {
    suspend fun signIn(context: Context): Result<Pair<String, String>>
    suspend fun signOut(context: Context)
    fun addAuthStateListener(onAuthChanged: (String?, String?) -> Unit): () -> Unit
    fun getCurrentUserUid(): String?
    fun forceClearStaleUser()
}

class RealAuthGateway : AuthGateway {
    override suspend fun signIn(context: Context): Result<Pair<String, String>> {
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                return Result.failure(Exception("Firebase not initialized"))
            }
            val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
            val clientId = if (resId != 0) context.getString(resId) else ""
            if (clientId.isEmpty()) {
                return Result.failure(Exception("Google Sign-In unconfigured"))
            }
            val credentialManager = CredentialManager.create(context)
            val googleIdOption = GetSignInWithGoogleOption.Builder(clientId).build()
            val request = GetCredentialRequest.Builder().addCredentialOption(googleIdOption).build()
            val result = credentialManager.getCredential(context, request)
            val credential = result.credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val googleIdToken = googleIdTokenCredential.idToken
                val authCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
                val authResult = FirebaseAuth.getInstance().signInWithCredential(authCredential).await()
                val user = authResult.user
                if (user != null && user.accountUid() != null) {
                    Result.success(Pair(user.uid, user.email ?: user.uid))
                } else {
                    Result.failure(Exception("Ineligible account"))
                }
            } else {
                Result.failure(Exception("Invalid credential type"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun signOut(context: Context) {
        try {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                FirebaseAuth.getInstance().signOut()
            }
            try {
                val credentialManager = CredentialManager.create(context)
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                // ignore if unavailable
            }
        } catch (e: Exception) {
            // ignore
        }
    }

    override fun addAuthStateListener(onAuthChanged: (String?, String?) -> Unit): () -> Unit {
        try {
            val auth = FirebaseAuth.getInstance()
            val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                try {
                    val user = firebaseAuth.currentUser
                    if (user != null && user.accountUid() != null) {
                        onAuthChanged(user.uid, user.email ?: user.uid)
                    } else {
                        onAuthChanged(null, null)
                    }
                } catch (e: Exception) {
                    onAuthChanged(null, null)
                }
            }
            auth.addAuthStateListener(listener)
            return {
                try {
                    auth.removeAuthStateListener(listener)
                } catch (e: Exception) {}
            }
        } catch (e: Exception) {
            return {}
        }
    }

    override fun getCurrentUserUid(): String? {
        return try {
            FirebaseAuth.getInstance().currentUser?.accountUid()
        } catch (e: Exception) {
            null
        }
    }

    override fun forceClearStaleUser() {
        try {
            FirebaseAuth.getInstance().signOut()
        } catch (e: Exception) {}
    }

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T =
        suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { result ->
                continuation.resume(result)
            }
            addOnFailureListener { exception ->
                continuation.resumeWith(Result.failure(exception))
            }
            addOnCanceledListener {
                continuation.cancel()
            }
        }
}
