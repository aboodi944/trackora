# Trackora 1.x → Trackora 2.0 parity

Reference: original Trackora 1.10.7 (Android version code 43), React/Capacitor
source under src/. Native baseline: 2.0.0-alpha01 (44), source
27dce6980b4bdf10165d9d91c6122d590ad38d4c, Internal testing. Preserve both.
Use the original UI and workflow as acceptance reference, not the 1.x database.
Never migrate or even inspect old inventory, accounts, licenses or backups.

## Feature inventory and acceptance checklist

| Original | Native 44 baseline | Native parity acceptance |
| --- | --- | --- |
| Calm cobalt light/dark Material theme; tonal cards, status colors, rounded controls, header and 4-item Home/Assets/Audits/More navigation | Different blue/cyan palette, 3 destinations | First pass: original palette and status colors, More icon/label, System/Light/Dark choice. Finish spacing, header, responsive tablet layout, four real destinations once audits exist; screenshot comparisons. |
| Languages, including English/Arabic/Spanish/French/Persian/Japanese; RTL; dynamic colors; font and system theme | English/Arabic resources, system theme | Restore original language selector, persistence and RTL; translations for each new screen, opt-in dynamic colors, contrast and large text checks. |
| Dashboard widgets, asset totals and status filters, value and warranty, loan and attention lists | Active/available/assigned/maintenance, archive, needs attention, clean start | Second pass: original portfolio hierarchy and status tiles, actionable scoped status/archive filters, scan/add shortcuts and recent assets (up to four, scoped and sorted). Customizable widgets, fleet valuation, warranty/loan reminders and screenshots remain pending; no fake financial data. |
| Inventory list search, saved filters, categories, details, add/edit, selection, archive, refresh | Basic CRUD/filtering, archive, scanner, sync | Named workspace-scoped saved views now implemented for the existing search/category/status/archive filters; restore warranty and attention filters once their models exist. Match original form/details/search. Add custom categories, hardware spec, financial/lifecycle, assignment fields, audit date, notes, conflict-safe persistence. Preserve leading-zero tags/serials. |
| Scan QR/barcode, asset lookup, labels/print | Native scanner and label/PDF flow | Verify original scanner modes, physical camera lookup, label dimensions, printing/sharing, permissions and errors. |
| Audits, locations, expected/scanned/verified/missing, review, history | No audit model or screen | Increment 4 implements real local Audits tab, location/all-location selection, persistent scoped drafts and immutable completed snapshots, deduplicated scans, mismatch/unknown tracking, explicit reviewed completion and prior-report comparison. Local-only; cloud synchronization, asset last-audited date and authorized location reconciliation remain pending. |
| People directory and equipment custody (employee profile, signature, handover/return, condition, document/print) | Assignment status only | Persist scoped people, assignment, return and immutable custody history; signed documents, multi-item handover, safe availability checks and current-data history. |
| Equipment loans and reservations (pickup/return dates, extensions, agenda, history, cancellation) | Status only | Real booking and loan models, prevent overlaps/stale issue, return/extend, notifications and date-aware history. |
| Maintenance/repair tickets, costs, technician, notes, resolution/history | Maintenance status only | Real repair records and status transitions, history and cost reports, no destructive overwrite. |
| Locations and transfers, consumables stock and movements | Free-text location only | Location hierarchy, transfer records, scoped stock movement and low-stock views; maintain quantities and auditable history. |
| Licenses, vendor/category/seats/assignments/cost/renewal | No native license model | Scoped licenses and seat/renewal validation, assigned people, license-key sensitive access and reports; never read legacy key records. |
| More menu: Operations / account & plans / data and backup / appearance / device management | Account, workspace, sync status and technical IDs | Rebuild grouped functioning menu, show only implemented actions; add plan/account features with correct entitlements, legal/support information and settings. |
| Google Drive backup, CSV/Excel templates/import preview/export, reset, first-run guide | Isolated local & Firestore sync; no equivalent import/export/guide | Export and backup 2.0 only, explicit restore/import validation/deduplication, user-confirmed destructive reset, simple guide, empty initial state. Do not access legacy backups. |
| Business workspace, online/offline and auth/sync | Room + isolated 2.0 backend, Google sign-in, queue/retry | Maintain namespace isolation and scope guards for every new entity. Verify actual Play-installed sign-in, two-device sync, offline edits/tombstones, reinstall and security rules. |
| Android back navigation, sheets, selection, print, transitions, tablet sidebar and pull refresh | Native scaffold and basic transitions | Match flow and accessibility on device light/dark/RTL; handle back/dirty changes, selection/copy without overlay, edge-to-edge, touch targets, responsive tablet, refresh, print. |

