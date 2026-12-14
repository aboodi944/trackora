import {
  collection,
  doc,
  getDocFromServer,
  getDocs,
  getDocsFromServer,
  onSnapshot,
  query,
  runTransaction,
  serverTimestamp,
  where,
  deleteField,
} from 'firebase/firestore';
import { User } from 'firebase/auth';
import { auth, db } from './firebaseAuth';
import { ITAsset, SoftwareLicense } from '../types/asset';
import {
  PendingSyncOp,
  getConflictCountStorageKey,
  getLastSyncedStorageKey,
  getNextRetryDelayMs,
  getNetworkRetryDelayMs,
  incrementPendingRetry,
  isValidStableId,
  loadOutbox,
  mergeRemoteWithLocal,
  normalizeAssetForSync,
  normalizeLicenseForSync,
  acknowledgeUpload,
  isCurrentUpload,
  areRecordsSemanticallyEqual,
  resolveConflictPreservingBoth,
  stripUndefinedDeep,
} from './syncEngine';

export enum OperationType {
  CREATE = 'create',
  UPDATE = 'update',
  DELETE = 'delete',
  LIST = 'list',
  GET = 'get',
  WRITE = 'write',
}

export interface FirestoreErrorInfo {
  error: string;
  operationType: OperationType;
  path: string | null;
  authInfo: {
    userId?: string | null;
    email?: string | null;
    emailVerified?: boolean | null;
    isAnonymous?: boolean | null;
    tenantId?: string | null;
    providerInfo?: {
      providerId?: string | null;
      email?: string | null;
    }[];
  };
}

export function handleFirestoreError(
  error: unknown,
  operationType: OperationType,
  path: string | null
): never {
  const errInfo: FirestoreErrorInfo = {
    error: error instanceof Error ? error.message : String(error),
    authInfo: {
      userId: auth.currentUser?.uid,
      email: auth.currentUser?.email,
      emailVerified: auth.currentUser?.emailVerified,
      isAnonymous: auth.currentUser?.isAnonymous,
      tenantId: auth.currentUser?.tenantId,
      providerInfo:
        auth.currentUser?.providerData?.map((provider) => ({
          providerId: provider.providerId,
          email: provider.email,
        })) || [],
    },
    operationType,
    path,
  };
  console.error('Firestore Error:', JSON.stringify(errInfo));
  throw new Error(JSON.stringify(errInfo));
}

export function isPermissionOrRuleError(err: unknown): boolean {
  const msg = (err instanceof Error ? err.message : String(err)).toLowerCase();
  return msg.includes('permission') || msg.includes('insufficient') || msg.includes('permission-denied');
}

export function isTransientNetworkError(err: unknown): boolean {
  const msg = (err instanceof Error ? err.message : String(err)).toLowerCase();
  return (
    msg.includes('unavailable') ||
    msg.includes('offline') ||
    msg.includes('network') ||
    msg.includes('deadline') ||
    msg.includes('failed to get document') ||
    msg.includes('aborted')
  );
}

export function buildFirestoreAssetWriteData(
  rawAsset: ITAsset,
  uid: string,
  isUpdate: boolean
): Record<string, unknown> {
  const asset = normalizeAssetForSync({ ...rawAsset, ownerUid: uid }, rawAsset.updatedByDevice || 'dev-unknown');

  const optionalString = (val?: string) =>
    val && val.trim().length > 0 ? val.trim() : isUpdate ? deleteField() : undefined;

  const base: Record<string, unknown> = {
    id: asset.id,
    ownerUid: uid,
    tag: asset.tag,
    serialNumber: asset.serialNumber,
    model: asset.model,
    manufacturer: asset.manufacturer,
    category: asset.category,
    status: asset.status,
    location: asset.location,
    purchaseDate: asset.purchaseDate,
    purchaseCost: asset.purchaseCost,
    residualValue: asset.residualValue,
    lifespanMonths: asset.lifespanMonths,
    warrantyExpires: asset.warrantyExpires,
    maintenanceHistory: stripUndefinedDeep((asset.maintenanceHistory || []).slice(0, 100)),
    custodyHistory: stripUndefinedDeep((asset.custodyHistory || []).slice(0, 100)),
    // Keep legacy asset documents unchanged until their first reservation.
    ...(asset.reservations ? { reservations: stripUndefinedDeep(asset.reservations) } : {}),
    version: asset.version || 1,
    updatedAt: asset.updatedAt || Date.now(),
    updatedByDevice: isValidStableId(asset.updatedByDevice) ? asset.updatedByDevice : 'dev-unknown',
    deleted: Boolean(asset.deleted),
    serverUpdatedAt: serverTimestamp(),
  };

  if (!isUpdate) {
    base.serverCreatedAt = serverTimestamp();
  }

  const optStrings: [string, string | undefined][] = [
    ['assignedUser', asset.assignedUser],
    ['assignedEmail', asset.assignedEmail],
    ['department', asset.department],
    ['processor', asset.processor],
    ['ram', asset.ram],
    ['storage', asset.storage],
    ['operatingSystem', asset.operatingSystem],
    ['macAddress', asset.macAddress],
    ['ipAddress', asset.ipAddress],
    ['notes', asset.notes],
    ['lastAuditedDate', asset.lastAuditedDate],
  ];

  for (const [key, val] of optStrings) {
    const resolved = optionalString(val);
    if (resolved !== undefined) base[key] = resolved;
    else if (isUpdate && !asset.deleted && (key === 'assignedUser' || key === 'assignedEmail' || key === 'department')) base[key] = deleteField();
  }

  if (typeof asset.deletedAt === 'number') {
    base.deletedAt = asset.deletedAt;
  } else if (isUpdate) {
    base.deletedAt = deleteField();
  }

  if (asset.conflictCopyOf && isValidStableId(asset.conflictCopyOf)) {
    base.conflictCopyOf = asset.conflictCopyOf;
    base.conflictDetectedAt = asset.conflictDetectedAt || Date.now();
  } else if (isUpdate) {
    base.conflictCopyOf = deleteField();
    base.conflictDetectedAt = deleteField();
  }

  return base;
}

