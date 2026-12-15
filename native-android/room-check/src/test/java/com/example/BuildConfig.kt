package com.example

// Test-only identifiers. Prevent connecting to a live backend in the independent suite.
internal object BuildConfig {
    const val LEGACY_CONFIGURED = false
    const val LEGACY_PROJECT = "offline-fixture-project"
    const val LEGACY_DATABASE = "offline-fixture-db"
}
