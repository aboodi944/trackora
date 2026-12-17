# Trackora 2.0 data-safety review for build after 48

This is a source audit and declaration checklist, not a submitted Play declaration. Re-check the
actual signed AAB, Firebase configuration, backend behavior and Play form wording before saving.

## Shipped SDK and code-path evidence

| Area | Exact shipped use | Disclosure review |
| --- | --- | --- |
| Firebase Authentication 23.2.0 | Google ID token becomes a Firebase session; app reads UID, email, verification and provider state | Firebase documents automatic IP address, user-agent and Firebase App ID collection. This configuration also processes email, Google provider profile/contact information and a generated Firebase UID for authentication/account management. |
| Cloud Firestore 25.1.4 | Authenticated `trackoraV2/{uid}/assets` and `tagClaims`; Firebase UID accompanies signed-in requests | Declare developer-defined cloud inventory: asset tag, manufacturer, model, serial, location, category, availability/archive state, record versions/timestamps and mutation identifiers. Confirm Play's required purpose choices against the live product. |
| Google code scanner 16.1.0 | `GmsBarcodeScanning.getClient(context).startScan()`; raw result is handled as text and leading zeros are preserved | Camera permission is not requested. Google documents on-device image processing and no storage of image/results. Auto-zoom is not enabled in source, so its optional session/zoom metrics do not apply. Re-check after scanner changes. |
| Room / app preferences / generated PDFs | Inventory, People, custody signatures/history, audits and saved views are stored locally; PDF is written only after the user chooses a document destination | People, custody, audit and PDF content are not uploaded by the current implementation. Do not describe them as cloud-synced. Android document providers selected by the user are outside the app's automatic collection path. |

## Manifest and build evidence

- Main manifest has no camera, location, contacts, microphone, storage or Advertising ID
  permission. Verify the merged **release AAB** again because dependencies can merge permissions.
- `allowBackup=false`; data extraction and backup rules exclude app data. Verify on the signed AAB.
- No analytics, crash reporting, ads, billing, App Check, location or AI SDK is enabled in the
  current dependency block.
- Firebase encrypts the listed SDK traffic in transit. Do not mark data as optional when the SDK
  collects it automatically or when sign-in/cloud restore requires it.

## Before saving Play Data safety

1. Install the exact signed candidate and validate Google sign-in plus cloud restore using only an
   isolated synthetic Trackora 2.0 reviewer account/workspace.
2. Inspect the merged release manifest and dependency report; confirm `AD_ID` remains absent.
3. Verify production Firestore rules deny cross-account reads/writes and that only the named 2.0
   namespace is reachable.
4. Confirm every developer-defined field sent by create, edit, archive, restore and retry paths.
5. Reconcile Play's current definitions of *collected*, *shared*, optionality, purposes and
   ephemeral processing. Firebase subprocessors are not automatically the same as Play “sharing,”
   but the developer remains responsible for the answer.
6. Validate the public privacy and deletion pages and the in-app links in light/dark and Arabic.
7. Keep the deletion form as a verified request process until the reviewed live deletion adapter
   passes synthetic end-to-end verification; do not claim automatic deletion.

Primary references:

- https://firebase.google.com/docs/android/play-data-disclosure
- https://firebase.google.com/support/privacy/
- https://developers.google.com/ml-kit/vision/barcode-scanning/code-scanner
- https://developers.google.com/ml-kit/android-data-disclosure
- https://developer.android.com/identity/sign-in/credential-manager-siwg
