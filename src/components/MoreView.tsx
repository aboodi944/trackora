import React, { useState, useMemo } from 'react';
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
  UserCheck,
  Coins,
  Search,
  X,
  AlertCircle,
} from 'lucide-react';
import { User } from 'firebase/auth';
import { PricingTier, SoftwareLicense, SyncStatusInfo } from '../types/asset';
import { LicensesView } from './LicensesView';
import { useLanguage } from '../i18n/LanguageContext';
import { LANGUAGES } from '../i18n/translations';
import { isNativeAndroid, triggerNativeHaptic } from '../utils/nativeAndroid';
import { ISO_CURRENCIES, CurrencyInfo } from '../utils/currency';

interface MoreViewProps {
  authUser: User | null;
  syncStatus: SyncStatusInfo;
  licenses: SoftwareLicense[];
  activeTier: PricingTier;
  dynamicColorsEnabled: boolean;
  isDynamicColorSupported: boolean;
  currencyCode?: string;
  onUpdateCurrency?: (currency: string) => void;
  onToggleDynamicColors: (enabled: boolean) => void;
  onOpenAccountSheet: () => void;
  onAddLicense: (lic: SoftwareLicense) => void;
  onOpenMonetization: () => void;
  onOpenDriveModal: () => void;
  onExportData: () => Promise<boolean>;
  onResetData: () => void;
}

