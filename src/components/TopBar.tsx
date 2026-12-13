import { useRef } from 'react';
import {
  X,
  Cloud,
  CloudOff,
  RefreshCw,
  AlertTriangle,
  LogOut,
  CheckCircle2,
} from 'lucide-react';
import { User } from 'firebase/auth';
import { useLanguage } from '../i18n/LanguageContext';
import { SyncStatusInfo } from '../types/asset';
import { triggerNativeHaptic } from '../utils/nativeAndroid';
import { useFocusTrap } from '../utils/useFocusTrap';
import { FormattedAuthError } from '../services/firebaseAuth';

interface TopBarProps {
  authUser: User | null;
  syncStatus: SyncStatusInfo;
  isAuthLoading: boolean;
  authError: FormattedAuthError | null;
  isAccountSheetOpen: boolean;
  onOpenAccountSheet: () => void;
  onCloseAccountSheet: () => void;
  onDismissAuthError: () => void;
  onGoogleSignIn: () => Promise<void>;
  onCancelSignIn: () => Promise<void>;
  onGoogleSignOut: () => Promise<void>;
  onSyncNow: () => Promise<void>;
}

export function TopBar({
  authUser,
  syncStatus,
  isAuthLoading,
  authError,
  isAccountSheetOpen,
  onOpenAccountSheet,
  onCloseAccountSheet,
  onDismissAuthError,
  onGoogleSignIn,
  onCancelSignIn,
  onGoogleSignOut,
  onSyncNow,
}: TopBarProps) {
  const { t, isRtl } = useLanguage();
  const sheetRef = useRef<HTMLDivElement>(null);

  useFocusTrap(isAccountSheetOpen, sheetRef, onCloseAccountSheet);

  const getCompactStatusText = () => {
    if (!authUser) {
      return isAuthLoading ? t('signingIn') : t('signInShort');
    }
    switch (syncStatus.phase) {
      case 'syncing':
        return t('syncing');
      case 'retrying':
        return t('retrySync');
      case 'offline':
        return t('syncStatusOffline');
      case 'conflict':
      case 'error':
        return t('retrySync');
      case 'synced':
      case 'idle':
      default:
        return syncStatus.pendingCount > 0
          ? `${syncStatus.pendingCount} ${t('syncStatusPending')}`
          : t('syncStatusSynced');
    }
  };

  const getSyncLabel = () => {
    if (!authUser) {
      if (isAuthLoading) return t('signingIn');
      return syncStatus.pendingCount > 0
        ? `${t('syncStatusSignedOut')} (${syncStatus.pendingCount})`
        : t('syncStatusSignedOut');
    }
    switch (syncStatus.phase) {
      case 'syncing':
        return t('syncStatusSyncing');
      case 'retrying':
        return syncStatus.pendingCount > 0
          ? `${t('syncStatusRetrying')} (${syncStatus.pendingCount})`
          : t('syncStatusRetrying');
      case 'offline':
        return syncStatus.pendingCount > 0
          ? `${t('syncStatusOffline')} · ${syncStatus.pendingCount} ${t('syncStatusPending')}`
          : t('syncStatusOffline');
      case 'conflict':
        return `${t('syncStatusConflict')} (${syncStatus.conflictCount})`;
      case 'error':
        return syncStatus.pendingCount > 0
          ? `${t('syncStatusError')} (${syncStatus.pendingCount})`
          : t('syncStatusError');
      case 'synced':
      case 'idle':
      default:
        return syncStatus.pendingCount > 0
          ? `${syncStatus.pendingCount} ${t('syncStatusPending')}`
          : t('syncStatusSynced');
    }
  };

  const renderSyncIcon = () => {
    if (!authUser) {
      if (isAuthLoading) {
        return <RefreshCw size={16} aria-hidden="true" className="animate-spin text-[var(--m3-primary)] shrink-0" />;
      }
      return <CloudOff size={16} aria-hidden="true" className="text-[var(--m3-on-surface-variant)] shrink-0" />;
    }
    if (syncStatus.phase === 'syncing' || syncStatus.phase === 'retrying') {
      return <RefreshCw size={16} aria-hidden="true" className="animate-spin text-[var(--m3-primary)] shrink-0" />;
    }
    if (syncStatus.phase === 'conflict' || syncStatus.phase === 'error') {
      return <AlertTriangle size={16} aria-hidden="true" className="text-[var(--m3-tone-amber-text)] shrink-0" />;
    }
    if (syncStatus.phase === 'offline') {
      return <CloudOff size={16} aria-hidden="true" className="text-[var(--m3-tone-amber-text)] shrink-0" />;
    }
    return <CheckCircle2 size={16} aria-hidden="true" className="text-[var(--m3-tone-success-text)] shrink-0" />;
  };

  const handlePrimaryHeaderTap = () => {
    void triggerNativeHaptic('tap');
    if (!authUser) {
      void onGoogleSignIn();
      return;
    }
    onOpenAccountSheet();
  };

  const showSyncIssueBar =
    Boolean(authUser) &&
    (syncStatus.phase === 'error' || syncStatus.phase === 'conflict') &&
    !isAccountSheetOpen;

  const showPersistentAuthErrorBar =
    Boolean(authError) && !authUser && !isAuthLoading && !isAccountSheetOpen;

  return (
    <>
      <header
        className="trackora-header min-h-14 py-1.5 px-4 flex shrink-0 items-center justify-between gap-2.5"
        dir={isRtl ? 'rtl' : 'ltr'}
      >
        {/* Clean Brand Mark — Trackora cobalt barcode T with cyan scanner corner */}
        <div className="flex items-center gap-2.5 min-w-0">
          <div
            className="w-8 h-8 rounded-xl flex items-center justify-center shrink-0"
            style={{ backgroundColor: 'var(--trackora-brand-fill)' }}
            aria-hidden="true"
          >
            <svg className="w-8 h-8" viewBox="0 0 32 32" fill="none">
              <rect x="6.5" y="7.5" width="16.5" height="3.2" rx="1.2" fill="#FFFFFF" />
              <rect x="12.6" y="12.2" width="2.1" height="12.5" rx="1" fill="#FFFFFF" />
              <rect x="16" y="12.2" width="2.9" height="12.5" rx="1" fill="#FFFFFF" />
              <path
                d="M21 5.5H25A1.5 1.5 0 0 1 26.5 7V11"
                stroke="#22D3EE"
                strokeWidth="2.3"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
            </svg>
          </div>
          <span className="text-[18px] font-bold tracking-tight text-[var(--m3-on-surface)] leading-tight">
            {t('appName')}
          </span>
        </div>

        {authUser?.emailVerified && (
          <button type="button" title={t('syncNow')} aria-label={t('syncNow')}
            disabled={syncStatus.phase === 'syncing'} onClick={() => void onSyncNow()}
            className="ms-auto flex size-12 shrink-0 items-center justify-center rounded-full text-[var(--m3-primary)] hover:bg-[var(--m3-surface-container)] focus-visible:outline-2 disabled:opacity-60">
            <RefreshCw size={20} aria-hidden="true" className={syncStatus.phase === 'syncing' ? 'motion-safe:animate-spin' : ''}/>
          </button>
        )}
        {/* Accessible Account & Direct Sign-In Trigger */}
        <button
          type="button"
          disabled={isAuthLoading}
          onClick={handlePrimaryHeaderTap}
          aria-label={
            authUser
              ? `${t('accountAndSync')}: ${getSyncLabel()}`
              : isAuthLoading
              ? t('signingIn')
              : t('signInWithGoogle')
          }
          className="min-h-[48px] flex items-center shrink-0 max-w-[45%] sm:max-w-[58%] disabled:opacity-75"
        >
          <span className="min-h-[40px] py-1 px-3 rounded-full bg-[var(--m3-surface-container)] hover:bg-[var(--m3-surface-container-high)] border border-[var(--m3-outline-variant)] flex items-center gap-1.5 transition-colors">
            {authUser?.photoURL ? (
              <img
                src={authUser.photoURL}
                alt=""
                className="w-6 h-6 rounded-full object-cover shrink-0"
              />
            ) : authUser ? (
              <span
                className="w-6 h-6 rounded-full text-white text-xs font-bold flex items-center justify-center shrink-0"
                style={{ backgroundColor: 'var(--trackora-brand-fill)' }}
              >
                {(authUser.displayName || authUser.email || 'G').charAt(0).toUpperCase()}
              </span>
            ) : null}

            {renderSyncIcon()}

            <span className="text-xs font-medium text-[var(--m3-on-surface)] leading-tight text-start break-words">
              {getCompactStatusText()}
            </span>

            {syncStatus.pendingCount > 0 && (
              <span className="min-w-[18px] h-[18px] px-1 rounded-full trackora-tone-amber text-[11px] font-bold flex items-center justify-center tabular-nums shrink-0">
                {syncStatus.pendingCount > 99 ? '99+' : syncStatus.pendingCount}
              </span>
            )}
          </span>
        </button>
      </header>

      {/* Immediate In-Flight Sign-In Banner with Cancel (prevents stuck busy state) */}
      {isAuthLoading && !authUser && !isAccountSheetOpen && (
        <div
          role="status"
          aria-live="polite"
          dir={isRtl ? 'rtl' : 'ltr'}
          className="px-4 py-1.5 bg-[var(--m3-surface-container)] border-b border-[var(--m3-outline-variant)] flex items-center justify-between gap-3 shrink-0"
        >
          <div className="flex items-center gap-2 min-w-0 text-xs font-medium text-[var(--m3-on-surface)]">
            <RefreshCw size={15} className="animate-spin text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
            <span className="truncate">{t('signingIn')}</span>
          </div>
          <button
            type="button"
            onClick={() => void onCancelSignIn()}
            className="min-h-[48px] px-4 rounded-full text-xs font-semibold text-[var(--m3-primary)] hover:bg-[var(--m3-surface-container-high)] shrink-0"
          >
            {t('cancelSignIn')}
          </button>
        </div>
      )}

      {/* Persistent Visible Auth Error Banner Even If Sheet Is Closed */}
      {showPersistentAuthErrorBar && authError && (
        <div
          role="alert"
          dir={isRtl ? 'rtl' : 'ltr'}
          className={`px-4 py-2 border-b border-[var(--m3-outline-variant)] flex flex-wrap items-center justify-between gap-2 shrink-0 ${
            authError.isCanceled ? 'trackora-tone-amber' : 'trackora-form-error'
          }`}
        >
          <div className="flex items-center gap-2 min-w-0 flex-1 text-xs font-medium">
            <AlertTriangle size={16} className="shrink-0" aria-hidden="true" />
            <span className="leading-snug break-words">{authError.message}</span>
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              onClick={() => void onGoogleSignIn()}
              className="min-h-[48px] px-3.5 rounded-full trackora-btn-primary text-xs font-semibold"
            >
              {t('retry')}
            </button>
            <button
              type="button"
              onClick={onOpenAccountSheet}
              className="min-h-[48px] px-3 rounded-full trackora-btn-surface text-xs font-semibold"
            >
              {t('details')}
            </button>
            <button
              type="button"
              onClick={onDismissAuthError}
              aria-label={t('dismiss')}
              className="min-h-[48px] min-w-[48px] rounded-full flex items-center justify-center hover:bg-black/5 dark:hover:bg-white/10"
            >
              <X size={18} aria-hidden="true" />
            </button>
          </div>
        </div>
      )}

      {/* Visible Sync Error or Conflict Copy Notice Even When Account Sheet Is Closed */}
      {showSyncIssueBar && (
        <div
          role={syncStatus.phase === 'error' ? 'alert' : 'status'}
          dir={isRtl ? 'rtl' : 'ltr'}
          className={`px-4 py-2 border-b border-[var(--m3-outline-variant)] flex flex-wrap items-center justify-between gap-2 shrink-0 ${
            syncStatus.phase === 'error' ? 'trackora-form-error' : 'trackora-tone-amber'
          }`}
        >
          <div className="flex items-center gap-2 min-w-0 flex-1 text-xs font-medium">
            <AlertTriangle size={16} className="shrink-0" aria-hidden="true" />
            <span className="leading-snug break-words">
              {syncStatus.phase === 'conflict'
                ? t('syncConflictNotice')
                : syncStatus.errorMessage || t('syncStatusError')}
            </span>
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              onClick={() => void onSyncNow()}
              className="min-h-[48px] px-3.5 rounded-full trackora-btn-primary text-xs font-semibold"
            >
              {t('retrySync')}
            </button>
            <button
              type="button"
              onClick={onOpenAccountSheet}
              className="min-h-[48px] px-3 rounded-full trackora-btn-surface text-xs font-semibold"
            >
              {t('details')}
            </button>
          </div>
        </div>
      )}

      {/* Account & Cloud Sync Modal Sheet with Focus Trap & Spring Motion */}
      {isAccountSheetOpen && (
        <div
          className="fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe"
          dir={isRtl ? 'rtl' : 'ltr'}
          role="dialog"
          aria-modal="true"
          aria-labelledby="account-dialog-title"
          onClick={(e) => {
            if (e.target === e.currentTarget) {
              onCloseAccountSheet();
            }
          }}
        >
          <div
            ref={sheetRef}
            tabIndex={-1}
            className="trackora-sheet-enter w-full max-w-lg trackora-modal-shell rounded-t-[28px] sm:rounded-[28px] border flex flex-col max-h-[92dvh] overflow-hidden shadow-xl outline-none"
          >
            <div className="trackora-modal-bar border-b h-14 flex items-center justify-between px-4 shrink-0">
              <h2 id="account-dialog-title" className="text-base font-semibold trackora-modal-title">
                {t('accountAndSync')}
              </h2>
              <button
                type="button"
                className="trackora-header-button"
                aria-label={t('close')}
                onClick={onCloseAccountSheet}
              >
                <X size={22} aria-hidden="true" />
              </button>
            </div>

            <div className="flex-1 overflow-y-auto overscroll-contain p-4 pb-8">
              <div className="mx-auto max-w-md space-y-4">
                {/* Sync Status Card */}
                <div className="trackora-card rounded-3xl p-4 space-y-4">
                  <div className="flex items-center justify-between gap-2 flex-wrap">
                    <div className="flex items-center gap-2 min-w-0">
                      <Cloud size={20} className="text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                      <span className="text-sm font-semibold truncate">{t('accountAndSync')}</span>
                    </div>
                    <span
                      className={`text-xs font-semibold px-3 py-1 rounded-full shrink-0 ${
                        !authUser
                          ? 'trackora-tone-neutral'
                          : syncStatus.phase === 'conflict' ||
                            syncStatus.phase === 'error' ||
                            syncStatus.phase === 'offline' ||
                            syncStatus.phase === 'retrying'
                          ? 'trackora-tone-amber'
                          : 'trackora-tone-success'
                      }`}
                    >
                      {getSyncLabel()}
                    </span>
                  </div>

                  {!authUser ? (
                    <div className="space-y-3">
                      <p className="text-sm text-[var(--m3-on-surface-variant)] leading-relaxed">
                        {t('googleSyncDesc')}
                      </p>

                      {authError && (
                        <div
                          role="alert"
                          className={`rounded-2xl p-3 text-xs font-medium flex items-start justify-between gap-2 ${
                            authError.isCanceled ? 'trackora-tone-amber' : 'trackora-form-error'
                          }`}
                        >
                          <span className="leading-relaxed break-words">{authError.message}</span>
                          <button
                            type="button"
                            onClick={onDismissAuthError}
                            aria-label={t('dismiss')}
                            className="min-h-[48px] min-w-[48px] -my-2 -me-2 rounded-full flex items-center justify-center shrink-0"
                          >
                            <X size={16} aria-hidden="true" />
                          </button>
                        </div>
                      )}

                      <div className="flex flex-col gap-2">
                        <button
                          type="button"
                          disabled={isAuthLoading}
                          onClick={() => void onGoogleSignIn()}
                          className="w-full min-h-[48px] px-5 py-3 rounded-full bg-white text-slate-900 border border-slate-300 font-semibold text-sm flex items-center justify-center gap-3 hover:bg-slate-50 active:scale-[0.99] transition-all disabled:opacity-60"
                        >
                          <svg className="w-5 h-5 shrink-0" viewBox="0 0 48 48" aria-hidden="true">
                            <path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z" />
                            <path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z" />
                            <path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z" />
                            <path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z" />
                          </svg>
                          <span>
                            {isAuthLoading
                              ? t('signingIn')
                              : authError
                              ? `${t('retry')} · ${t('signInWithGoogle')}`
                              : t('signInWithGoogle')}
                          </span>
                        </button>

                        {isAuthLoading && (
                          <button
                            type="button"
                            onClick={() => void onCancelSignIn()}
                            className="w-full min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                          >
                            {t('cancelSignIn')}
                          </button>
                        )}
                      </div>
                    </div>
                  ) : (
                    <div className="space-y-4">
                      <div className="flex items-center gap-3 min-w-0 p-3 rounded-2xl bg-[var(--m3-surface-container)]">
                        {authUser.photoURL ? (
                          <img
                            src={authUser.photoURL}
                            alt={authUser.displayName || authUser.email || 'Account'}
                            className="w-11 h-11 rounded-full object-cover shrink-0"
                          />
                        ) : (
                          <div
                            className="w-11 h-11 rounded-full text-white font-bold flex items-center justify-center shrink-0"
                            style={{ backgroundColor: 'var(--trackora-brand-fill)' }}
                          >
                            {(authUser.displayName || authUser.email || 'G').charAt(0).toUpperCase()}
                          </div>
                        )}
                        <div className="min-w-0 flex-1">
                          <div className="text-sm font-semibold truncate">
                            {authUser.displayName || t('signedInAs')}
                          </div>
                          <div className="text-xs text-[var(--m3-on-surface-variant)] truncate select-text">
                            {authUser.email}
                          </div>
                        </div>
                      </div>

                      <div className="text-xs text-[var(--m3-on-surface-variant)] flex items-center justify-between gap-2">
                        <span>{t('lastSynced')}</span>
                        <span className="font-medium text-[var(--m3-on-surface)] tabular-nums">
                          {syncStatus.lastSyncedAt
                            ? new Date(syncStatus.lastSyncedAt).toLocaleString()
                            : t('neverSynced')}
                        </span>
                      </div>

                      {syncStatus.conflictCount > 0 && (
                        <div role="status" className="trackora-tone-amber rounded-2xl p-3 text-xs flex items-start gap-2.5">
                          <AlertTriangle size={16} className="shrink-0 mt-0.5" aria-hidden="true" />
                          <span>{t('syncConflictNotice')}</span>
                        </div>
                      )}

                      {syncStatus.errorMessage && (
                        <div role="alert" className="trackora-form-error rounded-2xl p-3 text-xs">
                          {syncStatus.errorMessage}
                        </div>
                      )}

                      <div className="flex flex-wrap items-center gap-2 pt-1">
                        <button
                          type="button"
                          disabled={syncStatus.phase === 'syncing'}
                          onClick={() => void onSyncNow()}
                          className="flex-1 min-h-[48px] px-4 py-2.5 rounded-full trackora-btn-primary text-sm font-semibold flex items-center justify-center gap-2 disabled:opacity-60"
                        >
                          <RefreshCw
                            size={16}
                            aria-hidden="true"
                            className={syncStatus.phase === 'syncing' ? 'animate-spin' : ''}
                          />
                          <span>{syncStatus.phase === 'syncing' ? t('syncing') : t('syncNow')}</span>
                        </button>

                        <button
                          type="button"
                          disabled={isAuthLoading}
                          onClick={() => void onGoogleSignOut()}
                          className="min-h-[48px] px-4 py-2.5 rounded-full trackora-btn-surface text-sm font-semibold flex items-center justify-center gap-2"
                        >
                          <LogOut size={16} aria-hidden="true" />
                          <span>{t('signOut')}</span>
                        </button>
                      </div>
                    </div>
                  )}
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </>
  );
}
