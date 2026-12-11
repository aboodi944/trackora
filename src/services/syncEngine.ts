import { ITAsset, SoftwareLicense } from '../types/asset';

export const SYNC_DEVICE_ID_KEY = 'trackora_device_id_v1';
export const SYNC_OUTBOX_KEY = 'trackora_sync_outbox_v1';
export const SYNC_MIGRATION_LEDGER_KEY = 'trackora_sync_migrated_v1';
export const SYNC_LAST_SYNCED_KEY = 'trackora_last_synced_v1';
export const SYNC_CONFLICT_COUNT_KEY = 'trackora_conflict_count_v1';

export type SyncEntityType = 'asset' | 'license';

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export interface PendingSyncOp<T = ITAsset | SoftwareLicense> {
  opKey: string;
  entityType: SyncEntityType;
  entityId: string;
  action: 'upsert' | 'delete';
  baseVersion: number;
  payload: T;
  queuedAt: number;
  retryCount: number;
}

export interface ConflictResolutionResult<T extends ITAsset | SoftwareLicense> {
  outcome: 'clean' | 'converged' | 'conflict_preserved';
  primaryRecord: T;
  conflictCopy?: T;
}

function getDefaultStorage(): StorageLike | null {
  try {
    if (typeof window !== 'undefined' && window.localStorage) {
      return window.localStorage;
    }
  } catch {
    // Ignore storage unavailable
  }
  return null;
}

export function isValidStableId(id: unknown): id is string {
  return typeof id === 'string' && /^[a-zA-Z0-9_-]{1,128}$/.test(id);
}

