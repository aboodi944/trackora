import { describe, it, expect } from 'bun:test';
import {
  StorageLike,
  enqueuePendingOp,
  getOrCreateDeviceId,
  isValidStableId,
  loadOutbox,
  mergeRemoteWithLocal,
  migrateOfflineRecordsForAccount,
  normalizeAssetForSync,
  removePendingOp,
  resolveConflictPreservingBoth,
} from './syncEngine';
import { ITAsset, SoftwareLicense } from '../types/asset';
import { INITIAL_ASSETS, INITIAL_LICENSES } from '../data/mockAssets';

function createMemoryStorage(): StorageLike {
  const store = new Map<string, string>();
  return {
    getItem: (k) => store.get(k) ?? null,
    setItem: (k, v) => {
      store.set(k, v);
    },
    removeItem: (k) => {
      store.delete(k);
    },
  };
}

function makeAsset(overrides: Partial<ITAsset> = {}): ITAsset {
  return {
    id: 'ast-1',
    tag: 'TAG-101',
    serialNumber: 'SN-101',
    model: 'ThinkPad X1',
    manufacturer: 'Lenovo',
    category: 'laptop',
    status: 'available',
    location: 'Room 204',
    purchaseDate: '2025-01-10',
    purchaseCost: 1500,
    residualValue: 200,
    lifespanMonths: 36,
    warrantyExpires: '2028-01-10',
    maintenanceHistory: [],
    custodyHistory: [],
    version: 1,
    updatedAt: 1000,
    updatedByDevice: 'dev-a',
    deleted: false,
    ...overrides,
  };
}

function makeLicense(overrides: Partial<SoftwareLicense> = {}): SoftwareLicense {
  return {
    id: 'lic-1',
    name: 'MDM Suite',
    vendor: 'Acme',
    category: 'Security',
    totalSeats: 25,
    usedSeats: 10,
    annualCost: 2500,
    renewalDate: '2027-01-01',
    licenseKey: 'KEY-XYZ',
    assignedUsers: [],
    version: 1,
    updatedAt: 1000,
    updatedByDevice: 'dev-a',
    deleted: false,
    ...overrides,
  };
}

