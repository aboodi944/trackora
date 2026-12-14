package com.example.data

/** Call only on the main thread. Reject late SDK notifications after logout. */
internal class AccountSessionGate {
    private var generation = 0L
    private var pending = false
    private var blocked = false

    fun begin(): Long? {
        if (pending) return null
        pending = true
        return ++generation
    }

    fun signOut() {
        generation++
        pending = false
        blocked = true
    }

    fun finish(ticket: Long, uid: String?, firebaseUid: String?): Boolean {
        if (!pending || generation != ticket) return false
        pending = false
        blocked = uid.isNullOrBlank() || uid != firebaseUid
        return !blocked
    }

    fun acceptsListener(): Boolean = !blocked && !pending
}