export function buildFirestoreLicenseWriteData(
  rawLicense: SoftwareLicense,
  uid: string,
  isUpdate: boolean
): Record<string, unknown> {
  const license = normalizeLicenseForSync(
    { ...rawLicense, ownerUid: uid },
    rawLicense.updatedByDevice || 'dev-unknown'
  );

  const base: Record<string, unknown> = {
    id: license.id,
    ownerUid: uid,
    name: license.name,
    vendor: license.vendor,
    category: license.category,
    totalSeats: license.totalSeats,
    usedSeats: license.usedSeats,
    annualCost: license.annualCost,
    renewalDate: license.renewalDate,
    licenseKey: license.licenseKey,
    assignedUsers: (license.assignedUsers || []).slice(0, 100),
    version: license.version || 1,
    updatedAt: license.updatedAt || Date.now(),
    updatedByDevice: isValidStableId(license.updatedByDevice) ? license.updatedByDevice : 'dev-unknown',
    deleted: Boolean(license.deleted),
    serverUpdatedAt: serverTimestamp(),
  };

  if (!isUpdate) {
    base.serverCreatedAt = serverTimestamp();
  }

  if (typeof license.deletedAt === 'number') {
    base.deletedAt = license.deletedAt;
  } else if (isUpdate) {
    base.deletedAt = deleteField();
  }

  if (license.conflictCopyOf && isValidStableId(license.conflictCopyOf)) {
    base.conflictCopyOf = license.conflictCopyOf;
    base.conflictDetectedAt = license.conflictDetectedAt || Date.now();
  } else if (isUpdate) {
    base.conflictCopyOf = deleteField();
    base.conflictDetectedAt = deleteField();
  }

  return base;
}

export async function syncUserProfileDoc(user: User, deviceId: string): Promise<void> {
  if (!user.emailVerified) return;
  const profilePath = `users/${user.uid}`;
  const ref = doc(db, 'users', user.uid);
  try {
    await runTransaction(db, async (tx) => {
      const snap = await tx.get(ref);
      const now = Date.now();
      const base = {
        uid: user.uid,
        email: (user.email || '').slice(0, 320),
        ...(user.displayName ? { displayName: user.displayName.slice(0, 160) } : {}),
        ...(user.photoURL ? { photoURL: user.photoURL.slice(0, 1024) } : {}),
        lastDeviceId: isValidStableId(deviceId) ? deviceId : 'dev-unknown',
        updatedAt: now,
        serverUpdatedAt: serverTimestamp(),
      };
      if (!snap.exists()) {
        tx.set(ref, { ...base, serverCreatedAt: serverTimestamp() });
      } else {
        tx.update(ref, base);
      }
    });
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, profilePath);
  }
}

