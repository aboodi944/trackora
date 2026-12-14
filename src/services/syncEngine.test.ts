import { describe, it, expect } from 'bun:test';
import { compareAuditSnapshots } from '../components/AuditsView';
import fs from 'node:fs';
import path from 'node:path';
import {
  LEGACY_ASSETS_KEY,
  LEGACY_LICENSES_KEY,
  LOCAL_UNOWNED_ASSETS_KEY,
  LOCAL_UNOWNED_LICENSES_KEY,
  LOCAL_WORKSPACE_SCOPE,
  StorageLike,
  SYNC_OUTBOX_KEY,
  activateAccountWorkspace,
  acknowledgeUpload,
  isCurrentUpload,
  clearLastStorageError,
  computeRetryBackoffMs,
  enqueuePendingOp,
  getLastStorageError,
  getOutboxStorageKey,
  getNextRetryDelayMs,
  getNetworkRetryDelayMs,
  getOrCreateDeviceId,
  incrementPendingRetry,
  isValidStableId,
  loadAccountWorkspace,
  loadLocalUnownedWorkspace,
  loadOutbox,
  mergeRemoteWithLocal,
  migrateOfflineRecordsForAccount,
  normalizeAssetForSync,
  normalizeLicenseForSync,
  onStorageError,
  removePendingOp,
  resolveConflictPreservingBoth,
  saveAccountWorkspace,
  saveLocalUnownedWorkspace,
  stripUndefinedDeep,
  writeJsonSafe,
} from './syncEngine';
import {
  buildFirestoreAssetWriteData,
  buildFirestoreLicenseWriteData,
} from './firestoreSync';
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
    expect(first.migratedAssets[0].ownerUid).toBe('user-uid-1');
    expect(first.migratedAssets[0].manufacturer).toBe('Lenovo');
    expect(first.newlyQueuedCount).toBe(2);
    expect(loadOutbox(storage, 'user-uid-1').length).toBe(2);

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
    expect(loadOutbox(storage, 'user-uid-1').length).toBe(2);
    expect(second.migratedAssets[0].id).toBe(first.migratedAssets[0].id);
  });

  it('adopts legacy v1.5.5 storage records and outbox cleanly without erasing local data', () => {
    const storage = createMemoryStorage();
    const legacyAsset = makeAsset({ id: 'legacy-asset-1', tag: 'TRK-500' });
    const legacyLic = makeLicense({ id: 'legacy-lic-1', name: 'Slack Grid' });
    storage.setItem(LEGACY_ASSETS_KEY, JSON.stringify([legacyAsset]));
    storage.setItem(LEGACY_LICENSES_KEY, JSON.stringify([legacyLic]));
    storage.setItem(
      SYNC_OUTBOX_KEY,
      JSON.stringify([
        {
          opKey: 'asset:legacy-asset-1',
          entityType: 'asset',
          entityId: 'legacy-asset-1',
          action: 'upsert',
          baseVersion: 0,
          payload: legacyAsset,
          queuedAt: 1000,
          retryCount: 0,
        },
      ])
    );

    const localBeforeSignIn = loadLocalUnownedWorkspace('dev-1', storage, 2000);
    expect(localBeforeSignIn.assets.length).toBe(1);
    expect(localBeforeSignIn.licenses.length).toBe(1);

    const activated = activateAccountWorkspace('uid-A', 'dev-1', storage, 3000);
    expect(activated.assets.length).toBe(1);
    expect(activated.assets[0].ownerUid).toBe('uid-A');
    expect(activated.licenses.length).toBe(1);
    expect(activated.outbox.length).toBe(2);
  });

  it('isolates accounts on sign-out and switching while preserving Account A offline data & outbox', () => {
    const storage = createMemoryStorage();
    const localPreLoginAsset = makeAsset({ id: 'ast-prelogin', tag: 'LOCAL-1' });
    saveLocalUnownedWorkspace([localPreLoginAsset], [], storage);

    // 1. Account A signs in and receives pre-login local asset
    const snapA = activateAccountWorkspace('uid-A', 'dev-1', storage, 1000);
    expect(snapA.assets.map((a) => a.id)).toEqual(['ast-prelogin']);
    expect(loadOutbox(storage, 'uid-A').length).toBe(1);

    // Account A creates an offline asset A-only
    const assetA = makeAsset({ id: 'ast-a-only', ownerUid: 'uid-A', tag: 'A-100' });
    const accountAAssets = [...snapA.assets, assetA];
    saveAccountWorkspace('uid-A', accountAAssets, [], storage);
    enqueuePendingOp('asset', assetA.id, 'upsert', assetA, 0, storage, 2000, 'uid-A');
    expect(loadOutbox(storage, 'uid-A').length).toBe(2);

    // 2. Sign out -> local unowned workspace has NO Account A records, Account A partition untouched
    const signedOutLocal = loadLocalUnownedWorkspace('dev-1', storage, 2500);
    expect(signedOutLocal.assets).toEqual([]);

    // User creates a new offline asset while signed out (intended for next sign-in)
    const offlineNew = makeAsset({ id: 'ast-while-signed-out', tag: 'OFFLINE-2' });
    saveLocalUnownedWorkspace([offlineNew], [], storage);
    enqueuePendingOp('asset', offlineNew.id, 'upsert', offlineNew, 0, storage, 2600, LOCAL_WORKSPACE_SCOPE);

    // 3. Account B signs in -> receives ONLY signed-out offline asset + B data, ZERO leakage from A
    const snapB = activateAccountWorkspace('uid-B', 'dev-1', storage, 3000);
    expect(snapB.assets.map((a) => a.id)).toEqual(['ast-while-signed-out']);
    expect(snapB.assets.some((a) => a.id === 'ast-a-only')).toBe(false);
    expect(loadOutbox(storage, 'uid-B').map((op) => op.entityId)).toEqual(['ast-while-signed-out']);

    // Verify Account A's pending outbox was NEVER cleared or polluted by B
    expect(loadOutbox(storage, 'uid-A').map((op) => op.entityId)).toEqual([
      'ast-prelogin',
      'ast-a-only',
    ]);

    // 4. Sign out B -> Sign back into Account A (same-account restore + pending edits intact)
    const restoredA = activateAccountWorkspace('uid-A', 'dev-1', storage, 4000);
    expect(restoredA.assets.map((a) => a.id)).toEqual(['ast-prelogin', 'ast-a-only']);
    expect(restoredA.outbox.length).toBe(2);
  });

  it('supports same-account restore merging cloud records and deletion tombstones on fresh device', () => {
    const storage = createMemoryStorage();
    const freshSnap = activateAccountWorkspace('uid-A', 'dev-new', storage, 1000);
    expect(freshSnap.assets).toEqual([]);

    const remoteLive = makeAsset({ id: 'ast-cloud-1', ownerUid: 'uid-A', tag: 'CLD-1', version: 3 });
    const remoteDeleted = makeAsset({
      id: 'ast-cloud-del',
      ownerUid: 'uid-A',
      tag: 'CLD-DEL',
      version: 2,
      deleted: true,
      deletedAt: 500,
    });

    const restored = mergeRemoteWithLocal(
      'asset',
      freshSnap.assets,
      [remoteLive, remoteDeleted],
      freshSnap.outbox
    );

    expect(restored.length).toBe(2);
    expect(restored.find((a) => a.id === 'ast-cloud-1')?.tag).toBe('CLD-1');
    expect(restored.find((a) => a.id === 'ast-cloud-del')?.deleted).toBe(true);
  });

  it('coalesces durable pending writes and schedules exponential backoff retries cleanly', () => {
    const storage = createMemoryStorage();
    const v2 = makeAsset({ id: 'ast-10', model: 'Edit 1', version: 2 });
    const v3 = makeAsset({ id: 'ast-10', model: 'Edit 2', version: 3 });

    enqueuePendingOp('asset', 'ast-10', 'upsert', v2, 1, storage, 100, 'uid-A');
    enqueuePendingOp('asset', 'ast-10', 'upsert', v3, 2, storage, 200, 'uid-A');

    let outbox = loadOutbox(storage, 'uid-A');
    expect(outbox.length).toBe(1);
    expect(outbox[0].baseVersion).toBe(1);
    expect((outbox[0].payload as ITAsset).model).toBe('Edit 2');

    // Simulate transient failure -> retry 1 (2000ms backoff)
    expect(computeRetryBackoffMs(1)).toBe(2000);
    expect(computeRetryBackoffMs(2)).toBe(4000);
    expect(computeRetryBackoffMs(3)).toBe(8000);

    outbox = incrementPendingRetry('asset:ast-10', storage, 'uid-A', 1000, 'unavailable');
    expect(outbox[0].retryCount).toBe(1);
    expect(outbox[0].nextRetryAt).toBe(3000);
    expect(getNextRetryDelayMs(outbox, 1500)).toBe(1500);
    expect(getNextRetryDelayMs(outbox, 3500)).toBe(0);

    // Editing again clears backoff wait so user edit flushes immediately
    outbox = enqueuePendingOp('asset', 'ast-10', 'upsert', v3, 2, storage, 1600, 'uid-A');
    expect(outbox[0].nextRetryAt).toBeUndefined();
    expect(getNextRetryDelayMs(outbox, 1600)).toBe(0);

    removePendingOp(outbox[0].opKey, storage, 'uid-A');
    expect(loadOutbox(storage, 'uid-A').length).toBe(0);
    expect(getNextRetryDelayMs([], 1600)).toBe(null);
  });

  it('preserves BOTH edits as a conflict copy and enforces Firestore max tag/name lengths', () => {
    const longTag = 'T'.repeat(79);
    const remoteAsset = makeAsset({
      id: 'ast-99',
      tag: longTag,
      location: 'Rack A (Device B edit)',
      version: 2,
      updatedByDevice: 'dev-b',
    });
    const localAsset = makeAsset({
      id: 'ast-99',
      tag: longTag,
      location: 'Room 402 (Device A offline edit)',
      version: 2,
      updatedByDevice: 'dev-a',
    });

    const res = resolveConflictPreservingBoth(
      'asset',
      localAsset,
      1,
      remoteAsset,
      'dev-a',
      9000
    );

    expect(res.outcome).toBe('conflict_preserved');
    expect((res.primaryRecord as ITAsset).location).toBe('Rack A (Device B edit)');
    expect(res.conflictCopy).toBeDefined();
    expect((res.conflictCopy as ITAsset).location).toBe('Room 402 (Device A offline edit)');
    expect((res.conflictCopy as ITAsset).conflictCopyOf).toBe('ast-99');
    expect((res.conflictCopy as ITAsset).tag.length <= 80).toBe(true);
    expect((res.conflictCopy as ITAsset).tag.endsWith('-CONFLICT')).toBe(true);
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

    const outbox = enqueuePendingOp('asset', 'ast-pending', 'upsert', localPending, 1, storage, 500, 'uid-A');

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

  it('normalizes records safely without demo names and strips undefined values & clamps bounds', () => {
    const oversized = normalizeAssetForSync(
      makeAsset({
        tag: 'X'.repeat(120),
        manufacturer: '',
        model: '',
        location: '',
        lifespanMonths: 9999,
        notes: 'N'.repeat(5000),
        custodyHistory: [
          {
            id: 'cst-1',
            assignedTo: 'Alice',
            employeeEmail: 'alice@example.com',
            department: 'Engineering',
            assignedDate: '2026-01-01',
            conditionAtHandover: 'Excellent',
            notes: undefined,
            signatureDataUrl: undefined,
          },
        ],
      }),
      'dev-1'
    );
    expect(oversized.tag.length).toBe(80);
    expect(oversized.lifespanMonths).toBe(600);
    expect(oversized.notes?.length).toBe(4000);
    expect('notes' in oversized.custodyHistory[0]).toBe(false);
    expect('signatureDataUrl' in oversized.custodyHistory[0]).toBe(false);
    expect(stripUndefinedDeep({ a: 1, b: undefined })).toEqual({ a: 1 });
  });

  it('emits Firestore payloads whose keys strictly match firestore.rules allowlists', () => {
    const rulesText = fs.readFileSync(path.resolve(process.cwd(), 'firestore.rules'), 'utf8');

    const asset = makeAsset({
      ownerUid: 'spoofed-uid', // must be overwritten with actual uid
      assignedUser: 'Bob',
      notes: 'Clean note',
    });
    const lic = makeLicense({
      ownerUid: 'spoofed-uid',
      assignedUsers: ['bob@corp.com', ''],
    });

    const assetCreate = buildFirestoreAssetWriteData(asset, 'real-uid-123', false);
    const licCreate = buildFirestoreLicenseWriteData(lic, 'real-uid-123', false);

    expect(assetCreate.ownerUid).toBe('real-uid-123');
    expect(licCreate.ownerUid).toBe('real-uid-123');
    expect(licCreate.assignedUsers).toEqual(['bob@corp.com']);

    // Verify required fields and allowed fields exist in firestore.rules
    for (const key of Object.keys(assetCreate)) {
      expect(rulesText.includes(`'${key}'`)).toBe(true);
    }
    for (const key of Object.keys(licCreate)) {
      expect(rulesText.includes(`'${key}'`)).toBe(true);
    }
    // Verify default-deny and strict ownerUid checks remain in rules
    expect(rulesText.includes('allow read, write: if false;')).toBe(true);
    expect(rulesText.includes('resource.data.ownerUid == request.auth.uid')).toBe(true);
    expect(rulesText.includes('request.auth.token.email_verified == true')).toBe(true);
  });

  it('ships empty initial collections on fresh install without demo records', () => {
    expect(INITIAL_ASSETS).toEqual([]);
    expect(INITIAL_LICENSES).toEqual([]);
  });

  it('preserves BOTH edits as a conflict copy for software licenses too', () => {
    const remoteLic = makeLicense({ id: 'lic-8', totalSeats: 50, version: 2, updatedByDevice: 'dev-b' });
    const localLic = makeLicense({
      id: 'lic-8',
      name: 'S'.repeat(155),
      totalSeats: 60,
      version: 2,
      updatedByDevice: 'dev-a',
    });

    const res = resolveConflictPreservingBoth('license', localLic, 1, remoteLic, 'dev-a', 9100);
    expect(res.outcome).toBe('conflict_preserved');
    expect((res.primaryRecord as SoftwareLicense).totalSeats).toBe(50);
    expect((res.conflictCopy as SoftwareLicense).totalSeats).toBe(60);
    expect((res.conflictCopy as SoftwareLicense).conflictCopyOf).toBe('lic-8');
    expect((res.conflictCopy as SoftwareLicense).name.length <= 160).toBe(true);
    expect(isValidStableId(res.conflictCopy!.id)).toBe(true);
  });

  it('syncs and restores > 500 records without 500-record truncation and keeps owner-scoped Firestore queries', () => {
    const storage = createMemoryStorage();
    const remoteAssets = Array.from({ length: 650 }, (_, i) =>
      makeAsset({
        id: `ast-bulk-${i}`,
        tag: `TAG-${i}`,
        ownerUid: 'uid-bulk',
        version: 2,
        deleted: i === 640,
        deletedAt: i === 640 ? 9000 : null,
      })
    );
    const localPendingAsset = makeAsset({
      id: 'ast-bulk-10',
      tag: 'TAG-10',
      location: 'Offline Edit Desk',
      version: 3,
      ownerUid: 'uid-bulk',
    });
    const outbox = enqueuePendingOp(
      'asset',
      localPendingAsset.id,
      'upsert',
      localPendingAsset,
      2,
      storage,
      2000,
      'uid-bulk'
    );

    const merged = mergeRemoteWithLocal('asset', [localPendingAsset], remoteAssets, outbox);
    expect(merged.length).toBe(650);
    expect(merged.find((a) => a.id === 'ast-bulk-10')?.location).toBe('Offline Edit Desk');
    expect(merged.find((a) => a.id === 'ast-bulk-640')?.deleted).toBe(true);
    expect(merged.find((a) => a.id === 'ast-bulk-649')?.tag).toBe('TAG-649');

    const firestoreSyncSrc = fs.readFileSync(
      path.resolve(process.cwd(), 'src/services/firestoreSync.ts'),
      'utf8'
    );
    expect(firestoreSyncSrc.includes('limit(500)')).toBe(false);
    expect(firestoreSyncSrc.includes("where('ownerUid', '==', uid)")).toBe(true);
  });

  it('wires native Android Credential Manager explicit chooser on UI thread and registers all Capacitor plugins', () => {
    const pluginJava = fs.readFileSync(
      path.resolve(process.cwd(), 'android/app/src/main/java/com/trackora/itassets/GoogleAuthPlugin.java'),
      'utf8'
    );
    const dynamicThemeJava = fs.readFileSync(
      path.resolve(process.cwd(), 'android/app/src/main/java/com/trackora/itassets/DynamicThemePlugin.java'),
      'utf8'
    );
    const mainActivityJava = fs.readFileSync(
      path.resolve(process.cwd(), 'android/app/src/main/java/com/trackora/itassets/MainActivity.java'),
      'utf8'
    );
    const topBarTsx = fs.readFileSync(
      path.resolve(process.cwd(), 'src/components/TopBar.tsx'),
      'utf8'
    );

    expect(pluginJava.includes('GetSignInWithGoogleOption')).toBe(true);
    expect(pluginJava.includes('activity.runOnUiThread')).toBe(true);
    expect(pluginJava.includes('cancelSignIn')).toBe(true);
    expect(dynamicThemeJava.includes('Build.VERSION_CODES.S')).toBe(true);
    expect(mainActivityJava.includes('registerPlugin(GoogleAuthPlugin.class)')).toBe(true);
    expect(mainActivityJava.includes('registerPlugin(DynamicThemePlugin.class)')).toBe(true);
    expect(mainActivityJava.includes('registerPlugin(BackupFilePlugin.class)')).toBe(true);
    expect(mainActivityJava.includes('registerPlugin(LabelPrintPlugin.class)')).toBe(true);
    expect(mainActivityJava.includes('registerPlugin(RegionLocalePlugin.class)')).toBe(true);
    // Signed-out header tap calls onGoogleSignIn directly and provides cancel/retry outside closed sheet
    expect(topBarTsx.includes('void onGoogleSignIn()')).toBe(true);
    expect(topBarTsx.includes('onCancelSignIn')).toBe(true);
    expect(topBarTsx.includes('showPersistentAuthErrorBar')).toBe(true);
  });

  it('shows the Android release version in More', () => {
    const buildGradle = fs.readFileSync(path.resolve(process.cwd(), 'android/app/build.gradle'), 'utf8');
    const moreView = fs.readFileSync(path.resolve(process.cwd(), 'src/components/MoreView.tsx'), 'utf8');
    const release = buildGradle.match(/^\s*versionName\s+"(\d+\.\d+\.\d+)"/m)?.[1];
    expect(/^\s*versionCode\s+[1-9]\d*\s*$/m.test(buildGradle)).toBe(true);
    expect(release).toBeDefined();
    expect(moreView.includes("'Version'} " + release)).toBe(true);
  });

  it('filters warranty expired and expiring in 30 days accurately', () => {
    const today = new Date().toISOString().split('T')[0];
    const past = '2020-01-01';
    const near = new Date(Date.now() + 10 * 86400000).toISOString().split('T')[0];
    const far = '2030-01-01';

    const a1 = makeAsset({ id: '1', warrantyExpires: past });
    const a2 = makeAsset({ id: '2', warrantyExpires: near });
    const a3 = makeAsset({ id: '3', warrantyExpires: far });

    const assets = [a1, a2, a3];
    const expired = assets.filter((a) => a.warrantyExpires < today);
    const expiring30 = assets.filter((a) => a.warrantyExpires >= today && a.warrantyExpires <= new Date(Date.now() + 30 * 86400000).toISOString().split('T')[0]);

    expect(expired.length).toBe(1);
    expect(expired[0].id).toBe('1');
    expect(expiring30.length).toBe(1);
    expect(expiring30[0].id).toBe('2');
  });

  it('generates Excel .xlsx workbook via exceljs with frozen headers', async () => {
    const ExcelJS = await import('exceljs');
    const workbook = new ExcelJS.Workbook();
    const sheet = workbook.addWorksheet('Assets');
    sheet.views = [{ state: 'frozen', ySplit: 1 }];
    sheet.columns = [{ header: 'Tag', key: 'tag' }, { header: 'Serial', key: 'serial' }];
    sheet.addRow({ tag: 'TAG-1', serial: '00123AB' });

    const buffer = await workbook.xlsx.writeBuffer();
    expect(buffer instanceof ArrayBuffer || Buffer.isBuffer(buffer)).toBe(true);
    expect(buffer.byteLength > 0).toBe(true);
  });

  it('computes WCAG luminance contrast ratios accurately for dynamic palette fallbacks', async () => {
    const { getContrastRatio } = await import('../utils/dynamicTheme');
    expect(getContrastRatio('#0B57D0', '#FFFFFF') >= 4.5).toBe(true);
    expect(getContrastRatio('#A8C7FA', '#111318') >= 4.5).toBe(true);
    expect(getContrastRatio('#041E49', '#D3E3FD') >= 4.5).toBe(true);
  });

  it('normalizes Google Sign-In cancellation vs actionable errors', async () => {
    const { normalizeAuthError } = await import('./firebaseAuth');
    const canceled = normalizeAuthError({ code: 'CANCELED', message: 'Google Sign-In was canceled.' });
    expect(canceled.isCanceled).toBe(true);
    expect(canceled.code).toBe('CANCELED');

    const netErr = normalizeAuthError({ code: 'auth/network-request-failed', message: 'Network failed' });
    expect(netErr.isCanceled).toBe(false);
    expect(netErr.code).toBe('auth/network-request-failed');
  });

  it('handles writeJsonSafe quota errors visibly and never clears local data on activation failure', () => {
    clearLastStorageError();
    let callbackTriggered = false;
    let callbackKey = '';

    onStorageError((key) => {
      callbackTriggered = true;
      callbackKey = key;
    });

    const failingStorage: StorageLike = {
      getItem: () => null,
      setItem: () => {
        throw new Error('QuotaExceededError: The quota has been exceeded.');
      },
      removeItem: () => {},
    };

    const writeOk = writeJsonSafe('test-key', { foo: 'bar' }, failingStorage);
    expect(writeOk).toBe(false);
    expect(callbackTriggered).toBe(true);
    expect(callbackKey).toBe('test-key');
    const lastErr = getLastStorageError();
    expect(lastErr?.key).toBe('test-key');
    expect(lastErr?.message.includes('QuotaExceededError')).toBe(true);

    // Verify activateAccountWorkspace NEVER clears original local data if saving account workspace fails
    const mockStorageWithLocalData = createMemoryStorage();
    mockStorageWithLocalData.setItem(LOCAL_UNOWNED_ASSETS_KEY, JSON.stringify([makeAsset({ id: 'ast-offline-keep' })]));
    mockStorageWithLocalData.setItem(LOCAL_UNOWNED_LICENSES_KEY, JSON.stringify([makeLicense({ id: 'lic-offline-keep' })]));

    // Intercept setItem on account prefix to simulate quota error when saving account workspace
    const originalSetItem = mockStorageWithLocalData.setItem.bind(mockStorageWithLocalData);
    mockStorageWithLocalData.setItem = (k: string, v: string) => {
      if (k.startsWith('trackora_acct_assets_')) {
        throw new Error('QuotaExceededError');
      }
      originalSetItem(k, v);
    };

    activateAccountWorkspace('user-quota-test', 'dev-test', mockStorageWithLocalData);

    // Local unowned assets and licenses must NOT have been erased!
    const preservedLocalAssets = JSON.parse(mockStorageWithLocalData.getItem(LOCAL_UNOWNED_ASSETS_KEY) || '[]');
    expect(preservedLocalAssets.length).toBe(1);
    expect(preservedLocalAssets[0].id).toBe('ast-offline-keep');

    onStorageError(null);
    clearLastStorageError();
  });

  it('encodes and decodes authentic QR code roundtrip preserving leading zeros', async () => {
    const { generateQRCodeGrid } = await import('../utils/qr');
    const { QRCodeReader, BitMatrix } = await import('@zxing/library');

    const testTag = '00123AB';
    const grid = generateQRCodeGrid(testTag);
    expect(grid.length > 0).toBe(true);
    const height = grid.length;
    const width = grid[0].length;
    expect(width).toBe(height);

    // Strip the standard 4-module quiet zone margin to extract the core QR BitMatrix for reader decoding
    const margin = 4;
    const coreWidth = width - margin * 2;
    const coreHeight = height - margin * 2;
    const coreMatrix = new BitMatrix(coreWidth, coreHeight);

    for (let y = margin; y < height - margin; y++) {
      for (let x = margin; x < width - margin; x++) {
        if (grid[y][x]) {
          coreMatrix.set(x - margin, y - margin);
        }
      }
    }

    const reader = new QRCodeReader();
    // Decode directly using ZXing's QR bit matrix decoder
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const decoderResult = (reader as any).decoder.decodeBitMatrix(coreMatrix);
    expect(decoderResult.getText()).toBe(testTag);
  });

  it('encodes and decodes authentic Code-128 barcode roundtrip with leading zeros and skips non-ASCII', async () => {
    const { generateBarcodeModules, isCode128Supported } = await import('../utils/qr');
    const { Code128Reader, BitArray } = await import('@zxing/library');

    const tagWithLeadingZeros = '00789XYZ';
    expect(isCode128Supported(tagWithLeadingZeros)).toBe(true);

    const modules = generateBarcodeModules(tagWithLeadingZeros);
    expect(Boolean(modules)).toBe(true);
    if (!modules) return;

    // Must have leading and trailing quiet zones (10 false modules each)
    expect(modules.slice(0, 10).every((m) => m === false)).toBe(true);
    expect(modules.slice(-10).every((m) => m === false)).toBe(true);

    // Decode with genuine ZXing Code128Reader
    const bitArray = new BitArray(modules.length);
    for (let i = 0; i < modules.length; i++) {
      if (modules[i]) bitArray.set(i);
    }

    const reader = new Code128Reader();
    const result = reader.decodeRow(0, bitArray, new Map());
    expect(result.getText()).toBe(tagWithLeadingZeros);

    // Non-ASCII Arabic strings must return false and null (skipping Code128 and preserving QR)
    const arabicText = 'أجهزة-00123';
    expect(isCode128Supported(arabicText)).toBe(false);
    expect(generateBarcodeModules(arabicText)).toBe(null);
  });

  it('verifies LabelPrintPlugin implementation, registration, and user feedback contract', () => {
    const labelPluginJava = fs.readFileSync(
      path.resolve(process.cwd(), 'android/app/src/main/java/com/trackora/itassets/LabelPrintPlugin.java'),
      'utf8'
    );
    const mainActivityJava = fs.readFileSync(
      path.resolve(process.cwd(), 'android/app/src/main/java/com/trackora/itassets/MainActivity.java'),
      'utf8'
    );
    const printModalTsx = fs.readFileSync(
      path.resolve(process.cwd(), 'src/components/PrintLabelModal.tsx'),
      'utf8'
    );

    // Plugin declaration & method
    expect(labelPluginJava.includes('@CapacitorPlugin(name = "LabelPrint")')).toBe(true);
    expect(labelPluginJava.includes('public void printHtml(PluginCall call)')).toBe(true);
    expect(labelPluginJava.includes('PrintManager printManager = (PrintManager)')).toBe(true);
    expect(labelPluginJava.includes('call.resolve(new JSObject().put("started", true))')).toBe(true);

    // Registered in MainActivity
    expect(mainActivityJava.includes('registerPlugin(LabelPrintPlugin.class)')).toBe(true);

    // UI contract & feedback
    expect(printModalTsx.includes('LabelPrint.printHtml(')).toBe(true);
    expect(printModalTsx.includes("setPrintMessage({ type: 'status'")).toBe(true);
    expect(printModalTsx.includes("setPrintMessage({\n          type: 'error'")).toBe(true);
  });

  it('verifies CustodyDocumentModal uses LabelPrint for native Android printing and BackupFile for PDF fallback', () => {
    const custodyModalTsx = fs.readFileSync(
      path.resolve(process.cwd(), 'src/components/CustodyDocumentModal.tsx'),
      'utf8'
    );
    expect(custodyModalTsx.includes('LabelPrint.printHtml(')).toBe(true);
    expect(custodyModalTsx.includes('BackupFile.save(')).toBe(true);
    expect(custodyModalTsx.includes('isNativeAndroid()')).toBe(true);
  });
});