## Delivery sequence
1. Visual foundation and appearance preference. Keep functional data paths untouched.
2. Original dashboard, inventory field expansion, filtering, responsive screen shell. Implement additive scoped Room/Firestore changes with schema, migrations and tests.
3. Native audits (fourth destination), people and signed custody; reservations, loans and repairs. Define conflict-safe data contracts and validate every scope boundary before showing action.
4. Locations/transfers, consumables, licenses, financial/warranty summaries.
5. Original More, import/export/backup, onboarding, all translations, accessibility, device and UI parity. Only show features which actually work.
6. Confirm each original workflow as implemented, verified, and visually matched; remaining rows must not be called complete. Maintain a release checklist, unique version code, release build, signer/package verification, actual device tests when available. Existing Internal testing only; never overwrite production.

Preserve original main, every verified Internal release, and private release signing/config.
Develop the native app directly in Kotlin/Compose and keep each increment on the
isolated staging branch until its full gates pass; do not use or synchronize AI
Studio, force-push, or release unverified builds. Compare actual
screens side-by-side on a phone and tablet in light/dark and Arabic RTL.
Original native app comparison sources: src/components, src/types, src/index.css,
src/i18n/translations.ts, src/services. All references are source code only.


## Increment 2: dashboard and inventory navigation
- Implemented the original dashboard portfolio layout, with scoped counts and
  clickable status tiles; reset unrelated search/category filters atomically.
- Restored the direct scan/add action row. Home scan reuses the existing native
  scan-to-find flow, including cancellation/invalid/deduplicated match handling.
- Added the original-style recent assets list (up to four active records sorted
  by modification), deep links to current scoped detail, and archive shortcut.
- Added English and Arabic labels, model tests, and two Robolectric interaction
  tests (dashboard filtering and Home scan). Local release compilation, manifest
  and lint passed; 35 checks against compiled native release classes passed.
  Full debug/Robolectric suite and physical device UI/camera remain pending;
  the offline toolchain does not have debug/test dependencies.
- No schema, authentication, cloud namespace, dataset, or published build changes.


## Increment 3: saved inventory views
- Original-style saved-filter chooser with named views, restore, delete and
  duplicate-name validation; existing search/category/availability/archive
  filters restore atomically and only for the current workspace generation.
- Stored privately on device under a new 2.0-only preference namespace with
  per-scope hashes; 30-view bound, explicit storage errors, no legacy reuse.
- English and Arabic strings, persistent-store regression suite and UI test.
- Release compile, manifest processing and lint passed locally; 5 saved-view
  model sanity checks passed against native release classes, plus 35 existing
  dashboard/theme checks. Full GitHub UI verification subsequently passed at 524f0085 (run 49915637557): 263 tests, including 12 scanner tests, zero failures/errors/skips and release compile/manifest/lint.
- Warranty/overdue/pickup/audit attention filters remain pending until their
  original data models and safe behavior are restored.


## Increment 4: local native audits
- Implemented a scope-safe audit engine using stable asset IDs, matching both
  tag and serial while rejecting ambiguous matches; leading zeros preserved.
  Duplicates, mismatched locations, unknown scan codes, moved/renamed/archived
  assets and prior-report comparisons are handled without mutating inventory.
- Added a distinct 2.0 Room audit database; scoped composite keys and foreign
  keys, resumable drafts, transactional reviewed completion, saved immutable
  history. No existing inventory migration, no legacy read, no automatic
  availability change. A change between review and completion requires a new
  confirmation. No cloud synchronization yet; UI explicitly says local only.
- Restored the actual fourth Audits destination and original-style light/dark
  cards, location selector, scan/manual verify, review, cancel and history,
  English/Arabic. The report shows expected/verified/unverified, mismatch and
  unknown entries and prior comparison counts. Original last-audited-date and
  explicit location reconciliation, history sync and visual/device validation
  remain open.