export async function syncWorkspaceCurrencyDoc(
  uid: string,
  currencyCode: string,
  deviceId: string, manual = false
): Promise<string> {
  if (!isValidStableId(uid) || !/^[A-Z]{3}$/.test(currencyCode)) throw new Error('Invalid currency');
  const path = `users/${uid}/settings/currency`;
  const ref = doc(db, 'users', uid, 'settings', 'currency');
  try {
    return await runTransaction(db, async (tx) => {
      const snap = await tx.get(ref);
      if (snap.exists() && (!manual || snap.data().currencyCode === currencyCode)) return String(snap.data().currencyCode);
      const now = Date.now();
      const payload: Record<string, unknown> = {
        currencyCode,
        updatedAt: now,
        updatedByDevice: isValidStableId(deviceId) ? deviceId : 'dev-unknown',
        serverUpdatedAt: serverTimestamp(),
      };
      if (!snap.exists()) {
        tx.set(ref, { ...payload, serverCreatedAt: serverTimestamp() });
      } else {
        tx.update(ref, payload);
      }
      return currencyCode;
    });
  } catch (err) {
    console.warn(`[Trackora Currency] Failed to sync currency setting to ${path}:`, err);
    throw err;
  }
}

export async function fetchWorkspaceCurrencyDoc(uid: string): Promise<string | null> {
  if (!isValidStableId(uid)) return null;
  const ref = doc(db, 'users', uid, 'settings', 'currency');
  try {
    const snap = await getDocFromServer(ref);
    if (snap.exists()) {
      const data = snap.data();
      if (typeof data.currencyCode === 'string' && /^[A-Z]{3}$/.test(data.currencyCode)) {
        return data.currencyCode;
      }
    }
  } catch {
    // If offline or rule error, ignore
  }
  return null;
}

export function buildOwnerCollectionQuery(uid: string, subCol: 'assets' | 'licenses') {
  return query(collection(db, `users/${uid}/${subCol}`), where('ownerUid', '==', uid));
}

export async function fetchRemoteCollectionsForAccount(
  uid: string,
  deviceId: string
): Promise<{ assets: ITAsset[]; licenses: SoftwareLicense[]; fromServer: boolean }> {
  const assetsPath = `users/${uid}/assets`;

  const assetsQuery = buildOwnerCollectionQuery(uid, 'assets');
  const licensesQuery = buildOwnerCollectionQuery(uid, 'licenses');

  let fromServer = true;
  let assetSnap;
  let licenseSnap;

  try {
    [assetSnap, licenseSnap] = await Promise.all([
      getDocsFromServer(assetsQuery),
      getDocsFromServer(licensesQuery),
    ]);
  } catch (serverErr) {
    if (isPermissionOrRuleError(serverErr)) {
      handleFirestoreError(serverErr, OperationType.LIST, assetsPath);
    }
    fromServer = false;
    try {
      [assetSnap, licenseSnap] = await Promise.all([getDocs(assetsQuery), getDocs(licensesQuery)]);
    } catch (fallbackErr) {
      handleFirestoreError(fallbackErr, OperationType.LIST, assetsPath);
    }
  }

  const assets = assetSnap.docs.map((d) =>
    normalizeAssetForSync({ ...(d.data() as ITAsset), id: d.id, ownerUid: uid }, deviceId)
  );
  const licenses = licenseSnap.docs.map((d) =>
    normalizeLicenseForSync({ ...(d.data() as SoftwareLicense), id: d.id, ownerUid: uid }, deviceId)
  );

  return { assets, licenses, fromServer };
}

