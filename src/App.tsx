/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useState, useEffect, useRef, useMemo, useCallback } from 'react';

import { User } from 'firebase/auth';
import { ITAsset, SoftwareLicense, PricingTier, RepairInput, Reservation, ReservationAction, Department, SyncPhase, SyncStatusInfo } from './types/asset';
import { AndroidFrame } from './components/AndroidFrame';
import { FirstRunGuide } from './components/FirstRunGuide';
import { TopBar } from './components/TopBar';
import { BottomNav, SideNavRail, TabType } from './components/BottomNav';
import { DashboardView } from './components/DashboardView';
import { AssetsListView } from './components/AssetsListView';

import { MoreView } from './components/MoreView';

import { SignatureModal, LoanDialog, scheduled, overlap, changeReservation, issueReservation, activeLoan, applyLoanChange, localDay, validLoanDay, type LoanChange, type LoanAction, type OpenLoan } from './components/SignatureModal';
import { AssetDetailModal, applyRepair, pendingRepair } from './components/AssetDetailModal';
import { AssetFormModal } from './components/AssetFormModal';

import { MonetizationModal } from './components/MonetizationModal';
import { GoogleDriveModal } from './components/GoogleDriveModal';
import { OfflineIndicator, useOnlineStatus } from './components/OfflineIndicator';
import { playBeep } from './utils/audio';
import { registerPlugin } from '@capacitor/core';
import {
  isNativeAndroid,
  initNativeAndroidShell,
  registerAndroidBackHandler, useBackLayer,
  registerAppResumeHandler,
} from './utils/nativeAndroid';
import {
  getDynamicColorOptIn,
  isDynamicWallpaperColorSupported,
  setDynamicColorOptIn,
  syncDynamicWallpaperTheme,
} from './utils/dynamicTheme';
import { LanguageProvider, useLanguage } from './i18n/LanguageContext';
import {
  FormattedAuthError,
  cancelGoogleSignIn,
  logoutGoogle,
  normalizeAuthError,
  signInWithGoogleSync,
  subscribeAuthState,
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
  onStorageError,
} from './services/syncEngine';
import {
  fetchRemoteCollectionsForAccount,

  flushPendingOutbox,
  subscribeAccountCollections,
  syncUserProfileDoc,
  syncWorkspaceCurrencyDoc,
} from './services/firestoreSync';
import {
  getWorkspaceCurrencyStorageKey, getExcelCurrencyFormat, detectRegionalCurrency,
  getWorkspaceCurrency,
  setWorkspaceCurrency,
} from './utils/currency';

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