- 18 pure audit engine smoke checks against compiled release classes passed.
  Added audit engine, repository (including database reopen), and Android
  Compose UI regression tests; run full credential-free staging CI.


## Increment 4 verification follow-up
- Audit staging CI 49917651105 reported 272 passing and one failing existing
  workspace inventory regression. Kept the audit increment out of Play build 45.
- Replace separately combined Room asset and outbox-count flows with a single
  workspace-scoped SQL snapshot, preserving empty and pending-only inventories,
  local archive projection, and immediate generation-guarded resets. Add tests
  for observing committed asset/outbox pairs and outbox-only changes; retain the
  original isolation assertions unchanged. Full staging CI verification pending.
- Published build 45 (2.0.0-alpha02) on Internal testing, based on verified
  pre-audit commit 524f0085 (263/263); production remains unchanged.


## Increment 4 final verification and release
- Replaced separately combined inventory and mutation flows with one atomic,
  workspace-scoped Room snapshot. The original isolation assertions and two new
  regression cases passed without weakening scope or generation guards.
- GitHub run 49921373181 passed 275/275 tests with zero failures, errors or
  skips, plus release compilation, manifest processing and lint.
- Published build 46 (2.0.0-alpha03) to existing Internal testing only. Audit
  history remains device-local and does not claim cloud synchronization.


## Increment 5: scoped People directory
- Restored a real More > People directory with bilingual name, employee ID,
  work email, department and notes; search, edit, archive and restore are
  functional. A separate 2.0-only Room store uses workspace-scoped keys,
  duplicate ID/email checks and stale-revision protection.
- The directory intentionally does not mutate inventory assignment. It is local
  only until an authenticated 2.0 collaboration protocol is implemented.
- Canonical commit 4b966d4 passed GitHub run 49933977384: 281/281 tests,
  including 12 scanner and 6 People tests, with zero failures/errors/skips;
  release compile, manifest and lint passed.
- Published build 47 (2.0.0-alpha04) to existing Internal testing only. Play
  confirmed it available to existing internal testers with no device loss.


## Increment 6: signed custody and return
- Adds immutable scope-isolated ASSIGN and RETURN events with asset and person
  snapshots, condition, notes, issuer identity and two real drawn signatures.
  One active-custody lock per workspace/asset prevents conflicting handovers.
- Custody and the local availability projection share the inventory Room
  transaction: assignment becomes visibly Assigned, return restores the prior
  stored availability, and failures roll back without partial state. Manual
  Assigned selection, asset archive/status changes and person archive are
  blocked while custody is active. Existing cloud inventory mutations are not
  fabricated or changed by local custody operations.
- Adds a real More > Custody workflow, signed return, immutable history and A4
  PDF generation. The UI explicitly identifies custody as device-local; cloud
  custody sync, multi-item handover and physical-device document validation
  remain open.
- Added repository concurrency/scope/stale-input/outbox regression tests,
  migration checks, Compose handover/return coverage and PDF/signature tests.
  Canonical commit 4c349af passed GitHub run 49946895582: 287/287 tests,
  including 12 scanner cases, with zero failures/errors/skips; release compile,
  manifest and lint passed. API 35 run 49946033105 passed 5/5 isolated runtime
  checks, including generation and Android reopening of the custody PDF.
- Published build 48 (2.0.0-alpha05) to existing Internal testing only; Play
  confirmed it active and available to existing testers. No supported devices
  were dropped. Physical-device custody layout/printing and cloud custody sync
  remain open and are not claimed by this release.


## Increment 7: privacy and verified deletion entry points
- Added a signed-out-accessible More card with fixed HTTPS links to Trackora's public privacy and
  account/data-deletion pages. Links contain no UID, email or other account data; browser launch
  failures produce visible feedback in English and Arabic.
- The app explicitly says a submitted deletion request is not automatic and that account and 2.0
  data scope are verified first. It does not claim the current local People, custody or audit data
  is cloud-synced.
- Added a deliberately non-executable operator guard and runbook. It rejects UID mismatch,
  non-2.0 namespaces, missing case approval, incomplete freeze/revocation, workspace ownership
  mismatch and missing retention dispositions. No customer or legacy data is accessed by tests.
- Added a source-based Firebase/Auth/Firestore/Google-code-scanner data-safety review. Play answers
  remain pending real signed-candidate, live rules, sign-in and reviewer-account verification.
