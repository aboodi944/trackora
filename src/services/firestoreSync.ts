import {
  collection,
  doc,
  limit,
  onSnapshot,
  query,
  runTransaction,
  serverTimestamp,
  setDoc,
  where,
  deleteField,
} from 'firebase/firestore';
import { User } from 'firebase/auth';
import { auth, db } from './firebaseAuth';
import { ITAsset, SoftwareLicense } from '../types/asset';
import {
  PendingSyncOp,
  SYNC_CONFLICT_COUNT_KEY,
  SYNC_LAST_SYNCED_KEY,
  incrementPendingRetry,
  isValidStableId,
  loadOutbox,
  mergeRemoteWithLocal,
  normalizeAssetForSync,
  normalizeLicenseForSync,
  removePendingOp,
  resolveConflictPreservingBoth,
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

function buildFirestoreAssetWriteData(
  asset: ITAsset,
  uid: string,
  isUpdate: boolean
): Record<string, unknown> {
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
    maintenanceHistory: (asset.maintenanceHistory || []).slice(0, 100),
    custodyHistory: (asset.custodyHistory || []).slice(0, 100),
    version: asset.version || 1,
    updatedAt: asset.updatedAt || Date.now(),
    updatedByDevice: asset.updatedByDevice || 'dev-unknown',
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

function buildFirestoreLicenseWriteData(
  license: SoftwareLicense,
  uid: string,
  isUpdate: boolean
): Record<string, unknown> {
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
    updatedByDevice: license.updatedByDevice || 'dev-unknown',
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
        email: user.email || '',
        ...(user.displayName ? { displayName: user.displayName.slice(0, 160) } : {}),
        ...(user.photoURL ? { photoURL: user.photoURL.slice(0, 1024) } : {}),
        lastDeviceId: deviceId,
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

export async function flushPendingOutbox(
  uid: string,
  deviceId: string,
  onConflictRecord?: (entityType: 'asset' | 'license', record: ITAsset | SoftwareLicense) => void
): Promise<{ flushedCount: number; conflictCount: number; remainingCount: number }> {
  const ops = loadOutbox();
  if (ops.length === 0) {
    return { flushedCount: 0, conflictCount: 0, remainingCount: 0 };
  }

  let flushedCount = 0;
  let conflictCount = 0;

  for (const op of ops) {
    const subCol = op.entityType === 'asset' ? 'assets' : 'licenses';
    const docPath = `users/${uid}/${subCol}/${op.entityId}`;
    const docRef = doc(db, 'users', uid, subCol, op.entityId);

    try {
      await runTransaction(db, async (tx) => {
        const snap = await tx.get(docRef);
        const remote = snap.exists()
          ? (op.entityType === 'asset'
              ? normalizeAssetForSync(snap.data() as ITAsset, deviceId)
              : normalizeLicenseForSync(snap.data() as SoftwareLicense, deviceId))
          : null;

        const localNormalized =
          op.entityType === 'asset'
            ? normalizeAssetForSync(op.payload as ITAsset, deviceId)
            : normalizeLicenseForSync(op.payload as SoftwareLicense, deviceId);

        const resolution = resolveConflictPreservingBoth(
          op.entityType,
          localNormalized,
          op.baseVersion,
          remote,
          deviceId
        );

        if (resolution.outcome === 'clean') {
          const writeData =
            op.entityType === 'asset'
              ? buildFirestoreAssetWriteData(resolution.primaryRecord as ITAsset, uid, snap.exists())
              : buildFirestoreLicenseWriteData(resolution.primaryRecord as SoftwareLicense, uid, snap.exists());
          if (snap.exists()) {
            tx.update(docRef, writeData);
          } else {
            tx.set(docRef, writeData);
          }
        } else if (resolution.outcome === 'conflict_preserved' && resolution.conflictCopy) {
          const conflictId = resolution.conflictCopy.id;
          const conflictRef = doc(db, 'users', uid, subCol, conflictId);
          const conflictWrite =
            op.entityType === 'asset'
              ? buildFirestoreAssetWriteData(resolution.conflictCopy as ITAsset, uid, false)
              : buildFirestoreLicenseWriteData(resolution.conflictCopy as SoftwareLicense, uid, false);
          tx.set(conflictRef, conflictWrite);
          conflictCount += 1;
          if (onConflictRecord) {
            onConflictRecord(op.entityType, resolution.conflictCopy);
          }
        }
      });

      removePendingOp(op.opKey);
      flushedCount += 1;
    } catch (err) {
      incrementPendingRetry(op.opKey);
      const message = err instanceof Error ? err.message : String(err);
      if (message.toLowerCase().includes('permission') || message.toLowerCase().includes('insufficient')) {
        handleFirestoreError(err, OperationType.WRITE, docPath);
      }
      // Transient network/offline error: stop flush loop and retain durable outbox
      break;
    }
  }

  const remaining = loadOutbox();
  if (remaining.length === 0) {
    try {
      localStorage.setItem(SYNC_LAST_SYNCED_KEY, String(Date.now()));
    } catch {
      // Ignore
    }
  }

  if (conflictCount > 0) {
    try {
      const prev = parseInt(localStorage.getItem(SYNC_CONFLICT_COUNT_KEY) || '0', 10) || 0;
      localStorage.setItem(SYNC_CONFLICT_COUNT_KEY, String(prev + conflictCount));
    } catch {
      // Ignore
    }
  }

  return {
    flushedCount,
    conflictCount,
    remainingCount: remaining.length,
  };
}

export function subscribeAccountCollections(
  uid: string,
  deviceId: string,
  callbacks: {
    getLocalAssets: () => ITAsset[];
    getLocalLicenses: () => SoftwareLicense[];
    onAssetsMerged: (merged: ITAsset[]) => void;
    onLicensesMerged: (merged: SoftwareLicense[]) => void;
    onSyncError: (errMsg: string) => void;
  }
): () => void {
  const assetsPath = `users/${uid}/assets`;
  const licensesPath = `users/${uid}/licenses`;

  const assetsQuery = query(
    collection(db, assetsPath),
    where('ownerUid', '==', uid),
    limit(500)
  );
  const licensesQuery = query(
    collection(db, licensesPath),
    where('ownerUid', '==', uid),
    limit(500)
  );

  const unsubAssets = onSnapshot(
    assetsQuery,
    (snapshot) => {
      const remoteAssets = snapshot.docs.map((d) =>
        normalizeAssetForSync({ ...(d.data() as ITAsset), id: d.id }, deviceId)
      );
      const pending = loadOutbox();
      const merged = mergeRemoteWithLocal('asset', callbacks.getLocalAssets(), remoteAssets, pending);
      callbacks.onAssetsMerged(merged);
      try {
        localStorage.setItem(SYNC_LAST_SYNCED_KEY, String(Date.now()));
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
        normalizeLicenseForSync({ ...(d.data() as SoftwareLicense), id: d.id }, deviceId)
      );
      const pending = loadOutbox();
      const merged = mergeRemoteWithLocal('license', callbacks.getLocalLicenses(), remoteLicenses, pending);
      callbacks.onLicensesMerged(merged);
      try {
        localStorage.setItem(SYNC_LAST_SYNCED_KEY, String(Date.now()));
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

  // Touch setDoc import reference if needed or expose single-write helper cleanly
  void setDoc;

  return () => {
    unsubAssets();
    unsubLicenses();
  };
}

export type { PendingSyncOp };
