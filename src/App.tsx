/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useState, useEffect, useRef, useMemo, useCallback } from 'react';
import { User } from 'firebase/auth';
import { ITAsset, SoftwareLicense, PricingTier, MaintenanceLog, Department, SyncPhase, SyncStatusInfo } from './types/asset';
import { AndroidFrame } from './components/AndroidFrame';
import { FirstRunGuide } from './components/FirstRunGuide';
import { TopBar } from './components/TopBar';
import { BottomNav, TabType } from './components/BottomNav';
import { DashboardView } from './components/DashboardView';
import { AssetsListView } from './components/AssetsListView';
import { LicensesView } from './components/LicensesView';
import { ScannerModal } from './components/ScannerModal';
import { SignatureModal } from './components/SignatureModal';
import { AssetDetailModal } from './components/AssetDetailModal';
import { AssetFormModal } from './components/AssetFormModal';
import { PrintLabelModal } from './components/PrintLabelModal';
import { AuditModeModal } from './components/AuditModeModal';
import { MonetizationModal } from './components/MonetizationModal';
import { GoogleDriveModal } from './components/GoogleDriveModal';
import { OfflineIndicator, useOnlineStatus } from './components/OfflineIndicator';
import { playBeep } from './utils/audio';
import { registerPlugin } from '@capacitor/core';
import {
  isNativeAndroid,
  initNativeAndroidShell,
  registerAndroidBackHandler,
  registerAppResumeHandler,
} from './utils/nativeAndroid';
import { LanguageProvider, useLanguage } from './i18n/LanguageContext';
import {
  subscribeAuthState,
  signInWithGoogleSync,
  logoutGoogle,
} from './services/firebaseAuth';
import {
  LOCAL_WORKSPACE_SCOPE,
  activateAccountWorkspace,
  enqueuePendingOp,
  generateStableId,
  getConflictCountStorageKey,
  getLastSyncedStorageKey,
  getOrCreateDeviceId,
  loadLocalUnownedWorkspace,
  loadOutbox,
  mergeRemoteWithLocal,
  normalizeAssetForSync,
  normalizeLicenseForSync,
  saveAccountWorkspace,
  saveLocalUnownedWorkspace,
  saveOutbox,
  stripUndefinedDeep,
} from './services/syncEngine';
import {
  fetchRemoteCollectionsForAccount,
  flushPendingOutbox,
  subscribeAccountCollections,
  syncUserProfileDoc,
} from './services/firestoreSync';

const STORAGE_KEY_TIER = 'assetpulse_tier_v1';