export async function flushPendingOutbox(
  uid: string,
  deviceId: string,
  options: {
    forceRetry?: boolean;
    isSessionCurrent?: () => boolean;
    onConflictRecord?: (entityType: 'asset' | 'license', record: ITAsset | SoftwareLicense) => void;
    onPrimaryReconciled?: (entityType: 'asset' | 'license', record: ITAsset | SoftwareLicense) => void;
  } = {}
): Promise<{
  flushedCount: number;
  conflictCount: number;
  remainingCount: number;
  nextRetryInMs: number | null;
  lastError: string | null;
}> {
  // A UID can become current again while an earlier session is still awaiting Firestore.
  const isActive = () => auth.currentUser?.uid === uid && (options.isSessionCurrent?.() ?? true);
  const ops = loadOutbox(undefined, uid);
  if (ops.length === 0) {
    return { flushedCount: 0, conflictCount: 0, remainingCount: 0, nextRetryInMs: null, lastError: null };
  }

  let flushedCount = 0;
  let conflictCount = 0;
  let lastError: string | null = null;
  const now = Date.now();
  const pause = getNetworkRetryDelayMs(ops, now);
  if (pause && !options.forceRetry) {
    return { flushedCount, conflictCount, remainingCount: ops.length, nextRetryInMs: pause,
      lastError: ops.find(op => op.networkRetry && op.nextRetryAt === now + pause)?.lastError ?? null };
  }
  let networkDelay = 0;

  for (const op of ops) {
    if (!isActive()) break;
    if (!isCurrentUpload(op, uid)) continue;
    if (!options.forceRetry && op.nextRetryAt && op.nextRetryAt > now && op.nextRetryAt - now <= 60_000) continue;
    if (op.payload.ownerUid && op.payload.ownerUid !== uid) {
      lastError = 'Pending change belongs to another account';
      incrementPendingRetry(op.opKey, undefined, uid, Date.now(), lastError);
      continue;
    }


    const subCol = op.entityType === 'asset' ? 'assets' : 'licenses';
    const docPath = `users/${uid}/${subCol}/${op.entityId}`;
    const docRef = doc(db, 'users', uid, subCol, op.entityId);

    try {
      const { reconciledPrimary, createdConflictCopy } = await runTransaction(db, async (tx) => {
        if (!isActive()) throw new Error('Account changed');
        let createdConflictCopy: ITAsset | SoftwareLicense | null = null;
        const snap = await tx.get(docRef);
        if (!isActive()) throw new Error('Account changed');
        const remote = snap.exists()
          ? op.entityType === 'asset'
            ? normalizeAssetForSync({ ...(snap.data() as ITAsset), id: snap.id, ownerUid: uid }, deviceId)
            : normalizeLicenseForSync({ ...(snap.data() as SoftwareLicense), id: snap.id, ownerUid: uid }, deviceId)
          : null;

        const localNormalized =
          op.entityType === 'asset'
            ? normalizeAssetForSync({ ...(op.payload as ITAsset), ownerUid: uid }, deviceId)
            : normalizeLicenseForSync({ ...(op.payload as SoftwareLicense), ownerUid: uid }, deviceId);

        const resolution = resolveConflictPreservingBoth(
          op.entityType,
          localNormalized,
          op.baseVersion,
          remote,
          deviceId
        );

        const reconciledPrimary = { ...resolution.primaryRecord, ownerUid: uid };

        if (resolution.outcome === 'clean') {
          const writeData =
            op.entityType === 'asset'
              ? buildFirestoreAssetWriteData(reconciledPrimary as ITAsset, uid, snap.exists())
              : buildFirestoreLicenseWriteData(reconciledPrimary as SoftwareLicense, uid, snap.exists());
          if (snap.exists()) tx.update(docRef, writeData);
          else tx.set(docRef, writeData);
        } else if (resolution.outcome === 'conflict_preserved' && resolution.conflictCopy) {
          // A replay must never replace an edited conflict copy, even after a lost acknowledgement.
          const copy = resolution.conflictCopy;
          for (let slot = 0; slot < 8; slot++) {
            const id = slot === 0 ? copy.id : copy.id.slice(0, 124) + '_' + slot;
            if (id === op.entityId) continue;
            const ref = doc(db, 'users', uid, subCol, id);
            const prior = await tx.get(ref);
            if (!isActive()) throw new Error('Account changed');
            if (prior.exists()) {
              const data = prior.data();
              if (data.ownerUid === uid && data.conflictCopyOf === op.entityId &&
                  areRecordsSemanticallyEqual(op.entityType, copy, data as ITAsset | SoftwareLicense)) {
                createdConflictCopy = { ...data, id, ownerUid: uid } as ITAsset | SoftwareLicense;
                break;
              }
              continue;
            }
            createdConflictCopy = { ...copy, id, ownerUid: uid };
            const write = op.entityType === 'asset'
              ? buildFirestoreAssetWriteData(createdConflictCopy as ITAsset, uid, false)
              : buildFirestoreLicenseWriteData(createdConflictCopy as SoftwareLicense, uid, false);
            tx.set(ref, write);
            break;
          }
          if (!createdConflictCopy) throw new Error('Conflict copies need review. Local change is still queued.');
        }
        return { reconciledPrimary, createdConflictCopy };
      });

      if (!isActive()) break;
      const current = acknowledgeUpload(op, uid, createdConflictCopy ? null : reconciledPrimary.version ?? null);
      if (current && options.onPrimaryReconciled) {
        options.onPrimaryReconciled(op.entityType, reconciledPrimary);
      }
      if (createdConflictCopy) {
        conflictCount += 1;
        if (options.onConflictRecord) {
          options.onConflictRecord(op.entityType, createdConflictCopy);
        }
      }

      flushedCount += 1;
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err);
      if (!isActive()) break;
      if (!isCurrentUpload(op, uid)) continue;
      lastError = message;
      const code = String((err as { code?: string } | null)?.code ?? '');
      const transient = isTransientNetworkError(err) ||
        /^(firestore\/)?(resource-exhausted|unavailable|deadline-exceeded|aborted)$/.test(code) ||
        (typeof navigator !== 'undefined' && !navigator.onLine);
      const failedAt = Date.now();
      const updated = incrementPendingRetry(op.opKey, undefined, uid, failedAt, message, transient);

      if (isPermissionOrRuleError(err)) {
        handleFirestoreError(err, OperationType.WRITE, docPath);
      }

      // Transient network/offline error: pause remaining queue and schedule automatic retry
      if (transient) {
        // Also bound this timer if the device cannot persist new retry metadata.
        networkDelay = getNetworkRetryDelayMs(updated, failedAt) || 2000;
        break;
      }
    }
  }

  const remaining = loadOutbox(undefined, uid);
  const syncedKey = getLastSyncedStorageKey(uid);
  const conflictKey = getConflictCountStorageKey(uid);

  if (isActive() && remaining.length === 0) {
    try {
      localStorage.setItem(syncedKey, String(Date.now()));
    } catch {
      // Ignore
    }
  }

  if (isActive() && conflictCount > 0) {
    try {
      const prev = parseInt(localStorage.getItem(conflictKey) || '0', 10) || 0;
      localStorage.setItem(conflictKey, String(prev + conflictCount));
    } catch {
      // Ignore
    }
  }

  return {
    flushedCount,
    conflictCount,
    remainingCount: remaining.length,
    nextRetryInMs: remaining.length ? networkDelay || getNextRetryDelayMs(remaining, Date.now()) : null,
    lastError,
  };
}