export const MoreView: React.FC<MoreViewProps> = ({
  authUser,
  syncStatus,
  licenses,
  activeTier,
  dynamicColorsEnabled,
  isDynamicColorSupported,
  currencyCode = 'USD',
  onUpdateCurrency,
  onToggleDynamicColors,
  onOpenAccountSheet,
  onAddLicense,
  onOpenMonetization,
  onOpenDriveModal,
  onExportData,
  onResetData,
}) => {
  const { t, language, setLanguage, isRtl } = useLanguage();
  const [subView, setSubView] = useState<'menu' | 'licenses'>('menu');
  const [languagesOpen, setLanguagesOpen] = useState(false);
  const [currencyPickerOpen, setCurrencyPickerOpen] = useState(false);
  const [currencySearch, setCurrencySearch] = useState('');
  const [pendingCurrencyToConfirm, setPendingCurrencyToConfirm] = useState<CurrencyInfo | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [confirmingReset, setConfirmingReset] = useState(false);

  const currentCurrencyInfo = useMemo(() => {
    return ISO_CURRENCIES.find((c) => c.code === currencyCode) || {
      code: currencyCode,
      symbol: currencyCode,
      nameEn: currencyCode,
      nameAr: currencyCode,
      decimals: 2,
    };
  }, [currencyCode]);

  const filteredCurrencies = useMemo(() => {
    const q = currencySearch.trim().toLowerCase();
    if (!q) return ISO_CURRENCIES;
    return ISO_CURRENCIES.filter(
      (c) =>
        c.code.toLowerCase().includes(q) ||
        c.nameEn.toLowerCase().includes(q) ||
        c.nameAr.includes(q) ||
        c.symbol.includes(q)
    );
  }, [currencySearch]);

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

          <LicensesView
            licenses={licenses}
            currencyCode={currencyCode}
            onAddLicense={onAddLicense}
          />
        </div>
      </div>
    );
  }

  return (
    <div className="flex-1 overflow-y-auto px-4 py-4 pb-6" dir={isRtl ? 'rtl' : 'ltr'}>
      <div className="mx-auto max-w-3xl space-y-5">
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
                onOpenAccountSheet();
              }}
              className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
            >
              <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                <UserCheck className="w-5 h-5" aria-hidden="true" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                  {t('accountAndSync')}
                </div>
                <div className="text-xs text-[var(--m3-on-surface-variant)] truncate">
                  {authUser
                    ? authUser.email || authUser.displayName || t('syncStatusSynced')
                    : syncStatus.pendingCount > 0
                    ? `${t('syncStatusSignedOut')} (${syncStatus.pendingCount})`
                    : t('syncStatusSignedOut')}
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
                    className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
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
                    className="min-h-[48px] px-4 rounded-full bg-rose-600 text-white text-xs font-semibold"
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

            {/* Workspace Currency Selection */}
            <div>
              <button
                type="button"
                aria-expanded={currencyPickerOpen}
                aria-controls="more-currency-list"
                onClick={() => {
                  void triggerNativeHaptic('tap');
                  setCurrencyPickerOpen((prev) => !prev);
                }}
                className="w-full min-h-[60px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
              >
                <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                  <Coins className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                    {t('workspaceCurrency')}
                  </div>
                  <div className="text-xs text-[var(--m3-on-surface-variant)] flex items-center gap-1.5">
                    <span className="font-mono font-bold text-[var(--m3-primary)]">{currencyCode}</span>
                    <span>·</span>
                    <span>{isRtl ? currentCurrencyInfo.nameAr : currentCurrencyInfo.nameEn} ({currentCurrencyInfo.symbol})</span>
                  </div>
                </div>
                <ChevronDown
                  className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] transition-transform ${
                    currencyPickerOpen ? 'rotate-180' : ''
                  }`}
                  aria-hidden="true"
                />
              </button>

              {currencyPickerOpen && (
                <div
                  id="more-currency-list"
                  className="px-3 pb-3 pt-1 space-y-2 bg-[var(--m3-surface-container)]/60"
                >
                  {/* Search Currency Input */}
                  <div className="relative">
                    <Search
                      className={`absolute top-1/2 -translate-y-1/2 ${isRtl ? 'right-3' : 'left-3'} w-4 h-4 text-[var(--m3-on-surface-variant)]`}
                      aria-hidden="true"
                    />
                    <input
                      type="text"
                      value={currencySearch}
                      onChange={(e) => setCurrencySearch(e.target.value)}
                      placeholder={t('searchCurrency')}
                      className={`w-full min-h-[40px] text-xs ${
                        isRtl ? 'pr-9 pl-8' : 'pl-9 pr-8'
                      } rounded-xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] placeholder:text-[var(--m3-on-surface-variant)] border border-transparent focus:outline-none focus:ring-1 focus:ring-[var(--m3-primary)]`}
                    />
                    {currencySearch && (
                      <button
                        type="button"
                        onClick={() => setCurrencySearch('')}
                        className={`absolute top-1/2 -translate-y-1/2 ${isRtl ? 'left-2.5' : 'right-2.5'} w-6 h-6 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)]`}
                        aria-label={t('clearSearch')}
                      >
                        <X className="w-3.5 h-3.5" aria-hidden="true" />
                      </button>
                    )}
                  </div>

                  {/* Currencies Scrollable List */}
                  <ul className="max-h-60 overflow-y-auto space-y-1 pr-1">
                    {filteredCurrencies.map((c) => {
                      const active = c.code === currencyCode;
                      return (
                        <li key={c.code}>
                          <button
                            type="button"
                            aria-pressed={active}
                            onClick={() => {
                              void triggerNativeHaptic('tap');
                              if (active) {
                                setCurrencyPickerOpen(false);
                                return;
                              }
                              setPendingCurrencyToConfirm(c);
                            }}
                            className={`w-full min-h-[44px] px-3 rounded-xl flex items-center justify-between gap-2 text-start text-xs transition-colors ${
                              active
                                ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                                : 'text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-container-high)]'
                            }`}
                          >
                            <div className="flex items-center gap-2 min-w-0">
                              <span className="font-mono font-bold w-10 shrink-0">{c.code}</span>
                              <span className="text-[var(--m3-on-surface-variant)] shrink-0 w-8 text-center">{c.symbol}</span>
                              <span className="truncate">{isRtl ? c.nameAr : c.nameEn}</span>
                            </div>
                            {active && <Check className="w-4 h-4 shrink-0" aria-hidden="true" />}
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                </div>
              )}
            </div>

            {/* Opt-In Android 12+ System Wallpaper Colors */}
            <button
              type="button"
              role="switch"
              aria-checked={dynamicColorsEnabled}
              disabled={!isDynamicColorSupported}
              onClick={() => {
                void triggerNativeHaptic('tap');
                onToggleDynamicColors(!dynamicColorsEnabled);
              }}
              className="w-full min-h-[60px] px-4 py-3 flex items-center justify-between gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors disabled:opacity-75"
            >
              <div className="flex items-center gap-3 min-w-0 flex-1">
                <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                  <Palette className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                    {t('dynamicWallpaperColors')}
                  </div>
                  <div className="text-xs text-[var(--m3-on-surface-variant)] leading-snug">
                    {isDynamicColorSupported
                      ? t('dynamicWallpaperColorsDesc')
                      : t('dynamicWallpaperUnsupported')}
                  </div>
                </div>
              </div>

              <span
                aria-hidden="true"
                className={`w-12 h-7 rounded-full p-1 transition-colors flex items-center shrink-0 ${
                  dynamicColorsEnabled && isDynamicColorSupported
                    ? 'bg-[var(--m3-primary)] justify-end'
                    : 'bg-[var(--m3-surface-container-highest)] justify-start border border-[var(--m3-outline)]'
                }`}
              >
                <span className="w-5 h-5 rounded-full bg-white shadow-sm block" />
              </span>
            </button>

          </div>
        </section>

        <p className="text-center text-xs text-[var(--m3-on-surface-subtle)] pb-2">
          {t('appName')} · {isRtl ? 'الإصدار' : 'Version'} 1.6.0
        </p>

        {/* Currency Change Confirmation Modal */}
        {pendingCurrencyToConfirm && (
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="confirm-currency-change-title"
            className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs"
          >
            <div
              dir={isRtl ? 'rtl' : 'ltr'}
              className="w-full max-w-md rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] p-6 space-y-4 shadow-xl border border-[var(--m3-outline-variant)]"
            >
              <div className="flex items-start gap-3">
                <div className="w-10 h-10 rounded-2xl bg-amber-500/10 text-amber-600 dark:text-amber-400 flex items-center justify-center shrink-0">
                  <AlertCircle className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0">
                  <h3 id="confirm-currency-change-title" className="text-base font-bold">
                    {t('changeCurrencyTitle')}
                  </h3>
                  <p className="text-xs text-[var(--m3-on-surface-variant)] mt-1.5 leading-relaxed">
                    {t('changeCurrencyNotice')
                      .replace('{from}', currencyCode)
                      .replace(/\{to\}/g, pendingCurrencyToConfirm.code)}
                  </p>
                </div>
              </div>

              <div className="flex items-center justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setPendingCurrencyToConfirm(null)}
                  className="min-h-[44px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                >
                  {t('cancel')}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const chosen = pendingCurrencyToConfirm.code;
                    setPendingCurrencyToConfirm(null);
                    setCurrencyPickerOpen(false);
                    if (onUpdateCurrency) {
                      onUpdateCurrency(chosen);
                    }
                    setStatusMessage(`${t('currencyChangedSuccess')} ${chosen}`);
                  }}
                  className="min-h-[44px] px-5 rounded-full trackora-btn-primary text-xs font-semibold"
                >
                  {t('confirmCurrencyChange')}
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