function readInitialTimestamp(key: string): number | null {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    const parsed = parseInt(raw, 10);
    return Number.isFinite(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

function readInitialInt(key: string): number {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return 0;
    const parsed = parseInt(raw, 10);
    return Number.isFinite(parsed) ? parsed : 0;
  } catch {
    return 0;
  }
}

function MainAppContent() {
  const { t, isRtl } = useLanguage();
  const isOnline = useOnlineStatus();
  const [deviceId] = useState<string>(() => getOrCreateDeviceId());

  const [initialLocalWorkspace] = useState(() => loadLocalUnownedWorkspace(deviceId));

  // State hydrated from unowned local workspace (or per-account partition once authenticated)
  const [assets, setAssets] = useState<ITAsset[]>(() => initialLocalWorkspace.assets);
  const [licenses, setLicenses] = useState<SoftwareLicense[]>(() => initialLocalWorkspace.licenses);

  const [activeTier, setActiveTier] = useState<PricingTier>(() => {
    try {
      const saved = localStorage.getItem(STORAGE_KEY_TIER);
      if (saved) return saved as PricingTier;
    } catch {
      // Fallback
    }
    return 'pro';
  });

  // Account & Cloud Sync state
  const [authUser, setAuthUser] = useState<User | null>(null);
  const [isAuthLoading, setIsAuthLoading] = useState(false);
  const [syncPhase, setSyncPhase] = useState<SyncPhase>('signed_out');
  const [pendingCount, setPendingCount] = useState<number>(() => initialLocalWorkspace.outbox.length);
  const [conflictCount, setConflictCount] = useState<number>(0);
  const [lastSyncedAt, setLastSyncedAt] = useState<number | null>(null);
  const [nextRetryAt, setNextRetryAt] = useState<number | null>(null);
  const [syncErrorMessage, setSyncErrorMessage] = useState<string | null>(null);

  // Refs for fresh closures in async Firestore callbacks and safe account partitioning
  const assetsRef = useRef<ITAsset[]>(assets);
  const licensesRef = useRef<SoftwareLicense[]>(licenses);
  const activeUidRef = useRef<string | null>(null);
  const flushingRef = useRef<boolean>(false);
  const retryTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    assetsRef.current = assets;
  }, [assets]);

  useEffect(() => {
    licensesRef.current = licenses;
  }, [licenses]);

  // Visible active records (tombstones are retained in state & storage for cross-device sync)
  const visibleAssets = useMemo(() => assets.filter((a) => !a.deleted), [assets]);
  const visibleLicenses = useMemo(() => licenses.filter((l) => !l.deleted), [licenses]);

  // Current active navigation tab
  const [currentTab, setCurrentTab] = useState<TabType>('dashboard');

  // Modals state
  const [isScannerOpen, setIsScannerOpen] = useState(false);
  const [isSignatureOpen, setIsSignatureOpen] = useState(false);
  const [targetAssetForHandover, setTargetAssetForHandover] = useState<ITAsset | null>(null);

  const [selectedAsset, setSelectedAsset] = useState<ITAsset | null>(null);
  const [isDetailOpen, setIsDetailOpen] = useState(false);

  const [isFormOpen, setIsFormOpen] = useState(false);
  const [editingAsset, setEditingAsset] = useState<ITAsset | null>(null);
  const [prefillTag, setPrefillTag] = useState<string | null>(null);

  const [printAsset, setPrintAsset] = useState<ITAsset | null>(null);
  const [isPrintOpen, setIsPrintOpen] = useState(false);

  const [isAuditOpen, setIsAuditOpen] = useState(false);
  const [isMonetizationOpen, setIsMonetizationOpen] = useState(false);
  const [isDriveOpen, setIsDriveOpen] = useState(false);

  // Persist to the active partition (account-isolated when signed in, unowned local workspace when signed out)
  useEffect(() => {
    const activeUid = activeUidRef.current;
    if (activeUid) {
      saveAccountWorkspace(activeUid, assets, licenses);
    } else {
      saveLocalUnownedWorkspace(assets, licenses);
    }
  }, [assets, licenses]);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY_TIER, activeTier);
    } catch (e) {
      console.warn('Could not save tier to localStorage', e);
    }
  }, [activeTier]);

  useEffect(() => {
    void initNativeAndroidShell();
  }, []);

  const clearRetryTimer = useCallback(() => {
    if (retryTimerRef.current !== null) {
      clearTimeout(retryTimerRef.current);
      retryTimerRef.current = null;
    }
  }, []);

  // Subscribe to Firebase Auth changes and switch workspace partitions safely without erasing data
  useEffect(() => {
    return subscribeAuthState((user) => {
      const prevUid = activeUidRef.current;
      if (prevUid && (!user || user.uid !== prevUid)) {
        // Save the outgoing account's latest state cleanly in its own partition before switching
        saveAccountWorkspace(prevUid, assetsRef.current, licensesRef.current);
      }

      if (!user) {
        clearRetryTimer();
        activeUidRef.current = null;
        setAuthUser(null);
        const localSnap = loadLocalUnownedWorkspace(deviceId);
        assetsRef.current = localSnap.assets;
        licensesRef.current = localSnap.licenses;
        setAssets(localSnap.assets);
        setLicenses(localSnap.licenses);
        setPendingCount(localSnap.outbox.length);
        setConflictCount(0);
        setLastSyncedAt(null);
        setNextRetryAt(null);
        setSyncPhase('signed_out');
        setSyncErrorMessage(null);
        return;
      }

      activeUidRef.current = user.uid;
      setAuthUser(user);
    });
  }, [clearRetryTimer, deviceId]);

  const runOutboxFlush = useCallback(
    async (uid: string, forceRetry = false) => {
      if (flushingRef.current || activeUidRef.current !== uid) return;
      clearRetryTimer();

      if (typeof navigator !== 'undefined' && !navigator.onLine) {
        setPendingCount(loadOutbox(undefined, uid).length);
        setNextRetryAt(null);
        setSyncPhase('offline');
        return;
      }

      flushingRef.current = true;
      setSyncPhase('syncing');
      setSyncErrorMessage(null);

      try {
        const result = await flushPendingOutbox(uid, deviceId, {
          forceRetry,
          onConflictRecord: (entityType, conflictRecord) => {
            if (activeUidRef.current !== uid) return;
            if (entityType === 'asset') {
              const conflictAsset = conflictRecord as ITAsset;
              setAssets((prev) =>
                prev.some((a) => a.id === conflictAsset.id) ? prev : [conflictAsset, ...prev]
              );
            } else {
              const conflictLicense = conflictRecord as SoftwareLicense;
              setLicenses((prev) =>
                prev.some((l) => l.id === conflictLicense.id) ? prev : [conflictLicense, ...prev]
              );
            }
          },
          onPrimaryReconciled: (entityType, primaryRecord) => {
            if (activeUidRef.current !== uid) return;
            if (entityType === 'asset') {
              const updatedAsset = primaryRecord as ITAsset;
              setAssets((prev) =>
                prev.map((a) => (a.id === updatedAsset.id ? updatedAsset : a))
              );
            } else {
              const updatedLic = primaryRecord as SoftwareLicense;
              setLicenses((prev) =>
                prev.map((l) => (l.id === updatedLic.id ? updatedLic : l))
              );
            }
          },
        });

        if (activeUidRef.current !== uid) return;

        setPendingCount(result.remainingCount);
        setLastSyncedAt(
          readInitialTimestamp(getLastSyncedStorageKey(uid)) || Date.now()
        );
        const storedConflicts = readInitialInt(getConflictCountStorageKey(uid));
        setConflictCount(storedConflicts);

        if (result.remainingCount > 0 && result.nextRetryInMs !== null && navigator.onLine) {
          const retryTarget = Date.now() + result.nextRetryInMs;
          setNextRetryAt(retryTarget);
          setSyncPhase('retrying');
          if (result.lastError) {
            setSyncErrorMessage(result.lastError);
          }
          retryTimerRef.current = setTimeout(() => {
            void runOutboxFlush(uid, false);
          }, result.nextRetryInMs);
        } else if (result.remainingCount > 0) {
          setNextRetryAt(null);
          setSyncPhase('offline');
        } else if (result.conflictCount > 0 || storedConflicts > 0) {
          setNextRetryAt(null);
          setSyncPhase('conflict');
        } else {
          setNextRetryAt(null);
          setSyncPhase('synced');
        }
      } catch (err: unknown) {
        if (activeUidRef.current !== uid) return;
        const remaining = loadOutbox(undefined, uid);
        setPendingCount(remaining.length);
        setNextRetryAt(null);
        setSyncPhase(typeof navigator !== 'undefined' && !navigator.onLine ? 'offline' : 'error');
        setSyncErrorMessage(err instanceof Error ? err.message : 'Sync failed.');
      } finally {
        flushingRef.current = false;
      }
    },
    [clearRetryTimer, deviceId]
  );

  // Activate account partition, migrate unowned local records idempotently,
  // perform explicit initial server restore, subscribe to Firestore, and flush outbox on sign-in & reconnect
  useEffect(() => {
    if (!authUser) {
      setSyncPhase('signed_out');
      return;
    }

    const uid = authUser.uid;
    activeUidRef.current = uid;

    if (!authUser.emailVerified) {
      setSyncPhase('error');
      setSyncErrorMessage('Please verify your Google account email to sync.');
      return;
    }

    let cancelled = false;

    const snapshot = activateAccountWorkspace(uid, deviceId);
    assetsRef.current = snapshot.assets;
    licensesRef.current = snapshot.licenses;
    setAssets(snapshot.assets);
    setLicenses(snapshot.licenses);
    setPendingCount(snapshot.outbox.length);
    setConflictCount(readInitialInt(getConflictCountStorageKey(uid)));
    setLastSyncedAt(readInitialTimestamp(getLastSyncedStorageKey(uid)));

    const runAccountRestore = async () => {
      try {
        const remote = await fetchRemoteCollectionsForAccount(uid, deviceId);
        if (cancelled || activeUidRef.current !== uid) return;
        const pending = loadOutbox(undefined, uid);
        const mergedAssets = mergeRemoteWithLocal('asset', assetsRef.current, remote.assets, pending);
        const mergedLicenses = mergeRemoteWithLocal('license', licensesRef.current, remote.licenses, pending);
        assetsRef.current = mergedAssets;
        licensesRef.current = mergedLicenses;
        setAssets(mergedAssets);
        setLicenses(mergedLicenses);
        saveAccountWorkspace(uid, mergedAssets, mergedLicenses);
        setLastSyncedAt(Date.now());
      } catch (err: unknown) {
        if (!cancelled && activeUidRef.current === uid) {
          setSyncErrorMessage(err instanceof Error ? err.message : 'Could not restore cloud records.');
        }
      }
    };

    const unsubscribeRemote = subscribeAccountCollections(uid, deviceId, {
      getLocalAssets: () => assetsRef.current,
      getLocalLicenses: () => licensesRef.current,
      onAssetsMerged: (merged) => {
        if (cancelled || activeUidRef.current !== uid) return;
        assetsRef.current = merged;
        setAssets(merged);
        saveAccountWorkspace(uid, merged, licensesRef.current);
        setSelectedAsset((prevSel) => {
          if (!prevSel) return null;
          const updatedSel = merged.find((a) => a.id === prevSel.id);
          if (!updatedSel || updatedSel.deleted) return null;
          return updatedSel;
        });
        setLastSyncedAt(Date.now());
        setSyncPhase((prev) =>
          prev === 'conflict'
            ? 'conflict'
            : loadOutbox(undefined, uid).length > 0
            ? prev
            : 'synced'
        );
      },
      onLicensesMerged: (merged) => {
        if (cancelled || activeUidRef.current !== uid) return;
        licensesRef.current = merged;
        setLicenses(merged);
        saveAccountWorkspace(uid, assetsRef.current, merged);
        setLastSyncedAt(Date.now());
        setSyncPhase((prev) =>
          prev === 'conflict'
            ? 'conflict'
            : loadOutbox(undefined, uid).length > 0
            ? prev
            : 'synced'
        );
      },
      onSyncError: (errMsg) => {
        if (cancelled || activeUidRef.current !== uid) return;
        setSyncPhase(typeof navigator !== 'undefined' && !navigator.onLine ? 'offline' : 'error');
        setSyncErrorMessage(errMsg);
      },
    });

    const triggerConnectedSync = () => {
      if (cancelled || activeUidRef.current !== uid) return;
      if (typeof navigator !== 'undefined' && !navigator.onLine) {
        setSyncPhase('offline');
        return;
      }
      void syncUserProfileDoc(authUser, deviceId).catch((err: unknown) => {
        if (!cancelled && activeUidRef.current === uid) {
          setSyncErrorMessage(err instanceof Error ? err.message : 'Failed to update sync profile.');
        }
      });
      void runAccountRestore().then(() => {
        if (!cancelled && activeUidRef.current === uid) {
          void runOutboxFlush(uid, true);
        }
      });
    };

    if (isOnline) {
      triggerConnectedSync();
    } else {
      setSyncPhase('offline');
    }

    const unregisterResume = registerAppResumeHandler(() => {
      triggerConnectedSync();
    });

    return () => {
      cancelled = true;
      clearRetryTimer();
      unregisterResume();
      unsubscribeRemote();
    };
  }, [authUser, isOnline, deviceId, runOutboxFlush, clearRetryTimer]);

  // Keep selectedAsset closing if deleted from remote sync
  useEffect(() => {
    if (isDetailOpen && !selectedAsset) {
      setIsDetailOpen(false);
    }
  }, [isDetailOpen, selectedAsset]);

  // Android hardware back handler
  useEffect(() => {
    return registerAndroidBackHandler(() => {
      if (isDriveOpen) { setIsDriveOpen(false); return true; }
      if (isMonetizationOpen) { setIsMonetizationOpen(false); return true; }
      if (isAuditOpen) { setIsAuditOpen(false); return true; }
      if (isPrintOpen) { setIsPrintOpen(false); return true; }
      if (isFormOpen) { setIsFormOpen(false); return true; }
      if (isDetailOpen) { setIsDetailOpen(false); return true; }
      if (isSignatureOpen) { setIsSignatureOpen(false); return true; }
      if (isScannerOpen) { setIsScannerOpen(false); return true; }
      if (currentTab !== 'dashboard') {
        setCurrentTab('dashboard');
        return true;
      }
      return false;
    });
  }, [
    isDriveOpen,
    isMonetizationOpen,
    isAuditOpen,
    isPrintOpen,
    isFormOpen,
    isDetailOpen,
    isSignatureOpen,
    isScannerOpen,
    currentTab,
  ]);

  const queueAssetMutation = (
    nextAsset: ITAsset,
    baseVersion: number,
    action: 'upsert' | 'delete'
  ) => {
    const scope = authUser ? authUser.uid : LOCAL_WORKSPACE_SCOPE;
    const scopedAsset = authUser ? { ...nextAsset, ownerUid: authUser.uid } : nextAsset;
    enqueuePendingOp('asset', scopedAsset.id, action, scopedAsset, baseVersion, undefined, Date.now(), scope);
    setPendingCount(loadOutbox(undefined, scope).length);
    if (authUser && authUser.emailVerified && isOnline) {
      void runOutboxFlush(authUser.uid, true);
    } else if (authUser && !isOnline) {
      setSyncPhase('offline');
    }
  };

  const queueLicenseMutation = (
    nextLicense: SoftwareLicense,
    baseVersion: number,
    action: 'upsert' | 'delete'
  ) => {
    const scope = authUser ? authUser.uid : LOCAL_WORKSPACE_SCOPE;
    const scopedLicense = authUser ? { ...nextLicense, ownerUid: authUser.uid } : nextLicense;
    enqueuePendingOp('license', scopedLicense.id, action, scopedLicense, baseVersion, undefined, Date.now(), scope);
    setPendingCount(loadOutbox(undefined, scope).length);
    if (authUser && authUser.emailVerified && isOnline) {
      void runOutboxFlush(authUser.uid, true);
    } else if (authUser && !isOnline) {
      setSyncPhase('offline');
    }
  };

  const handleGoogleSignIn = async () => {
    setIsAuthLoading(true);
    setSyncErrorMessage(null);
    try {
      await signInWithGoogleSync();
      playBeep('success');
    } finally {
      setIsAuthLoading(false);
    }
  };

  const handleGoogleSignOut = async () => {
    setIsAuthLoading(true);
    try {
      clearRetryTimer();
      if (authUser?.uid) {
        saveAccountWorkspace(authUser.uid, assetsRef.current, licensesRef.current);
      }
      await logoutGoogle();
      setSyncPhase('signed_out');
      setSyncErrorMessage(null);
      playBeep('success');
    } finally {
      setIsAuthLoading(false);
    }
  };

  const handleSyncNow = async () => {
    if (!authUser || !authUser.emailVerified) return;
    setSyncPhase('syncing');
    try {
      const remote = await fetchRemoteCollectionsForAccount(authUser.uid, deviceId);
      const pending = loadOutbox(undefined, authUser.uid);
      const mergedAssets = mergeRemoteWithLocal('asset', assetsRef.current, remote.assets, pending);
      const mergedLicenses = mergeRemoteWithLocal('license', licensesRef.current, remote.licenses, pending);
      assetsRef.current = mergedAssets;
      licensesRef.current = mergedLicenses;
      setAssets(mergedAssets);
      setLicenses(mergedLicenses);
      saveAccountWorkspace(authUser.uid, mergedAssets, mergedLicenses);
    } catch {
      // Outbox flush below still updates sync error/offline phase accurately
    }
    await runOutboxFlush(authUser.uid, true);
  };

  const handleRestoreFleet = (restoredAssets: ITAsset[], restoredLicenses: SoftwareLicense[]) => {
    playBeep('success');
    const now = Date.now();
    const scope = authUser ? authUser.uid : LOCAL_WORKSPACE_SCOPE;
    const existingAssetsById = new Map(assetsRef.current.map((a) => [a.id, a]));
    const normalizedAssets = restoredAssets.map((raw) => {
      const norm = normalizeAssetForSync(
        authUser ? { ...raw, ownerUid: authUser.uid } : raw,
        deviceId,
        now
      );
      const prev = existingAssetsById.get(norm.id);
      const baseVersion = prev ? prev.version || 1 : 0;
      const updated: ITAsset = {
        ...norm,
        deleted: false,
        deletedAt: null,
        version: baseVersion + 1,
        updatedAt: now,
        updatedByDevice: deviceId,
      };
      enqueuePendingOp('asset', updated.id, 'upsert', updated, baseVersion, undefined, now, scope);
      return updated;
    });

    const restoredAssetIds = new Set(normalizedAssets.map((a) => a.id));
    const untouchedAssets = assetsRef.current.filter((a) => !restoredAssetIds.has(a.id));
    setAssets([...normalizedAssets, ...untouchedAssets]);

    const existingLicensesById = new Map(licensesRef.current.map((l) => [l.id, l]));
    const normalizedLicenses = restoredLicenses.map((raw) => {
      const norm = normalizeLicenseForSync(
        authUser ? { ...raw, ownerUid: authUser.uid } : raw,
        deviceId,
        now
      );
      const prev = existingLicensesById.get(norm.id);
      const baseVersion = prev ? prev.version || 1 : 0;
      const updated: SoftwareLicense = {
        ...norm,
        deleted: false,
        deletedAt: null,
        version: baseVersion + 1,
        updatedAt: now,
        updatedByDevice: deviceId,
      };
      enqueuePendingOp('license', updated.id, 'upsert', updated, baseVersion, undefined, now, scope);
      return updated;
    });

    const restoredLicIds = new Set(normalizedLicenses.map((l) => l.id));
    const untouchedLicenses = licensesRef.current.filter((l) => !restoredLicIds.has(l.id));
    setLicenses([...normalizedLicenses, ...untouchedLicenses]);

    setPendingCount(loadOutbox(undefined, scope).length);
    if (authUser && authUser.emailVerified && isOnline) {
      void runOutboxFlush(authUser.uid, true);
    }
  };

  // Handlers
  const handleSelectAsset = (asset: ITAsset) => {
    setSelectedAsset(asset);
    setIsDetailOpen(true);
  };

  const handleOpenAddModal = (tag?: string) => {
    setEditingAsset(null);
    setPrefillTag(tag || null);
    setIsFormOpen(true);
  };

  const handleOpenEditModal = (asset: ITAsset) => {
    setEditingAsset(asset);
    setPrefillTag(null);
    setIsFormOpen(true);
  };

  const handleSaveAsset = (formData: Partial<ITAsset>) => {
    playBeep('success');
    const now = Date.now();
    if (editingAsset) {
      const baseVersion = editingAsset.version || 1;
      const updated: ITAsset = normalizeAssetForSync(
        {
          ...editingAsset,
          ...formData,
          version: baseVersion + 1,
          updatedAt: now,
          updatedByDevice: deviceId,
          deleted: false,
          deletedAt: null,
        } as ITAsset,
        deviceId,
        now
      );
      setAssets((prev) => prev.map((a) => (a.id === editingAsset.id ? updated : a)));
      if (selectedAsset && selectedAsset.id === editingAsset.id) {
        setSelectedAsset(updated);
      }
      queueAssetMutation(updated, baseVersion, 'upsert');
    } else {
      const newId = generateStableId('ast');
      const newAsset: ITAsset = normalizeAssetForSync(
        {
          id: newId,
          tag: (formData.tag || '').trim(),
          serialNumber: (formData.serialNumber || '').trim(),
          model: (formData.model || '').trim(),
          manufacturer: (formData.manufacturer || '').trim(),
          category: formData.category || 'laptop',
          status: formData.status || 'available',
          location: (formData.location || '').trim(),
          purchaseDate: formData.purchaseDate || new Date(now).toISOString().split('T')[0],
          purchaseCost: formData.purchaseCost || 0,
          residualValue: formData.residualValue || 0,
          lifespanMonths: formData.lifespanMonths || 36,
          warrantyExpires: formData.warrantyExpires || '',
          processor: formData.processor || '',
          ram: formData.ram || '',
          storage: formData.storage || '',
          operatingSystem: formData.operatingSystem || '',
          assignedUser: formData.assignedUser,
          department: formData.department,
          notes: formData.notes || '',
          maintenanceHistory: [],
          custodyHistory: [],
          version: 1,
          updatedAt: now,
          updatedByDevice: deviceId,
          deleted: false,
        },
        deviceId,
        now
      );
      setAssets((prev) => [newAsset, ...prev]);
      queueAssetMutation(newAsset, 0, 'upsert');
    }
  };

  const handleDeleteAsset = (id: string) => {
    playBeep('warning');
    const now = Date.now();
    const target = assetsRef.current.find((a) => a.id === id);
    if (!target) return;

    const baseVersion = target.version || 1;
    const tombstone: ITAsset = {
      ...target,
      deleted: true,
      deletedAt: now,
      version: baseVersion + 1,
      updatedAt: now,
      updatedByDevice: deviceId,
    };

    setAssets((prev) => prev.map((a) => (a.id === id ? tombstone : a)));
    setIsDetailOpen(false);
    setSelectedAsset(null);
    queueAssetMutation(tombstone, baseVersion, 'delete');
  };

  const handleCheckInAsset = (asset: ITAsset) => {
    playBeep('success');
    const now = Date.now();
    const baseVersion = asset.version || 1;
    const updated: ITAsset = {
      ...asset,
      status: 'available',
      assignedUser: undefined,
      assignedEmail: undefined,
      department: undefined,
      version: baseVersion + 1,
      updatedAt: now,
      updatedByDevice: deviceId,
    };
    setAssets((prev) => prev.map((a) => (a.id === asset.id ? updated : a)));
    if (selectedAsset && selectedAsset.id === asset.id) {
      setSelectedAsset(updated);
    }
    queueAssetMutation(updated, baseVersion, 'upsert');
  };

  const handleStartCheckOut = (asset: ITAsset) => {
    setTargetAssetForHandover(asset);
    setIsSignatureOpen(true);
  };

  const handleConfirmHandover = (custodyData: {
    assignedTo: string;
    employeeEmail: string;
    department: Department;
    condition: 'Brand New' | 'Excellent' | 'Good' | 'Fair';
    signatureDataUrl: string;
    notes?: string;
  }) => {
    if (!targetAssetForHandover) return;
    const now = Date.now();
    const baseVersion = targetAssetForHandover.version || 1;

    const newRecord = stripUndefinedDeep({
      id: generateStableId('ast').replace(/^ast-/, 'cst-'),
      assignedTo: custodyData.assignedTo,
      employeeEmail: custodyData.employeeEmail,
      department: custodyData.department,
      assignedDate: new Date(now).toISOString().split('T')[0],
      signatureDataUrl: custodyData.signatureDataUrl,
      conditionAtHandover: custodyData.condition,
      ...(custodyData.notes ? { notes: custodyData.notes } : {}),
    });

    const updated: ITAsset = normalizeAssetForSync(
      {
        ...targetAssetForHandover,
        status: 'in_use',
        assignedUser: custodyData.assignedTo,
        assignedEmail: custodyData.employeeEmail,
        department: custodyData.department,
        location: targetAssetForHandover.location || custodyData.department,
        custodyHistory: [newRecord, ...targetAssetForHandover.custodyHistory],
        version: baseVersion + 1,
        updatedAt: now,
        updatedByDevice: deviceId,
      },
      deviceId,
      now
    );

    setAssets((prev) =>
      prev.map((a) => (a.id === targetAssetForHandover.id ? updated : a))
    );

    if (selectedAsset && selectedAsset.id === targetAssetForHandover.id) {
      setSelectedAsset(updated);
    }
    setTargetAssetForHandover(null);
    queueAssetMutation(updated, baseVersion, 'upsert');
  };

  const handleAddMaintenance = (assetId: string, logData: Omit<MaintenanceLog, 'id'>) => {
    playBeep('success');
    const now = Date.now();
    const newLog: MaintenanceLog = stripUndefinedDeep({
      id: generateStableId('ast').replace(/^ast-/, 'mnt-'),
      ...logData,
    });

    const target = assetsRef.current.find((a) => a.id === assetId);
    if (!target) return;
    const baseVersion = target.version || 1;
    const updated: ITAsset = normalizeAssetForSync(
      {
        ...target,
        maintenanceHistory: [newLog, ...target.maintenanceHistory],
        version: baseVersion + 1,
        updatedAt: now,
        updatedByDevice: deviceId,
      },
      deviceId,
      now
    );

    setAssets((prev) => prev.map((a) => (a.id === assetId ? updated : a)));
    if (selectedAsset && selectedAsset.id === assetId) {
      setSelectedAsset(updated);
    }
    queueAssetMutation(updated, baseVersion, 'upsert');
  };

  const handleCompleteAudit = (verifiedTagIds: string[], location: string) => {
    const now = Date.now();
    const today = new Date(now).toISOString().split('T')[0];
    const modified: { updated: ITAsset; baseVersion: number }[] = [];

    setAssets((prev) =>
      prev.map((a) => {
        if (!a.deleted && verifiedTagIds.includes(a.tag)) {
          const baseVersion = a.version || 1;
          const updated: ITAsset = {
            ...a,
            lastAuditedDate: today,
            location: location || a.location,
            version: baseVersion + 1,
            updatedAt: now,
            updatedByDevice: deviceId,
          };
          modified.push({ updated, baseVersion });
          return updated;
        }
        return a;
      })
    );

    for (const item of modified) {
      queueAssetMutation(item.updated, item.baseVersion, 'upsert');
    }
  };

  const handleUpdateAssetLocation = (tag: string, newLocation: string) => {
    const now = Date.now();
    const target = assetsRef.current.find((a) => !a.deleted && a.tag === tag);
    if (!target) return;
    const baseVersion = target.version || 1;
    const updated: ITAsset = {
      ...target,
      location: newLocation,
      version: baseVersion + 1,
      updatedAt: now,
      updatedByDevice: deviceId,
    };
    setAssets((prev) => prev.map((a) => (a.id === target.id ? updated : a)));
    queueAssetMutation(updated, baseVersion, 'upsert');
  };

  const handleAddLicense = (lic: SoftwareLicense) => {
    playBeep('success');
    const now = Date.now();
    const normalized = normalizeLicenseForSync(
      {
        ...lic,
        id: lic.id || generateStableId('lic'),
        version: 1,
        updatedAt: now,
        updatedByDevice: deviceId,
        deleted: false,
      },
      deviceId,
      now
    );
    setLicenses((prev) => [normalized, ...prev]);
    queueLicenseMutation(normalized, 0, 'upsert');
  };

  const handleResetData = () => {
    const now = Date.now();
    if (authUser) {
      const assetTombstones = assetsRef.current.map((a) => {
        if (a.deleted) return a;
        const baseVersion = a.version || 1;
        const tomb: ITAsset = {
          ...a,
          ownerUid: authUser.uid,
          deleted: true,
          deletedAt: now,
          version: baseVersion + 1,
          updatedAt: now,
          updatedByDevice: deviceId,
        };
        enqueuePendingOp('asset', tomb.id, 'delete', tomb, baseVersion, undefined, now, authUser.uid);
        return tomb;
      });
      const licTombstones = licensesRef.current.map((l) => {
        if (l.deleted) return l;
        const baseVersion = l.version || 1;
        const tomb: SoftwareLicense = {
          ...l,
          ownerUid: authUser.uid,
          deleted: true,
          deletedAt: now,
          version: baseVersion + 1,
          updatedAt: now,
          updatedByDevice: deviceId,
        };
        enqueuePendingOp('license', tomb.id, 'delete', tomb, baseVersion, undefined, now, authUser.uid);
        return tomb;
      });
      setAssets(assetTombstones);
      setLicenses(licTombstones);
      setPendingCount(loadOutbox(undefined, authUser.uid).length);
      if (authUser.emailVerified && isOnline) {
        void runOutboxFlush(authUser.uid, true);
      }
    } else {
      setAssets([]);
      setLicenses([]);
      saveLocalUnownedWorkspace([], []);
      saveOutbox([], undefined, LOCAL_WORKSPACE_SCOPE);
      setPendingCount(0);
    }
    setActiveTier('pro');
    localStorage.removeItem(STORAGE_KEY_TIER);
    playBeep('success');
  };

  const handleExportData = async (): Promise<boolean> => {
    const json = JSON.stringify(
      { assets: visibleAssets, licenses: visibleLicenses, exportedAt: new Date().toISOString() },
      null,
      2
    );
    const name = `trackora_fleet_backup_${Date.now()}.json`;
    if (isNativeAndroid()) {
      return (
        await registerPlugin<{ save(options: { name: string; json: string }): Promise<{ saved: boolean }> }>(
          'BackupFile'
        ).save({ name, json })
      ).saved;
    }
    const url = URL.createObjectURL(new Blob([json], { type: 'application/json' }));
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = name;
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    return true;
  };

  const openDriveBackup = () => {
    if (isNativeAndroid()) {
      void handleExportData().catch(() => {
        setSyncErrorMessage(t('backupExportFailed'));
      });
      return;
    }
    setIsDriveOpen(true);
  };

  const handleOpenPrint = (asset: ITAsset) => {
    setPrintAsset(asset);
    setIsPrintOpen(true);
  };

  const getTabTitle = () => {
    switch (currentTab) {
      case 'dashboard': return t('tabOverview');
      case 'assets': return t('tabHardware');
      case 'audit': return t('tabAudit');
      case 'licenses': return t('tabLicenses');
      case 'pricing': return t('tabPlans');
    }
  };

  const syncStatus: SyncStatusInfo = {
    phase: syncPhase,
    pendingCount,
    conflictCount,
    lastSyncedAt,
    errorMessage: syncErrorMessage,
    nextRetryAt,
  };

  return (
    <AndroidFrame
      activeTier={activeTier}
      onOpenMonetization={() => setIsMonetizationOpen(true)}
      onResetData={handleResetData}
      onExportData={handleExportData}
    >
      <FirstRunGuide />

      {/* Top Android Material 3 App Bar */}
      <TopBar
        title={getTabTitle()}
        onOpenAddModal={() => handleOpenAddModal()}
        onExportData={handleExportData}
        onOpenDriveModal={openDriveBackup}
        authUser={authUser}
        syncStatus={syncStatus}
        isAuthLoading={isAuthLoading}
        onGoogleSignIn={handleGoogleSignIn}
        onGoogleSignOut={handleGoogleSignOut}
        onSyncNow={handleSyncNow}
      />

      <main key={currentTab} className="trackora-screen flex min-h-0 flex-1 flex-col" dir={isRtl ? 'rtl' : 'ltr'}>
        {currentTab === 'dashboard' && (
          <DashboardView
            assets={visibleAssets}
            licenses={visibleLicenses}
            activeTier={activeTier}
            onOpenScanner={() => setIsScannerOpen(true)}
            onOpenAudit={() => setIsAuditOpen(true)}
            onOpenAddModal={() => handleOpenAddModal()}
            onSelectAsset={handleSelectAsset}
            onOpenLicenses={() => setCurrentTab('licenses')}
            onOpenMonetization={() => setIsMonetizationOpen(true)}
            onOpenDrive={openDriveBackup}
          />
        )}

        {currentTab === 'assets' && (
          <AssetsListView
            assets={visibleAssets}
            onSelectAsset={handleSelectAsset}
            onOpenAddModal={() => handleOpenAddModal()}
            onOpenScanner={() => setIsScannerOpen(true)}
          />
        )}

        {currentTab === 'audit' && (
          <div className="flex-1 flex flex-col p-4 pb-20 md:pb-6 overflow-y-auto">
            <div className="bg-[#171a22] border border-white/[0.08] rounded-[32px] p-6 text-center space-y-4 my-auto shadow-xl">
              <div className="w-16 h-16 rounded-3xl bg-emerald-500/15 border border-emerald-500/30 text-emerald-400 flex items-center justify-center mx-auto shadow-md">
                <svg className="w-8 h-8" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                  <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M9 5H7a2 2 0 00-2 2v12a2 2 0 002 2h10a2 2 0 002-2V7a2 2 0 00-2-2h-2M9 5a2 2 0 002 2h2a2 2 0 002-2M9 5a2 2 0 012-2h2a2 2 0 012 2m-6 9l2 2 4-4" />
                </svg>
              </div>
              <div>
                <h2 className="text-base font-bold text-slate-100">
                  {t('auditTitle')}
                </h2>
                <p className="text-xs text-slate-400 mt-1 max-w-sm mx-auto leading-relaxed">
                  {t('auditSubtitle')}
                </p>
              </div>
              <button
                onClick={() => setIsAuditOpen(true)}
                className="px-6 py-3 rounded-full bg-emerald-600 hover:bg-emerald-500 text-white font-semibold text-xs shadow-lg shadow-emerald-500/25 active:scale-95 transition-all"
              >
                {t('launchAudit')}
              </button>
            </div>
          </div>
        )}

        {currentTab === 'licenses' && (
          <LicensesView
            licenses={visibleLicenses}
            onAddLicense={handleAddLicense}
          />
        )}

        {currentTab === 'pricing' && (
          <div className="flex-1 flex flex-col p-4 pb-20 md:pb-6 overflow-y-auto">
            <div className="bg-[#171a22] border border-white/[0.08] rounded-[32px] p-6 text-center space-y-4 my-auto shadow-xl">
              <div className="w-16 h-16 rounded-3xl bg-amber-500/15 border border-amber-500/30 text-amber-400 flex items-center justify-center mx-auto shadow-md">
                <svg className="w-8 h-8" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                  <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M12 8c-1.657 0-3 .895-3 2s1.343 2 3 2 3 .895 3 2-1.343 2-3 2m0-8c1.11 0 2.08.402 2.599 1M12 8V7m0 1v8m0 0v1m0-1c-1.11 0-2.08-.402-2.599-1M21 12a9 9 0 11-18 0 9 9 0 0118 0z" />
                </svg>
              </div>
              <div>
                <h2 className="text-base font-bold text-slate-100">
                  {t('tabPlans')}
                </h2>
                <p className="text-xs text-slate-400 mt-1 max-w-sm mx-auto leading-relaxed">
                  {t('saasRoiPitchTool')}
                </p>
              </div>
              <button
                onClick={() => setIsMonetizationOpen(true)}
                className="px-6 py-3 rounded-full bg-gradient-to-r from-amber-600 to-orange-600 hover:from-amber-500 hover:to-orange-500 text-white font-semibold text-xs shadow-lg shadow-amber-500/25 active:scale-95 transition-all"
              >
                {t('tabPlans')}
              </button>
            </div>
          </div>
        )}
      </main>

      {/* Bottom Material 3 Navigation Bar */}
      <BottomNav
        currentTab={currentTab}
        onSelectTab={(tab) => {
          playBeep('success');
          setCurrentTab(tab);
        }}
        onOpenScanner={() => setIsScannerOpen(true)}
      />

      {/* Modals */}
      <ScannerModal
        isOpen={isScannerOpen}
        onClose={() => setIsScannerOpen(false)}
        assets={visibleAssets}
        onSelectAsset={handleSelectAsset}
        onQuickCheckIn={handleCheckInAsset}
        onQuickCheckOut={handleStartCheckOut}
        onAddNewWithTag={(tag) => handleOpenAddModal(tag)}
      />

      <SignatureModal
        isOpen={isSignatureOpen}
        onClose={() => {
          setIsSignatureOpen(false);
          setTargetAssetForHandover(null);
        }}
        asset={targetAssetForHandover}
        onConfirmHandover={handleConfirmHandover}
      />

      <AssetDetailModal
        isOpen={isDetailOpen}
        onClose={() => {
          setIsDetailOpen(false);
          setSelectedAsset(null);
        }}
        asset={selectedAsset}
        onCheckOut={handleStartCheckOut}
        onCheckIn={handleCheckInAsset}
        onPrintLabel={handleOpenPrint}
        onEdit={handleOpenEditModal}
        onDelete={handleDeleteAsset}
        onAddMaintenance={handleAddMaintenance}
      />

      <AssetFormModal
        isOpen={isFormOpen}
        onClose={() => {
          setIsFormOpen(false);
          setEditingAsset(null);
          setPrefillTag(null);
        }}
        onSave={handleSaveAsset}
        initialAsset={editingAsset}
        initialTag={prefillTag}
      />

      <PrintLabelModal
        isOpen={isPrintOpen}
        onClose={() => {
          setIsPrintOpen(false);
          setPrintAsset(null);
        }}
        asset={printAsset}
      />

      <AuditModeModal
        isOpen={isAuditOpen}
        onClose={() => setIsAuditOpen(false)}
        assets={visibleAssets}
        onCompleteAudit={handleCompleteAudit}
        onUpdateAssetLocation={handleUpdateAssetLocation}
      />

      <MonetizationModal
        isOpen={isMonetizationOpen}
        onClose={() => setIsMonetizationOpen(false)}
        currentTier={activeTier}
        onSelectTier={(tier) => setActiveTier(tier)}
        totalAssetsCount={visibleAssets.length}
      />

      <GoogleDriveModal
        isOpen={isDriveOpen}
        onClose={() => setIsDriveOpen(false)}
        assets={visibleAssets}
        licenses={visibleLicenses}
        onRestoreFleet={handleRestoreFleet}
      />

      <OfflineIndicator pendingCount={pendingCount} />
    </AndroidFrame>
  );
}

export default function App() {
  return (
    <LanguageProvider>
      <MainAppContent />
    </LanguageProvider>
  );
}
