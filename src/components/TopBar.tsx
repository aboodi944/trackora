import { useRef, useState } from 'react';
import {
  Plus,
  Shield,
  Settings,
  X,
  Check,
  Languages,
  ChevronDown,
  Cloud,
  CloudOff,
  RefreshCw,
  AlertTriangle,
  LogOut,
} from 'lucide-react';
import { User } from 'firebase/auth';
import { useLanguage } from '../i18n/LanguageContext';
import { isNativeAndroid } from '../utils/nativeAndroid';
import { LANGUAGES } from '../i18n/translations';
import { SyncStatusInfo } from '../types/asset';

interface TopBarProps {
  title: string;
  onOpenAddModal: () => void;
  onOpenDriveModal: () => void;
  onExportData: () => Promise<boolean>;
  authUser: User | null;
  syncStatus: SyncStatusInfo;
  isAuthLoading: boolean;
  onGoogleSignIn: () => Promise<void>;
  onGoogleSignOut: () => Promise<void>;
  onSyncNow: () => Promise<void>;
}

export function TopBar({
  title,
  onOpenAddModal,
  onOpenDriveModal,
  onExportData,
  authUser,
  syncStatus,
  isAuthLoading,
  onGoogleSignIn,
  onGoogleSignOut,
  onSyncNow,
}: TopBarProps) {
  const { t, language, setLanguage, isRtl } = useLanguage();
  const settings = useRef<HTMLDialogElement>(null);
  const [languagesOpen, setLanguagesOpen] = useState(false);
  const [backupStatus, setBackupStatus] = useState('');
  const [authActionError, setAuthActionError] = useState<string | null>(null);
  const close = () => {
    setAuthActionError(null);
    settings.current?.close();
  };

  const getSyncLabel = () => {
    if (!authUser) {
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

  const renderHeaderSyncIcon = () => {
    if (!authUser) {
      return <CloudOff size={18} aria-hidden="true" className="opacity-75" />;
    }
    if (syncStatus.phase === 'syncing' || syncStatus.phase === 'retrying') {
      return <RefreshCw size={18} aria-hidden="true" className="animate-spin text-blue-400" />;
    }
    if (syncStatus.phase === 'conflict' || syncStatus.phase === 'error') {
      return <AlertTriangle size={18} aria-hidden="true" className="text-amber-400" />;
    }
    if (syncStatus.phase === 'offline') {
      return <CloudOff size={18} aria-hidden="true" className="text-amber-400" />;
    }
    return <Cloud size={18} aria-hidden="true" className="text-emerald-400" />;
  };

  const handleSignInClick = async () => {
    setAuthActionError(null);
    try {
      await onGoogleSignIn();
    } catch (err: unknown) {
      const message = err instanceof Error ? err.message : 'Google Sign-In failed.';
      setAuthActionError(message);
    }
  };

  const handleSignOutClick = async () => {
    setAuthActionError(null);
    try {
      await onGoogleSignOut();
    } catch (err: unknown) {
      const message = err instanceof Error ? err.message : 'Could not sign out cleanly.';
      setAuthActionError(message);
    }
  };

  const formatShortSyncTime = (ts: number | null) => {
    if (!ts) return '';
    try {
      return new Date(ts).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    } catch {
      return '';
    }
  };

  return (
    <>
      <header className="trackora-header flex shrink-0 items-center gap-2 px-3 py-2" dir={isRtl ? 'rtl' : 'ltr'}>
        <Shield size={22} className="mx-2 shrink-0" aria-hidden="true" />
        <h1 className="min-w-0 flex-1 truncate text-base font-bold">{title}</h1>

        <button
          type="button"
          className="trackora-header-button relative"
          aria-label={`${t('accountAndSync')}: ${getSyncLabel()}`}
          title={getSyncLabel()}
          onClick={() => settings.current?.showModal()}
        >
          {renderHeaderSyncIcon()}
          {syncStatus.pendingCount > 0 && (
            <span
              aria-hidden="true"
              className="absolute top-1.5 end-1.5 min-w-[16px] h-4 px-1 rounded-full bg-amber-500 text-slate-950 text-[10px] font-bold flex items-center justify-center leading-none"
            >
              {syncStatus.pendingCount > 99 ? '99+' : syncStatus.pendingCount}
            </span>
          )}
        </button>

        <button
          type="button"
          className="trackora-header-button"
          aria-label={t('settings')}
          onClick={() => settings.current?.showModal()}
        >
          <Settings size={21} aria-hidden="true" />
        </button>

        <button
          type="button"
          className="trackora-header-button bg-blue-600 text-white"
          aria-label={t('addAsset')}
          onClick={onOpenAddModal}
        >
          <Plus size={22} aria-hidden="true" />
        </button>

        <dialog
          ref={settings}
          onClose={() => {
            setLanguagesOpen(false);
            setAuthActionError(null);
          }}
          className="trackora-settings"
          dir={isRtl ? 'rtl' : 'ltr'}
          aria-labelledby="settings-heading"
        >
          <div className="trackora-header flex items-center justify-between px-4 py-2">
            <h2 id="settings-heading" className="text-lg font-bold">
              {t('settings')}
            </h2>
            <button
              type="button"
              className="trackora-header-button"
              aria-label={t('close')}
              onClick={close}
            >
              <X size={22} aria-hidden="true" />
            </button>
          </div>

          <div className="mx-auto grid max-w-xl gap-5 p-4 pb-10">
            {/* Account & Cross-Device Cloud Sync */}
            <section className="trackora-setting-row grid gap-3" aria-labelledby="account-sync-heading">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2 min-w-0">
                  <Cloud size={18} className="text-blue-500 shrink-0" aria-hidden="true" />
                  <h3 id="account-sync-heading" className="text-sm font-bold truncate">
                    {t('accountAndSync')}
                  </h3>
                </div>
                <span
                  className={`text-[11px] font-semibold px-2.5 py-0.5 rounded-full border shrink-0 ${
                    !authUser
                      ? 'border-slate-500/30 bg-slate-500/10 text-slate-400'
                      : syncStatus.phase === 'conflict' || syncStatus.phase === 'error'
                      ? 'border-amber-500/40 bg-amber-500/15 text-amber-400'
                      : syncStatus.phase === 'offline' || syncStatus.phase === 'retrying'
                      ? 'border-amber-500/30 bg-amber-500/10 text-amber-400'
                      : 'border-emerald-500/30 bg-emerald-500/15 text-emerald-400'
                  }`}
                >
                  {getSyncLabel()}
                </span>
              </div>

              {!authUser ? (
                <div className="grid gap-3">
                  <p className="text-xs leading-relaxed opacity-80">
                    {t('googleSyncDesc')}
                  </p>
                  <button
                    type="button"
                    disabled={isAuthLoading}
                    onClick={handleSignInClick}
                    className="min-h-[46px] px-4 py-2.5 rounded-xl bg-white text-slate-900 border border-slate-300 font-semibold text-sm flex items-center justify-center gap-2.5 shadow-sm active:scale-[0.99] transition-all disabled:opacity-60"
                  >
                    <svg className="w-4 h-4 shrink-0" viewBox="0 0 48 48" aria-hidden="true">
                      <path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z" />
                      <path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z" />
                      <path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z" />
                      <path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z" />
                    </svg>
                    <span>{isAuthLoading ? t('signingIn') : t('signInWithGoogle')}</span>
                  </button>
                </div>
              ) : (
                <div className="grid gap-3">
                  <div className="flex items-center gap-3 min-w-0">
                    {authUser.photoURL ? (
                      <img
                        src={authUser.photoURL}
                        alt={authUser.displayName || authUser.email || 'Account'}
                        className="w-10 h-10 rounded-full border border-slate-500/30 object-cover shrink-0"
                      />
                    ) : (
                      <div className="w-10 h-10 rounded-full bg-blue-600 text-white font-bold flex items-center justify-center shrink-0">
                        {(authUser.displayName || authUser.email || 'G').charAt(0).toUpperCase()}
                      </div>
                    )}
                    <div className="min-w-0 flex-1">
                      <div className="text-sm font-bold truncate">
                        {authUser.displayName || t('signedInAs')}
                      </div>
                      <div className="text-xs opacity-75 truncate font-mono">
                        {authUser.email}
                      </div>
                    </div>
                  </div>

                  <div className="text-[11px] opacity-75">
                    {t('lastSynced')}:{' '}
                    {syncStatus.lastSyncedAt
                      ? new Date(syncStatus.lastSyncedAt).toLocaleString()
                      : t('neverSynced')}
                  </div>

                  {syncStatus.conflictCount > 0 && (
                    <div role="status" className="trackora-form-error rounded-xl p-2.5 text-xs flex items-start gap-2">
                      <AlertTriangle size={15} className="shrink-0 mt-0.5" aria-hidden="true" />
                      <span>{t('syncConflictNotice')}</span>
                    </div>
                  )}

                  {syncStatus.errorMessage && (
                    <div role="alert" className="trackora-form-error rounded-xl p-2.5 text-xs">
                      {syncStatus.errorMessage}
                    </div>
                  )}

                  <div className="flex flex-wrap items-center gap-2">
                    <button
                      type="button"
                      disabled={syncStatus.phase === 'syncing'}
                      onClick={() => void onSyncNow()}
                      className="flex-1 min-h-[42px] px-3 py-2 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold flex items-center justify-center gap-1.5 disabled:opacity-60"
                    >
                      <RefreshCw
                        size={15}
                        aria-hidden="true"
                        className={syncStatus.phase === 'syncing' ? 'animate-spin' : ''}
                      />
                      <span>{syncStatus.phase === 'syncing' ? t('syncing') : t('syncNow')}</span>
                    </button>
                    <button
                      type="button"
                      disabled={isAuthLoading}
                      onClick={handleSignOutClick}
                      className="min-h-[42px] px-3.5 py-2 rounded-xl trackora-option-btn text-xs font-semibold flex items-center justify-center gap-1.5"
                    >
                      <LogOut size={15} aria-hidden="true" />
                      <span>{t('signOut')}</span>
                    </button>
                  </div>
                </div>
              )}

              {authActionError && (
                <div role="alert" className="trackora-form-error rounded-xl p-2.5 text-xs">
                  {authActionError}
                </div>
              )}
            </section>

            {/* Language Selector */}
            <div className="grid gap-2">
              <button
                type="button"
                className="trackora-setting-row flex items-center gap-3"
                aria-expanded={languagesOpen}
                aria-controls="trackora-language-list"
                onClick={() => setLanguagesOpen(!languagesOpen)}
              >
                <Languages size={20} aria-hidden="true" />
                <span className="flex-1">
                  {t('switchLanguage')} · {LANGUAGES.find((option) => option.code === language)?.nativeName}
                </span>
                <ChevronDown size={18} aria-hidden="true" />
              </button>
              {languagesOpen && (
                <ul id="trackora-language-list" className="grid gap-1 rounded-3xl bg-[var(--trackora-nav-bg)] p-2">
                  {LANGUAGES.map(({ code, nativeName, flag }) => (
                    <li key={code}>
                      <button
                        type="button"
                        aria-pressed={language === code}
                        className="trackora-language-option"
                        onClick={() => {
                          setLanguage(code);
                          setLanguagesOpen(false);
                        }}
                      >
                        <span aria-hidden="true">{flag}</span>
                        <span className="flex-1" lang={code}>{nativeName}</span>
                        {language === code && <Check size={19} aria-hidden="true" />}
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>

            <div className="trackora-setting-row">{t('appearanceFollowsDevice')}</div>

            <button
              type="button"
              className="trackora-setting-row"
              onClick={() => {
                close();
                onOpenDriveModal();
              }}
            >
              {isNativeAndroid() ? t('saveBackupToDrive') : t('googleDriveSync')}
            </button>

            <button
              type="button"
              className="trackora-setting-row"
              onClick={async () => {
                setBackupStatus('');
                try {
                  if (await onExportData()) setBackupStatus(t('backupExported'));
                } catch {
                  setBackupStatus(t('backupExportFailed'));
                }
              }}
            >
              {t('exportBackup')}
            </button>
            {backupStatus && <p role="status" className="text-xs px-1">{backupStatus}</p>}
          </div>
        </dialog>
      </header>

      {/* Always-visible compact Cloud Sync Status Strip */}
      <div
        dir={isRtl ? 'rtl' : 'ltr'}
        role="status"
        aria-live="polite"
        className="trackora-header flex shrink-0 items-center justify-between gap-2 px-3.5 py-1.5 text-[11px]"
      >
        <button
          type="button"
          onClick={() => {
            if (!authUser && !isAuthLoading) {
              void handleSignInClick();
            } else {
              settings.current?.showModal();
            }
          }}
          className="flex min-w-0 flex-1 items-center gap-2 text-start"
        >
          {renderHeaderSyncIcon()}
          <span className="truncate font-medium">
            {authUser
              ? `${getSyncLabel()}${
                  syncStatus.lastSyncedAt && syncStatus.phase === 'synced'
                    ? ` · ${formatShortSyncTime(syncStatus.lastSyncedAt)}`
                    : ''
                }${authUser.email ? ` · ${authUser.email}` : ''}`
              : getSyncLabel()}
          </span>
        </button>

        {!authUser ? (
          <button
            type="button"
            disabled={isAuthLoading}
            onClick={() => void handleSignInClick()}
            className="shrink-0 rounded-full bg-blue-600 px-2.5 py-1 text-[10px] font-semibold text-white disabled:opacity-60"
          >
            {isAuthLoading ? t('signingIn') : t('signInWithGoogle')}
          </button>
        ) : (
          <button
            type="button"
            disabled={syncStatus.phase === 'syncing'}
            onClick={() => void onSyncNow()}
            className="shrink-0 rounded-full border border-white/15 px-2.5 py-1 text-[10px] font-semibold disabled:opacity-50 flex items-center gap-1"
          >
            <RefreshCw
              size={11}
              aria-hidden="true"
              className={syncStatus.phase === 'syncing' ? 'animate-spin' : ''}
            />
            <span>
              {syncStatus.phase === 'error' || syncStatus.phase === 'retrying'
                ? t('retrySync')
                : t('syncNow')}
            </span>
          </button>
        )}
      </div>
    </>
  );
}