- Canonical commit 9bc2391 passed GitHub run 49958818618: 290/290 tests with zero
  failures/errors/skips, all 12 scanner cases, plus release compilation, merged-manifest
  verification and lint. Six independent deletion-guard cases also pass.
- This increment is source-verified but not published. Workspace maintenance removed the trusted
  Android build toolchain; the legitimate original signing archive was recovered privately, but no
  replacement or unverified builder will be used. Build 48 remains the active Internal release.


## Increment 8: custody document verification references
- Custody history and generated handover/return PDFs now show the same deterministic, non-secret
  record code derived from every immutable event field. Printed documents can be matched to the
  exact workspace-scoped local history row without implying cloud verification.
- Return history and PDFs show the original handover event reference, making the assignment/return
  chain explicit. Changing event content, workspace scope or assignment linkage changes the code.
- Canonical app commit `3a0c97f` passed GitHub run `49976806619`: 291/291 tests,
  including all 12 scanner cases, with zero failures/errors/skips; release compilation, merged
  manifest verification and lint passed. API 35 run `49975092577` passed all five isolated runtime
  checks, including generation and reopening of the custody PDF. A pre-existing saved-view dialog
  wait was stabilized without changing its assertions.
- This increment is verified but not released. Physical-device custody layout/printing and cloud
  custody sync remain unavailable and are not claimed.
  Closed Testing also remains blocked on genuine reviewer access and accurate completion of Sign
  in details, Target audience and Data safety declarations.

### Verified multi-item custody increment — 17 December