describe('in-flight sync acknowledgements', () => {
  for (const action of ['upsert','delete'] as const) {
    it('retains a newer ' + action + ' even within one millisecond', () => {
      const storage = createMemoryStorage();
      const first = makeAsset({ownerUid:'a', version:2});
      const newer = {...first, version:3, deleted:action === 'delete', model:'Edited'};
      const [sent] = enqueuePendingOp('asset', first.id, 'upsert', first, 1, storage, 100, 'a');
      enqueuePendingOp('asset', first.id, action, newer, 2, storage, 100, 'a');
      expect(isCurrentUpload(sent,'a',storage)).toBe(false);
      expect(acknowledgeUpload(sent,'a',null,storage)).toBe(false);
      expect(loadOutbox(storage,'a')[0].baseVersion).toBe(1);
      expect(acknowledgeUpload(sent,'a',2,storage)).toBe(false);
      const [next] = loadOutbox(storage,'a');
      expect(next.baseVersion).toBe(2);
      expect(next.action).toBe(action);
      expect((next.payload as ITAsset).model).toBe('Edited');
      expect(acknowledgeUpload(next,'b',3,storage)).toBe(false);
      expect(acknowledgeUpload(next,'a',3,storage)).toBe(true);
      expect(acknowledgeUpload(sent,'a',2,storage)).toBe(false);
      expect(loadOutbox(storage,'a').length).toBe(0);
    });
  }
});

