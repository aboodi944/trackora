# Trackora 2.0 account-deletion runbook

This procedure applies only to account-associated data created in the isolated Trackora 2.0
namespace. It must never query, modify, import, or delete Trackora 1.x data.

1. Receive the request through the public deletion page and assign a case ID. Never place
   credentials, tokens, Firebase configuration, or customer records in this repository.
2. Verify control of the Google account through the approved authentication channel and record the
   exact Firebase UID in the private case system. Email address alone is not sufficient.
3. Resolve only Trackora 2.0 workspaces owned by that UID. Freeze new writes, revoke active tokens,
   and wait for token drain before producing the case plan.
4. Record a disposition for each known category: authentication profile, workspace membership,
   cloud inventory, pending mutations/tombstones, and operational records. Document any legally
   required retention instead of claiming it was deleted.
5. Obtain case-specific operator approval. Run `node --test guard.test.mjs`, then pass a synthetic
   redacted case to `buildDeletionPlan`. The guard is deliberately non-executable.
6. A reviewed live adapter must re-check UID ownership and the named Trackora 2.0 database at
   action time, delete in bounded batches, and emit counts only to the private case system.
7. Re-query the same 2.0 scope, confirm the expected records are absent, revoke the Firebase Auth
   account when requested, and send completion or retention details to the verified requester.

No live adapter is included yet. Until it is implemented and validated against synthetic fixtures,
the public page describes a verified request process and must not promise automatic deletion.
