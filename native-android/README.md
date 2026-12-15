# Trackora native Android 2.0

This directory is a standalone Kotlin and Compose project. Open this directory as the Gradle root. The web app at repository root remains separate. The native app is a development checkpoint. Keep build 43 installed on devices with real data until in-place migration and live recovery have passed.

## Offline verification

Use JDK 17, Android SDK 36.1 and the included Gradle wrapper. Run from this directory.

```sh
./gradlew -PtrackoraStandalone=true :app:testDebugUnitTest :app:assembleDebug
```

Standalone debug uses com.trackora.itassets.debug and version code 44. Without the property the preview retains com.example. The Android plugin can use its local debug key for offline builds. The cloud adapters live in app/src/main/kotlin so the independent room-check project only compiles offline code. Its three additional recovery and upgrade suites mirror the app tests on SDK 34. Run the harness separately with Gradle 8.11.1 and Android SDK 35.

## Private setup

Do not commit Firebase configuration, tokens, local properties, keystores or signing credentials. For the existing debug registration use the matching private debug.keystore in this directory and the official app/src/debug/google-services.json. Supply trackoraLegacyProject and trackoraLegacyDatabase in the user Gradle properties outside the checkout. Use the original project ID and named database ID from the existing deployment. The build checks the pair against a pinned digest. Without both, tests use offline identifiers and the real legacy reader is disabled.

```sh
./gradlew -PtrackoraStandalone=true :app:verifyTrackoraDebugFirebase
```

This checks local configuration only. Validate Google sign-in, account isolation, legacy import, sync and restore on separate test devices before distribution. Verify unsynced local changes, licenses, attachments and feature parity against the existing app. Never sign an upgrade with a replacement upload key.