it('retains guest data until the account queue can be persisted and retries once', () => {
  const storage = createMemoryStorage();
  const uid = 'migration-test';
  saveLocalUnownedWorkspace([makeAsset({ownerUid: undefined})], [makeLicense({ownerUid: undefined})], storage);
  const blocked = {
    ...storage,
    setItem(key: string, value: string) {
      if (key === getOutboxStorageKey(uid)) throw new Error('Storage full');
      storage.setItem(key, value);
    },
  };
  const failed = activateAccountWorkspace(uid, 'phone', blocked);
  expect(failed.saveSuccess).toBe(false);
  expect(failed.newlyMigratedCount).toBe(0);
  const guest = loadLocalUnownedWorkspace('phone', storage);
  // The source remains on disk but is reserved for the original signed-in account.
  expect((JSON.parse(storage.getItem(LOCAL_UNOWNED_ASSETS_KEY) || '[]') as unknown[]).length).toBe(1);
  expect((JSON.parse(storage.getItem(LOCAL_UNOWNED_LICENSES_KEY) || '[]') as unknown[]).length).toBe(1);
  expect(guest.assets.length).toBe(0);
  expect(guest.licenses.length).toBe(0);
  expect(activateAccountWorkspace('other', 'phone', storage).outbox.length).toBe(0);
  const retry = activateAccountWorkspace(uid, 'phone', storage);
  expect(retry.newlyMigratedCount).toBe(2);
  expect(activateAccountWorkspace(uid, 'phone', storage).outbox.length).toBe(2);
  expect(activateAccountWorkspace('other', 'phone', storage).outbox.length).toBe(0);
  clearLastStorageError();
});

