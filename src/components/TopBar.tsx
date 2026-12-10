import { useRef, useState } from 'react';
import { Plus, Shield, Settings, X, Check, Languages, ChevronDown } from 'lucide-react';
import { useLanguage } from '../i18n/LanguageContext';
import { isNativeAndroid } from '../utils/nativeAndroid';
import { LANGUAGES } from '../i18n/translations';

interface TopBarProps {
  title: string;
  onOpenAddModal: () => void;
  onOpenDriveModal: () => void;
  onExportData: () => Promise<boolean>;
}

export function TopBar({ title, onOpenAddModal, onOpenDriveModal, onExportData }: TopBarProps) {
  const { t, language, setLanguage, isRtl } = useLanguage();
  const settings = useRef<HTMLDialogElement>(null);
  const [languagesOpen, setLanguagesOpen] = useState(false);
  const [backupStatus, setBackupStatus] = useState('');
  const close = () => settings.current?.close();

  return (
    <header className="trackora-header flex shrink-0 items-center gap-2 px-3 py-2">
      <Shield size={22} className="mx-2 shrink-0" aria-hidden="true" />
      <h1 className="min-w-0 flex-1 truncate text-base font-bold">{title}</h1>
      <button type="button" className="trackora-header-button" aria-label="Settings"
        onClick={() => settings.current?.showModal()}>
        <Settings size={21} aria-hidden="true" />
      </button>
      <button type="button" className="trackora-header-button bg-blue-600 text-white"
        aria-label={t('addAsset')} onClick={onOpenAddModal}>
        <Plus size={22} aria-hidden="true" />
      </button>
      <dialog ref={settings} onClose={() => setLanguagesOpen(false)} className="trackora-settings" dir={isRtl ? 'rtl' : 'ltr'} aria-labelledby="settings-heading">
        <div className="trackora-header flex items-center justify-between px-4 py-2">
          <h2 id="settings-heading" className="text-lg font-bold">Settings</h2>
          <button type="button" className="trackora-header-button" aria-label="Close settings" onClick={close}>
            <X size={22} aria-hidden="true" />
          </button>
        </div>
        <div className="mx-auto grid max-w-xl gap-6 p-4">
          <div className="grid gap-2">
            <button type="button" className="trackora-setting-row flex items-center gap-3"
              aria-expanded={languagesOpen} aria-controls="trackora-language-list"
              onClick={() => setLanguagesOpen(!languagesOpen)}>
              <Languages size={20} aria-hidden="true" />
              <span className="flex-1">{t('switchLanguage')} · {LANGUAGES.find((option) => option.code === language)?.nativeName}</span>
              <ChevronDown size={18} aria-hidden="true" />
            </button>
            {languagesOpen && (
              <ul id="trackora-language-list" className="grid gap-1 rounded-3xl bg-[var(--trackora-nav-bg)] p-2">
                {LANGUAGES.map(({ code, nativeName, flag }) => (
                  <li key={code}>
                    <button type="button" aria-pressed={language === code} className="trackora-language-option"
                      onClick={() => { setLanguage(code); setLanguagesOpen(false); }}>
                      <span aria-hidden="true">{flag}</span>
                      <span className="flex-1" lang={code}>{nativeName}</span>
                      {language === code && <Check size={19} aria-hidden="true" />}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <div className="trackora-setting-row">Appearance · Follows device settings</div>
          <button type="button" className="trackora-setting-row"
            onClick={() => { close(); onOpenDriveModal(); }}>{isNativeAndroid() ? 'Save backup to Google Drive' : t('googleDriveSync')}</button>
          {isNativeAndroid() && <p className="text-sm">Choose Google Drive in Android’s file picker if it is available on your device.</p>}
          <button type="button" className="trackora-setting-row"
            onClick={async () => {
              setBackupStatus('');
              try {
                if (await onExportData()) setBackupStatus('Backup exported.');
              } catch {
                setBackupStatus('Could not export the backup. Try another save location.');
              }
            }}>Export backup</button>
          {backupStatus && <p role="status">{backupStatus}</p>}
        </div>
      </dialog>
    </header>
  );
}
