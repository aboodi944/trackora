import React, { useState } from 'react';
import {
  KeyRound,
  Sparkles,
  Cloud,
  Download,
  Languages,
  ChevronRight,
  ChevronDown,
  Check,
  ArrowLeft,
  Palette,
  Trash2,
} from 'lucide-react';
import { PricingTier, SoftwareLicense } from '../types/asset';
import { LicensesView } from './LicensesView';
import { useLanguage } from '../i18n/LanguageContext';
import { LANGUAGES } from '../i18n/translations';
import { isNativeAndroid, triggerNativeHaptic } from '../utils/nativeAndroid';

interface MoreViewProps {
  licenses: SoftwareLicense[];
  activeTier: PricingTier;
  onAddLicense: (lic: SoftwareLicense) => void;
  onOpenMonetization: () => void;
  onOpenDriveModal: () => void;
  onExportData: () => Promise<boolean>;
  onResetData: () => void;
}

export const MoreView: React.FC<MoreViewProps> = ({
  licenses,
  activeTier,
  onAddLicense,
  onOpenMonetization,
  onOpenDriveModal,
  onExportData,
  onResetData,
}) => {
  const { t, language, setLanguage, isRtl } = useLanguage();
  const [subView, setSubView] = useState<'menu' | 'licenses'>('menu');
  const [languagesOpen, setLanguagesOpen] = useState(false);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [confirmingReset, setConfirmingReset] = useState(false);

  if (subView === 'licenses') {
    return (
      <div className="flex-1 overflow-y-auto px-4 py-4 pb-6" dir={isRtl ? 'rtl' : 'ltr'}>
        <div className="mx-auto max-w-4xl space-y-4">
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                setSubView('menu');
              }}
              className="min-h-[48px] px-3 -ms-2 rounded-full inline-flex items-center gap-2 text-sm font-semibold text-[var(--m3-primary)] hover:bg-[var(--m3-surface-container)] transition-colors"
            >
              <ArrowLeft className={`w-5 h-5 ${isRtl ? 'rotate-180' : ''}`} aria-hidden="true" />
              <span>{t('back')}</span>
            </button>
          </div>

          <LicensesView licenses={licenses} onAddLicense={onAddLicense} />
        </div>
      </div>
    );
  }

  return (
    <div className="flex-1 overflow-y-auto px-4 py-4 pb-6" dir={isRtl ? 'rtl' : 'ltr'}>
      <div className="mx-auto max-w-2xl space-y-5">
        {statusMessage && (
          <div
            role="status"
            aria-live="polite"
            className="trackora-tone-cobalt rounded-2xl px-4 py-3 text-xs font-medium"
          >
            {statusMessage}
          </div>
        )}

        {/* Operations Group */}
        <section className="space-y-2">
          <h2 className="text-xs font-semibold text-[var(--m3-primary)] px-2 uppercase tracking-wider">
            {t('operationsSection')}
          </h2>
          <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                setSubView('licenses');
              }}
              className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
            >
              <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                <KeyRound className="w-5 h-5" aria-hidden="true" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                  {t('tabLicenses')}
                </div>
                <div className="text-xs text-[var(--m3-on-surface-variant)] tabular-nums">
                  {licenses.length} {t('tabLicenses').toLowerCase()}
                </div>
              </div>
              <ChevronRight
                className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] ${isRtl ? 'rotate-180' : ''}`}
                aria-hidden="true"
              />
            </button>

            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                onOpenMonetization();
              }}
              className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
            >
              <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-tone-amber-text)] flex items-center justify-center shrink-0">
                <Sparkles className="w-5 h-5" aria-hidden="true" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                  {t('tabPlans')}
                </div>
                <div className="text-xs text-[var(--m3-on-surface-variant)] uppercase font-medium">
                  {t('planPrefix')}: {activeTier}
                </div>
              </div>
              <ChevronRight
                className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] ${isRtl ? 'rotate-180' : ''}`}
                aria-hidden="true"
              />
            </button>
          </div>
        </section>

        {/* Backup & Data Group */}
        <section className="space-y-2">
          <h2 className="text-xs font-semibold text-[var(--m3-primary)] px-2 uppercase tracking-wider">
            {t('dataAndBackupSection')}
          </h2>
          <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                setStatusMessage(null);
                onOpenDriveModal();
              }}
              className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
            >
              <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                <Cloud className="w-5 h-5" aria-hidden="true" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                  {isNativeAndroid() ? t('saveBackupToDrive') : t('googleDriveSync')}
                </div>
              </div>
              <ChevronRight
                className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] ${isRtl ? 'rotate-180' : ''}`}
                aria-hidden="true"
              />
            </button>

            {!isNativeAndroid() && (
              <button
                type="button"
                onClick={async () => {
                  void triggerNativeHaptic('tap');
                  setStatusMessage(null);
                  try {
                    if (await onExportData()) {
                      setStatusMessage(t('backupExported'));
                    }
                  } catch {
                    setStatusMessage(t('backupExportFailed'));
                  }
                }}
                className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
              >
                <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-on-surface-variant)] flex items-center justify-center shrink-0">
                  <Download className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                    {t('exportBackup')}
                  </div>
                </div>
                <ChevronRight
                  className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] ${isRtl ? 'rotate-180' : ''}`}
                  aria-hidden="true"
                />
              </button>
            )}

            {!confirmingReset ? (
              <button
                type="button"
                onClick={() => setConfirmingReset(true)}
                className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
              >
                <div className="w-10 h-10 rounded-2xl trackora-tone-danger flex items-center justify-center shrink-0">
                  <Trash2 className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-tone-danger-text)]">
                    {t('clearLocalData')}
                  </div>
                </div>
              </button>
            ) : (
              <div className="p-4 space-y-3 bg-[var(--m3-tone-danger-bg)]/40">
                <p className="text-xs font-medium text-[var(--m3-tone-danger-text)]">
                  {t('resetFleetConfirm')}
                </p>
                <div className="flex items-center justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setConfirmingReset(false)}
                    className="min-h-[44px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                  >
                    {t('cancel')}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      onResetData();
                      setConfirmingReset(false);
                      setStatusMessage(t('resetDataDone'));
                    }}
                    className="min-h-[44px] px-4 rounded-full bg-rose-600 text-white text-xs font-semibold"
                  >
                    {t('confirmDelete')}
                  </button>
                </div>
              </div>
            )}
          </div>
        </section>

        {/* Preferences Group */}
        <section className="space-y-2">
          <h2 className="text-xs font-semibold text-[var(--m3-primary)] px-2 uppercase tracking-wider">
            {t('preferencesSection')}
          </h2>
          <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
            <div>
              <button
                type="button"
                aria-expanded={languagesOpen}
                aria-controls="more-language-list"
                onClick={() => setLanguagesOpen((prev) => !prev)}
                className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
              >
                <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                  <Languages className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                    {t('switchLanguage')}
                  </div>
                  <div className="text-xs text-[var(--m3-on-surface-variant)]">
                    {LANGUAGES.find((option) => option.code === language)?.nativeName}
                  </div>
                </div>
                <ChevronDown
                  className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] transition-transform ${
                    languagesOpen ? 'rotate-180' : ''
                  }`}
                  aria-hidden="true"
                />
              </button>

              {languagesOpen && (
                <ul
                  id="more-language-list"
                  className="px-3 pb-3 pt-1 space-y-1 bg-[var(--m3-surface-container)]/60"
                >
                  {LANGUAGES.map(({ code, nativeName, flag }) => {
                    const active = language === code;
                    return (
                      <li key={code}>
                        <button
                          type="button"
                          aria-pressed={active}
                          onClick={() => {
                            void triggerNativeHaptic('tap');
                            setLanguage(code);
                            setLanguagesOpen(false);
                          }}
                          className={`w-full min-h-[48px] px-3.5 rounded-2xl flex items-center gap-3 text-start text-sm transition-colors ${
                            active
                              ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                              : 'text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-container-high)]'
                          }`}
                        >
                          <span aria-hidden="true">{flag}</span>
                          <span className="flex-1" lang={code}>
                            {nativeName}
                          </span>
                          {active && <Check className="w-4 h-4 shrink-0" aria-hidden="true" />}
                        </button>
                      </li>
                    );
                  })}
                </ul>
              )}
            </div>

            <div className="min-h-[60px] px-4 py-3 flex items-center gap-3">
              <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-on-surface-variant)] flex items-center justify-center shrink-0">
                <Palette className="w-5 h-5" aria-hidden="true" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="text-sm font-medium text-[var(--m3-on-surface)]">
                  {t('appearanceFollowsDevice')}
                </div>
              </div>
            </div>
          </div>
        </section>

        <p className="text-center text-xs text-[var(--m3-on-surface-subtle)] pb-2">
          {t('appName')} · {t('appVersionLabel')}
        </p>
      </div>
    </div>
  );
};