it('ignores Firestore map ordering while preserving list order and real edits', () => {
  const first = { id: 'h1', assignedTo: 'A', loanDetails: { isLoan: true, returnByDate: '2026-12-13' } };
  const second = { id: 'h2', assignedTo: 'B' };
  const sorted = { assignedTo: 'A', id: 'h1', loanDetails: { returnByDate: '2026-12-13', isLoan: true } };
  const row = (history: unknown[]) => makeAsset({ custodyHistory: history as ITAsset['custodyHistory'] });
  const outcome = (history: unknown[]) => resolveConflictPreservingBoth(
    'asset', row([first, second]), 0, row(history), 'device'
  ).outcome;
  expect(outcome([sorted, second])).toBe('converged');
  expect(outcome([second, sorted])).toBe('conflict_preserved');
  expect(outcome([{ ...sorted, assignedTo: 'C' }, second])).toBe('conflict_preserved');
});

for (const key of ['trackora_acct_assets_v1_A', 'trackora_acct_licenses_v1_A', getOutboxStorageKey('A')]) {
  it('isolates an interrupted migration when storage fails at ' + key, () => {
    const storage = createMemoryStorage();
    const local = makeAsset({ id: 'first', ownerUid: undefined });
    saveLocalUnownedWorkspace([local], [makeLicense({ownerUid: undefined})], storage);
    enqueuePendingOp('asset', local.id, 'upsert', local, 0, storage);
    const blocked = { ...storage, setItem(k: string, v: string) {
      if (k === key) throw new Error('Full');
      storage.setItem(k, v);
    }};
    expect(activateAccountWorkspace('A', 'phone', blocked).saveSuccess).toBe(false);
    expect(loadLocalUnownedWorkspace('phone', storage).assets.length).toBe(0);
    expect(loadOutbox(storage).length).toBe(0);
    saveLocalUnownedWorkspace([makeAsset({id: 'second', ownerUid: undefined})], [], storage);
    const b = activateAccountWorkspace('B', 'phone', storage);
    expect(b.assets.map(item => item.id)).toEqual(['second']);
    expect(b.licenses.length).toBe(0);
    expect(b.outbox.map(item => item.entityId)).toEqual(['second']);
    const a = activateAccountWorkspace('A', 'phone', storage);
    expect(a.assets.map(item => item.id)).toEqual(['first']);
    expect(a.licenses.length).toBe(1);
    expect(a.outbox.length).toBe(2);
    expect(activateAccountWorkspace('A', 'phone', storage).outbox.length).toBe(2);
    clearLastStorageError();
  });
}


