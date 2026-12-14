import { AssetCategory, AssetStatus, ITAsset, SoftwareLicense } from '../types/asset';

export const SYNC_DEVICE_ID_KEY = 'trackora_device_id_v1';
export const SYNC_OUTBOX_KEY = 'trackora_sync_outbox_v1'; // Legacy global outbox key (migrated cleanly)
export const SYNC_OUTBOX_PREFIX = 'trackora_sync_outbox_v2_';
export const SYNC_MIGRATION_LEDGER_KEY = 'trackora_sync_migrated_v1';
export const SYNC_LAST_SYNCED_KEY = 'trackora_last_synced_v1';
export const SYNC_LAST_SYNCED_PREFIX = 'trackora_last_synced_v1_';
export const SYNC_CONFLICT_COUNT_KEY = 'trackora_conflict_count_v1';
export const SYNC_CONFLICT_COUNT_PREFIX = 'trackora_conflict_count_v1_';

export const LEGACY_ASSETS_KEY = 'assetpulse_fleet_v1';
export const LEGACY_LICENSES_KEY = 'assetpulse_licenses_v1';
export const LOCAL_UNOWNED_ASSETS_KEY = 'trackora_local_assets_v1';
export const LOCAL_UNOWNED_LICENSES_KEY = 'trackora_local_licenses_v1';
export const ACCT_ASSETS_PREFIX = 'trackora_acct_assets_v1_';
export const ACCT_LICENSES_PREFIX = 'trackora_acct_licenses_v1_';
export const LEGACY_ADOPTED_KEY = 'trackora_legacy_adopted_v1';

export const LOCAL_WORKSPACE_SCOPE = 'local';

const VALID_ASSET_CATEGORIES = new Set<AssetCategory>([
  'laptop',
  'desktop',
  'server',
  'network',
  'monitor',
  'mobile',
  'peripheral',
]);

const VALID_ASSET_STATUSES = new Set<AssetStatus>([
  'in_use',
  'available',
  'maintenance',
  'reserved',
  'retired',
  'missing',
]);

const VALID_LICENSE_CATEGORIES = new Set<SoftwareLicense['category']>([
  'Productivity',
  'Security',
  'DevOps',
  'Design',
  'Infrastructure',
]);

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
  lastAttemptAt?: number;
  nextRetryAt?: number;
  networkRetry?: boolean;
  lastError?: string;
}

export interface ConflictResolutionResult<T extends ITAsset | SoftwareLicense> {
  outcome: 'clean' | 'converged' | 'conflict_preserved';
  primaryRecord: T;
  conflictCopy?: T;
}

