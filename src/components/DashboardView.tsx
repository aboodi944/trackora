import { activeLoan, useLocalDay } from './SignatureModal';
import React, { useState, useMemo } from 'react';
import {
  ScanBarcode,
  Plus,
  AlertCircle,
  ChevronRight,
  ChevronDown,
  Laptop,
  Server,
  Router,
  Monitor,
  Smartphone,
  HardDrive,
  BarChart3,
  UserCheck,
} from 'lucide-react';
import { ITAsset, SoftwareLicense, AssetCategory, CustodyRecord } from '../types/asset';
import {
  calculateDepreciation,
  formatCurrency,
  getDaysUntilWarranty,
  getStatusDetails,
} from '../utils/assetCalculations';
import { DashboardWidget } from './DashboardWidget';
import { useLanguage } from '../i18n/LanguageContext';
import { triggerNativeHaptic } from '../utils/nativeAndroid';

interface DashboardViewProps {
  assets: ITAsset[];
  licenses: SoftwareLicense[];
  currencyCode?: string;
  onOpenScanner: () => void;
  onOpenAddModal: () => void;
  onSelectAsset: (asset: ITAsset) => void;
  onViewAllAssets: () => void;
}

export const DashboardView: React.FC<DashboardViewProps> = React.memo(({
  assets,
  licenses,
  currencyCode = 'USD',
  onOpenScanner,
  onOpenAddModal,
  onSelectAsset,
  onViewAllAssets,
}) => {
  const { t, isRtl } = useLanguage();
  const todayStr = useLocalDay();
  const [metricsExpanded, setMetricsExpanded] = useState(false);

  const {
    totalOriginalCost,
    totalBookValue,
    totalDepreciated,
    inUseCount,
    availableCount,
    maintenanceCount,
    utilizationRate,
    expiringWarranties,
    recentAssets,
    loanReminders,
  } = useMemo(() => {
    let originalCost = 0;
    let bookValue = 0;
    let inUse = 0;
    let available = 0;
    let maintenance = 0;

    for (let i = 0; i < assets.length; i++) {
      const a = assets[i];
      originalCost += a.purchaseCost || 0;
      bookValue += calculateDepreciation(a).currentBookValue;
      if (a.status === 'in_use') inUse++;
      else if (a.status === 'available') available++;
      else if (a.status === 'maintenance') maintenance++;
    }

    const depreciated = Math.max(0, originalCost - bookValue);
    const rate = assets.length > 0 ? Math.round((inUse / assets.length) * 100) : 0;

    const expiring = assets.filter((a) => {
      if (!a.warrantyExpires || !a.warrantyExpires.trim()) return false;
      const { days, isNear, isExpired } = getDaysUntilWarranty(a.warrantyExpires);
      return isNear || (isExpired && days > -365);
    });

    return {
      totalOriginalCost: originalCost,
      totalBookValue: bookValue,
      totalDepreciated: depreciated,
      inUseCount: inUse,
      availableCount: available,
      maintenanceCount: maintenance,
      utilizationRate: rate,
      expiringWarranties: expiring,
      recentAssets: assets.slice(0, 4),
      loanReminders: (() => {
        const list: Array<{ asset: ITAsset; custody: CustodyRecord; days: number }> = [];
        const dayMs = 86400000;

        const startMs = Date.parse(todayStr + 'T00:00:00Z');

        for (let i = 0; i < assets.length; i++) {
          const a = assets[i];
          if (a.deleted) continue;
          for (const c of a.custodyHistory) {
            if (!c.loanDetails?.isLoan || activeLoan(a)?.id !== c.id) continue;
            const due = c.loanDetails.returnByDate;
            if (!due) continue;
            const dueMs = Date.parse(due + 'T00:00:00Z');
            const days = Number.isFinite(dueMs) ? Math.round((dueMs - startMs) / dayMs) : 0;
            if (days <= 7) {
              list.push({ asset: a, custody: c, days });
            }
          }
        }
        return list.sort((a, b) => a.days - b.days);
      })(),
    };
  }, [assets, todayStr]);

  const renderCategoryIcon = (category: AssetCategory) => {
    switch (category) {
      case 'laptop':
        return <Laptop className="w-5 h-5" aria-hidden="true" />;
      case 'server':
        return <Server className="w-5 h-5" aria-hidden="true" />;
      case 'network':
        return <Router className="w-5 h-5" aria-hidden="true" />;
      case 'monitor':
        return <Monitor className="w-5 h-5" aria-hidden="true" />;
      case 'mobile':
        return <Smartphone className="w-5 h-5" aria-hidden="true" />;
      default:
        return <HardDrive className="w-5 h-5" aria-hidden="true" />;
    }
  };

  return (
    <div
      className="flex-1 overflow-y-auto px-4 py-4 pb-6 space-y-5"
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      <div className="mx-auto max-w-5xl space-y-5">
        {/* Hero Portfolio Card — Google Home / Wallet calm tonal surface */}
        <section
          aria-labelledby="home-fleet-summary-heading"
          className="trackora-card rounded-[28px] p-5 space-y-4"
        >
          <div className="flex items-start justify-between gap-4">
            <div className="min-w-0">
              <span
                id="home-fleet-summary-heading"
                className="text-xs font-medium text-[var(--m3-on-surface-variant)] block"
              >
                {t('activeAssets')}
              </span>
              <div className="text-4xl font-bold tracking-tight text-[var(--m3-on-surface)] tabular-nums mt-1">
                {assets.length}
              </div>
            </div>

            <div className="text-end shrink-0">
              <span className="text-xs font-medium text-[var(--m3-on-surface-variant)] block">
                {t('fleetValueLabel')}
              </span>
              <div className="text-xl font-semibold text-[var(--m3-primary)] tabular-nums mt-1">
                {formatCurrency(totalBookValue, currencyCode)}
              </div>
            </div>
          </div>

          {/* Compact 3-up Status Summary */}
          <div className="grid grid-cols-3 gap-2 pt-3 border-t border-[var(--m3-outline-variant)]">
            <div
              className="rounded-2xl bg-[var(--m3-surface-container)] px-2.5 py-2.5 min-w-0"
              aria-label={`${t('statusInUse')}: ${inUseCount}`}
            >
              <div className="flex items-start gap-1.5 text-xs font-medium text-[var(--m3-on-surface-variant)]">
                <span className="w-2 h-2 rounded-full bg-emerald-600 dark:bg-emerald-400 shrink-0 mt-1" aria-hidden="true" />
                <span className="leading-tight break-words min-w-0">{t('statusInUseShort')}</span>
              </div>
              <div className="text-lg font-semibold text-[var(--m3-on-surface)] tabular-nums mt-0.5">
                {inUseCount}
              </div>
            </div>

            <div
              className="rounded-2xl bg-[var(--m3-surface-container)] px-2.5 py-2.5 min-w-0"
              aria-label={`${t('statusAvailable')}: ${availableCount}`}
            >
              <div className="flex items-start gap-1.5 text-xs font-medium text-[var(--m3-on-surface-variant)]">
                <span className="w-2 h-2 rounded-full bg-blue-600 dark:bg-blue-400 shrink-0 mt-1" aria-hidden="true" />
                <span className="leading-tight break-words min-w-0">{t('statusAvailableShort')}</span>
              </div>
              <div className="text-lg font-semibold text-[var(--m3-on-surface)] tabular-nums mt-0.5">
                {availableCount}
              </div>
            </div>

            <div
              className="rounded-2xl bg-[var(--m3-surface-container)] px-2.5 py-2.5 min-w-0"
              aria-label={`${t('statusMaintenance')}: ${maintenanceCount}`}
            >
              <div className="flex items-start gap-1.5 text-xs font-medium text-[var(--m3-on-surface-variant)]">
                <span className="w-2 h-2 rounded-full bg-amber-600 dark:bg-amber-400 shrink-0 mt-1" aria-hidden="true" />
                <span className="leading-tight break-words min-w-0">{t('statusMaintenanceShort')}</span>
              </div>
              <div className="text-lg font-semibold text-[var(--m3-on-surface)] tabular-nums mt-0.5">
                {maintenanceCount}
              </div>
            </div>
          </div>
        </section>

        {/* Contextual Actions Row (Scan + Add) */}
        <div className="grid grid-cols-2 gap-3">
          <button
            type="button"
            onClick={() => {
              void triggerNativeHaptic('tap');
              onOpenScanner();
            }}
            className="trackora-btn-primary rounded-full px-4 py-3 text-sm font-semibold flex items-center justify-center gap-2"
          >
            <ScanBarcode className="w-5 h-5 shrink-0" aria-hidden="true" />
            <span className="truncate">{t('scanBarcode')}</span>
          </button>

          <button
            type="button"
            onClick={() => {
              void triggerNativeHaptic('tap');
              onOpenAddModal();
            }}
            className="trackora-btn-tonal rounded-full px-4 py-3 text-sm font-semibold flex items-center justify-center gap-2"
          >
            <Plus className="w-5 h-5 shrink-0" aria-hidden="true" />
            <span className="truncate">{t('addAsset')}</span>
          </button>
        </div>

        {/* Warranty Attention Notice (Only shown when real assets need attention) */}
        {expiringWarranties.length > 0 && (
          <section
            aria-label={t('warrantyAlertTitle')}
            className="rounded-3xl trackora-tone-amber border border-[var(--m3-outline-variant)] p-4 space-y-2.5"
          >
            <div className="flex items-center gap-2 text-xs font-semibold">
              <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>
                {t('warrantyAlertTitle')} ({expiringWarranties.length})
              </span>
            </div>

            <div className="space-y-1.5">
              {expiringWarranties.slice(0, 3).map((asset) => {
                const { days, isExpired } = getDaysUntilWarranty(asset.warrantyExpires);
                return (
                  <button
                    key={asset.id}
                    type="button"
                    onClick={() => onSelectAsset(asset)}
                    className="w-full min-h-[48px] px-3 py-2 rounded-2xl bg-[var(--m3-surface-container-low)] text-[var(--m3-on-surface)] flex items-center justify-between gap-2 text-start hover:bg-[var(--m3-surface-container-high)] transition-colors"
                  >
                    <span className="text-xs font-medium truncate">
                      {asset.tag} · {asset.manufacturer} {asset.model}
                    </span>
                    <span className="text-xs font-semibold shrink-0 tabular-nums">
                      {isExpired ? t('expired') : `${days} ${t('daysLeft')}`}
                    </span>
                  </button>
                );
              })}
            </div>
          </section>
        )}

        {/* Equipment Loan Reminders */}
        {loanReminders.length > 0 && (
          <section
            aria-label={t('equipmentLoan')}
            className="rounded-3xl trackora-tone-cobalt border border-[var(--m3-outline-variant)] p-4 space-y-2.5"
          >
            <div className="flex items-center gap-2 text-xs font-semibold">
              <UserCheck className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>
                {t('equipmentLoan')} ({loanReminders.length})
              </span>
            </div>

            <div className="space-y-1.5">
              {loanReminders.slice(0, 3).map(({ asset, custody, days }) => (
                <button
                  key={asset.id + ':' + custody.id}
                  type="button"
                  onClick={() => onSelectAsset(asset)}
                  className="w-full min-h-[48px] px-3 py-2 rounded-2xl bg-[var(--m3-surface-container-low)] text-[var(--m3-on-surface)] flex items-center justify-between gap-2 text-start hover:bg-[var(--m3-surface-container-high)] transition-colors"
                >
                  <span className="text-xs font-medium truncate">
                    {asset.tag} · {custody.assignedTo}
                  </span>
                  <span className="text-xs font-semibold shrink-0 tabular-nums">
                    {days < 0 ? <span className="text-[var(--m3-error)]">{isRtl ? 'متأخر منذ ' + Math.abs(days) + ' يوم' : Math.abs(days) + 'd overdue'}</span> : days === 0 ? (isRtl ? 'موعد الإرجاع اليوم' : 'Due today') : isRtl ? 'متبقٍ ' + days + ' يوم' : days + 'd left'}
                  </span>
                </button>
              ))}
            </div>
          </section>
        )}

        {/* Recent Assets — Google Drive List Style */}
        <section aria-labelledby="recent-assets-heading" className="space-y-2.5">
          <div className="flex items-center justify-between px-1">
            <h2
              id="recent-assets-heading"
              className="text-sm font-semibold text-[var(--m3-on-surface)]"
            >
              {t('recentAssets')}
            </h2>
            {assets.length > 0 && (
              <button
                type="button"
                onClick={onViewAllAssets}
                className="min-h-[48px] px-2 text-xs font-semibold text-[var(--m3-primary)] hover:underline flex items-center gap-1"
              >
                <span>{t('viewAll')}</span>
                <ChevronRight className={`w-4 h-4 ${isRtl ? 'rotate-180' : ''}`} aria-hidden="true" />
              </button>
            )}
          </div>

          {recentAssets.length === 0 ? (
            <div className="trackora-card rounded-3xl p-6 text-center space-y-3">
              <div className="w-12 h-12 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center mx-auto">
                <Laptop className="w-6 h-6" aria-hidden="true" />
              </div>
              <div className="space-y-1 max-w-xs mx-auto">
                <h3 className="text-base font-semibold text-[var(--m3-on-surface)]">
                  {t('noAssetsTitle')}
                </h3>
                <p className="text-xs text-[var(--m3-on-surface-variant)] leading-relaxed">
                  {t('noAssetsSubtitle')}
                </p>
              </div>
            </div>
          ) : (
            <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
              {recentAssets.map((asset) => {
                const dep = calculateDepreciation(asset);
                const statusInfo = getStatusDetails(asset.status);
                return (
                  <button
                    key={asset.id}
                    type="button"
                    onClick={() => onSelectAsset(asset)}
                    className="w-full min-h-[68px] px-4 py-3 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
                  >
                    <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                      {renderCategoryIcon(asset.category)}
                    </div>

                    <div className="min-w-0 flex-1">
                      <div className="text-sm font-semibold text-[var(--m3-on-surface)] truncate">
                        {asset.manufacturer} {asset.model}
                      </div>
                      <div className="text-xs text-[var(--m3-on-surface-variant)] flex items-center gap-1.5 mt-0.5 truncate">
                        <span className="font-mono font-medium text-[var(--m3-primary)]">{asset.tag}</span>
                        <span>·</span>
                        <span className="truncate">{asset.assignedUser || asset.location || t('unassigned')}</span>
                        <span>·</span>
                        <span className={`font-medium ${statusInfo.text}`}>{statusInfo.label}</span>
                      </div>
                    </div>

                    <div className="flex items-center gap-1.5 shrink-0">
                      <span className="text-sm font-semibold text-[var(--m3-on-surface)] tabular-nums">
                        {formatCurrency(dep.currentBookValue, currencyCode)}
                      </span>
                      <ChevronRight
                        className={`w-4 h-4 text-[var(--m3-on-surface-subtle)] ${isRtl ? 'rotate-180' : ''}`}
                        aria-hidden="true"
                      />
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </section>

        {/* Collapsible Advanced Metrics (Collapsed by default for a calm Home screen) */}
        <section className="trackora-card rounded-3xl overflow-hidden">
          <button
            type="button"
            aria-expanded={metricsExpanded}
            aria-controls="home-advanced-metrics"
            onClick={() => {
              void triggerNativeHaptic('tap');
              setMetricsExpanded((prev) => !prev);
            }}
            className="w-full min-h-[56px] px-4 py-3 flex items-center justify-between gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
          >
            <div className="flex items-center gap-3 min-w-0">
              <div className="w-9 h-9 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                <BarChart3 className="w-4 h-4" aria-hidden="true" />
              </div>
              <div className="min-w-0">
                <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                  {metricsExpanded ? t('lessMetrics') : t('moreMetrics')}
                </div>
                <div className="text-xs text-[var(--m3-on-surface-variant)] truncate tabular-nums">
                  {t('utilizationRate')} {utilizationRate}% · {licenses.length} {t('tabLicenses')}
                </div>
              </div>
            </div>

            <ChevronDown
              className={`w-5 h-5 text-[var(--m3-on-surface-variant)] shrink-0 transition-transform ${
                metricsExpanded ? 'rotate-180' : ''
              }`}
              aria-hidden="true"
            />
          </button>

          {metricsExpanded && (
            <div
              id="home-advanced-metrics"
              className="p-4 pt-3 border-t border-[var(--m3-outline-variant)] space-y-4"
            >
              <div className="grid grid-cols-2 gap-2.5 text-xs">
                <div className="rounded-2xl bg-[var(--m3-surface-container)] p-3">
                  <span className="text-[var(--m3-on-surface-variant)] block">
                    {t('purchaseCost')}
                  </span>
                  <span className="text-sm font-semibold text-[var(--m3-on-surface)] tabular-nums mt-0.5 block">
                    {formatCurrency(totalOriginalCost, currencyCode)}
                  </span>
                </div>
                <div className="rounded-2xl bg-[var(--m3-surface-container)] p-3">
                  <span className="text-[var(--m3-on-surface-variant)] block">
                    {t('depreciation')}
                  </span>
                  <span className="text-sm font-semibold text-[var(--m3-tone-danger-text)] tabular-nums mt-0.5 block">
                    -{formatCurrency(totalDepreciated, currencyCode)}
                  </span>
                </div>
              </div>

              <DashboardWidget assets={assets} />
            </div>
          )}
        </section>
      </div>
    </div>
  );
});