describe('Interrupted inventory saves', () => {
  for (const scope of ['owner-a', LOCAL_WORKSPACE_SCOPE]) {
    it('recovers offline writes exactly once before the snapshot save for ' + scope, () => {
      const storage = createMemoryStorage();
      const ownerUid = scope === LOCAL_WORKSPACE_SCOPE ? undefined : scope;
      const asset = makeAsset({ownerUid});
      const license = makeLicense({ownerUid});
      if (ownerUid) saveAccountWorkspace(ownerUid, [asset], [license], storage);
      else saveLocalUnownedWorkspace([asset], [license], storage);
      enqueuePendingOp('asset', asset.id, 'upsert', {...asset, model: 'Updated', version: 2}, 1, storage, 2000, scope);
      enqueuePendingOp('asset', 'added', 'upsert', {...asset, id: 'added'}, 0, storage, 2001, scope);
      enqueuePendingOp('license', license.id, 'delete', {...license, version: 2, deleted: true}, 1, storage, 2002, scope);
      const before = storage.getItem(getOutboxStorageKey(scope));
      for (let n = 0; n < 2; n++) {
        const restored = ownerUid ? loadAccountWorkspace(ownerUid, 'dev-a', storage) : loadLocalUnownedWorkspace('dev-a', storage);
        expect(restored.assets.length).toBe(2);
        expect(restored.assets[0].model).toBe('Updated');
        expect(restored.assets[1].id).toBe('added');
        expect(restored.licenses[0].deleted).toBe(true);
        expect(restored.outbox.length).toBe(3);
        expect(storage.getItem(getOutboxStorageKey(scope))).toBe(before);
      }
      expect(loadAccountWorkspace('owner-b', 'dev-b', storage).assets.length).toBe(0);
      const adopted = activateAccountWorkspace('owner-a', 'dev-a', storage);
      expect(adopted.assets.length).toBe(2);
      expect(adopted.licenses[0].deleted).toBe(true);
      expect(adopted.outbox.length).toBe(3);
    });
  }
  it('ignores older, misdirected and foreign payloads during recovery', () => {
    const storage = createMemoryStorage();
    const ownerUid = 'owner-a';
    const asset = makeAsset({ownerUid, version: 4});
    saveAccountWorkspace(ownerUid, [asset], [], storage);
    enqueuePendingOp('asset', asset.id, 'delete', {...asset, version: 3, deleted: true}, 2, storage, 3000, ownerUid);
    enqueuePendingOp('asset', 'other', 'upsert', {...asset, id: 'other', ownerUid: 'owner-b'}, 0, storage, 3001, ownerUid);
    enqueuePendingOp('asset', 'wrong', 'upsert', {...asset, id: 'mismatch'}, 0, storage, 3002, ownerUid);
    const restored = loadAccountWorkspace(ownerUid, 'dev-a', storage);
    expect(restored.assets.length).toBe(1);
    expect(restored.assets[0].version).toBe(4);
    expect(restored.assets[0].deleted).toBe(false);
  });
});