describe('Trackora syncEngine', () => {
  it('generates and persists stable valid device IDs', () => {
    const storage = createMemoryStorage();
    const id1 = getOrCreateDeviceId(storage);
    const id2 = getOrCreateDeviceId(storage);
    expect(id1).toBe(id2);
    expect(isValidStableId(id1)).toBe(true);
  });

  it('migrates legacy offline records idempotently without duplicating pending ops', () => {
    const storage = createMemoryStorage();
    const legacyAsset = makeAsset({ id: 'old id/with spaces#1', version: undefined });
    const legacyLicense = makeLicense({ id: 'lic old:1', version: undefined });

    const first = migrateOfflineRecordsForAccount(
      'user-uid-1',
      [legacyAsset],
      [legacyLicense],
      'dev-1',
      storage,
      5000
    );

    expect(first.migratedAssets.length).toBe(1);
    expect(isValidStableId(first.migratedAssets[0].id)).toBe(true);
    expect(first.migratedAssets[0].manufacturer).toBe('Lenovo');
    expect(first.newlyQueuedCount).toBe(2);
    expect(loadOutbox(storage).length).toBe(2);

    // Second migration run for same account must be idempotent
    const second = migrateOfflineRecordsForAccount(
      'user-uid-1',
      first.migratedAssets,
      first.migratedLicenses,
      'dev-1',
      storage,
      6000
    );

    expect(second.newlyQueuedCount).toBe(0);
    expect(loadOutbox(storage).length).toBe(2);
    expect(second.migratedAssets[0].id).toBe(first.migratedAssets[0].id);
  });

  it('coalesces durable pending writes while preserving original baseVersion', () => {
    const storage = createMemoryStorage();
    const v2 = makeAsset({ id: 'ast-10', model: 'Edit 1', version: 2 });
    const v3 = makeAsset({ id: 'ast-10', model: 'Edit 2', version: 3 });

    enqueuePendingOp('asset', 'ast-10', 'upsert', v2, 1, storage, 100);
    enqueuePendingOp('asset', 'ast-10', 'upsert', v3, 2, storage, 200);

    const outbox = loadOutbox(storage);
    expect(outbox.length).toBe(1);
    expect(outbox[0].baseVersion).toBe(1);
    expect((outbox[0].payload as ITAsset).model).toBe('Edit 2');

    removePendingOp(outbox[0].opKey, storage);
    expect(loadOutbox(storage).length).toBe(0);
  });

  it('preserves BOTH edits as a conflict copy when remote advanced with different changes', () => {
    const remoteAsset = makeAsset({
      id: 'ast-99',
      location: 'Rack A (Device B edit)',
      version: 2,
      updatedByDevice: 'dev-b',
    });
    const localAsset = makeAsset({
      id: 'ast-99',
      location: 'Room 402 (Device A offline edit)',
      version: 2,
      updatedByDevice: 'dev-a',
    });

    const res = resolveConflictPreservingBoth(
      'asset',
      localAsset,
      1, // local edited off baseVersion 1, while remote is now 2
      remoteAsset,
      'dev-a',
      9000
    );

    expect(res.outcome).toBe('conflict_preserved');
    expect((res.primaryRecord as ITAsset).location).toBe('Rack A (Device B edit)');
    expect(res.conflictCopy).toBeDefined();
    expect((res.conflictCopy as ITAsset).location).toBe('Room 402 (Device A offline edit)');
    expect((res.conflictCopy as ITAsset).conflictCopyOf).toBe('ast-99');
    expect(isValidStableId(res.conflictCopy!.id)).toBe(true);
  });

  it('converges cleanly without creating conflict copy when edits are semantically identical', () => {
    const remoteAsset = makeAsset({ id: 'ast-55', model: 'Same', version: 3, updatedByDevice: 'dev-b' });
    const localAsset = makeAsset({ id: 'ast-55', model: 'Same', version: 2, updatedByDevice: 'dev-a' });

    const res = resolveConflictPreservingBoth('asset', localAsset, 1, remoteAsset, 'dev-a', 9000);
    expect(res.outcome).toBe('converged');
    expect(res.conflictCopy).toBeUndefined();
  });

  it('propagates deletion tombstones cleanly while protecting un-flushed pending edits', () => {
    const storage = createMemoryStorage();
    const localPending = makeAsset({ id: 'ast-pending', model: 'Edited Offline', version: 2 });
    const localSynced = makeAsset({ id: 'ast-deleted', version: 1, deleted: false });

    const outbox = enqueuePendingOp('asset', 'ast-pending', 'upsert', localPending, 1, storage);

    const remotePendingStale = makeAsset({ id: 'ast-pending', model: 'Old Server', version: 3 });
    const remoteTombstone = makeAsset({
      id: 'ast-deleted',
      version: 2,
      deleted: true,
      deletedAt: 5000,
    });

    const merged = mergeRemoteWithLocal(
      'asset',
      [localPending, localSynced],
      [remotePendingStale, remoteTombstone],
      outbox
    );

    const pendingResult = merged.find((a) => a.id === 'ast-pending');
    const deletedResult = merged.find((a) => a.id === 'ast-deleted');

    expect(pendingResult?.model).toBe('Edited Offline');
    expect(deletedResult?.deleted).toBe(true);
    expect(deletedResult?.deletedAt).toBe(5000);
  });

  it('normalizes records with safe defaults without injecting demo brand names', () => {
    const normalized = normalizeAssetForSync(
      makeAsset({ manufacturer: '', model: '', location: '', tag: 'SCAN-1' }),
      'dev-1'
    );
    expect(normalized.tag).toBe('SCAN-1');
    expect(normalized.manufacturer).toBe('');
    expect(normalized.location).toBe('');
  });

  it('ships empty initial collections on fresh install without demo records', () => {
    expect(INITIAL_ASSETS).toEqual([]);
    expect(INITIAL_LICENSES).toEqual([]);
  });

  it('preserves BOTH edits as a conflict copy for software licenses too', () => {
    const remoteLic = makeLicense({ id: 'lic-8', totalSeats: 50, version: 2, updatedByDevice: 'dev-b' });
    const localLic = makeLicense({ id: 'lic-8', totalSeats: 60, version: 2, updatedByDevice: 'dev-a' });

    const res = resolveConflictPreservingBoth('license', localLic, 1, remoteLic, 'dev-a', 9100);
    expect(res.outcome).toBe('conflict_preserved');
    expect((res.primaryRecord as SoftwareLicense).totalSeats).toBe(50);
    expect((res.conflictCopy as SoftwareLicense).totalSeats).toBe(60);
    expect((res.conflictCopy as SoftwareLicense).conflictCopyOf).toBe('lic-8');
    expect(isValidStableId(res.conflictCopy!.id)).toBe(true);
  });
});
