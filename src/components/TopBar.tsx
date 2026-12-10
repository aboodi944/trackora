import { useRef } from 'react';
import { Plus, Shield, Settings, X } from 'lucide-react';
import { useLanguage } from '../i18n/LanguageContext';
import { LANGUAGES, type LanguageCode } from '../i18n/translations';

interface TopBarProps {
  title: string;
  onOpenAddModal: () => void;
  onOpenDriveModal: () => void;
  onExportData: () => void;
}

export function TopBar({ title, onOpenAddModal, onOpenDriveModal, onExportData }: TopBarProps) {
  const { t, language, setLanguage, isRtl } = useLanguage();
  const settings = useRef<HTMLDialogElement>(null);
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
      <dialog ref={settings} className="trackora-settings" dir={isRtl ? 'rtl' : 'ltr'} aria-labelledby="settings-heading">
        <div className="trackora-header flex items-center justify-between px-4 py-2">
          <h2 id="settings-heading" className="text-lg font-bold">Settings</h2>
          <button type="button" className="trackora-header-button" aria-label="Close settings" onClick={close}>
            <X size={22} aria-hidden="true" />
          </button>
        </div>
        <div className="mx-auto grid max-w-xl gap-6 p-4">
          <label className="grid gap-2 font-medium">
            {t('switchLanguage')}
            <select className="trackora-setting-row" value={language}
              onChange={(event) => setLanguage(event.target.value as LanguageCode)}>
              {LANGUAGES.map(({ code, nativeName }) => <option key={code} value={code}>{nativeName}</option>)}
            </select>
          </label>
          <div className="trackora-setting-row">Appearance · Follows device settings</div>
          <button type="button" className="trackora-setting-row"
            onClick={() => { close(); onOpenDriveModal(); }}>{t('googleDriveSync')}</button>
          <button type="button" className="trackora-setting-row"
            onClick={onExportData}>Export backup</button>
        </div>
      </dialog>
    </header>
  );
}