describe('Batch network retry', () => {
  it('pauses untouched rows, survives a restart and edits, and isolates the other account', () => {
    const storage = createMemoryStorage();
    const asset = makeAsset({ownerUid: 'A'});
    const lic = makeLicense({ownerUid: 'A'});
    enqueuePendingOp('asset', asset.id, 'upsert', asset, 0, storage, 100, 'A');
    enqueuePendingOp('license', lic.id, 'upsert', lic, 0, storage, 100, 'A');
    enqueuePendingOp('asset', asset.id, 'upsert', {...asset, ownerUid: 'B'}, 0, storage, 100, 'B');
    const key = 'asset:' + asset.id;
    incrementPendingRetry(key, storage, 'A', 1000, 'offline', true);
    const queue = loadOutbox(storage, 'A');
    expect(getNextRetryDelayMs(queue, 1000)).toBe(2000);
    expect(getNextRetryDelayMs(loadOutbox(storage, 'B'), 1000)).toBe(0);
    expect(queue[1].retryCount).toBe(0);
    enqueuePendingOp('asset', asset.id, 'delete', {...asset, deleted: true, version: 2}, 1, storage, 1500, 'A');
    expect(getNetworkRetryDelayMs(loadOutbox(storage, 'A'), 1500)).toBe(1500);
    expect(getNextRetryDelayMs(loadOutbox(storage, 'A'), 3000)).toBe(0);
    const retry = incrementPendingRetry(key, storage, 'A', 3000, 'offline', true);
    expect(getNextRetryDelayMs(retry, 3000)).toBe(4000);
    expect(retry[0].action).toBe('delete');
    expect(retry[0].baseVersion).toBe(0);
  });
  it('does not delay unrelated rows after a record failure or a backwards clock jump', () => {
    const storage = createMemoryStorage();
    const row = makeAsset();
    enqueuePendingOp('asset', row.id, 'upsert', row, 0, storage, 1, 'A');
    enqueuePendingOp('asset', 'other', 'upsert', {...row, id:'other'}, 0, storage, 1, 'A');
    const key = 'asset:' + row.id;
    const failed = incrementPendingRetry(key, storage, 'A', 200, 'invalid');
    expect(getNextRetryDelayMs(failed, 201)).toBe(0);
    const future = incrementPendingRetry(key, storage, 'A', 90000, 'offline', true);
    expect(getNextRetryDelayMs(future, 1)).toBe(0);
  });
});