export interface WorkspaceSnapshot {
  assets: ITAsset[];
  licenses: SoftwareLicense[];
  outbox: PendingSyncOp[];
  newlyMigratedCount: number;
  saveSuccess?: boolean;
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

function sanitizeScope(scope?: string | null): string {
  if (scope && isValidStableId(scope)) {
    return scope;
  }
  return LOCAL_WORKSPACE_SCOPE;
}

export function getOutboxStorageKey(scope?: string | null): string {
  return `${SYNC_OUTBOX_PREFIX}${sanitizeScope(scope)}`;
}

export function getLastSyncedStorageKey(uid?: string | null): string {
  return uid && isValidStableId(uid) ? `${SYNC_LAST_SYNCED_PREFIX}${uid}` : SYNC_LAST_SYNCED_KEY;
}

export function getConflictCountStorageKey(uid?: string | null): string {
  return uid && isValidStableId(uid) ? `${SYNC_CONFLICT_COUNT_PREFIX}${uid}` : SYNC_CONFLICT_COUNT_KEY;
}

function simpleHash(input: string): string {
  let h = 2166136261;
  for (let i = 0; i < input.length; i += 1) {
    h ^= input.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return (h >>> 0).toString(36);
}

function clampString(value: unknown, maxLen: number): string {
  if (value === null || value === undefined) return '';
  return String(value).trim().slice(0, maxLen);
}

function clampOptionalString(value: unknown, maxLen: number): string | undefined {
  const trimmed = clampString(value, maxLen);
  return trimmed.length > 0 ? trimmed : undefined;
}

export function stripUndefinedDeep<T>(value: T): T {
  if (Array.isArray(value)) {
    return value.map((item) => stripUndefinedDeep(item)) as unknown as T;
  }
  if (value !== null && typeof value === 'object') {
    const clean: Record<string, unknown> = {};
    for (const [key, val] of Object.entries(value as Record<string, unknown>)) {
      if (val !== undefined) {
        clean[key] = stripUndefinedDeep(val);
      }
    }
    return clean as T;
  }
  return value;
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

  const safeCategory: AssetCategory = (VALID_ASSET_CATEGORIES.has(raw.category) || (typeof raw.category === 'string' && raw.category.trim().length > 0 && raw.category.length <= 48 && raw.category.toLowerCase() !== 'all'))
    ? raw.category.trim()
    : 'laptop';
  const safeStatus: AssetStatus = VALID_ASSET_STATUSES.has(raw.status)
    ? raw.status
    : 'available';

  const maintenanceHistory = Array.isArray(raw.maintenanceHistory)
    ? raw.maintenanceHistory
        .filter((item): item is ITAsset['maintenanceHistory'][number] => Boolean(item) && typeof item === 'object')
        .slice(0, 100)
        .map((item) => stripUndefinedDeep(item))
    : [];

  const custodyHistory = Array.isArray(raw.custodyHistory)
    ? raw.custodyHistory
        .filter((item): item is ITAsset['custodyHistory'][number] => Boolean(item) && typeof item === 'object')
        .slice(0, 100)
        .map((item) => stripUndefinedDeep(item))
    : [];

  const lifespanNum = Number(raw.lifespanMonths);
  const clampedLifespan = Number.isFinite(lifespanNum)
    ? Math.min(600, Math.max(1, Math.round(lifespanNum)))
    : 36;

  const normalized: ITAsset = {
    ...raw,
    ...(raw.reservations !== undefined && !Array.isArray(raw.reservations) ? { reservations: [] } : {}),
    id: stableId,
    ...(isValidStableId(raw.ownerUid) ? { ownerUid: raw.ownerUid } : {}),
    tag: clampString(raw.tag, 80),
    serialNumber: clampString(raw.serialNumber, 128),
    model: clampString(raw.model, 160),
    manufacturer: clampString(raw.manufacturer, 120),
    category: safeCategory,
    status: safeStatus,
    location: clampString(raw.location, 200),
    assignedUser: clampOptionalString(raw.assignedUser, 160),
    assignedEmail: clampOptionalString(raw.assignedEmail, 320),
    department: clampOptionalString(raw.department, 80) as ITAsset['department'],
    purchaseDate: clampString(raw.purchaseDate || new Date(now).toISOString().split('T')[0], 32),
    purchaseCost: Number.isFinite(Number(raw.purchaseCost)) ? Math.max(0, Number(raw.purchaseCost)) : 0,
    residualValue: Number.isFinite(Number(raw.residualValue)) ? Math.max(0, Number(raw.residualValue)) : 0,
    lifespanMonths: clampedLifespan,
    warrantyExpires: clampString(raw.warrantyExpires, 32),
    processor: clampOptionalString(raw.processor, 120),
    ram: clampOptionalString(raw.ram, 64),
    storage: clampOptionalString(raw.storage, 64),
    operatingSystem: clampOptionalString(raw.operatingSystem, 120),
    macAddress: clampOptionalString(raw.macAddress, 64),
    ipAddress: clampOptionalString(raw.ipAddress, 64),
    notes: clampOptionalString(raw.notes, 4000),
    lastAuditedDate: clampOptionalString(raw.lastAuditedDate, 32),
    maintenanceHistory,
    custodyHistory,
    version: typeof raw.version === 'number' && raw.version >= 1 ? raw.version : 1,
    updatedAt: typeof raw.updatedAt === 'number' && raw.updatedAt >= 0 ? raw.updatedAt : now,
    updatedByDevice: isValidStableId(raw.updatedByDevice) ? raw.updatedByDevice : deviceId,
    deleted: Boolean(raw.deleted),
    ...(raw.deleted ? { deletedAt: typeof raw.deletedAt === 'number' ? raw.deletedAt : now } : {}),
  };

  if (!isValidStableId(raw.ownerUid)) {
    delete normalized.ownerUid;
  }
  if (!raw.deleted) {
    delete normalized.deletedAt;
  }
  if (!isValidStableId(raw.conflictCopyOf)) {
    delete normalized.conflictCopyOf;
    delete normalized.conflictDetectedAt;
  }

  return stripUndefinedDeep(normalized);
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

  const safeCategory: SoftwareLicense['category'] = VALID_LICENSE_CATEGORIES.has(raw.category)
    ? raw.category
    : 'Security';

  const assignedUsers = Array.isArray(raw.assignedUsers)
    ? raw.assignedUsers
        .map((u) => clampString(u, 160))
        .filter((u) => u.length > 0)
        .slice(0, 100)
    : [];

  const normalized: SoftwareLicense = {
    ...raw,
    id: stableId,
    ...(isValidStableId(raw.ownerUid) ? { ownerUid: raw.ownerUid } : {}),
    name: clampString(raw.name, 160),
    vendor: clampString(raw.vendor, 160),
    category: safeCategory,
    totalSeats: Number.isFinite(Number(raw.totalSeats)) ? Math.max(0, Number(raw.totalSeats)) : 0,
    usedSeats: Number.isFinite(Number(raw.usedSeats)) ? Math.max(0, Number(raw.usedSeats)) : 0,
    annualCost: Number.isFinite(Number(raw.annualCost)) ? Math.max(0, Number(raw.annualCost)) : 0,
    renewalDate: clampString(raw.renewalDate, 32),
    licenseKey: clampString(raw.licenseKey, 200),
    assignedUsers,
    version: typeof raw.version === 'number' && raw.version >= 1 ? raw.version : 1,
    updatedAt: typeof raw.updatedAt === 'number' && raw.updatedAt >= 0 ? raw.updatedAt : now,
    updatedByDevice: isValidStableId(raw.updatedByDevice) ? raw.updatedByDevice : deviceId,
    deleted: Boolean(raw.deleted),
    ...(raw.deleted ? { deletedAt: typeof raw.deletedAt === 'number' ? raw.deletedAt : now } : {}),
  };

  if (!isValidStableId(raw.ownerUid)) {
    delete normalized.ownerUid;
  }
  if (!raw.deleted) {
    delete normalized.deletedAt;
  }
  if (!isValidStableId(raw.conflictCopyOf)) {
    delete normalized.conflictCopyOf;
    delete normalized.conflictDetectedAt;
  }

  return stripUndefinedDeep(normalized);
}

function readJsonArray<T>(key: string, storage: StorageLike | null): T[] {
  if (!storage) return [];
  try {
    const raw = storage.getItem(key);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export type StorageErrorCallback = (key: string, error: unknown) => void;
let globalStorageErrorCallback: StorageErrorCallback | null = null;
let lastStorageError: { key: string; message: string; timestamp: number } | null = null;

export function onStorageError(callback: StorageErrorCallback | null): void {
  globalStorageErrorCallback = callback;
}

export function getLastStorageError(): { key: string; message: string; timestamp: number } | null {
  return lastStorageError;
}

export function clearLastStorageError(): void {
  lastStorageError = null;
}

export function writeJsonSafe(key: string, value: unknown, storage: StorageLike | null): boolean {
  if (!storage) return false;
  try {
    storage.setItem(key, JSON.stringify(value));
    return true;
  } catch (err: unknown) {
    const message = err instanceof Error ? err.message : 'Storage quota exceeded or storage unavailable';
    lastStorageError = {
      key,
      message,
      timestamp: Date.now(),
    };
    if (globalStorageErrorCallback) {
      globalStorageErrorCallback(key, err);
    }
    console.warn(`[Trackora Storage] Failed to write key "${key}":`, err);
    return false;
  }
}

// Claim the entire guest generation with one localStorage write before copying any
// data. A failed copy can be resumed by its owner without exposing it on sign-out.
const GUEST_ROUTE = 'trackora_guest_route_v1';
type GuestRoute = { active: number; pending: { generation: number; uid: string }[] };
function guestRoute(storage: StorageLike | null): GuestRoute {
  const raw = storage?.getItem(GUEST_ROUTE);
  if (raw == null) return {active: 0, pending: []};
  try {
    const route: GuestRoute = JSON.parse(raw);
    if (Number.isSafeInteger(route.active) && route.active > 0 && Array.isArray(route.pending) &&
        route.pending.every(p => isValidStableId(p.uid) && Number.isSafeInteger(p.generation) &&
          p.generation >= 0 && p.generation < route.active)) return route;
  } catch { /* Never reopen generation zero when ownership metadata is unreadable. */ }
  return {active: -1, pending: []};
}
function guestKey(key: string, generation: number): string {
  return generation === 0 ? key : key + ':' + generation;
}
function queueKey(scope: string, storage: StorageLike | null): string {
  const key = getOutboxStorageKey(scope);
  return scope === LOCAL_WORKSPACE_SCOPE ? guestKey(key, guestRoute(storage).active) : key;
}

export function loadOutbox(
  storage: StorageLike | null = getDefaultStorage(),
  scope: string = LOCAL_WORKSPACE_SCOPE
): PendingSyncOp[] {
  if (!storage) return [];
  // Only the explicit adoption flow may read the unscoped legacy queue.
  return readJsonArray<PendingSyncOp>(queueKey(scope, storage), storage);
}

export function saveOutbox(
  ops: PendingSyncOp[],
  storage: StorageLike | null = getDefaultStorage(),
  scope: string = LOCAL_WORKSPACE_SCOPE
): boolean {
  if (!storage) return false;
  return writeJsonSafe(queueKey(scope, storage), ops, storage);
}

export function enqueuePendingOp<T extends ITAsset | SoftwareLicense>(
  entityType: SyncEntityType,
  entityId: string,
  action: 'upsert' | 'delete',
  payload: T,
  baseVersion: number,
  storage: StorageLike | null = getDefaultStorage(),
  now = Date.now(),
  scope: string = LOCAL_WORKSPACE_SCOPE
): PendingSyncOp[] {
  const opKey = `${entityType}:${entityId}`;
  const current = readJsonArray<PendingSyncOp>(queueKey(scope, storage), storage);
  const existingIdx = current.findIndex((op) => op.opKey === opKey);

  if (existingIdx >= 0) {
    // Coalesce repeated offline mutations while keeping original synced baseVersion and clearing stale backoff
    const prev = current[existingIdx];
    current[existingIdx] = {
      ...prev,
      action,
      payload,
      queuedAt: now,
      nextRetryAt: prev.networkRetry ? prev.nextRetryAt : undefined,
      lastError: undefined,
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

  saveOutbox(current, storage, scope);
  return current;
}

// A queue key identifies the record, not the revision currently being uploaded.
export function isCurrentUpload(sent: PendingSyncOp, scope: string, storage: StorageLike | null = getDefaultStorage()): boolean {
  const current = loadOutbox(storage, scope).find(item => item.opKey === sent.opKey);
  return JSON.stringify(current) === JSON.stringify(sent);
}

export function acknowledgeUpload(
  sent: PendingSyncOp, scope: string, committedVersion: number | null,
  storage: StorageLike | null = getDefaultStorage()
): boolean {
  const queue = loadOutbox(storage, scope);
  const index = queue.findIndex(item => item.opKey === sent.opKey);
  if (index < 0) return false;
  const current = queue[index];
  const exact = JSON.stringify(current) === JSON.stringify(sent);
  if (exact) {
    queue.splice(index, 1);
  } else if (committedVersion !== null && committedVersion > sent.baseVersion &&
      current.baseVersion === sent.baseVersion && current.payload.ownerUid === scope &&
      sent.payload.ownerUid === scope && (current.payload.version ?? 0) > (sent.payload.version ?? 0)) {
    // Only advance past our own write. A conflict must still be resolved against the original base.
    queue[index] = { ...current, baseVersion: committedVersion, retryCount: 0,
      lastAttemptAt: undefined, nextRetryAt: undefined, networkRetry: undefined, lastError: undefined };
  } else return false;
  if (!saveOutbox(queue, storage, scope)) throw new Error('Unable to save pending sync changes');
  return exact;
}

export function removePendingOp(
  opKey: string,
  storage: StorageLike | null = getDefaultStorage(),
  scope: string = LOCAL_WORKSPACE_SCOPE
): PendingSyncOp[] {
  const next = readJsonArray<PendingSyncOp>(queueKey(scope, storage), storage).filter(
    (op) => op.opKey !== opKey
  );
  saveOutbox(next, storage, scope);
  return next;
}

export function computeRetryBackoffMs(retryCount: number): number {
  const clampedAttempt = Math.max(0, Math.min(retryCount - 1, 5));
  return Math.min(60_000, 2000 * Math.pow(2, clampedAttempt));
}

export function incrementPendingRetry(
  opKey: string,
  storage: StorageLike | null = getDefaultStorage(),
  scope: string = LOCAL_WORKSPACE_SCOPE,
  now = Date.now(),
  errorMessage?: string,
  networkRetry = false
): PendingSyncOp[] {
  const current = readJsonArray<PendingSyncOp>(queueKey(scope, storage), storage);
  const next = current.map((op) => {
    if (op.opKey !== opKey) return op;
    const retryCount = (op.retryCount || 0) + 1;
    const backoffMs = computeRetryBackoffMs(retryCount);
    return {
      ...op,
      retryCount,
      lastAttemptAt: now,
      nextRetryAt: now + backoffMs,
      networkRetry,
      ...(errorMessage ? { lastError: errorMessage.slice(0, 300) } : {}),
    };
  });
  saveOutbox(next, storage, scope);
  return next;
}

// One failed network request pauses the account's whole batch. Otherwise every
// untouched row schedules another immediate transaction during the same outage.
export function getNetworkRetryDelayMs(ops: PendingSyncOp[], now = Date.now()): number {
  let delay = 0;
  for (const op of ops) {
    if (!op.networkRetry || !op.nextRetryAt) continue;
    const remaining = op.nextRetryAt - now;
    // Ignore stale deadlines after a backwards clock change.
    if (remaining > delay && remaining <= 60_000) delay = remaining;
  }
  return delay;
}

export function getNextRetryDelayMs(ops: PendingSyncOp[], now = Date.now()): number | null {
  if (ops.length === 0) return null;
  const pause = getNetworkRetryDelayMs(ops, now);
  if (pause) return pause;
  let minDelay = Infinity;
  for (const op of ops) {
    if (!op.nextRetryAt || op.nextRetryAt <= now || op.nextRetryAt - now > 60_000) {
      return 0;
    }
    minDelay = Math.min(minDelay, op.nextRetryAt - now);
  }
  return Number.isFinite(minDelay) ? Math.max(500, minDelay) : null;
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
  writeJsonSafe(SYNC_MIGRATION_LEDGER_KEY, ledger, storage);
}

/**
 * Idempotent migration of existing offline records to stable IDs and the durable outbox for an account.
 * Only migrates records that belong to `uid` or have no owner (`!ownerUid`).
 * Re-running for the same (uid, opKey) does NOT duplicate records or pending operations.
 */
export function migrateOfflineRecordsForAccount(
  uid: string,
  assets: ITAsset[],
  licenses: SoftwareLicense[],
  deviceId: string,
  storage: StorageLike | null = getDefaultStorage(),
  now = Date.now(),
  pending = loadOutbox(storage, uid)
): {
  queueSaved: boolean;
  migratedAssets: ITAsset[];
  migratedLicenses: SoftwareLicense[];
  newlyQueuedCount: number;
} {
  const ledger = loadMigrationLedger(storage);
  const alreadyMigrated = new Set<string>(ledger[uid] || []);

  const assetMap = new Map<string, ITAsset>();
  for (const raw of assets) {
    if (raw.ownerUid && raw.ownerUid !== uid) {
      continue;
    }
    const norm = normalizeAssetForSync({ ...raw, ownerUid: uid }, deviceId, now);
    if (!assetMap.has(norm.id)) {
      assetMap.set(norm.id, norm);
    }
  }
  const migratedAssets = Array.from(assetMap.values());

  const licenseMap = new Map<string, SoftwareLicense>();
  for (const raw of licenses) {
    if (raw.ownerUid && raw.ownerUid !== uid) {
      continue;
    }
    const norm = normalizeLicenseForSync({ ...raw, ownerUid: uid }, deviceId, now);
    if (!licenseMap.has(norm.id)) {
      licenseMap.set(norm.id, norm);
    }
  }
  const migratedLicenses = Array.from(licenseMap.values());

  const queue = [...pending];
  const queued = new Set(queue.map(op => op.opKey));
  let newlyQueuedCount = 0;
  const stage = (entityType: SyncEntityType, payload: ITAsset | SoftwareLicense) => {
    const opKey = entityType + ':' + payload.id;
    if (alreadyMigrated.has(opKey)) return;
    alreadyMigrated.add(opKey);
    // Preserve newer edits and tombstones already present in the account queue.
    if (queued.has(opKey)) return;
    queue.push({
      opKey, entityType, entityId: payload.id, payload,
      action: payload.deleted ? 'delete' : 'upsert',
      baseVersion: 0, queuedAt: now, retryCount: 0,
    });
    queued.add(opKey);
    newlyQueuedCount++;
  };
  migratedAssets.forEach(asset => stage('asset', asset));
  migratedLicenses.forEach(license => stage('license', license));

  // A failed batch must leave the original guest workspace available for retry.
  if (queue.length && !saveOutbox(queue, storage, uid)) {
    return { queueSaved: false, migratedAssets: [], migratedLicenses: [], newlyQueuedCount: 0 };
  }
  ledger[uid] = Array.from(alreadyMigrated);
  saveMigrationLedger(ledger, storage);

  return {
    queueSaved: true,
    migratedAssets,
    migratedLicenses,
    newlyQueuedCount,
  };
}

/**
 * Loads the unowned local workspace (used before sign-in or after signing out).
 * Preserves legacy v1.5.5 data seamlessly without erasing any records.
 */
export function loadLocalUnownedWorkspace(
  deviceId: string,
  storage: StorageLike | null = getDefaultStorage(),
  now = Date.now()
): WorkspaceSnapshot {
  return readGuest(deviceId, storage, now, guestRoute(storage).active);
}

// A process can stop after the durable queue write but before the UI saves its
// snapshot. Replay only newer revisions in this partition, without acknowledging
// uploads, changing their base versions, or resetting retry metadata.
function recoverQueuedChanges(
  assets: ITAsset[], licenses: SoftwareLicense[], outbox: PendingSyncOp[],
  uid: string | undefined, deviceId: string, now: number
) {
  if (!outbox.length) return { assets, licenses, outbox };
  const assetIndex = new Map(assets.map((row, i) => [row.id, i] as const));
  const licenseIndex = new Map(licenses.map((row, i) => [row.id, i] as const));
  for (const op of outbox) {
    const row = op?.payload;
    if (!row || (row.ownerUid ?? undefined) !== uid || !isValidStableId(row.id) ||
        row.id !== op.entityId || op.opKey !== op.entityType + ':' + row.id ||
        (op.action !== 'upsert' && op.action !== 'delete') ||
        !Number.isSafeInteger(row.version) || (row.version ?? 0) < 1) continue;
    const deleted = op.action === 'delete' || row.deleted === true;
    if (op.entityType === 'asset') {
      const i = assetIndex.get(row.id) ?? assets.length;
      if ((assets[i]?.version ?? 0) >= (row.version ?? 0)) continue;
      assets[i] = normalizeAssetForSync({ ...row as ITAsset, deleted }, deviceId, now);
      assetIndex.set(row.id, i);
    } else if (op.entityType === 'license') {
      const i = licenseIndex.get(row.id) ?? licenses.length;
      if ((licenses[i]?.version ?? 0) >= (row.version ?? 0)) continue;
      licenses[i] = normalizeLicenseForSync({ ...row as SoftwareLicense, deleted }, deviceId, now);
      licenseIndex.set(row.id, i);
    }
  }
  return { assets, licenses, outbox };
}

function readGuest(deviceId: string, storage: StorageLike | null, now: number, generation: number): WorkspaceSnapshot {
  if (!storage || generation < 0) {
    return { assets: [], licenses: [], outbox: [], newlyMigratedCount: 0 };
  }

  const hasLocalAssetsKey = storage.getItem(guestKey(LOCAL_UNOWNED_ASSETS_KEY, generation)) !== null;
  const hasLocalLicensesKey = storage.getItem(guestKey(LOCAL_UNOWNED_LICENSES_KEY, generation)) !== null;

  const rawAssets = hasLocalAssetsKey
    ? readJsonArray<ITAsset>(guestKey(LOCAL_UNOWNED_ASSETS_KEY, generation), storage)
    : generation !== 0 || storage.getItem(LEGACY_ADOPTED_KEY) !== null ? [] : readJsonArray<ITAsset>(LEGACY_ASSETS_KEY, storage).filter((a) => !a.ownerUid);

  const rawLicenses = hasLocalLicensesKey
    ? readJsonArray<SoftwareLicense>(guestKey(LOCAL_UNOWNED_LICENSES_KEY, generation), storage)
    : generation !== 0 || storage.getItem(LEGACY_ADOPTED_KEY) !== null ? [] : readJsonArray<SoftwareLicense>(LEGACY_LICENSES_KEY, storage).filter((l) => !l.ownerUid);

  const assets = rawAssets.filter(a => !a.ownerUid).map((a) => {
    const norm = normalizeAssetForSync(a, deviceId, now);
    delete norm.ownerUid;
    return norm;
  });
  const licenses = rawLicenses.filter(l => !l.ownerUid).map((l) => {
    const norm = normalizeLicenseForSync(l, deviceId, now);
    delete norm.ownerUid;
    return norm;
  });
  const outbox = readJsonArray<PendingSyncOp>(guestKey(getOutboxStorageKey(LOCAL_WORKSPACE_SCOPE), generation), storage);

  return { ...recoverQueuedChanges(assets, licenses, outbox, undefined, deviceId, now), newlyMigratedCount: 0 };
}

export function saveLocalUnownedWorkspace(
  assets: ITAsset[],
  licenses: SoftwareLicense[],
  storage: StorageLike | null = getDefaultStorage()
): boolean {
  if (!storage) return false;
  const generation = guestRoute(storage).active;
  if (generation < 0) return false;
  const localAssets = assets.filter((a) => !a.ownerUid);
  const localLicenses = licenses.filter((l) => !l.ownerUid);
  const s1 = writeJsonSafe(guestKey(LOCAL_UNOWNED_ASSETS_KEY, generation), localAssets, storage);
  const s2 = writeJsonSafe(guestKey(LOCAL_UNOWNED_LICENSES_KEY, generation), localLicenses, storage);
  return s1 && s2;
}

export function saveAccountWorkspace(
  uid: string,
  assets: ITAsset[],
  licenses: SoftwareLicense[],
  storage: StorageLike | null = getDefaultStorage()
): boolean {
  if (!storage || !isValidStableId(uid)) return false;
  const ownedAssets = assets.map((a) => ({ ...a, ownerUid: uid }));
  const ownedLicenses = licenses.map((l) => ({ ...l, ownerUid: uid }));
  const s1 = writeJsonSafe(`${ACCT_ASSETS_PREFIX}${uid}`, ownedAssets, storage);
  const s2 = writeJsonSafe(`${ACCT_LICENSES_PREFIX}${uid}`, ownedLicenses, storage);
  return s1 && s2;
}

export function loadAccountWorkspace(
  uid: string,
  deviceId: string,
  storage: StorageLike | null = getDefaultStorage(),
  now = Date.now()
): { assets: ITAsset[]; licenses: SoftwareLicense[]; outbox: PendingSyncOp[] } {
  if (!storage || !isValidStableId(uid)) {
    return { assets: [], licenses: [], outbox: [] };
  }
  const assets = readJsonArray<ITAsset>(`${ACCT_ASSETS_PREFIX}${uid}`, storage).map((a) =>
    normalizeAssetForSync({ ...a, ownerUid: uid }, deviceId, now)
  );
  const licenses = readJsonArray<SoftwareLicense>(`${ACCT_LICENSES_PREFIX}${uid}`, storage).map((l) =>
    normalizeLicenseForSync({ ...l, ownerUid: uid }, deviceId, now)
  );
  const outbox = readJsonArray<PendingSyncOp>(getOutboxStorageKey(uid), storage);
  return recoverQueuedChanges(assets, licenses, outbox, uid, deviceId, now);
}

/**
 * Safely switches/activates Account `uid`'s partitioned workspace:
 * - Preserves existing Account `uid` cached records and Account `uid` pending outbox
 * - Safely migrates any unowned local records (plus legacy v1.5.5 outbox if upgrading) into Account `uid`
 * - Never leaks records or outbox operations belonging to any other Google account
 * - Never erases another account's persisted local cache or outbox
 */
export function activateAccountWorkspace(
  uid: string,
  deviceId: string,
  storage: StorageLike | null = getDefaultStorage(),
  now = Date.now()
): WorkspaceSnapshot {
  const existingAcct = loadAccountWorkspace(uid, deviceId, storage, now);
  const route = guestRoute(storage);
  const failed = { ...existingAcct, newlyMigratedCount: 0, saveSuccess: false };
  if (!storage || route.active < 0 || !isValidStableId(uid) || uid === LOCAL_WORKSPACE_SCOPE) return failed;
  const guest = readGuest(deviceId, storage, now, route.active);
  const legacyOpen = storage.getItem(LEGACY_ADOPTED_KEY) === null;
  const legacyOps = legacyOpen ? readJsonArray<PendingSyncOp>(SYNC_OUTBOX_KEY, storage) : [];
  const legacyAssets = legacyOpen ? readJsonArray<ITAsset>(LEGACY_ASSETS_KEY, storage) : [];
  const legacyLicenses = legacyOpen ? readJsonArray<SoftwareLicense>(LEGACY_LICENSES_KEY, storage) : [];
  const hasLegacy = route.active === 0 && (legacyOps.length || legacyAssets.length || legacyLicenses.length);
  if (guest.assets.length || guest.licenses.length || guest.outbox.length || hasLegacy) {
    route.pending.push({generation: route.active, uid});
    route.active++;
    if (!writeJsonSafe(GUEST_ROUTE, route, storage)) return failed;
  }
  const mine = route.pending.filter(p => p.uid === uid);
  const sources = mine.map(p => readGuest(deviceId, storage, now, p.generation));
  const localUnowned = {
    assets: sources.flatMap(s => s.assets), licenses: sources.flatMap(s => s.licenses),
    outbox: sources.flatMap(s => s.outbox),
  };
  const adoptsLegacy = mine.some(p => p.generation === 0);
  const eligible = (owner?: string | null) => owner ? owner === uid : adoptsLegacy;
  const legacyOutbox = legacyOps.filter(op => eligible(op.payload.ownerUid));

  const acctOutbox = [...existingAcct.outbox];
  const queuedKeys = new Set(acctOutbox.map((op) => op.opKey));

  // Merge pending ops from local unowned workspace + legacy v1.5.5 outbox for records owned/unowned
  for (const op of [...localUnowned.outbox, ...legacyOutbox]) {
    const payloadOwner = (op.payload as ITAsset | SoftwareLicense)?.ownerUid;
    if (payloadOwner && payloadOwner !== uid) continue;
    const ownedPayload = { ...(op.payload as ITAsset | SoftwareLicense), ownerUid: uid };
    if (!queuedKeys.has(op.opKey)) {
      acctOutbox.push({ ...op, payload: ownedPayload });
      queuedKeys.add(op.opKey);
    }
  }


  // Also ensure any legacy assets/licenses not yet migrated on first v1.5.6 upgrade are included
  const existingIds = new Set(existingAcct.assets.map((a) => a.id));
  const legacyAssetsForUpgrade = legacyAssets.filter(a => eligible(a.ownerUid) && !existingIds.has(a.id));
  const existingLicIds = new Set(existingAcct.licenses.map(l => l.id));
  const legacyLicensesForUpgrade = legacyLicenses.filter(l => eligible(l.ownerUid) && !existingLicIds.has(l.id));

  const unownedAssetsToMigrate = [...localUnowned.assets, ...legacyAssetsForUpgrade];
  const unownedLicensesToMigrate = [...localUnowned.licenses, ...legacyLicensesForUpgrade];

  const migration = migrateOfflineRecordsForAccount(
    uid,
    unownedAssetsToMigrate,
    unownedLicensesToMigrate,
    deviceId,
    storage,
    now,
    acctOutbox
  );
  if (!migration.queueSaved) {
    return { ...existingAcct, newlyMigratedCount: 0, saveSuccess: false };
  }

  // Merge Account `uid` existing records with newly migrated unowned local records (account cached records take precedence if ID collides)
  const assetMap = new Map<string, ITAsset>();
  for (const migrated of migration.migratedAssets) {
    assetMap.set(migrated.id, migrated);
  }
  for (const acctAsset of existingAcct.assets) {
    assetMap.set(acctAsset.id, acctAsset);
  }
  const mergedAssets = Array.from(assetMap.values());

  const licMap = new Map<string, SoftwareLicense>();
  for (const migrated of migration.migratedLicenses) {
    licMap.set(migrated.id, migrated);
  }
  for (const acctLic of existingAcct.licenses) {
    licMap.set(acctLic.id, acctLic);
  }
  const mergedLicenses = Array.from(licMap.values());

  const saveSuccess = saveAccountWorkspace(uid, mergedAssets, mergedLicenses, storage);

  // Only retire this owner's source after the queue and both caches are durable.
  // Concurrent sign-outs already use the next generation, so cleanup cannot erase their edits.
  if (saveSuccess) {
    const prune = <T,>(key: string, rows: T[], owns: (row: T) => boolean) => {
      const keep = rows.filter(row => !owns(row));
      return keep.length === rows.length || writeJsonSafe(key, keep, storage);
    };
    if (!prune(SYNC_OUTBOX_KEY, legacyOps, op => eligible(op.payload.ownerUid)) ||
        !prune(LEGACY_ASSETS_KEY, legacyAssets, a => eligible(a.ownerUid)) ||
        !prune(LEGACY_LICENSES_KEY, legacyLicenses, l => eligible(l.ownerUid))) {
      return { assets: mergedAssets, licenses: mergedLicenses, outbox: loadOutbox(storage, uid),
        newlyMigratedCount: migration.newlyQueuedCount, saveSuccess: false };
    }
    if (mine.length) {
      const latest = guestRoute(storage);
      if (latest.active !== route.active || !writeJsonSafe(GUEST_ROUTE, {
        active: latest.active, pending: latest.pending.filter(p => p.uid !== uid),
      }, storage)) return { assets: mergedAssets, licenses: mergedLicenses, outbox: loadOutbox(storage, uid),
        newlyMigratedCount: migration.newlyQueuedCount, saveSuccess: false };
      for (const {generation} of mine) {
        for (const key of [LOCAL_UNOWNED_ASSETS_KEY, LOCAL_UNOWNED_LICENSES_KEY, getOutboxStorageKey(LOCAL_WORKSPACE_SCOPE)]) {
          try { storage.removeItem(guestKey(key, generation)); } catch { /* Retired generations stay inaccessible. */ }
        }
      }
    }
  }

  return {
    assets: mergedAssets,
    licenses: mergedLicenses,
    outbox: loadOutbox(storage, uid),
    newlyMigratedCount: migration.newlyQueuedCount,
    saveSuccess,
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
    reservations: a.reservations || [],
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
  // Firestore sorts map keys. Preserve list order and compare nested maps by value.
  const canonical = (value: unknown) => JSON.stringify(value, (_, entry) => {
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) return entry;
    return Object.fromEntries(Object.keys(entry).sort().map(key => [key, entry[key]]));
  });
  return canonical(normA) === canonical(normB);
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

  if (areRecordsSemanticallyEqual(entityType, localRecord, remoteRecord)) {
    return {
      outcome: 'converged',
      primaryRecord: remoteRecord,
    };
  }

  const conflictId = makeConflictCopyId(localRecord.id, deviceId, localVersion);

  if (entityType === 'asset') {
    const localAsset = localRecord as ITAsset;
    const conflictNote = localAsset.deleted
      ? `[Sync Conflict Preserved · Local delete clashed with remote edit on ${localAsset.tag}]`
      : `[Sync Conflict Preserved · Local edit kept alongside ${localAsset.tag}]`;
    const mergedNotes = (localAsset.notes ? `${localAsset.notes}\n${conflictNote}` : conflictNote).slice(0, 4000);
    const conflictTag = localAsset.tag.endsWith('-CONFLICT')
      ? localAsset.tag.slice(0, 80)
      : `${localAsset.tag.slice(0, 71)}-CONFLICT`;

    const conflictCopy: ITAsset = {
      ...localAsset,
      id: conflictId,
      tag: conflictTag,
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
  const conflictName = localLicense.name.endsWith('(Conflict Copy)')
    ? localLicense.name.slice(0, 160)
    : `${localLicense.name.slice(0, 144)} (Conflict Copy)`;

  const conflictCopy: SoftwareLicense = {
    ...localLicense,
    id: conflictId,
    name: conflictName,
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
 * 2) deletion tombstones (`deleted: true` stays deleted unless superseded by higher version/newer timestamp)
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

