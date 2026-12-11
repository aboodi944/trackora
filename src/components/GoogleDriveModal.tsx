import React, { useState, useEffect, useRef } from 'react';
import {
  X,
  Cloud,
  HardDrive,
  UploadCloud,
  DownloadCloud,
  Trash2,
  ExternalLink,
  AlertTriangle,
  RefreshCw,
  LogOut,
} from 'lucide-react';
import { User } from 'firebase/auth';
import { initAuth, googleSignIn, logoutGoogle } from '../services/firebaseAuth';
import {
  listTrackoraDriveFiles,
  uploadFleetBackupToDrive,
  downloadDriveBackupContent,
  deleteDriveFile,
  DriveBackupFile,
} from '../services/googleDrive';
import { ITAsset, SoftwareLicense } from '../types/asset';
import { useLanguage } from '../i18n/LanguageContext';
import { playBeep } from '../utils/audio';
import { useFocusTrap } from '../utils/useFocusTrap';

interface GoogleDriveModalProps {
  isOpen: boolean;
  onClose: () => void;
  assets: ITAsset[];
  licenses: SoftwareLicense[];
  onRestoreFleet: (restoredAssets: ITAsset[], restoredLicenses: SoftwareLicense[]) => void;
}

export const GoogleDriveModal: React.FC<GoogleDriveModalProps> = ({
  isOpen,
  onClose,
  assets,
  licenses,
  onRestoreFleet,
}) => {
  const { t, isRtl } = useLanguage();
  const [currentUser, setCurrentUser] = useState<User | null>(null);
  const [token, setToken] = useState<string | null>(null);
  const [isLoadingAuth, setIsLoadingAuth] = useState(false);

  const [driveFiles, setDriveFiles] = useState<DriveBackupFile[]>([]);
  const [isLoadingFiles, setIsLoadingFiles] = useState(false);
  const [isUploading, setIsUploading] = useState(false);
  const [statusMessage, setStatusMessage] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  const [fileToDelete, setFileToDelete] = useState<DriveBackupFile | null>(null);
  const [fileToRestore, setFileToRestore] = useState<DriveBackupFile | null>(null);
  const dialogRef = useRef<HTMLDivElement | null>(null);

  useFocusTrap(isOpen, dialogRef, onClose);

  useEffect(() => {
    if (!isOpen) return;

    const unsubscribe = initAuth(
      (user, accessToken) => {
        setCurrentUser(user);
        setToken(accessToken);
        void fetchDriveFiles(accessToken);
      },
      () => {
        setCurrentUser(null);
        setToken(null);
        setDriveFiles([]);
      }
    );

    return () => {
      unsubscribe();
    };
  }, [isOpen]);

  const fetchDriveFiles = async (accessToken: string) => {
    setIsLoadingFiles(true);
    try {
      const files = await listTrackoraDriveFiles(accessToken);
      setDriveFiles(files);
    } catch (err: unknown) {
      console.warn('Error fetching Drive files:', err);
    } finally {
      setIsLoadingFiles(false);
    }
  };

  const handleSignIn = async () => {
    setIsLoadingAuth(true);
    setStatusMessage(null);
    try {
      const res = await googleSignIn();
      if (res) {
        setCurrentUser(res.user);
        setToken(res.accessToken);
        playBeep('success');
        void fetchDriveFiles(res.accessToken);
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Google authentication failed';
      setStatusMessage({ type: 'error', text: msg });
      playBeep('error');
    } finally {
      setIsLoadingAuth(false);
    }
  };

  const handleSignOut = async () => {
    try {
      await logoutGoogle();
      setCurrentUser(null);
      setToken(null);
      setDriveFiles([]);
      setStatusMessage({ type: 'success', text: 'Signed out of Google Workspace.' });
      playBeep('success');
    } catch (err) {
      console.error(err);
    }
  };

  const handleBackupNow = async () => {
    if (!token) return;
    setIsUploading(true);
    setStatusMessage(null);
    try {
      const payload = {
        app: 'Trackora',
        exportedAt: new Date().toISOString(),
        totalAssets: assets.length,
        totalLicenses: licenses.length,
        assets,
        licenses,
      };

      await uploadFleetBackupToDrive(token, payload);
      playBeep('success');
      setStatusMessage({ type: 'success', text: 'Fleet backed up to Google Drive.' });
      await fetchDriveFiles(token);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Upload failed';
      setStatusMessage({ type: 'error', text: msg });
      playBeep('error');
    } finally {
      setIsUploading(false);
    }
  };

  const handleConfirmRestore = async () => {
    if (!token || !fileToRestore) return;
    setStatusMessage(null);
    try {
      const content = await downloadDriveBackupContent(token, fileToRestore.id);
      if (content && Array.isArray(content.assets)) {
        onRestoreFleet(content.assets, content.licenses || []);
        playBeep('success');
        setStatusMessage({ type: 'success', text: `Restored ${content.assets.length} assets from Google Drive.` });
      } else {
        throw new Error('Invalid Trackora backup file structure.');
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Restore failed';
      setStatusMessage({ type: 'error', text: msg });
      playBeep('error');
    } finally {
      setFileToRestore(null);
    }
  };

  const handleConfirmDelete = async () => {
    if (!token || !fileToDelete) return;
    try {
      await deleteDriveFile(token, fileToDelete.id);
      playBeep('success');
      setStatusMessage({ type: 'success', text: 'Backup file deleted from Google Drive.' });
      await fetchDriveFiles(token);
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Failed to delete file';
      setStatusMessage({ type: 'error', text: msg });
      playBeep('error');
    } finally {
      setFileToDelete(null);
    }
  };

  if (!isOpen) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="drive-modal-title"
      onClick={(e) => {
        if (e.target === e.currentTarget && !fileToDelete && !fileToRestore) onClose();
      }}
    >
      <div
        ref={dialogRef}
        tabIndex={-1}
        className="trackora-sheet-enter w-full max-w-xl trackora-modal-shell rounded-t-[28px] sm:rounded-[28px] border flex flex-col max-h-[92dvh] overflow-hidden shadow-xl relative outline-none"
      >
        {/* Header */}
        <div className="h-14 px-4 trackora-modal-bar border-b flex items-center justify-between shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
              <Cloud className="w-5 h-5" aria-hidden="true" />
            </div>
            <h3 id="drive-modal-title" className="font-semibold trackora-modal-title text-sm truncate">
              {t('googleDriveSync')}
            </h3>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label={t('close')}
            className="trackora-header-button shrink-0"
          >
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </div>

        {/* Body */}
        <div className="p-4 sm:p-5 overflow-y-auto overscroll-contain space-y-4 text-xs flex-1 min-h-0 text-start">
          {statusMessage && (
            <div
              role="status"
              className={`p-3 rounded-2xl flex items-center justify-between gap-2 text-xs font-medium ${
                statusMessage.type === 'success' ? 'trackora-tone-success' : 'trackora-form-error'
              }`}
            >
              <span>{statusMessage.text}</span>
              <button
                type="button"
                onClick={() => setStatusMessage(null)}
                aria-label={t('dismiss')}
                className="min-h-[48px] min-w-[48px] -my-2 -me-2 rounded-full flex items-center justify-center shrink-0"
              >
                <X className="w-4 h-4" aria-hidden="true" />
              </button>
            </div>
          )}

          {!currentUser ? (
            <div className="trackora-modal-card p-6 rounded-3xl text-center space-y-4">
              <div className="w-12 h-12 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center mx-auto">
                <Cloud className="w-6 h-6" aria-hidden="true" />
              </div>
              <div className="space-y-1">
                <h4 className="font-semibold trackora-modal-title text-base">
                  Connect Google Drive
                </h4>
                <p className="text-xs trackora-modal-muted max-w-sm mx-auto leading-relaxed">
                  {t('googleDriveDesc')}
                </p>
              </div>

              <div className="flex justify-center">
                <button
                  type="button"
                  onClick={() => void handleSignIn()}
                  disabled={isLoadingAuth}
                  className="min-h-[48px] px-6 rounded-full bg-white hover:bg-slate-50 text-slate-900 border border-slate-300 font-semibold text-sm flex items-center gap-3"
                >
                  <svg className="w-4 h-4" viewBox="0 0 48 48" aria-hidden="true">
                    <path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z" />
                    <path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z" />
                    <path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z" />
                    <path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z" />
                  </svg>
                  <span>{isLoadingAuth ? t('signingIn') : t('signInWithGoogle')}</span>
                </button>
              </div>
            </div>
          ) : (
            <>
              <div className="trackora-modal-card p-4 rounded-3xl flex items-center justify-between gap-3">
                <div className="flex items-center gap-3 min-w-0">
                  {currentUser.photoURL ? (
                    <img
                      src={currentUser.photoURL}
                      alt={currentUser.displayName || 'Google User'}
                      className="w-11 h-11 rounded-full object-cover shrink-0"
                    />
                  ) : (
                    <div className="w-11 h-11 rounded-full bg-[#0B57D0] text-white font-bold flex items-center justify-center shrink-0">
                      {currentUser.displayName?.[0] || 'G'}
                    </div>
                  )}
                  <div className="min-w-0">
                    <div className="font-semibold trackora-modal-title text-sm truncate">
                      {currentUser.displayName || 'Connected User'}
                    </div>
                    <div className="text-xs trackora-modal-muted truncate font-mono select-text">
                      {currentUser.email}
                    </div>
                  </div>
                </div>

                <button
                  type="button"
                  onClick={() => void handleSignOut()}
                  className="trackora-header-button"
                  title={t('signOut')}
                  aria-label={t('signOut')}
                >
                  <LogOut className="w-5 h-5" aria-hidden="true" />
                </button>
              </div>

              <div className="trackora-modal-card p-4 rounded-3xl flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h4 className="font-semibold trackora-modal-title text-sm">
                    {t('googleDrive')}
                  </h4>
                  <p className="text-xs trackora-modal-muted mt-0.5 tabular-nums">
                    {assets.length} hardware · {licenses.length} contracts
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => void handleBackupNow()}
                  disabled={isUploading}
                  className="min-h-[48px] px-5 rounded-full trackora-btn-primary font-semibold text-xs flex items-center gap-2 shrink-0 disabled:opacity-50"
                >
                  <UploadCloud className="w-4 h-4" aria-hidden="true" />
                  <span>{isUploading ? 'Uploading...' : 'Backup to Drive'}</span>
                </button>
              </div>

              <div className="space-y-2">
                <div className="flex items-center justify-between px-1">
                  <span className="font-semibold trackora-modal-title text-sm">
                    Backups ({driveFiles.length})
                  </span>
                  <button
                    type="button"
                    onClick={() => token && void fetchDriveFiles(token)}
                    disabled={isLoadingFiles}
                    className="min-h-[48px] px-3 rounded-full trackora-modal-muted hover:text-[var(--m3-on-surface)] text-xs flex items-center gap-1"
                  >
                    <RefreshCw className={`w-3.5 h-3.5 ${isLoadingFiles ? 'animate-spin' : ''}`} aria-hidden="true" />
                    <span>Refresh</span>
                  </button>
                </div>

                {isLoadingFiles ? (
                  <div className="py-10 text-center trackora-modal-muted text-xs flex items-center justify-center gap-2">
                    <RefreshCw className="w-4 h-4 animate-spin text-[var(--m3-primary)]" aria-hidden="true" />
                    <span>Loading Drive files...</span>
                  </div>
                ) : driveFiles.length > 0 ? (
                  <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
                    {driveFiles.map((file) => (
                      <div key={file.id} className="p-3.5 flex items-center justify-between gap-3">
                        <div className="flex items-center gap-3 min-w-0">
                          <div className="w-9 h-9 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                            <HardDrive className="w-4 h-4" aria-hidden="true" />
                          </div>
                          <div className="min-w-0">
                            <h5 className="font-semibold trackora-modal-title text-xs truncate">
                              {file.name}
                            </h5>
                            <div className="text-[11px] trackora-modal-muted mt-0.5 tabular-nums">
                              {new Date(file.modifiedTime).toLocaleString()}
                              {file.size ? ` · ${(parseInt(file.size, 10) / 1024).toFixed(1)} KB` : ''}
                            </div>
                          </div>
                        </div>

                        <div className="flex items-center gap-1 shrink-0">
                          <button
                            type="button"
                            onClick={() => setFileToRestore(file)}
                            className="min-h-[48px] px-3.5 rounded-full trackora-btn-tonal text-xs font-semibold flex items-center gap-1"
                          >
                            <DownloadCloud className="w-3.5 h-3.5" aria-hidden="true" />
                            <span>Restore</span>
                          </button>

                          {file.webViewLink && (
                            <a
                              href={file.webViewLink}
                              target="_blank"
                              rel="noopener noreferrer"
                              className="w-12 h-12 rounded-full flex items-center justify-center trackora-modal-muted hover:bg-[var(--m3-surface-container)]"
                              title="Open in Google Drive"
                              aria-label="Open in Google Drive"
                            >
                              <ExternalLink className="w-4 h-4" aria-hidden="true" />
                            </a>
                          )}

                          <button
                            type="button"
                            onClick={() => setFileToDelete(file)}
                            className="w-12 h-12 rounded-full flex items-center justify-center text-[var(--m3-tone-danger-text)] hover:bg-[var(--m3-tone-danger-bg)]"
                            title="Delete from Google Drive"
                            aria-label="Delete from Google Drive"
                          >
                            <Trash2 className="w-4 h-4" aria-hidden="true" />
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                ) : (
                  <div className="text-center py-8 trackora-modal-card rounded-3xl p-6 space-y-2">
                    <Cloud className="w-8 h-8 trackora-modal-muted mx-auto" aria-hidden="true" />
                    <p className="trackora-modal-title text-xs font-semibold">
                      No backups found in Google Drive
                    </p>
                  </div>
                )}
              </div>
            </>
          )}
        </div>

        {/* Footer */}
        <div className="p-4 trackora-modal-bar border-t pb-safe flex items-center justify-end shrink-0">
          <button
            type="button"
            onClick={onClose}
            className="min-h-[48px] px-6 rounded-full trackora-btn-surface text-xs font-semibold"
          >
            {t('close')}
          </button>
        </div>

        {/* Confirm Delete Overlay */}
        {fileToDelete && (
          <div className="absolute inset-0 z-50 flex items-center justify-center p-4 bg-[var(--m3-scrim)]">
            <div className="w-full max-w-sm trackora-modal-card rounded-[28px] p-5 space-y-4 shadow-xl">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-2xl trackora-tone-danger flex items-center justify-center shrink-0">
                  <AlertTriangle className="w-5 h-5" aria-hidden="true" />
                </div>
                <div>
                  <h4 className="font-semibold trackora-modal-title text-sm">Delete from Google Drive?</h4>
                  <p className="text-xs trackora-modal-muted">This removes the backup file permanently.</p>
                </div>
              </div>
              <div className="trackora-modal-card-alt p-3 rounded-2xl text-xs font-mono truncate">
                {fileToDelete.name}
              </div>
              <div className="flex items-center justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setFileToDelete(null)}
                  className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                >
                  {t('cancel')}
                </button>
                <button
                  type="button"
                  onClick={() => void handleConfirmDelete()}
                  className="min-h-[48px] px-5 rounded-full bg-rose-600 text-white text-xs font-semibold"
                >
                  {t('delete')}
                </button>
              </div>
            </div>
          </div>
        )}

        {/* Confirm Restore Overlay */}
        {fileToRestore && (
          <div className="absolute inset-0 z-50 flex items-center justify-center p-4 bg-[var(--m3-scrim)]">
            <div className="w-full max-w-sm trackora-modal-card rounded-[28px] p-5 space-y-4 shadow-xl">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-2xl trackora-tone-success flex items-center justify-center shrink-0">
                  <DownloadCloud className="w-5 h-5" aria-hidden="true" />
                </div>
                <div>
                  <h4 className="font-semibold trackora-modal-title text-sm">Restore Inventory?</h4>
                  <p className="text-xs trackora-modal-muted">Loads records from this backup into your workspace.</p>
                </div>
              </div>
              <div className="trackora-modal-card-alt p-3 rounded-2xl text-xs font-mono truncate">
                {fileToRestore.name}
              </div>
              <div className="flex items-center justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setFileToRestore(null)}
                  className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                >
                  {t('cancel')}
                </button>
                <button
                  type="button"
                  onClick={() => void handleConfirmRestore()}
                  className="min-h-[48px] px-5 rounded-full trackora-btn-primary text-xs font-semibold"
                >
                  Confirm Restore
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