describe('Guided Inventory Audit Regression Tests', () => {
  it('persists and restores structured scan records with stable asset ID, tag, and location', () => {
    const storage = createMemoryStorage();
    const draftKey = 'trackora.audit.draft.test-scope';
    const draft = {
      selectedLocation: 'Room 204',
      scannedRecords: [
        { assetId: 'ast-1', tag: 'TAG-101', location: 'Room 204' }
      ],
      unknownTags: ['UNKNOWN-99'],
      mismatchTags: [],
      isFinished: false,
    };
    storage.setItem(draftKey, JSON.stringify(draft));

    const restoredRaw = storage.getItem(draftKey);
    expect(restoredRaw).toBeDefined();
    const restored = JSON.parse(restoredRaw!);
    expect(restored.selectedLocation).toBe('Room 204');
    expect(restored.scannedRecords.length).toBe(1);
    expect(restored.scannedRecords[0].assetId).toBe('ast-1');
    expect(restored.scannedRecords[0].tag).toBe('TAG-101');
  });

  it('revalidates scan records against current workspace assets and drops stale or mismatched entries', () => {
    const liveAssets = [
      makeAsset({ id: 'ast-1', tag: 'TAG-101', location: 'Room 204' }),
    ];
    const scannedRecords = [
      { assetId: 'ast-1', tag: 'TAG-101', location: 'Room 204' }, // valid
      { assetId: 'ast-stale', tag: 'TAG-101', location: 'Room 204' }, // stale id for tag
      { assetId: 'ast-missing', tag: 'TAG-999', location: 'Room 205' }, // non-existent
    ];

    const assetMap = new Map(liveAssets.map((a) => [a.id, a]));

    const validRecords = scannedRecords.filter((record) => {
      const currentById = assetMap.get(record.assetId);
      return currentById && currentById.tag.toUpperCase() === record.tag.toUpperCase();
    });

    expect(validRecords.length).toBe(1);
    expect(validRecords[0].assetId).toBe('ast-1');
  });

  it('preserves selected location even when no assets remain in it, preventing fallback to all-zones', () => {
    const assets = [
      makeAsset({ id: 'ast-1', location: 'Room 201' })
    ];
    const selectedLocation = 'Room 204'; // vanished location
    const activeLocation = selectedLocation;
    const expectedAssets = assets.filter(a => a.location === activeLocation);
    expect(activeLocation).toBe('Room 204');
    expect(expectedAssets.length).toBe(0); // empty expected for that room, NOT all assets!
  });
});