function simpleHash(input: string): string {
  let h = 2166136261;
  for (let i = 0; i < input.length; i += 1) {
    h ^= input.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return (h >>> 0).toString(36);
}

export function generateStableId(prefix: 'ast' | 'lic' | 'dev'): string {
  if (typeof globalThis.crypto !== 'undefined' && typeof globalThis.crypto.randomUUID === 'function') {
    return `${prefix}-${globalThis.crypto.randomUUID().replace(/[^a-zA-Z0-9_-]/g, '')}`.slice(0, 64);
  }
  const rnd = Math.random().toString(36).slice(2, 10);
  return `${prefix}-${Date.now().toString(36)}-${rnd}`;
}

export function makeDeterministicMigratedId(
  prefix: 'ast' | 'lic',
  rawId: string | undefined,
  fallbackFingerprint: string
): string {
  const rawStr = typeof rawId === 'string' ? rawId.trim() : '';
  if (/^[a-zA-Z0-9_-]{1,128}$/.test(rawStr)) {
    return rawStr;
  }
  const source = rawStr.length > 0 ? rawStr : fallbackFingerprint;
  const cleaned = source.replace(/[^a-zA-Z0-9_-]/g, '-').replace(/-+/g, '-').replace(/^-|-$/g, '').slice(0, 32);
  const hash = simpleHash(source);
  return `${prefix}-${cleaned || 'rec'}-${hash}`.slice(0, 128);
}

export function makeConflictCopyId(entityId: string, deviceId: string, localVersion: number): string {
  const shortDev = deviceId.replace(/[^a-zA-Z0-9_-]/g, '').slice(-10) || 'dev';
  const base = entityId.slice(0, 80);
  return `${base}__conflict_${shortDev}_v${localVersion}`.slice(0, 128);
}

export function getOrCreateDeviceId(storage: StorageLike | null = getDefaultStorage()): string {
  if (!storage) return 'dev-ephemeral';
  try {
    const existing = storage.getItem(SYNC_DEVICE_ID_KEY);
    if (isValidStableId(existing)) return existing;
    const created = generateStableId('dev');
    storage.setItem(SYNC_DEVICE_ID_KEY, created);
    return created;
  } catch {
    return 'dev-ephemeral';
  }
}

export function normalizeAssetForSync(
  raw: ITAsset,
  deviceId: string,
  now = Date.now()
): ITAsset {
  const stableId = makeDeterministicMigratedId(
    'ast',
    raw.id,
    `${raw.tag || ''}|${raw.serialNumber || ''}|${raw.manufacturer || ''}|${raw.model || ''}|${raw.purchaseDate || ''}`
  );
  return {
    ...raw,
    id: stableId,
    tag: String(raw.tag || '').trim(),
    serialNumber: String(raw.serialNumber || '').trim(),
    model: String(raw.model || '').trim(),
    manufacturer: String(raw.manufacturer || '').trim(),
    category: raw.category || 'laptop',
    status: raw.status || 'available',
    location: String(raw.location || '').trim(),
    purchaseDate: raw.purchaseDate || new Date(now).toISOString().split('T')[0],
    purchaseCost: Number.isFinite(raw.purchaseCost) ? Math.max(0, raw.purchaseCost) : 0,
    residualValue: Number.isFinite(raw.residualValue) ? Math.max(0, raw.residualValue) : 0,
    lifespanMonths: Number.isFinite(raw.lifespanMonths) && raw.lifespanMonths >= 1 ? raw.lifespanMonths : 36,
    warrantyExpires: String(raw.warrantyExpires || ''),
    maintenanceHistory: Array.isArray(raw.maintenanceHistory) ? raw.maintenanceHistory.slice(0, 100) : [],
    custodyHistory: Array.isArray(raw.custodyHistory) ? raw.custodyHistory.slice(0, 100) : [],
    version: typeof raw.version === 'number' && raw.version >= 1 ? raw.version : 1,
    updatedAt: typeof raw.updatedAt === 'number' && raw.updatedAt >= 0 ? raw.updatedAt : now,
    updatedByDevice: isValidStableId(raw.updatedByDevice) ? raw.updatedByDevice : deviceId,
    deleted: Boolean(raw.deleted),
    ...(raw.deleted ? { deletedAt: typeof raw.deletedAt === 'number' ? raw.deletedAt : now } : {}),
  };
}

export function normalizeLicenseForSync(
  raw: SoftwareLicense,
  deviceId: string,
  now = Date.now()
): SoftwareLicense {
  const stableId = makeDeterministicMigratedId(
    'lic',
    raw.id,
    `${raw.name || ''}|${raw.vendor || ''}|${raw.licenseKey || ''}`
  );
  return {
    ...raw,
    id: stableId,
    name: String(raw.name || '').trim(),
    vendor: String(raw.vendor || '').trim(),
    category: raw.category || 'Security',
    totalSeats: Number.isFinite(raw.totalSeats) ? Math.max(0, raw.totalSeats) : 0,
    usedSeats: Number.isFinite(raw.usedSeats) ? Math.max(0, raw.usedSeats) : 0,
    annualCost: Number.isFinite(raw.annualCost) ? Math.max(0, raw.annualCost) : 0,
    renewalDate: String(raw.renewalDate || ''),
    licenseKey: String(raw.licenseKey || '').trim(),
    assignedUsers: Array.isArray(raw.assignedUsers) ? raw.assignedUsers.slice(0, 100) : [],
    version: typeof raw.version === 'number' && raw.version >= 1 ? raw.version : 1,
    updatedAt: typeof raw.updatedAt === 'number' && raw.updatedAt >= 0 ? raw.updatedAt : now,
    updatedByDevice: isValidStableId(raw.updatedByDevice) ? raw.updatedByDevice : deviceId,
    deleted: Boolean(raw.deleted),
    ...(raw.deleted ? { deletedAt: typeof raw.deletedAt === 'number' ? raw.deletedAt : now } : {}),
  };
}

export function loadOutbox(storage: StorageLike | null = getDefaultStorage()): PendingSyncOp[] {
  if (!storage) return [];
  try {
    const raw = storage.getItem(SYNC_OUTBOX_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export function saveOutbox(ops: PendingSyncOp[], storage: StorageLike | null = getDefaultStorage()): void {
  if (!storage) return;
  try {
    storage.setItem(SYNC_OUTBOX_KEY, JSON.stringify(ops));
  } catch {
    // Ignore quota errors
  }
}

export function enqueuePendingOp<T extends ITAsset | SoftwareLicense>(
  entityType: SyncEntityType,
  entityId: string,
  action: 'upsert' | 'delete',
  payload: T,
  baseVersion: number,
  storage: StorageLike | null = getDefaultStorage(),
  now = Date.now()
): PendingSyncOp[] {
  const opKey = `${entityType}:${entityId}`;
  const current = loadOutbox(storage);
  const existingIdx = current.findIndex((op) => op.opKey === opKey);

  if (existingIdx >= 0) {
    // Coalesce repeated offline mutations while keeping the original synced baseVersion
    const prev = current[existingIdx];
    current[existingIdx] = {
      ...prev,
      action,
      payload,
      queuedAt: now,
    };
  } else {
    current.push({
      opKey,
      entityType,
      entityId,
      action,
      baseVersion,
      payload,
      queuedAt: now,
      retryCount: 0,
    });
  }

  saveOutbox(current, storage);
  return current;
}

export function removePendingOp(
  opKey: string,
  storage: StorageLike | null = getDefaultStorage()
): PendingSyncOp[] {
  const next = loadOutbox(storage).filter((op) => op.opKey !== opKey);
  saveOutbox(next, storage);
  return next;
}

export function incrementPendingRetry(
  opKey: string,
  storage: StorageLike | null = getDefaultStorage()
): PendingSyncOp[] {
  const next = loadOutbox(storage).map((op) =>
    op.opKey === opKey ? { ...op, retryCount: (op.retryCount || 0) + 1 } : op
  );
  saveOutbox(next, storage);
  return next;
}

function loadMigrationLedger(storage: StorageLike | null = getDefaultStorage()): Record<string, string[]> {
  if (!storage) return {};
  try {
    const raw = storage.getItem(SYNC_MIGRATION_LEDGER_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? parsed : {};
  } catch {
    return {};
  }
}

function saveMigrationLedger(
  ledger: Record<string, string[]>,
  storage: StorageLike | null = getDefaultStorage()
): void {
  if (!storage) return;
  try {
    storage.setItem(SYNC_MIGRATION_LEDGER_KEY, JSON.stringify(ledger));
  } catch {
    // Ignore quota errors
  }
}

/**
 * Idempotent migration of existing offline records to stable IDs and the durable outbox for an account.
 * Re-running for the same (uid, opKey) does NOT duplicate records or pending operations.
 */
export function migrateOfflineRecordsForAccount(
  uid: string,
  assets: ITAsset[],
  licenses: SoftwareLicense[],
  deviceId: string,
  storage: StorageLike | null = getDefaultStorage(),
  now = Date.now()
): {
  migratedAssets: ITAsset[];
  migratedLicenses: SoftwareLicense[];
  newlyQueuedCount: number;
} {
  const ledger = loadMigrationLedger(storage);
  const alreadyMigrated = new Set<string>(ledger[uid] || []);

  const assetMap = new Map<string, ITAsset>();
  for (const raw of assets) {
    const norm = normalizeAssetForSync(raw, deviceId, now);
    if (!assetMap.has(norm.id)) {
      assetMap.set(norm.id, norm);
    }
  }
  const migratedAssets = Array.from(assetMap.values());

  const licenseMap = new Map<string, SoftwareLicense>();
  for (const raw of licenses) {
    const norm = normalizeLicenseForSync(raw, deviceId, now);
    if (!licenseMap.has(norm.id)) {
      licenseMap.set(norm.id, norm);
    }
  }
  const migratedLicenses = Array.from(licenseMap.values());

  let newlyQueuedCount = 0;

  for (const asset of migratedAssets) {
    const opKey = `asset:${asset.id}`;
    if (!alreadyMigrated.has(opKey)) {
      enqueuePendingOp(
        'asset',
        asset.id,
        asset.deleted ? 'delete' : 'upsert',
        asset,
        0,
        storage,
        now
      );
      alreadyMigrated.add(opKey);
      newlyQueuedCount += 1;
    }
  }

  for (const license of migratedLicenses) {
    const opKey = `license:${license.id}`;
    if (!alreadyMigrated.has(opKey)) {
      enqueuePendingOp(
        'license',
        license.id,
        license.deleted ? 'delete' : 'upsert',
        license,
        0,
        storage,
        now
      );
      alreadyMigrated.add(opKey);
      newlyQueuedCount += 1;
    }
  }

  ledger[uid] = Array.from(alreadyMigrated);
  saveMigrationLedger(ledger, storage);

  return {
    migratedAssets,
    migratedLicenses,
    newlyQueuedCount,
  };
}

function stripAssetSyncMeta(a: ITAsset): unknown {
  return {
    tag: a.tag,
    serialNumber: a.serialNumber,
    model: a.model,
    manufacturer: a.manufacturer,
    category: a.category,
    status: a.status,
    location: a.location,
    assignedUser: a.assignedUser || '',
    assignedEmail: a.assignedEmail || '',
    department: a.department || '',
    purchaseDate: a.purchaseDate,
    purchaseCost: a.purchaseCost,
    residualValue: a.residualValue,
    lifespanMonths: a.lifespanMonths,
    warrantyExpires: a.warrantyExpires,
    processor: a.processor || '',
    ram: a.ram || '',
    storage: a.storage || '',
    operatingSystem: a.operatingSystem || '',
    macAddress: a.macAddress || '',
    ipAddress: a.ipAddress || '',
    notes: a.notes || '',
    lastAuditedDate: a.lastAuditedDate || '',
    maintenanceHistory: a.maintenanceHistory || [],
    custodyHistory: a.custodyHistory || [],
    deleted: Boolean(a.deleted),
  };
}

function stripLicenseSyncMeta(l: SoftwareLicense): unknown {
  return {
    name: l.name,
    vendor: l.vendor,
    category: l.category,
    totalSeats: l.totalSeats,
    usedSeats: l.usedSeats,
    annualCost: l.annualCost,
    renewalDate: l.renewalDate,
    licenseKey: l.licenseKey,
    assignedUsers: l.assignedUsers || [],
    deleted: Boolean(l.deleted),
  };
}

export function areRecordsSemanticallyEqual(
  entityType: SyncEntityType,
  a: ITAsset | SoftwareLicense,
  b: ITAsset | SoftwareLicense
): boolean {
  const normA = entityType === 'asset' ? stripAssetSyncMeta(a as ITAsset) : stripLicenseSyncMeta(a as SoftwareLicense);
  const normB = entityType === 'asset' ? stripAssetSyncMeta(b as ITAsset) : stripLicenseSyncMeta(b as SoftwareLicense);
  return JSON.stringify(normA) === JSON.stringify(normB);
}

/**
 * Resolves local pending mutation vs remote snapshot.
 * If remote advanced past baseVersion with different content, preserves BOTH edits:
 * - remote stays on the primary ID
 * - local edit is preserved as a deterministic conflict copy sibling
 */
export function resolveConflictPreservingBoth<T extends ITAsset | SoftwareLicense>(
  entityType: SyncEntityType,
  localRecord: T,
  baseVersion: number,
  remoteRecord: T | null,
  deviceId: string,
  now = Date.now()
): ConflictResolutionResult<T> {
  if (!remoteRecord) {
    const nextVersion = Math.max(1, localRecord.version || 1);
    return {
      outcome: 'clean',
      primaryRecord: {
        ...localRecord,
        version: nextVersion,
        updatedAt: localRecord.updatedAt || now,
        updatedByDevice: localRecord.updatedByDevice || deviceId,
      },
    };
  }

  const remoteVersion = remoteRecord.version || 1;
  const localVersion = Math.max(1, localRecord.version || 1);

  if (remoteVersion <= baseVersion) {
    // No remote advance since our baseVersion: safe clean update
    return {
      outcome: 'clean',
      primaryRecord: {
        ...localRecord,
        version: remoteVersion + 1,
        updatedAt: Math.max(localRecord.updatedAt || now, now),
        updatedByDevice: deviceId,
      },
    };
  }

  // Remote has advanced beyond baseVersion
  if (areRecordsSemanticallyEqual(entityType, localRecord, remoteRecord)) {
    return {
      outcome: 'converged',
      primaryRecord: remoteRecord,
    };
  }

  // True conflict: preserve remote as primary and save local edit as a conflict copy
  const conflictId = makeConflictCopyId(localRecord.id, deviceId, localVersion);

  if (entityType === 'asset') {
    const localAsset = localRecord as ITAsset;
    const conflictNote = `[Sync Conflict Preserved · Local edit kept alongside ${localAsset.tag}]`;
    const mergedNotes = localAsset.notes
      ? `${localAsset.notes}\n${conflictNote}`
      : conflictNote;
    const conflictCopy: ITAsset = {
      ...localAsset,
      id: conflictId,
      tag: localAsset.tag.endsWith('-CONFLICT') ? localAsset.tag : `${localAsset.tag}-CONFLICT`,
      notes: mergedNotes,
      deleted: false,
      deletedAt: null,
      version: 1,
      updatedAt: now,
      updatedByDevice: deviceId,
      conflictCopyOf: localRecord.id,
      conflictDetectedAt: now,
    };
    return {
      outcome: 'conflict_preserved',
      primaryRecord: remoteRecord,
      conflictCopy: conflictCopy as T,
    };
  }

  const localLicense = localRecord as SoftwareLicense;
  const conflictCopy: SoftwareLicense = {
    ...localLicense,
    id: conflictId,
    name: localLicense.name.endsWith('(Conflict Copy)')
      ? localLicense.name
      : `${localLicense.name} (Conflict Copy)`,
    deleted: false,
    deletedAt: null,
    version: 1,
    updatedAt: now,
    updatedByDevice: deviceId,
    conflictCopyOf: localRecord.id,
    conflictDetectedAt: now,
  };

  return {
    outcome: 'conflict_preserved',
    primaryRecord: remoteRecord,
    conflictCopy: conflictCopy as T,
  };
}

/**
 * Merges incoming remote records with local state while respecting:
 * 1) pending local outbox edits (never overwritten before flush)
 * 2) deletion tombstones (`deleted: true` stays deleted unless resurrected by a newer edit)
 */
export function mergeRemoteWithLocal<T extends ITAsset | SoftwareLicense>(
  entityType: SyncEntityType,
  localItems: T[],
  remoteItems: T[],
  pendingOps: PendingSyncOp[]
): T[] {
  const pendingIds = new Set(
    pendingOps.filter((op) => op.entityType === entityType).map((op) => op.entityId)
  );
  const merged = new Map<string, T>();

  for (const local of localItems) {
    merged.set(local.id, local);
  }

  for (const remote of remoteItems) {
    if (pendingIds.has(remote.id)) {
      // Keep pending local edit in place until transaction reconciliation finishes
      continue;
    }

    const existing = merged.get(remote.id);
    if (!existing) {
      merged.set(remote.id, remote);
      continue;
    }

    const remoteVer = remote.version || 1;
    const localVer = existing.version || 1;
    const remoteTs = remote.updatedAt || 0;
    const localTs = existing.updatedAt || 0;

    if (remoteVer > localVer || (remoteVer === localVer && remoteTs >= localTs)) {
      merged.set(remote.id, remote);
    }
  }

  return Array.from(merged.values());
}