- Native app/test source `0bb513852fcbb73e4dec6aac1d99f278779c9ebe`; the isolated full check ran at `a0405629874b2ac9f08b4897a141710c7e8fea73` (only a feature-branch workflow routing change, not included in canonical source).
- GitHub Native UI verification [49983221462](https://github.com/aboodi944/trackora/actions/runs/49983221462): 299 tests, 0 failures/errors/skips, all 12 Scan-to-Find cases, unsigned release compile, merged release manifest, and lint passed.
- Explicitly select up to 25 available equipment items and one person; review common condition/notes and two signatures. Return from an active assignment can include other explicitly chosen devices held by the same person. Changes to the selected equipment invalidate signatures. Validate asset revision, custody history revision, person revision, scope, distinct identities and active locks before any writes; all event/lock writes commit together or roll back, with no cloud outbox mutation.
- Each item keeps its own immutable event, original assignment reference on return, and PDF, with a shared batch reference. Existing 2.0 signed rows and their T2C codes remain unchanged (nullable additive Room v4→v5 column); new batch references are included in record codes. Eight synthetic generated SQLite assertions and four compiled-code reference checks also passed.
- Limitations at that checkpoint: batch custody and People remained device-local; physical printing/camera/layout/RTL verification and true multi-device cloud consistency were not proven. The consolidated batch PDF was completed and verified in the following increment. No legacy data was touched, and Play Internal build 48 remained active.


### Verified consolidated custody document — 17 December

- Canonical source `8ec72a0fce7b9a4048788dbecc1f37af9db58dca` adds one bilingual PDF for an exact transactionally reread workspace batch. It retains every item's deterministic T2C code, signatures, leading-zero tag/serial and original handover reference, plus a deterministic T2B batch code and explicit local-only disclosure.
- The same increment made the Saved Views test scheduler deterministic without changing production IO or functional assertions, then verified real Android save/reopen/apply/delete behavior.
- GitHub run `49989021547` passed 302/302 tests with zero failures/errors/skips, all 12 scanner cases, release compilation, merged manifest and lint. API 35 run `49989021467` passed 6/6 runtime checks, including reopening and rendering both consolidated PDF pages. Canonical confirmation runs `49990072431` and `49990072376` also passed.
- This source is verified but remains outside active Play build 48. Physical printing and cloud custody synchronization remain unverified.

## Increment 9: organization access security foundation

- Added an explicit deny-by-default organization role matrix for Owner, Admin, Asset Manager, Custody Manager, Auditor and Viewer. Owner management is Owner-only; other permissions are granted only by named role policy.
- Added a separate `trackora_2_organization_access.db` cache that has no invitation, promotion or self-role editing path. It accepts only complete verified snapshots for the exact organization and authenticated member, requires an active owner, bounds validity to 24 hours, enforces monotonic snapshot revisions and replaces one organization atomically.
- Authorization fails closed for scope/session changes, missing or suspended membership, expired verification, unknown roles and permissions outside the exact role. A session change after replacement begins rolls back the transaction; separate organizations persist independently.
- Exact isolated run `49992599752` passed 308/308 tests with zero failures/errors/skips, all 12 scanner cases, release compilation, merged manifest and lint. The first run correctly exposed a future-time fixture inside the allowed five-minute clock skew; the fixture was moved beyond the documented skew and all original production checks remained unchanged.
- This is a local security foundation only. It is deliberately not shown as working collaboration and is not connected to UI or asset/custody writes until a real authenticated 2.0 membership transport and restrictive remote rules are implemented and live-tested.


### Play update reminder — source candidate (verification pending)
- User reported absent Play Store notifications. Check actual eligible newer version through Google's Play In-App Updates 2.1.0 API when the production Activity is resumed. Prompt is optional and EN/AR, with local 24h same-version snooze and immediate eligibility for a new build. No forced installs, background service, APK downloading, notification permission or account data collection by Trackora. Debug/preview packages skip the Play lookup. Manual More → Check for updates opens the fixed official Play listing, shows installed build and handles launch failures. Google Play eligibility and signed-device testing are required; no claim of system-tray push delivery or successful Play device update yet.
- SDK data safety review before signing/rollout: Google documents Play In-App Updates handling device metadata, application version and installed modules/asset packs to determine availability/size, encrypted and fixed-retention with no third-party transfer. Reconcile public privacy policy and Data safety disclosure before distributing the increment; see https://developer.android.com/guide/playcore/in-app-updates and https://developer.android.com/guide/playcore/in-app-updates/test .

### Asset-specific local transfer history — candidate

- Adds a read-only asset detail history action for existing immutable 2.0 location
  transfers. Queries by both asset ID and captured workspace/generation, with
  stale-session and unexpected-row rejection. Empty/error states are explicit;
  no legacy access, cloud-history claim, writes or schema change.
- The Locations and Asset Details history cards show the same deterministic
  local T2T reference (length-delimited SHA-256 of all immutable row fields),
  recorded time and asset version transition. The reference is not a signature
  or a claim of remote verification.
- Added exact-scope/reused-ID repository coverage, reference field/boundary
  tests, and an actual Compose navigation/reopen regression. Full gate pending
  before integration. Build 50 is active on existing Internal Testing; this
  candidate is not part of build 50.

### Workspace company branding — candidate

- Adds workspace-scoped company name and safely normalized logo settings for
  new signed custody PDFs. Default branding remains Trackora until explicitly
  customized; settings are stored only in the isolated 2.0 inventory database.
- Each handover or return transaction copies the exact company name and logo
  into every immutable custody event. Later edits therefore affect only future
  documents, and mixed-brand batch documents are rejected.
- Logo input is bounded before decode, normalized to PNG, size-limited and
  rendered from the immutable event snapshot. Scope, revision and generation
  checks fail closed. No cloud branding sync or legacy data access is claimed.
- This first branding increment covers individual and consolidated custody
  documents. Audit and other future document types, physical print review and
  cloud organization propagation remain pending until separately implemented
  and verified. Build 51 remains the active Internal release; this candidate is
  not published.

### Repairs and maintenance tickets — build 54 candidate

- Rebuilds Trackora 1.x "Repairs & RMA" natively: per-device tickets with issue, technician,
  total cost (up to three decimals; Western or Arabic-Indic digits) and Open → In progress →
  Resolved status, plus "Log completed work" for past repairs that never changes the device.
- Same rules as 1.x: one active ticket per device; tickets open only from stock (available or
  under maintenance, not archived, no custody); starting work needs a technician; resolving needs
  a work note; In progress cannot return to Open; at most 100 tickets per device. Resolving returns
  the device to stock only when "tested and ready" is chosen and no other ticket is active.
- Every change appends an immutable activity row. Tickets update only at the exact revision and
  the device moves between AVAILABLE and MAINTENANCE through the normal versioned asset update and
  ASSET outbox mutation in the same transaction. Workspace scope and session changes fail closed.
- Asset Details shows "Repairs (n)" with history, activity and actions; More → Repair tickets
  lists Active, Needs review (maintenance without a ticket) and Resolved, with search.
- Schema v8 adds `repair_tickets` and `repair_events` only; existing rows are untouched.
  Repair records are local to the device; cloud repair sync, cost reports and printing remain pending.

### Software licenses — build 55 candidate

- Rebuilds the 1.x Licenses tab natively under More → Software licenses: name, vendor, the five
  original categories, purchased and used seats (used ≤ purchased), annual cost and renewal date,
  with a seats-in-use and annual-cost summary and per-license utilization bar.
- Goes beyond 1.x add-only: exact-revision edit, archive/restore, notes, and renewal warnings
  (expired, or due within 30 days) counted in the summary. Dates are strict yyyy-MM-dd and stored
  with Western digits; Arabic-Indic input is accepted.
- Schema v9 adds `software_licenses` only. License keys are deliberately not stored until a
  protected design exists; seat assignment to people, renewal notifications and cloud sync remain
  pending. Legacy 1.x license records are never read.

## Build 56 (2.0.0-alpha13): reservations

- More → Reservations: book an available device for an employee or department with inclusive pickup/return dates.
- Overlapping bookings for the same device are flagged in the form and rejected by the repository.
- Devices must be in stock with no custody, archive or open repair. A booking never changes the asset.
- Reschedule and cancel use exact revisions. "Mark handed over" requires the device to be in signed custody inside the booking window.
- Upcoming/History tabs, search, and a pickup-window-open count. Stored locally (Room v10, `asset_reservations`); cloud sync not enabled.
- Next: loans (return-by dates, extensions, signed return) integrated with custody.

## Build 57 (2.0.0-alpha14): loans

- More → Loans: every device out on signed custody, with an optional return-by date (quick +7/+14/+30 days).
- Extending a date later counts as an extension (limit 20); the first agreed date is kept. Exact-revision writes.
- Overdue and due-within-3-days counts. Overdue devices are listed first.
- Devices go out and come back only through Custody with signatures; a loan never changes the asset or custody lock.
- Returned tab compares the signed RETURN event with the due date (on time / N days late). Stored locally (Room v11, `custody_loans`).

## Build 58 (2.0.0-alpha15): consumables and reminders

- More → Consumables: items per location with minimum stock, stock in/out (never below zero), change minimum, low-stock filter and immutable movement history (Room v12: `consumables`, `stock_movements`).
- More → Reminders: one read-only list of pickups within 7 days, overdue/due-soon loans, license renewals and low stock, sorted by urgency, each opening its screen.
- Warranty reminders need asset purchase/warranty fields, which come with the asset financials increment.

## Build 59 (in progress, not published)

- Device purchase details (local `asset_financials`, Room v13): purchase date, warranty, cost, residual value, lifespan; straight-line book value on device details; warranty reminders (60 days ahead, 30 days after expiry); dashboard value and warranty card.
- More → Data and backup: CSV export (formula-safe, UTF-8 BOM), template, CSV import with full preview and row-level problems, existing tags skipped, assigned devices refused (custody first), financials imported with devices.
- Workspace backup file (JSON, all 2.0 tables for the workspace from inventory, people and audit databases; outbox excluded) and restore into an empty workspace only, devices re-created through the sync outbox.
- More menu regrouped into Operations and Data and backup rows with descriptions.

## Build 60 work (not published)

- License seats assigned to named people (`license_seats`, Room v14); assigning moves used seats in the same transaction; the license form cannot drop used seats below named assignments.
- Inventory "Warranty ending" filter chip (expiring within 60 days or expired).
- Hardware specifications and notes per device (`asset_specs`, Room v15): processor, RAM, storage, OS, MAC, IP, department, notes, with MAC/IP validation; included in CSV export/import and backups.
- Getting-started guide card on an empty home screen with a shortcut to CSV import.
- Account restore now imports 1.x purchase details (purchase date, cost, residual value, lifespan, warranty) from the synced device documents into local `asset_financials`, only for devices without local purchase details; 2.0 empty defaults are ignored.
- Sending purchase details or the other new features to the cloud needs Firestore rule changes (the deployed 2.0 rules only allow tag, serial, manufacturer, model, location and category edits). Not done from the app to avoid rejected uploads blocking a device's sync chain.

## Cloud sync for feature records (in progress)

- Firestore policy (`firestore-check/rules-v2.mjs`): `trackoraV2/{uid}/records/{table}-{sha256(key)}` owner-only documents with opaque JSON rows, allowed table list, tombstones instead of deletes; emulator tests in `isolation.mjs`.
- App: `FeatureSync` three-way merge per row against `record_sync_state` (Room v16); runs after each device sync pass, best effort, never blocks device sync. Device uploads stay debug-only until the 2.0 rules are published to the production project.

## Production Firestore rules (published 2026-12-20 06:40 UTC)

- Database `ai-studio-trackoraenterpri-96851ecb-0a6a-4422-b208-49cb29e18e48`, release `cloud.firestore/<database>`.
- New ruleset `c9c2277f-43a2-408a-ad44-1491a3fc40d7` = `firestore.production.rules` (sha256 6ae132b5…7281): the previous live rules unchanged (verified byte-identical to `firestore.rules`, sha256 0b750075…efdd) plus the generated 2.0 `trackoraV2` policy with `records`.
- Rollback: re-point the release to ruleset `67da4072-124c-4871-b46b-8c89edaedeee`.
- Play builds now get the backend identifiers and enable device + feature sync for verified Google accounts.

## Production Firestore rules update (published 2026-12-20 07:54 UTC)

- Ruleset `783b67fa-3d1b-4b0c-b586-0a6d85cf425e` = `firestore.production.rules` (sha256 b6c5b4a8…4466): adds maintenance, reserved, retired and missing device statuses to the 2.0 policy; `in_use` stays custody-only. First 405 lines (1.x rules) verified identical to `firestore.rules`.
- Rollback: re-point the release to ruleset `c9c2277f-43a2-408a-ad44-1491a3fc40d7` (or `67da4072-124c-4871-b46b-8c89edaedeee` for the pre-2.0 rules).
- Build 60 (2.0.0-alpha17) is the first Play build with status sync, for two-phone sync testing.

## Languages (merged 2026-12-20)

- In-app language picker in Settings (phone language, English, Arabic, Spanish, French, Persian, Japanese); Android 13+ per-app language setting via `locales_config`.
- Spanish, French, Persian and Japanese are generated from `native-android/i18n/*.tsv` by `i18n/gen.py`, which checks keys and placeholders. Custody PDFs stay English/Arabic.
- Saved Views now reads its list directly when the dialog opens (no stuck "Loading"); the emulator test reads the clipboard with the runner's shell permission.

## Drive backup, archive sync, large screens (merged 2026-12-20)

- Google Drive backup (`DriveBackup.kt`, `DriveBackupWork.kt`, `DriveBackupPanel.kt`): `drive.file` scope only, "Trackora backups" folder, daily WorkManager job (network + battery not low), back up now, restore from Drive into an empty workspace; newest 10 kept, older ones trashed.
- Archive sync: cloud asset records carry `archived` / `archivedAt` (archivedAt == updatedAt while archived; 0 after restore; no edits while archived). Account archives now go through the outbox (OP_ARCHIVE / OP_RESTORE); phone-only markers from earlier builds still work.
- Downloads now apply other phones' status moves (not into or out of "assigned") and archive/restore. Build 60 only had the upload side for statuses.
- Large screens (>= 1024 dp): device list and details side by side.
- Production rules: ruleset `95d35ba7-7955-42ce-91af-79641d98458c` (`firestore.production.rules` sha256 0967b4c5…f21b), released 2026-12-20 10:12 UTC. Rollback: `783b67fa-3d1b-4b0c-b586-0a6d85cf425e`.
- Plans and paid features: 1.x only had a mock plan picker (no billing, no limits). Not ported; real Play Billing needs product and pricing decisions.

## Plans (merged 2026-12-20, build 61)

- Free: 25 active devices. Starter (`trackora_starter`, $9.99/month): 150. Pro (`trackora_pro`, $19.99/month): unlimited. Every feature in every plan; plans only limit adding devices. Nothing is hidden or deleted over a limit.
- Google Play Billing 7.1.1 (`PlayBilling.kt`); plan cached in `PlanStore`; enforced only in the Play app (`com.trackora.itassets`). Switching Starter/Pro uses WITH_TIME_PRORATION.
- To do in Play Console: set up the Google Payments merchant account, then create subscriptions `trackora_starter` and `trackora_pro`, each with one monthly auto-renewing base plan. No server-side purchase verification yet.