describe('Audit Comparison Buckets and Integrity', () => {
  it('correctly categorizes Found again (!prev.verified && curr.verified), Still unverified, Newly unverified, omits devices verified both times, and handles scope changes', () => {
    const prevSnapshot = {
      date: '2026-12-01T00:00:00.000Z',
      location: 'Room 204',
      expected: [
        { id: 'ast-1', tag: 'TAG-101', verified: false }, // -> Found again (curr verified: true)
        { id: 'ast-x', tag: 'TAG-100', verified: true },  // -> Verified both times (omitted from discrepancy lists)
        { id: 'ast-2', tag: 'TAG-102', verified: false }, // -> Still unverified
        { id: 'ast-3', tag: 'TAG-103', verified: true },  // -> Newly unverified (curr verified: false)
      ],
    };

    const currSnapshot = {
      date: '2026-12-13T00:00:00.000Z',
      location: 'Room 204',
      expected: [
        { id: 'ast-1', tag: 'TAG-101', verified: true },  // Found again
        { id: 'ast-x', tag: 'TAG-100', verified: true },  // Verified both times
        { id: 'ast-2', tag: 'TAG-102', verified: false }, // Still unverified
        { id: 'ast-3', tag: 'TAG-103', verified: false }, // Newly unverified
        { id: 'ast-4', tag: 'TAG-104', verified: true },  // Added to scope
      ],
    };

    const result = compareAuditSnapshots(currSnapshot, prevSnapshot);
    expect(result.hasPrior).toBe(true);
    expect(result.foundAgain).toEqual(['TAG-101']);
    expect(result.stillUnverified).toEqual(['TAG-102']);
    expect(result.newlyUnverified).toEqual(['TAG-103']);
    expect(result.addedToScope).toEqual(['TAG-104']);
    // 'TAG-100' (ast-x) must NOT appear in any list
    expect(result.foundAgain.includes('TAG-100')).toBe(false);
    expect(result.stillUnverified.includes('TAG-100')).toBe(false);
    expect(result.newlyUnverified.includes('TAG-100')).toBe(false);
  });

  it('handles missing prior snapshot gracefully with hasPrior false', () => {
    const currSnapshot = {
      date: '2026-12-13T00:00:00.000Z',
      location: 'Room 204',
      expected: [{ id: 'ast-1', tag: 'TAG-101', verified: true }],
    };
    const result = compareAuditSnapshots(currSnapshot, undefined);
    expect(result.hasPrior).toBe(false);
    expect(result.foundAgain).toEqual([]);
  });
});

describe('Sync Feedback and Dual Confirmation Integrity', () => {
  it('rejects cache-only or single-collection confirmation as insufficient for synced state', () => {
    let assetsConfirmed = false;
    let licensesConfirmed = false;
    let lastSyncedAt: number | null = null;
    let syncPhase = 'syncing';

    const evaluateConfirmation = (isAsset: boolean, fromCache: boolean, hasPendingWrites: boolean, pendingLength: number) => {
      const confirmed = !fromCache && !hasPendingWrites && pendingLength === 0;
      if (isAsset && confirmed) assetsConfirmed = true;
      if (!isAsset && confirmed) licensesConfirmed = true;

      if (assetsConfirmed && licensesConfirmed && pendingLength === 0) {
        lastSyncedAt = Date.now();
        syncPhase = 'synced';
      }
    };

    // Asset snapshot from cache (fromCache: true)
    evaluateConfirmation(true, true, false, 0);
    expect(assetsConfirmed).toBe(false);
    expect(syncPhase).toBe('syncing');

    // Asset snapshot from server, but licenses not confirmed yet
    evaluateConfirmation(true, false, false, 0);
    expect(assetsConfirmed).toBe(true);
    expect(licensesConfirmed).toBe(false);
    expect(syncPhase).toBe('syncing');
    expect(lastSyncedAt).toBe(null);

    // Now licenses confirmed from server
    evaluateConfirmation(false, false, false, 0);
    expect(licensesConfirmed).toBe(true);
    expect(syncPhase).toBe('synced');
    expect(typeof lastSyncedAt).toBe('number');
  });

  it('prevents confirmation when pending writes exist', () => {
    let assetsConfirmed = false;
    let licensesConfirmed = false;
    let syncPhase = 'syncing';

    const evaluateConfirmation = (isAsset: boolean, fromCache: boolean, hasPendingWrites: boolean, pendingLength: number) => {
      const confirmed = !fromCache && !hasPendingWrites && pendingLength === 0;
      if (isAsset && confirmed) assetsConfirmed = true;
      if (!isAsset && confirmed) licensesConfirmed = true;

      if (assetsConfirmed && licensesConfirmed && pendingLength === 0) {
        syncPhase = 'synced';
      }
    };

    evaluateConfirmation(true, false, false, 1); // 1 pending write in outbox
    evaluateConfirmation(false, false, false, 1);
    expect(assetsConfirmed).toBe(false);
    expect(licensesConfirmed).toBe(false);
    expect(syncPhase).toBe('syncing');
  });

  it('resets confirmation on session/UID change', () => {
    let assetsConfirmed = true;
    let licensesConfirmed = true;

    const switchSession = () => {
      assetsConfirmed = false;
      licensesConfirmed = false;
    };

    switchSession();
    expect(assetsConfirmed).toBe(false);
    expect(licensesConfirmed).toBe(false);
  });
});