const ScannerModal = React.lazy(() => import('./components/ScannerModal').then(m => ({default: m.ScannerModal})));
const PrintLabelModal = React.lazy(() => import('./components/PrintLabelModal').then(m => ({default: m.PrintLabelModal})));
const AuditsView = React.lazy(() => import('./components/AuditsView').then(m => ({default: m.AuditsView})));
function unchanged(a: unknown[], b: unknown[]) { return a.length === b.length && a.every((x,i)=> x === b[i] || JSON.stringify(x) === JSON.stringify(b[i])); }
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

  const [currencyCode, setCurrencyCode] = useState('USD');
  const [guideOpen, setGuideOpen] = useState(() => {
    try {
      return localStorage.getItem('trackora.firstRunGuide.v1') !== 'done';
    } catch {
      return true;
    }
  });
  const [workspaceReady, setWorkspaceReady] = useState(false);
  const currencyQueue = useRef(Promise.resolve());
  const syncCurrency = useCallback((uid: string, fallback: string) => {
    currencyQueue.current = currencyQueue.current.then(async () => {
      if (activeUidRef.current !== uid || !navigator.onLine) return;
      const key = getWorkspaceCurrencyStorageKey(uid) + '_pending';
      const pending = localStorage.getItem(key);
      const result = await syncWorkspaceCurrencyDoc(uid, pending || fallback, deviceId, !!pending);
      if (activeUidRef.current !== uid || localStorage.getItem(key) !== pending) return;
      if (pending) localStorage.removeItem(key);
      setWorkspaceCurrency(result, uid);
      setCurrencyCode(result);
    }).catch(() => {
      if (activeUidRef.current === uid) setSyncErrorMessage('Currency sync pending. Will retry when reconnected.');
    });
    return currencyQueue.current;
  }, [deviceId]);
  const handleUpdateCurrency = useCallback((code: string) => {
    if (!/^[A-Z]{3}$/.test(code)) return;
    const uid = activeUidRef.current;
    setCurrencyCode(code);
    setWorkspaceCurrency(code, uid);
    if (uid) {
      localStorage.setItem(getWorkspaceCurrencyStorageKey(uid) + '_pending', code);
      syncCurrency(uid, code);
    }
  }, [syncCurrency]);

  // Account & Cloud Sync state
  const [authUser, setAuthUser] = useState<User | null>(null);
  const [isAuthLoading, setIsAuthLoading] = useState(false);
  const [authError, setAuthError] = useState<FormattedAuthError | null>(null);
  const [isAccountSheetOpen, setIsAccountSheetOpen] = useState(false);
  const [dynamicColorsEnabled, setDynamicColorsEnabled] = useState<boolean>(() =>
    getDynamicColorOptIn()
  );
  const [isDynamicColorSupported, setIsDynamicColorSupported] = useState(false);
  const [migrationPaused, setMigrationPaused] = useState(false);
  const migrationNotice = isRtl ? 'تعذر حفظ بعض السجلات المحلية. وفر مساحة ثم اضغط على المزامنة الآن بالحساب نفسه.' : 'Some local records could not be saved to your account. Free up storage and tap Sync Now with the same account.';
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
  // An outgoing request may still be pending after switching accounts.
  // Each session owns its locks, including when returning to the same UID.
  const syncSession = useRef({ flushing: false, refreshing: false });
  const assetsConfirmedRef = useRef(false);
  const licensesConfirmedRef = useRef(false);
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
  const [currentTab, setCurrentTab] = useState<TabType>('home');
  const tabTrail = useRef<TabType[]>([]);
  const selectTab = (tab: TabType) => {
    if (tab === currentTab) return;
    tabTrail.current = tab === 'home' ? [] : [...tabTrail.current.filter(t => t !== tab && t !== currentTab), currentTab];
    setCurrentTab(tab);
  };

  // Modals state
  const [loanTask, setLoanTask] = useState<{asset: ITAsset; action: LoanAction} | null>(null);
  const [isScannerOpen, setIsScannerOpen] = useState(false);
  const [pickup, setPickup] = useState<Reservation>();
  const [isSignatureOpen, setIsSignatureOpen] = useState(false);
  const [targetAssetForHandover, setTargetAssetForHandover] = useState<ITAsset | null>(null);

  const [selectedAsset, setSelectedAsset] = useState<ITAsset | null>(null);
  const [startInRepairs, setStartInRepairs] = useState(false);
  const [isDetailOpen, setIsDetailOpen] = useState(false);

  const [isFormOpen, setIsFormOpen] = useState(false);
  const [editingAsset, setEditingAsset] = useState<ITAsset | null>(null);
  const [prefillSerial, setPrefillSerial] = useState<string | null>(null);

  const [printAsset, setPrintAsset] = useState<ITAsset | null>(null);
  const [isPrintOpen, setIsPrintOpen] = useState(false);

  const [isMonetizationOpen, setIsMonetizationOpen] = useState(false);
  const [isDriveOpen, setIsDriveOpen] = useState(false);

  // Persist to the active partition (account-isolated when signed in, unowned local workspace when signed out)
  useEffect(() => {
    if (!workspaceReady || (authUser?.uid ?? null) !== activeUidRef.current) return;
    const activeUid = activeUidRef.current;
    if (activeUid) {
      const ok = saveAccountWorkspace(activeUid, assets, licenses);
      if (!ok) {
        setSyncErrorMessage('Storage quota exceeded: Changes could not be saved to local storage.');
        setSyncPhase('error');
      }
    } else {
      const ok = saveLocalUnownedWorkspace(assets, licenses);
      if (!ok) {
        setSyncErrorMessage('Storage quota exceeded: Changes could not be saved to local storage.');
        setSyncPhase('error');
      }
    }
  }, [assets, licenses]);

  useEffect(() => {
    return onStorageError((key, err) => {
      const msg = err instanceof Error ? err.message : 'Storage quota exceeded or storage unavailable';
      setSyncErrorMessage(`Device storage error (${key}): ${msg}`);
      setSyncPhase('error');
    });
  }, []);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY_TIER, activeTier);
    } catch (e) {
      console.warn('Could not save tier to localStorage', e);
    }
  }, [activeTier]);

  useEffect(() => {
    void initNativeAndroidShell();
    void isDynamicWallpaperColorSupported().then(setIsDynamicColorSupported);
  }, []);

  useEffect(() => {
    void syncDynamicWallpaperTheme(dynamicColorsEnabled);
    if (!dynamicColorsEnabled || typeof window === 'undefined') return;
    const media = window.matchMedia('(prefers-color-scheme: dark)');
    const handleSchemeChange = () => {
      void syncDynamicWallpaperTheme(true);
    };
    media.addEventListener('change', handleSchemeChange);
    const unregisterResume = registerAppResumeHandler(() => {
      void syncDynamicWallpaperTheme(true);
    });
    return () => {
      media.removeEventListener('change', handleSchemeChange);
      unregisterResume();
    };
  }, [dynamicColorsEnabled]);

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
      if (prevUid !== (user?.uid ?? null)) {
        assetsConfirmedRef.current = licensesConfirmedRef.current = false;
        syncSession.current = { flushing: false, refreshing: false };
        clearRetryTimer();
        setNextRetryAt(null);
        setRefreshNotice('');
        setPullDistance(0);
        setSyncErrorMessage(null);
        setSyncPhase(user ? (navigator.onLine ? 'syncing' : 'offline') : 'signed_out');
        setMigrationPaused(false);
        tabTrail.current = [];
        setPickup(undefined); setLoanTask(null); setIsScannerOpen(false); setIsSignatureOpen(false); setTargetAssetForHandover(null);
        setSelectedAsset(null); setIsDetailOpen(false); setIsFormOpen(false); setEditingAsset(null);
        setPrefillSerial(null); setPrintAsset(null); setIsPrintOpen(false); setIsDriveOpen(false);
      }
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
        if (localStorage.getItem(getWorkspaceCurrencyStorageKey(null)) || localSnap.assets.length || localSnap.licenses.length) {
          setCurrencyCode(getWorkspaceCurrency(null)); setWorkspaceReady(true);
        } else {
          setWorkspaceReady(false);
          void detectRegionalCurrency().then(code => {
            if (activeUidRef.current !== null) return;
            setWorkspaceCurrency(code, null); setCurrencyCode(code); setWorkspaceReady(true);
          });
        }
        return;
      }

      const uid = user.uid;
      activeUidRef.current = uid;
      if (prevUid !== uid) {
        const guest = loadLocalUnownedWorkspace(deviceId);
    const snapshot = activateAccountWorkspace(uid, deviceId);
    setMigrationPaused(snapshot.saveSuccess === false);
    assetsRef.current = snapshot.assets;
    licensesRef.current = snapshot.licenses;
    setAssets(snapshot.assets);
    setLicenses(snapshot.licenses);
    setPendingCount(snapshot.outbox.length);
    setConflictCount(readInitialInt(getConflictCountStorageKey(uid)));
    setLastSyncedAt(readInitialTimestamp(getLastSyncedStorageKey(uid)));
        if ((guest.assets.length || guest.licenses.length) && !localStorage.getItem(getWorkspaceCurrencyStorageKey(uid))) setWorkspaceCurrency(getWorkspaceCurrency(null),uid);
        setCurrencyCode(getWorkspaceCurrency(uid));
        setWorkspaceReady(!!(snapshot.assets.length || snapshot.licenses.length) || !navigator.onLine || !user.emailVerified);
      }
      setAuthUser(user);
    });
  }, [clearRetryTimer, deviceId]);

  // Only a complete account view can advance the last successful inventory sync.
  const confirmInventory = useCallback((uid: string) => {
    if (activeUidRef.current !== uid || !navigator.onLine || !assetsConfirmedRef.current ||
        !licensesConfirmedRef.current || loadOutbox(undefined, uid).length) return false;
    if (readInitialInt(getConflictCountStorageKey(uid)) > 0) {
      setSyncPhase('conflict');
      return false;
    }
    const time = Date.now();
    try { localStorage.setItem(getLastSyncedStorageKey(uid), String(time)); } catch { /* optional timestamp */ }
    setLastSyncedAt(time);
    setSyncPhase('synced');
    return true;
  }, []);

  const runOutboxFlush = useCallback(
    async (uid: string, forceRetry = false): Promise<{
      flushedCount: number;
      conflictCount: number;
      remainingCount: number;
      nextRetryInMs: number | null;
      lastError: string | null;
    }> => {
      const session = syncSession.current;
      const isSessionCurrent = () => session === syncSession.current && activeUidRef.current === uid;
      const emptyResult = { flushedCount: 0, conflictCount: 0, remainingCount: loadOutbox(undefined, uid).length, nextRetryInMs: null, lastError: null };
      if (session.flushing || !isSessionCurrent()) return { ...emptyResult, lastError: 'Sync in progress' };
      clearRetryTimer();

      if (typeof navigator !== 'undefined' && !navigator.onLine) {
        const remaining = loadOutbox(undefined, uid).length;
        setPendingCount(remaining);
        setNextRetryAt(null);
        setSyncPhase('offline');
        return { flushedCount: 0, conflictCount: 0, remainingCount: remaining, nextRetryInMs: null, lastError: 'Offline' };
      }

      session.flushing = true;
      setSyncPhase('syncing');
      setSyncErrorMessage(null);

      try {
        const result = await flushPendingOutbox(uid, deviceId, {
          forceRetry, isSessionCurrent,
          onConflictRecord: (entityType, conflictRecord) => {
            if (!isSessionCurrent()) return;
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
            if (!isSessionCurrent()) return;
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

        if (!isSessionCurrent()) return emptyResult;

        setPendingCount(result.remainingCount);
        const storedConflicts = readInitialInt(getConflictCountStorageKey(uid));
        setConflictCount(storedConflicts);

        if (result.remainingCount > 0 && result.nextRetryInMs !== null && navigator.onLine) {
          const retryTarget = Date.now() + result.nextRetryInMs;
          setNextRetryAt(retryTarget);
          setSyncPhase('retrying');
          if (result.lastError) {
            setSyncErrorMessage('Some changes are waiting to sync.');
          }
          retryTimerRef.current = setTimeout(() => {
            if (isSessionCurrent()) void runOutboxFlush(uid, false);
          }, result.nextRetryInMs);
        } else if (result.remainingCount > 0) {
          setNextRetryAt(null);
          setSyncPhase('offline');
        } else if (result.conflictCount > 0 || storedConflicts > 0) {
          setNextRetryAt(null);
          setSyncPhase('conflict');
        } else {
          setNextRetryAt(null);
          if (!confirmInventory(uid) && !loadOutbox(undefined, uid).length) setSyncPhase('offline');
        }
        return result;
      } catch (err: unknown) {
        if (!isSessionCurrent()) return emptyResult;
        const remaining = loadOutbox(undefined, uid);
        setPendingCount(remaining.length);
        setNextRetryAt(null);
        setSyncPhase(typeof navigator !== 'undefined' && !navigator.onLine ? 'offline' : 'error');
        const msg = err instanceof Error ? err.message : 'Sync failed.';
        setSyncErrorMessage(msg);
        return { flushedCount: 0, conflictCount: 0, remainingCount: remaining.length, nextRetryInMs: null, lastError: msg };
      } finally {
        session.flushing = false;
      }
    },
    [clearRetryTimer, deviceId, confirmInventory]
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
    assetsConfirmedRef.current = false;
    licensesConfirmedRef.current = false;

    if (!authUser.emailVerified) {
      setSyncPhase('error');
      setSyncErrorMessage('Please verify your Google account email to sync.');
      return;
    }

    let cancelled = false;



    const runAccountRestore = async () => {
      try {
        // Live subscriptions already reconcile cached workspaces. Only bootstrap missing data explicitly.
        if (assetsRef.current.length || licensesRef.current.length) {
          syncCurrency(uid, getWorkspaceCurrency(uid));
          return;
        }
        const remote = await fetchRemoteCollectionsForAccount(uid, deviceId);
        if (cancelled || activeUidRef.current !== uid) return;
        const existing = remote.assets.length || remote.licenses.length || assetsRef.current.length || licensesRef.current.length;
        const fallback = existing || localStorage.getItem(getWorkspaceCurrencyStorageKey(uid)) ? getWorkspaceCurrency(uid) : await detectRegionalCurrency();
        if (cancelled || activeUidRef.current !== uid) return;
        if (!localStorage.getItem(getWorkspaceCurrencyStorageKey(uid))) {
          setCurrencyCode(fallback); setWorkspaceCurrency(fallback, uid);
        }
        await syncCurrency(uid, fallback);
        if (cancelled || activeUidRef.current !== uid) return;

        const pending = loadOutbox(undefined, uid);
        const mergedAssets = mergeRemoteWithLocal('asset', assetsRef.current, remote.assets, pending);
        const mergedLicenses = mergeRemoteWithLocal('license', licensesRef.current, remote.licenses, pending);
        if (unchanged(assetsRef.current, mergedAssets) && unchanged(licensesRef.current, mergedLicenses)) return;
        assetsRef.current = mergedAssets;
        licensesRef.current = mergedLicenses;
        setAssets(mergedAssets);
        setLicenses(mergedLicenses);
        const savedOk = saveAccountWorkspace(uid, mergedAssets, mergedLicenses);
        if (!savedOk) {
          setSyncPhase('error');
          setSyncErrorMessage('Storage quota exceeded: Could not save restored cloud records to device.');
          return;
        }
        // The live metadata listeners confirm both collections, even when empty.
      } catch (err: unknown) {
        if (!cancelled && activeUidRef.current === uid) {
          setSyncErrorMessage(err instanceof Error ? err.message : 'Could not restore cloud records.');
        }
      } finally {
        if (!cancelled && activeUidRef.current === uid) setWorkspaceReady(true);
      }
    };

    const unsubscribeRemote = subscribeAccountCollections(uid, deviceId, {
      getLocalAssets: () => assetsRef.current,
      getLocalLicenses: () => licensesRef.current,
      onAssetsMerged: (merged, confirmed, fromCache, hasPendingWrites) => {
        if (cancelled || activeUidRef.current !== uid) return;
        assetsConfirmedRef.current = fromCache === false && hasPendingWrites === false;
        if (!assetsConfirmedRef.current) setSyncPhase(prev => prev === 'synced' ? 'offline' : prev);
        if (unchanged(assetsRef.current, merged)) {
          if (confirmed) confirmInventory(uid);
          return;
        }
        assetsRef.current = merged;
        setAssets(merged);
        const savedOk = saveAccountWorkspace(uid, merged, licensesRef.current);
        if (!savedOk) {
          setSyncPhase('error');
          setSyncErrorMessage('Storage quota exceeded: Could not save synced records to device.');
          return;
        }
        setSelectedAsset((prevSel) => {
          if (!prevSel) return null;
          const updatedSel = merged.find((a) => a.id === prevSel.id);
          if (!updatedSel || updatedSel.deleted) return null;
          return updatedSel;
        });
        if (confirmed) confirmInventory(uid);
      },
      onLicensesMerged: (merged, confirmed, fromCache, hasPendingWrites) => {
        if (cancelled || activeUidRef.current !== uid) return;
        licensesConfirmedRef.current = fromCache === false && hasPendingWrites === false;
        if (!licensesConfirmedRef.current) setSyncPhase(prev => prev === 'synced' ? 'offline' : prev);
        if (unchanged(licensesRef.current, merged)) {
          if (confirmed) confirmInventory(uid);
          return;
        }
        licensesRef.current = merged;
        setLicenses(merged);
        const savedOk = saveAccountWorkspace(uid, assetsRef.current, merged);
        if (!savedOk) {
          setSyncPhase('error');
          setSyncErrorMessage('Storage quota exceeded: Could not save synced licenses to device.');
          return;
        }
        if (confirmed) confirmInventory(uid);
      },
      onSyncError: (errMsg) => {
        if (cancelled || activeUidRef.current !== uid) return;
        setSyncPhase(typeof navigator !== 'undefined' && !navigator.onLine ? 'offline' : 'error');
        assetsConfirmedRef.current = licensesConfirmedRef.current = false;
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
          void runOutboxFlush(uid, false);
        }
      });
    };

    if (isOnline) {
      triggerConnectedSync();
    } else {
      setWorkspaceReady(true); setSyncPhase('offline');
    }

    const restoreTimeout = window.setTimeout(() => { if (!cancelled && activeUidRef.current === uid) setWorkspaceReady(true); }, 6000);
    const unregisterResume = registerAppResumeHandler(() => {
      triggerConnectedSync();
    });

    return () => {
      cancelled = true;
      clearRetryTimer();
      window.clearTimeout(restoreTimeout);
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

  // Root navigation keeps the last visited tabs, with Home as the start destination.
  useEffect(() => registerAndroidBackHandler(), []);
  useBackLayer(currentTab !== 'home', 10, () => setCurrentTab(tabTrail.current.pop() || 'home'));
  useBackLayer(isScannerOpen, 50, () => setIsScannerOpen(false));
  useBackLayer(isDetailOpen, 60, () => {setSelectedAsset(null); setIsDetailOpen(false);});
  useBackLayer(isSignatureOpen, 70, () => {
    setPickup(undefined);setTargetAssetForHandover(null);setIsSignatureOpen(false);
  });
  useBackLayer(Boolean(loanTask), 72, () => setLoanTask(null));
  useBackLayer(isPrintOpen, 80, () => {setPrintAsset(null);setIsPrintOpen(false);});
  useBackLayer(isMonetizationOpen, 82, () => setIsMonetizationOpen(false));
  useBackLayer(isDriveOpen, 84, () => setIsDriveOpen(false));
  useBackLayer(isAccountSheetOpen, 86, () => setIsAccountSheetOpen(false));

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
      void runOutboxFlush(authUser.uid, false);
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
      void runOutboxFlush(authUser.uid, false);
    } else if (authUser && !isOnline) {
      setSyncPhase('offline');
    }
  };

  const handleGoogleSignIn = async () => {
    setAuthError(null);
    setIsAuthLoading(true);
    setSyncErrorMessage(null);
    try {
      await signInWithGoogleSync();
      setAuthError(null);
      playBeep('success');
    } catch (err: unknown) {
      setAuthError(normalizeAuthError(err));
      playBeep('error');
    } finally {
      setIsAuthLoading(false);
    }
  };

  const handleCancelSignIn = async () => {
    await cancelGoogleSignIn();
    setIsAuthLoading(false);
    setAuthError({
      code: 'CANCELED',
      message: 'Google sign-in was canceled. Tap Sign in to choose an account.',
      isCanceled: true,
    });
  };

  const handleGoogleSignOut = async () => {
    setAuthError(null);
    setIsAuthLoading(true);
    try {
      clearRetryTimer();
      if (authUser?.uid) {
        saveAccountWorkspace(authUser.uid, assetsRef.current, licensesRef.current);
      }
      await logoutGoogle();
      setSyncPhase('signed_out');
      setSyncErrorMessage(null);
      setIsAccountSheetOpen(false);
      playBeep('success');
    } catch (err: unknown) {
      setAuthError(normalizeAuthError(err));
    } finally {
      setIsAuthLoading(false);
    }
  };

  const handleToggleDynamicColors = (enabled: boolean) => {
    setDynamicColorOptIn(enabled);
    setDynamicColorsEnabled(enabled);
  };

  const [refreshNotice, setRefreshNotice] = useState('');
  const [pullDistance, setPullDistance] = useState(0);
  const inventoryMain = useRef<HTMLElement>(null);
  useEffect(() => {
    if (!refreshNotice) return;
    const timer = window.setTimeout(() => setRefreshNotice(''), 3200);
    return () => window.clearTimeout(timer);
  }, [refreshNotice]);
  const handleSyncNow = async () => {
    const session = syncSession.current;
    if (session.refreshing || session.flushing) return;
    if (!navigator.onLine) {
      setRefreshNotice(isRtl ? 'أنت غير متصل. بياناتك المحلية متاحة' : 'Offline · Local records are still available');
      setSyncPhase('offline');
      return;
    }
    if (!authUser?.emailVerified) {
      setRefreshNotice(isRtl ? 'سجّل الدخول للمزامنة' : 'Sign in to sync across devices');
      return;
    }
    const uid = authUser.uid;
    if (session !== syncSession.current || activeUidRef.current !== uid) return;
    if (migrationPaused) {
      if (!saveAccountWorkspace(uid, assetsRef.current, licensesRef.current)) {
        setRefreshNotice(migrationNotice);
        return;
      }
      const retry = activateAccountWorkspace(uid, deviceId);
      if (!retry.saveSuccess) { setRefreshNotice(migrationNotice); return; }
      assetsRef.current = retry.assets;
      licensesRef.current = retry.licenses;
      setAssets(retry.assets);
      setLicenses(retry.licenses);
      setPendingCount(retry.outbox.length);
      setMigrationPaused(false);
    }
    session.refreshing = true;
    setRefreshNotice('');
    setSyncPhase('syncing');
    try {
      const remote = await fetchRemoteCollectionsForAccount(uid, deviceId);
      if (session !== syncSession.current || activeUidRef.current !== uid) return;
      const pending = loadOutbox(undefined, uid);
      const nextAssets = mergeRemoteWithLocal('asset', assetsRef.current, remote.assets, pending);
      const nextLicenses = mergeRemoteWithLocal('license', licensesRef.current, remote.licenses, pending);
      if (!unchanged(assetsRef.current, nextAssets) || !unchanged(licensesRef.current, nextLicenses)) {
        if (!saveAccountWorkspace(uid, nextAssets, nextLicenses)) throw new Error('Device storage full');
        assetsRef.current = nextAssets;
        licensesRef.current = nextLicenses;
        setAssets(nextAssets);
        setLicenses(nextLicenses);
      }
      assetsConfirmedRef.current = licensesConfirmedRef.current = remote.fromServer;
      const flushResult = await runOutboxFlush(uid, true);
      if (session !== syncSession.current || activeUidRef.current !== uid) return;
      void syncCurrency(uid, getWorkspaceCurrency(uid));

      const remainingPending = loadOutbox(undefined, uid).length;
      if (flushResult.lastError && !remainingPending && navigator.onLine) {
        setRefreshNotice(isRtl ? 'لم يكتمل التحديث' : 'Refresh incomplete. Try again.');
      } else if (flushResult.conflictCount || readInitialInt(getConflictCountStorageKey(uid))) {
        setRefreshNotice(isRtl ? 'راجع التغييرات المتعارضة' : 'Review conflicting changes');
        setSyncPhase('conflict');
      } else if (!remote.fromServer || !navigator.onLine || !assetsConfirmedRef.current || !licensesConfirmedRef.current) {
        setRefreshNotice(isRtl ? 'بيانات مخزنة مؤقتاً · جارِ الاتصال' : 'Cached data loaded · Connecting to server...');
        setSyncPhase('offline');
      } else if (flushResult.lastError || remainingPending > 0) {
        setRefreshNotice(isRtl ? 'التغييرات بانتظار مزامنة الخادم' : 'Changes pending server sync');
        setSyncErrorMessage(isRtl ? 'بعض التغييرات لم تتم مزامنتها بعد' : 'Some changes are pending synchronization.');
        setSyncPhase('retrying');
      } else {
        setRefreshNotice(isRtl ? 'تم تحديث المخزون ومزامنته بنجاح' : 'Inventory refreshed and fully synced');
      }
    } catch (err: unknown) {
      if (session !== syncSession.current || activeUidRef.current !== uid) return;
      const message = isRtl ? 'تعذر التحديث. تحقق من الاتصال' : 'Refresh failed. Check your network connection.';
      setRefreshNotice(message);
      setSyncErrorMessage(isRtl ? 'تعذر مزامنة الحساب' : 'Account sync could not be completed.');
      setSyncPhase(navigator.onLine ? 'error' : 'offline');
    } finally { session.refreshing = false; }
  };
  const syncAction = useRef(handleSyncNow);
  syncAction.current = handleSyncNow;
  useEffect(() => {
    const root = inventoryMain.current;
    setPullDistance(0);
    setRefreshNotice('');
    if (!workspaceReady || !root || !['home','assets'].includes(currentTab)) return;
    let start: {x:number; y:number; target:HTMLElement} | null = null;
    let distance = 0;
    const reset = () => { start = null; distance = 0; setPullDistance(0); };
    const atTop = (element:HTMLElement) => {
      for (let el:HTMLElement|null = element; el && el !== root; el = el.parentElement) {
        if (el.scrollTop > 0) return false;
      }
      return true;
    };
    const begin = (e:TouchEvent) => {
      reset();
      const el = e.target;
      if (!(el instanceof Element) || !root.contains(el) || e.touches.length !== 1 || syncSession.current.refreshing ||
        el.closest('input,textarea,select,[contenteditable],canvas,[role=dialog],[role=slider]') || !window.getSelection()?.isCollapsed) return;
      const target = el.closest<HTMLElement>('*:not(svg):not(path)') || root;
      if (!atTop(target)) return;
      start = {x:e.touches[0].clientX,y:e.touches[0].clientY,target};
    };
    const move = (e:TouchEvent) => {
      if (!start) return;
      if (e.touches.length !== 1 || !atTop(start.target)) return reset();
      const dy = e.touches[0].clientY - start.y;
      const dx = Math.abs(e.touches[0].clientX - start.x);
      if (dy < 0 || (dx > 8 && dx > dy)) return reset();
      if (dy < 8) {distance = 0;setPullDistance(0);return;}
      if (e.cancelable) e.preventDefault();
      distance = Math.min(130,dy);
      setPullDistance(Math.round(distance));
    };
    const end = () => { const trigger = !!start && distance >= 84; reset(); if (trigger) void syncAction.current(); };
    root.addEventListener('touchstart',begin,{passive:true});
    root.addEventListener('touchmove',move,{passive:false});
    root.addEventListener('touchcancel',reset);
    root.addEventListener('touchend',end);
    return () => {
      root.removeEventListener('touchstart',begin);root.removeEventListener('touchmove',move);
      root.removeEventListener('touchcancel',reset);root.removeEventListener('touchend',end);
    };
  }, [currentTab,authUser?.uid,workspaceReady]);

  const handleRestoreFleet = (restoredAssets: ITAsset[], restoredLicenses: SoftwareLicense[]) => {
    playBeep('success');
    const now = Date.now();
    const scope = authUser ? authUser.uid : LOCAL_WORKSPACE_SCOPE;
    if (restoredAssets.some(raw => {
      const current = assetsRef.current.find(a=>a.id===raw.id);
      return current?.reservations?.length && JSON.stringify(current.reservations) !== JSON.stringify(raw.reservations);
    })) { window.alert(isRtl ? 'تتعارض النسخة مع سجل الحجوزات. لم يتم الاسترجاع.' : 'Restore stopped to protect existing reservations.'); return; }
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
      void runOutboxFlush(authUser.uid, false);
    }
  };

  // Handlers
  const handleSelectAsset = (asset: ITAsset, repairs = false) => {
    setStartInRepairs(repairs);
    setSelectedAsset(asset);
    setIsDetailOpen(true);
  };

  const handleOpenAddModal = (serial?: string) => {
    setEditingAsset(null);
    setPrefillSerial(serial || null);
    setIsFormOpen(true);
  };

  const handleOpenEditModal = (asset: ITAsset) => {
    setEditingAsset(asset);
    setPrefillSerial(null);
    setIsFormOpen(true);
  };

  const handleSaveAsset = (formData: Partial<ITAsset>) => {
    playBeep('success');
    const now = Date.now();
    if (editingAsset) {
      const live = assetsRef.current.find(item => item.id === editingAsset.id);
      if (!live || live.deleted || live.version !== editingAsset.version || live.updatedAt !== editingAsset.updatedAt) {
        window.alert(staleMessage); return;
      }
      if (scheduled(live).length && ((formData.status && formData.status !== live.status) || (formData.assignedUser && formData.assignedUser !== live.assignedUser))) {
        window.alert(bookingMessage); return;
      }
      if (pendingRepair(live) && ((formData.status && formData.status !== live.status) || formData.assignedUser)) {
        window.alert(isRtl ? 'أغلق تذكرة الصيانة قبل تغيير الحالة أو تسليم الجهاز.' : 'Resolve the repair ticket before changing status or assigning the device.'); return;
      }
      if (activeLoan(live) && formData.status && formData.status !== live.status) {
        window.alert(isRtl ? 'أعد الجهاز المعار قبل تغيير حالته.' : 'Return the loan before changing device status.'); return;
      }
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
    if (scheduled(target).length) { window.alert(bookingMessage); return; }
    if (pendingRepair(target)) { window.alert(isRtl ? 'أغلق تذكرة الصيانة أولًا.' : 'Resolve the open repair ticket first.'); return; }
    if (activeLoan(target)) { window.alert(isRtl ? 'أعد الجهاز المعار أولاً.' : 'Return this loan before deleting the device.'); return; }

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

  const staleMessage = isRtl ? 'تغيرت بيانات الجهاز. أعد فتحه للمراجعة.' : 'Device changed. Reopen it and review the details.';
  const openLoan: OpenLoan = (asset, action) => {
    setIsDetailOpen(false);
    setSelectedAsset(null);
    setLoanTask({ asset, action });
  };
  const saveLoan = (change: LoanChange) => {
    if (!loanTask || loanTask.action !== change.action) throw Error(staleMessage);
    const original = loanTask.asset;
    const current = assetsRef.current.find(item => item.id === original.id);
    if (!current || current.deleted || current.version !== original.version || current.updatedAt !== original.updatedAt ||
        (current.ownerUid || null) !== (authUser?.uid || null) || current.ownerUid !== original.ownerUid ||
        !activeLoan(current) || activeLoan(current)?.id !== activeLoan(original)?.id || current.status !== 'in_use') {
      throw Error(staleMessage);
    }
    const baseVersion = current.version || 1;
    if (change.action === 'extend' && overlap(current, localDay(), change.date)) throw Error(bookingMessage);
    const updated = normalizeAssetForSync({ ...applyLoanChange(current, change), version: baseVersion + 1,
      updatedByDevice: deviceId, updatedAt: Date.now() }, deviceId);
    commitInventory(assetsRef.current.map(item => item.id === current.id ? updated : item), [{ updated, baseVersion }]);
    setLoanTask(null);
    playBeep('success');
  };

  const handleCheckInAsset = (asset: ITAsset) => {
    const live = assetsRef.current.find(item => item.id === asset.id);
    if (!live || live.deleted || live.version !== asset.version || live.status !== 'in_use' || live.updatedAt !== asset.updatedAt) {
      window.alert(staleMessage); return;
    }
    if (activeLoan(live)) { openLoan(live, 'return'); return; }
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

  // Reject stale forms before persisting the booking and its outbox entry.
  const saveReservation = (original: ITAsset, action: ReservationAction) => {
    const current = assetsRef.current.find(a => a.id === original.id);
    if (!current || !workspaceReady || current.ownerUid !== original.ownerUid ||
        (current.ownerUid || null) !== (authUser?.uid || null) || current.version !== original.version ||
        current.updatedAt !== original.updatedAt || current.updatedByDevice !== original.updatedByDevice) throw Error(staleMessage);
    const reservations = changeReservation(current, action, generateStableId('ast').replace(/^ast-/, 'rsv-'), localDay(), isRtl);
    const baseVersion = current.version || 1;
    const updated = normalizeAssetForSync({ ...current, reservations, version: baseVersion + 1,
      updatedAt: Date.now(), updatedByDevice: deviceId }, deviceId);
    commitInventory(assetsRef.current.map(a=>a.id===updated.id ? updated : a), [{updated,baseVersion}]);
  };
  const bookingMessage = isRtl ? 'راجع الحجوزات النشطة أولًا.' : 'Review active reservations first.';
  const handleStartCheckOut = (asset: ITAsset) => {
    setPickup(undefined);
    setTargetAssetForHandover(asset);
    setIsSignatureOpen(true);
  };

  const handleConfirmHandover = (custodyData: {
    assignedTo: string;
    employeeEmail: string;
    department: Department;
    condition: 'Brand New' | 'Excellent' | 'Good' | 'Fair';
    signatureDataUrl: string;
    loanDetails?: ITAsset['custodyHistory'][number]['loanDetails'];
    notes?: string;
  }) => {
    if (!targetAssetForHandover) throw Error(staleMessage);
    if (custodyData.loanDetails?.isLoan && (!validLoanDay(custodyData.loanDetails.returnByDate) || !custodyData.signatureDataUrl)) throw Error(staleMessage);
    const now = Date.now();
    const live = assetsRef.current.find(item => item.id === targetAssetForHandover.id);
    if (!live || live.updatedAt !== targetAssetForHandover.updatedAt || live.ownerUid !== targetAssetForHandover.ownerUid) throw Error(staleMessage);
    const baseVersion = targetAssetForHandover.version || 1;

    const newRecord = stripUndefinedDeep({
      id: generateStableId('ast').replace(/^ast-/, 'cst-'),
      assignedTo: custodyData.assignedTo,
      employeeEmail: custodyData.employeeEmail,
      department: custodyData.department,
      assignedDate: localDay(),
      loanDetails: custodyData.loanDetails,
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

    handleCommitPeopleHandover([updated], pickup?.id);
    if (selectedAsset?.id === updated.id) setSelectedAsset(updated);
    setTargetAssetForHandover(null);
  };

  const handleRepair = (original: ITAsset, input: RepairInput) => {
    const current = assetsRef.current.find(item => item.id === original.id);
    if (!current || current.deleted || original.ownerUid !== current.ownerUid ||
        (current.ownerUid || null) !== (authUser?.uid || null) || !workspaceReady ||
        current.version !== original.version || current.updatedAt !== original.updatedAt ||
        current.status !== original.status || current.updatedByDevice !== original.updatedByDevice) {
      throw Error(staleMessage);
    }
    const now = Date.now();
    const baseVersion = current.version || 1;
    const ticketId = input.ticketId || generateStableId('ast').replace(/^ast-/, 'mnt-');
    const next = applyRepair(current, input, ticketId, localDay(), isRtl);
    const updated = normalizeAssetForSync({ ...next, version: baseVersion + 1, updatedAt: now, updatedByDevice: deviceId }, deviceId, now);
    if (new Blob([JSON.stringify(updated)]).size > 980000) {
      throw Error(isRtl ? 'حجم السجل يتجاوز حد المزامنة. لم يتم الحفظ.' : 'This record exceeds the sync size limit. Repair was not saved.');
    }
    commitInventory(assetsRef.current.map(item => item.id === updated.id ? updated : item), [{updated, baseVersion}]);
    setSelectedAsset(updated);
    playBeep('success');
  };

  const handleUpdateAssetFromPeople = (asset: ITAsset) => {
    const now = Date.now();
    const existing = assets.find((a) => a.id === asset.id);
    if (!existing || activeLoan(existing) || existing.deleted || asset.version !== (existing.version || 1) + 1) {
      window.alert(staleMessage); return;
    }
    if (scheduled(existing).length && asset.status === 'in_use') { window.alert(bookingMessage); return; }
    const baseVersion = existing.version || 1;
    const normalized = normalizeAssetForSync(
      {
        ...asset,
        version: baseVersion + 1,
        updatedAt: now,
        updatedByDevice: deviceId,
      },
      deviceId,
      now
    );
    setAssets((prev) => prev.map((a) => (a.id === asset.id ? normalized : a)));
    if (selectedAsset && selectedAsset.id === asset.id) {
      setSelectedAsset(normalized);
    }
    queueAssetMutation(normalized, baseVersion, 'upsert');
  };

  const commitInventory = (next: ITAsset[], changes:{updated:ITAsset; baseVersion:number}[]) => {
    if (!changes.length) return;
    if (changes.some(({updated}) => new Blob([JSON.stringify(updated)]).size > 980000)) throw Error(isRtl ? 'تجاوز حجم السجل حد المزامنة.' : 'Record exceeds the sync limit. No changes saved.');
    const uid=authUser?.uid??null;
    if(uid!==activeUidRef.current || syncSession.current.flushing)throw Error('Sync in progress. Please retry.');
    const scope=uid||LOCAL_WORKSPACE_SCOPE;
    const prior=loadOutbox(undefined,scope);
    const byKey=new Map(prior.map(op=>[op.opKey,op]));
    for(const {updated,baseVersion} of changes){
      const opKey='asset:'+updated.id;
      const previous=byKey.get(opKey);
      byKey.set(opKey,{opKey,entityType:'asset',entityId:updated.id,action:'upsert',payload:uid?{...updated,ownerUid:uid}:updated,baseVersion:previous?.baseVersion??baseVersion,queuedAt:Date.now(),
        retryCount: previous?.networkRetry ? previous.retryCount : 0,
        networkRetry: previous?.networkRetry, nextRetryAt: previous?.networkRetry ? previous.nextRetryAt : undefined});
    }
    const pending=Array.from(byKey.values());
    if(!saveOutbox(pending,undefined,scope))throw Error('Insufficient storage. Try a smaller batch.');
    const ok=uid?saveAccountWorkspace(uid,next,licensesRef.current):saveLocalUnownedWorkspace(next,licensesRef.current);
    if(!ok){saveOutbox(prior,undefined,scope);throw Error('Insufficient storage. Try a smaller batch.');}
    assetsRef.current=next;setAssets(next);setPendingCount(pending.length);
    if(uid && authUser?.emailVerified && isOnline)void runOutboxFlush(uid, false);
  };
  const handleCommitPeopleHandover = (requested: ITAsset[], bookingId?: string) => {
    if (!requested.length) return;
    const ids = new Set<string>();
    const now = Date.now();
    const updates = new Map<string, { updated: ITAsset; baseVersion: number }>();
    for (const next of requested) {
      const current = assetsRef.current.find(asset => asset.id === next.id);
      const baseVersion = current?.version || 1;
      if (!current || current.deleted || pendingRepair(current) || activeLoan(current) || (current.ownerUid || null) !== (authUser?.uid || null) || current.status !== 'available' || current.assignedUser || current.assignedEmail || next.version !== baseVersion + 1 || ids.has(next.id)) {
        throw new Error(isRtl ? 'تغيرت حالة أحد الأجهزة. راجع الاختيار مجدداً.' : 'A device changed or is no longer available. Review the selection and retry.');
      }
      if (current.custodyHistory.length >= 100) {
        throw Error(isRtl ? 'بلغ سجل العهدة حد المزامنة (100). تم الاحتفاظ بالسجل.' : 'Custody history reached the 100-record sync limit. Existing history was preserved.');
      }
      const record = next.custodyHistory[0];
      if (record?.loanDetails?.isLoan && (!validLoanDay(record.loanDetails.returnByDate) || !record.signatureDataUrl)) throw Error(staleMessage);
      if (!record || !workspaceReady || current.ownerUid !== next.ownerUid || (bookingId && requested.length !== 1)) throw Error(staleMessage);
      const reservations = issueReservation(current, record, bookingId, localDay(), isRtl);
      ids.add(next.id);
      const updated = normalizeAssetForSync({ ...next, reservations, updatedAt: now, updatedByDevice: deviceId }, deviceId, now);
      updates.set(next.id, { updated, baseVersion });
    }
    commitInventory(assetsRef.current.map(asset => updates.get(asset.id)?.updated || asset), [...updates.values()]);
  };

  const importAssets = (rows:Partial<ITAsset>[]) => {
    const used=new Set(assetsRef.current.filter(a=>!a.deleted).flatMap(a=>[a.tag,a.serialNumber]).map(v=>v.trim().toUpperCase()).filter(Boolean));
    const fresh=rows.map(row=>{
      if(!row.tag||!row.serialNumber||used.has(row.tag.trim().toUpperCase())||used.has(row.serialNumber.trim().toUpperCase()))throw Error('Inventory changed. Reopen the file to check duplicates.');
      used.add(row.tag.trim().toUpperCase());used.add(row.serialNumber.trim().toUpperCase());
      return normalizeAssetForSync({...row,id:generateStableId('ast'),version:1,updatedByDevice:deviceId,updatedAt:Date.now(),ownerUid:authUser?.uid,deleted:false,maintenanceHistory:[],custodyHistory:[]} as ITAsset,deviceId);
    });
    commitInventory([...fresh,...assetsRef.current],fresh.map(updated=>({updated,baseVersion:0})));
  };
  const handleCompleteAudit = (verifiedRecords: { id: string; tag: string; location: string }[], location: string) => {
    const liveMap = new Map(assetsRef.current.filter(a => !a.deleted).map(a => [a.id, a]));
    const validRecords = (verifiedRecords || []).filter(r => {
      const live = liveMap.get(r.id);
      if (!live || live.tag !== r.tag) return false;
      if ((live.location ?? '') !== (r.location ?? '')) return false;
      if (location && live.location !== location) return false;
      if (!location && r.location && live.location !== r.location) return false;
      return true;
    });

    if (validRecords.length !== (verifiedRecords || []).length) {
      throw Error('Audit validation failed · Stale or moved scans detected');
    }

    const verifiedIds = new Set(validRecords.map(r => r.id));
    const modified:{updated:ITAsset;baseVersion:number}[]=[];
    const now=Date.now();
    const next=assetsRef.current.map(a=>{
      if(a.deleted || !verifiedIds.has(a.id) || (location && a.location!==location)) return a;
      const baseVersion=a.version||1;
      const updated={...a,lastAuditedDate:new Date(now).toISOString().slice(0,10),version:baseVersion+1,updatedAt:now,updatedByDevice:deviceId};
      modified.push({updated,baseVersion});return updated;
    });
    try {
      commitInventory(next, modified);
    } catch (err) {
      throw err;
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
    commitInventory(assetsRef.current.map(a=>a.id===target.id?updated:a),[{updated,baseVersion}]);
  };

  const handleMoveLocation = (id: string, expectedLocation: string, destination: string) => {
    const asset = assetsRef.current.find(item => item.id === id && !item.deleted);
    if (!asset || (asset.location || '') !== expectedLocation) {
      throw new Error(isRtl ? 'تغير موقع الجهاز. راجع الموقع قبل النقل.' : 'The asset location changed. Review it before transferring.');
    }
    const baseVersion = asset.version || 1;
    const updated = { ...asset, location: destination, version: baseVersion + 1, updatedAt: Date.now(), updatedByDevice: deviceId };
    commitInventory(assetsRef.current.map(item => item.id === id ? updated : item), [{ updated, baseVersion }]);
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
        void runOutboxFlush(authUser.uid, false);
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

  const handleExportData = async (template=false): Promise<boolean> => {
    const ExcelJS = (await import('exceljs')).default;
    const workbook = new ExcelJS.Workbook();
    workbook.creator = 'Trackora Enterprise';
    workbook.created = new Date();

    // 1. Assets
    const assetsSheet = workbook.addWorksheet('Assets');
    assetsSheet.views = [{ state: 'frozen', ySplit: 1 }];
    assetsSheet.columns = [
      { header: 'ID', key: 'id', width: 16 },
      { header: 'Asset Tag', key: 'tag', width: 16 },
      { header: 'Serial Number', key: 'serialNumber', width: 20 },
      { header: 'Manufacturer', key: 'manufacturer', width: 18 },
      { header: 'Model', key: 'model', width: 18 },
      { header: 'Category', key: 'category', width: 14 },
      { header: 'Status', key: 'status', width: 14 },
      { header: 'Location', key: 'location', width: 16 },
      { header: 'Purchase Date', key: 'purchaseDate', width: 14 },
      { header: `Cost (${currencyCode})`, key: 'purchaseCost', width: 12 },
      { header: `Residual Value (${currencyCode})`, key: 'residualValue', width: 14 },
      { header: 'Lifespan (mos)', key: 'lifespanMonths', width: 14 },
      { header: 'Warranty Expires', key: 'warrantyExpires', width: 16 },
      { header: 'Assigned User', key: 'assignedUser', width: 18 },
      { header: 'Department', key: 'department', width: 16 },
      { header: 'Notes', key: 'notes', width: 24 },
    ];
    assetsSheet.autoFilter = { from: { row: 1, column: 1 }, to: { row: 1, column: assetsSheet.columns.length } };
    const headerRow = assetsSheet.getRow(1);
    headerRow.font = { bold: true, color: { argb: 'FFFFFF' } };
    headerRow.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: '0B57D0' } };

    if(template){for(const col of ['tag','serialNumber'])assetsSheet.getColumn(col).numFmt='@';}
    if(!template) visibleAssets.forEach((a) => {
      const row = assetsSheet.addRow({
        id: a.id,
        tag: a.tag,
        serialNumber: a.serialNumber,
        manufacturer: a.manufacturer,
        model: a.model,
        category: a.category,
        status: a.status,
        location: a.location,
        purchaseDate: a.purchaseDate,
        purchaseCost: a.purchaseCost,
        residualValue: a.residualValue,
        lifespanMonths: a.lifespanMonths,
        warrantyExpires: a.warrantyExpires,
        assignedUser: a.assignedUser || '',
        department: a.department || '',
        notes: a.notes || '',
      });
      row.getCell('id').numFmt = '@';
      row.getCell('tag').numFmt = '@';
      row.getCell('serialNumber').numFmt = '@';
      row.getCell('purchaseCost').numFmt = row.getCell('residualValue').numFmt = getExcelCurrencyFormat(currencyCode);
    });

    // 2. Licenses
    const licensesSheet = workbook.addWorksheet('Licenses');
    licensesSheet.views = [{ state: 'frozen', ySplit: 1 }];
    licensesSheet.columns = [
      { header: 'ID', key: 'id', width: 16 },
      { header: 'Software Name', key: 'name', width: 24 },
      { header: 'Vendor', key: 'vendor', width: 18 },
      { header: 'Category', key: 'category', width: 16 },
      { header: 'Seats', key: 'seats', width: 10 },
      { header: 'Assigned Count', key: 'assignedCount', width: 14 },
      { header: 'Expiry Date', key: 'expiryDate', width: 16 },
      { header: `Annual Cost (${currencyCode})`, key: 'annualCost', width: 16 },
    ];
    licensesSheet.autoFilter = { from: { row: 1, column: 1 }, to: { row: 1, column: licensesSheet.columns.length } };
    const licHeader = licensesSheet.getRow(1);
    licHeader.font = { bold: true, color: { argb: 'FFFFFF' } };
    licHeader.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: '0B57D0' } };

    if(!template) visibleLicenses.forEach((l) => {
      const row = licensesSheet.addRow({
        id: l.id,
        name: l.name,
        vendor: l.vendor || '',
        category: l.category || '',
        seats: l.totalSeats,
        assignedCount: l.usedSeats || 0,
        expiryDate: l.renewalDate || '',
        annualCost: l.annualCost ?? 0,
      });
      row.getCell('id').numFmt = '@';
      row.getCell('annualCost').numFmt = getExcelCurrencyFormat(currencyCode);
    });

    const custodySheet = workbook.addWorksheet('Custody');
    const auditSheet = workbook.addWorksheet('Audit Status');
    custodySheet.addRow(['Asset Tag', 'Serial Number', 'Assigned To', 'Department', 'Assigned Date', 'Handover Condition']);
    auditSheet.addRow(['Asset Tag', 'Serial Number', 'Location', 'Last Audited']);
    for (const sheet of [custodySheet, auditSheet]) {
      sheet.views = [{ state: 'frozen', ySplit: 1 }];
      sheet.autoFilter = { from: { row: 1, column: 1 }, to: { row: 1, column: sheet.columnCount } };
      sheet.columns.forEach(col => { col.width = 24; col.numFmt = '@'; });
      sheet.getRow(1).font = { bold: true, color: { argb: 'FFFFFFFF' } };
      sheet.getRow(1).fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: 'FF0B57D0' } };
    }
    if(!template) for (const a of visibleAssets) {
      const ids = [String(a.tag ?? ''), String(a.serialNumber ?? '')];
      auditSheet.addRow([...ids, a.location || '', a.lastAuditedDate || '']);
      for (const record of a.custodyHistory || []) {
        custodySheet.addRow([...ids, record.assignedTo || '', record.department || '', record.assignedDate || '', record.conditionAtHandover || '']);
      }
    }
    if(template)for(const sheet of [licensesSheet,custodySheet,auditSheet])workbook.removeWorksheet(sheet.id);
    const buffer = await workbook.xlsx.writeBuffer();
    const blob = new Blob([buffer], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
    const name = template ? 'Trackora-Assets.xlsx' : `trackora_enterprise_fleet_${Date.now()}.xlsx`;

    if (isNativeAndroid()) {
      const base64 = btoa(new Uint8Array(buffer).reduce((data, byte) => data + String.fromCharCode(byte), ''));
      return (
        await registerPlugin<{ save(options: { name: string; base64: string }): Promise<{ saved: boolean }> }>(
          'BackupFile'
        ).save({ name, base64 })
      ).saved;
    }

    const url = URL.createObjectURL(blob);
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

  const syncStatus: SyncStatusInfo = {
    phase: migrationPaused ? 'error' : syncPhase,
    pendingCount,
    conflictCount,
    lastSyncedAt,
    errorMessage: migrationPaused ? migrationNotice : syncErrorMessage,
    nextRetryAt,
  };

  const loading = <div role="status" className="p-6 motion-safe:animate-pulse text-center">{isRtl ? 'جارٍ التحميل…' : 'Loading…'}</div>;
  if (!workspaceReady) return <AndroidFrame>{loading}</AndroidFrame>;
  return (
    <AndroidFrame>
      <FirstRunGuide isOpen={guideOpen} onClose={() => setGuideOpen(false)} />

      {/* Compact Material 3 App Bar */}
      <TopBar
        authUser={authUser}
        syncStatus={syncStatus}
        isAuthLoading={isAuthLoading}
        authError={authError}
        isAccountSheetOpen={isAccountSheetOpen}
        onOpenAccountSheet={() => setIsAccountSheetOpen(true)}
        onCloseAccountSheet={() => setIsAccountSheetOpen(false)}
        onDismissAuthError={() => setAuthError(null)}
        onGoogleSignIn={handleGoogleSignIn}
        onCancelSignIn={handleCancelSignIn}
        onGoogleSignOut={handleGoogleSignOut}
        onSyncNow={handleSyncNow}
      />

      <div className="flex flex-1 min-h-0 overflow-hidden" dir={isRtl ? 'rtl' : 'ltr'}>
        <SideNavRail currentTab={currentTab} onSelectTab={selectTab} />

        <main ref={inventoryMain} style={{overscrollBehaviorY:'contain'}} key={(authUser?.uid || 'guest') + ':' + currentTab} className="trackora-screen relative mx-auto w-full max-w-[1440px] flex min-h-0 flex-1 flex-col overflow-hidden" dir={isRtl ? 'rtl' : 'ltr'}>
          {(pullDistance > 0 || refreshNotice || (syncSession.current.refreshing && syncPhase === 'syncing')) && (
            <div role="status" className="absolute inset-x-0 top-2 z-30 flex justify-center pointer-events-none" style={{transform:'translateY('+pullDistance*0.3+'px)'}}>
              <span className="rounded-full bg-[var(--m3-surface-container)] text-[var(--m3-primary)] shadow-md px-5 py-3 text-sm font-semibold">
                {pullDistance ? (pullDistance >= 84 ? (isRtl ? 'أفلت للتحديث' : 'Release to refresh') : (isRtl ? 'اسحب للتحديث' : 'Pull to refresh')) : refreshNotice || t('syncing')}
              </span>
            </div>
          )}
          {currentTab === 'home' && (
            <DashboardView currencyCode={currencyCode} 
              assets={visibleAssets}
              licenses={visibleLicenses}
              onOpenScanner={() => setIsScannerOpen(true)}
              onOpenAddModal={() => handleOpenAddModal()}
              onSelectAsset={handleSelectAsset}
              onViewAllAssets={() => selectTab('assets')}
            />
          )}

          {currentTab === 'assets' && (
            <AssetsListView key={authUser ? 'account.' + authUser.uid : 'guest'} workspaceId={authUser?.uid ?? null} currencyCode={currencyCode} 
              assets={visibleAssets}
              onSelectAsset={handleSelectAsset}
              onOpenAddModal={() => handleOpenAddModal()}
              onOpenScanner={() => setIsScannerOpen(true)}
            />
          )}

          {currentTab === 'audits' && (
<React.Suspense fallback={loading}>
            <AuditsView
              key={authUser?.uid || LOCAL_WORKSPACE_SCOPE}
              assets={visibleAssets}
              onCompleteAudit={handleCompleteAudit}
              onUpdateAssetLocation={handleUpdateAssetLocation}
              scope={authUser?.uid || LOCAL_WORKSPACE_SCOPE}
            />
</React.Suspense>
          )}

          {currentTab === 'more' && (
            <MoreView key={authUser?.uid || LOCAL_WORKSPACE_SCOPE} currencyCode={currencyCode} onUpdateCurrency={handleUpdateCurrency} onReplayGuide={() => setGuideOpen(true)}
              authUser={authUser}
              syncStatus={syncStatus}
              licenses={visibleLicenses}
              activeTier={activeTier}
              dynamicColorsEnabled={dynamicColorsEnabled}
              isDynamicColorSupported={isDynamicColorSupported}
              onToggleDynamicColors={handleToggleDynamicColors}
              onOpenAccountSheet={() => setIsAccountSheetOpen(true)}
              onAddLicense={handleAddLicense}
              onOpenMonetization={() => setIsMonetizationOpen(true)}
              onOpenDriveModal={openDriveBackup}
              onExportData={()=>handleExportData()} inventory={visibleAssets} onMoveLocation={handleMoveLocation} onImportAssets={importAssets} onTemplate={()=>handleExportData(true)}
              onResetData={handleResetData}
              onUpdateAsset={handleUpdateAssetFromPeople}
              onReserve={saveReservation}
              onPickup={(asset, booking) => { setPickup(booking); setTargetAssetForHandover(asset); setIsSignatureOpen(true); }}
              onOpenRepair={asset => handleSelectAsset(asset, true)}
              onLoan={openLoan}
              onCommitHandover={handleCommitPeopleHandover}
            />
          )}
        </main>
      </div>

      {/* Four-Destination Material 3 Bottom Navigation Bar (Phones) */}
      <BottomNav
        currentTab={currentTab}
        onSelectTab={selectTab}
      />

      {/* Modals */}
{isScannerOpen && <React.Suspense fallback={loading}>
      <ScannerModal
        isOpen={isScannerOpen}
        onClose={() => setIsScannerOpen(false)}
        assets={visibleAssets}
        onSelectAsset={handleSelectAsset}
        onQuickCheckIn={handleCheckInAsset}
        onQuickCheckOut={handleStartCheckOut}
        onAddNewWithSerial={(serial) => handleOpenAddModal(serial)}
      />
</React.Suspense>}

      {loanTask && <LoanDialog asset={loanTask.asset} action={loanTask.action} onClose={() => setLoanTask(null)} onSave={saveLoan} />}
      <SignatureModal
        booking={pickup}
        isOpen={isSignatureOpen}
        onClose={() => {
          setPickup(undefined);
          setIsSignatureOpen(false);
          setTargetAssetForHandover(null);
        }}
        asset={targetAssetForHandover}
        onConfirmHandover={handleConfirmHandover}
      />

      <AssetDetailModal currencyCode={currencyCode} 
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
        startInRepairs={startInRepairs}
        onRepair={handleRepair}
      />

      <AssetFormModal currencyCode={currencyCode} 
        isOpen={isFormOpen}
        onClose={() => {
          setIsFormOpen(false);
          setEditingAsset(null);
          setPrefillSerial(null);
        }}
        onSave={handleSaveAsset}
        initialAsset={editingAsset}
        initialSerial={prefillSerial}
        assets={visibleAssets}
      />

{isPrintOpen && <React.Suspense fallback={loading}>
      <PrintLabelModal
        isOpen={isPrintOpen}
        onClose={() => {
          setIsPrintOpen(false);
          setPrintAsset(null);
        }}
        asset={printAsset}
      />
</React.Suspense>}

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


