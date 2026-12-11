# Trackora Firestore Security Specification

## 1. Data Invariants
1. **Strict Account Isolation**: Every user profile (`/users/{userId}`), asset (`/users/{userId}/assets/{assetId}`), and license (`/users/{userId}/licenses/{licenseId}`) belongs exclusively to `userId == request.auth.uid` with `request.auth.token.email_verified == true`.
2. **Identity & ID Integrity**: `ownerUid` in every asset and license document must equal `request.auth.uid` and remain immutable on updates. Document IDs `{userId}`, `{assetId}`, `{licenseId}` must match `^[a-zA-Z0-9_-]+$` and `<= 128` chars, and `data.id` must match the document ID.
3. **Temporal Integrity**: `serverCreatedAt` and `serverUpdatedAt` must equal `request.time` on creation; `serverCreatedAt` is immutable and `serverUpdatedAt == request.time` on every update.
4. **No Shadow Fields & Bounded Arrays**: Every document validates exact `hasAll` / `hasOnly` key allowlists, field types, numeric bounds, enum values, string `.size()` limits, and array `.size() <= 100` bounds.

## 2. Adversarial Payloads Blocked (`PERMISSION_DENIED`)
1. Unauthenticated read/list/write to `/users/{uid}/assets/{id}` or `/users/{uid}/licenses/{id}`.
2. Cross-account read/list/write (`request.auth.uid != userId`).
3. Unverified email account (`request.auth.token.email_verified == false`) attempting read/write.
4. Ownership spoofing (`incoming().ownerUid != request.auth.uid`).
5. Document ID poisoning (`assetId` > 128 chars or containing invalid characters).
6. Shadow / ghost field injection (`{ ..., "isAdmin": true }`).
7. Immutable field tampering on update (`changing ownerUid`, `id`, or `serverCreatedAt`).
8. Timestamp forgery (`incoming().serverUpdatedAt` set to past/future time instead of `request.time`).
9. Type confusion (`purchaseCost` as string or negative number, `deleted` as string).
10. Unbounded array exhaustion (`maintenanceHistory` or `custodyHistory` > 100 elements).
11. Unbounded string payload (`notes` > 4000 chars or `tag` > 80 chars).
12. Invalid category/status enum injection (`status: "hacked"`).