export function subscribeAccountCollections(
  uid: string,
  deviceId: string,
  callbacks: {
    getLocalAssets: () => ITAsset[];
    getLocalLicenses: () => SoftwareLicense[];
    onAssetsMerged: (merged: ITAsset[], confirmed: boolean) => void;
    onLicensesMerged: (merged: SoftwareLicense[], confirmed: boolean) => void;
    onSyncError: (errMsg: string) => void;
  }
): () => void {
  const assetsPath = `users/${uid}/assets`;
  const licensesPath = `users/${uid}/licenses`;

  const assetsQuery = buildOwnerCollectionQuery(uid, 'assets');
  const licensesQuery = buildOwnerCollectionQuery(uid, 'licenses');
  const syncedKey = getLastSyncedStorageKey(uid);

  const unsubAssets = onSnapshot(
    assetsQuery,
    (snapshot) => {
      const remoteAssets = snapshot.docs.map((d) =>
        normalizeAssetForSync({ ...(d.data() as ITAsset), id: d.id, ownerUid: uid }, deviceId)
      );
      const pending = loadOutbox(undefined, uid);
      const merged = mergeRemoteWithLocal('asset', callbacks.getLocalAssets(), remoteAssets, pending);
      const confirmed = !snapshot.metadata.fromCache && !snapshot.metadata.hasPendingWrites && pending.length === 0;
      callbacks.onAssetsMerged(merged, confirmed);
      if (!confirmed) return;
      try {
        localStorage.setItem(syncedKey, String(Date.now()));
      } catch {
        // Ignore
      }
    },
    (error) => {
      try {
        handleFirestoreError(error, OperationType.LIST, assetsPath);
      } catch (wrapped) {
        callbacks.onSyncError(wrapped instanceof Error ? wrapped.message : String(error));
      }
    }
  );

  const unsubLicenses = onSnapshot(
    licensesQuery,
    (snapshot) => {
      const remoteLicenses = snapshot.docs.map((d) =>
        normalizeLicenseForSync({ ...(d.data() as SoftwareLicense), id: d.id, ownerUid: uid }, deviceId)
      );
      const pending = loadOutbox(undefined, uid);
      const merged = mergeRemoteWithLocal('license', callbacks.getLocalLicenses(), remoteLicenses, pending);
      const confirmed = !snapshot.metadata.fromCache && !snapshot.metadata.hasPendingWrites && pending.length === 0;
      callbacks.onLicensesMerged(merged, confirmed);
      if (!confirmed) return;
      try {
        localStorage.setItem(syncedKey, String(Date.now()));
      } catch {
        // Ignore
      }
    },
    (error) => {
      try {
        handleFirestoreError(error, OperationType.LIST, licensesPath);
      } catch (wrapped) {
        callbacks.onSyncError(wrapped instanceof Error ? wrapped.message : String(error));
      }
    }
  );

  return () => {
    unsubAssets();
    unsubLicenses();
  };
}

export type { PendingSyncOp };
