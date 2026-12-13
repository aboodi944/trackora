import { useBackLayer } from '../utils/nativeAndroid';
import React, { useState } from 'react';
import { KeyRound, Plus, Users, Calendar } from 'lucide-react';
import { SoftwareLicense } from '../types/asset';
import { formatCurrency } from '../utils/assetCalculations';
import { useLanguage } from '../i18n/LanguageContext';

interface LicensesViewProps {
  licenses: SoftwareLicense[];
  currencyCode?: string;
  onAddLicense: (license: SoftwareLicense) => void;
}

const LICENSE_CATEGORIES: SoftwareLicense['category'][] = [
  'Productivity',
  'Security',
  'DevOps',
  'Design',
  'Infrastructure',
];

export const LicensesView: React.FC<LicensesViewProps> = ({
  licenses,
  currencyCode = 'USD',
  onAddLicense,
}) => {
  const { t, isRtl } = useLanguage();
  const [isAdding, setIsAdding] = useState(false);
  useBackLayer(isAdding, 30, () => setIsAdding(false));
  const [name, setName] = useState('');
  const [vendor, setVendor] = useState('');
  const [category, setCategory] = useState<SoftwareLicense['category']>('Productivity');
  const [totalSeats, setTotalSeats] = useState('10');
  const [usedSeats, setUsedSeats] = useState('0');
  const [annualCost, setAnnualCost] = useState('');
  const [renewalDate, setRenewalDate] = useState('');

  const totalAnnualSpend = licenses.reduce((sum, l) => sum + (l.annualCost || 0), 0);
  const totalSeatsOwned = licenses.reduce((sum, l) => sum + (l.totalSeats || 0), 0);
  const totalSeatsUsed = licenses.reduce((sum, l) => sum + (l.usedSeats || 0), 0);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim()) return;
    const parsedTotal = Math.max(0, parseInt(totalSeats, 10) || 10);
    const parsedUsed = Math.min(parsedTotal, Math.max(0, parseInt(usedSeats, 10) || 0));
    const newLic: SoftwareLicense = {
      id: `lic-${Date.now()}`,
      name: name.trim(),
      vendor: vendor.trim() || 'Independent Vendor',
      category,
      totalSeats: parsedTotal,
      usedSeats: parsedUsed,
      annualCost: Math.max(0, parseFloat(annualCost) || 0),
      renewalDate:
        renewalDate ||
        new Date(Date.now() + 365 * 24 * 60 * 60 * 1000).toISOString().split('T')[0],
      licenseKey: '',
      assignedUsers: [],
    };
    onAddLicense(newLic);
    setIsAdding(false);
    setName('');
    setVendor('');
    setCategory('Productivity');
    setTotalSeats('10');
    setUsedSeats('0');
    setAnnualCost('');
    setRenewalDate('');
  };

  return (
    <div className="space-y-4" dir={isRtl ? 'rtl' : 'ltr'}>
      {/* Summary Header Card */}
      <div className="trackora-card rounded-3xl p-4 space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-10 h-10 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
              <KeyRound className="w-5 h-5" aria-hidden="true" />
            </div>
            <div className="min-w-0">
              <h3 className="text-sm font-semibold text-[var(--m3-on-surface)] truncate">
                {t('tabLicenses')}
              </h3>
              <p className="text-xs text-[var(--m3-on-surface-variant)] tabular-nums">
                {totalSeatsUsed} / {totalSeatsOwned} seats
              </p>
            </div>
          </div>

          <div className="flex items-center gap-3 shrink-0 ms-auto">
            <div className="text-end">
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block">
                {t('annualCostLabel')}
              </span>
              <span className="text-base font-bold text-[var(--m3-primary)] tabular-nums">
                {formatCurrency(totalAnnualSpend, currencyCode)}
              </span>
            </div>
            <button
              type="button"
              onClick={() => setIsAdding((prev) => !prev)}
              className="min-h-[48px] trackora-btn-primary rounded-full px-4 py-2 text-xs font-semibold flex items-center gap-1.5 shrink-0"
            >
              <Plus className="w-4 h-4" aria-hidden="true" />
              <span>{t('addContract')}</span>
            </button>
          </div>
        </div>
      </div>

      {/* Add Software Contract Form */}
      {isAdding && (
        <form
          onSubmit={handleSubmit}
          className="trackora-card rounded-3xl p-4 space-y-3"
        >
          <span className="text-sm font-semibold text-[var(--m3-on-surface)] block">
            {t('addContract')}
          </span>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="lic-name" className="text-xs font-medium trackora-field-label block mb-1">
                {t('softwareNameLabel')} *
              </label>
              <input
                id="lic-name"
                type="text"
                dir="auto"
                placeholder="Microsoft 365 E3"
                value={name}
                onChange={(e) => setName(e.target.value)}
                required
                className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm"
              />
            </div>
            <div>
              <label htmlFor="lic-vendor" className="text-xs font-medium trackora-field-label block mb-1">
                {t('vendorLabel')}
              </label>
              <input
                id="lic-vendor"
                type="text"
                dir="auto"
                placeholder="Microsoft"
                value={vendor}
                onChange={(e) => setVendor(e.target.value)}
                className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm"
              />
            </div>
            <div className="sm:col-span-2">
              <span className="text-xs font-medium trackora-field-label block mb-1.5">
                {t('categoryLabel')}
              </span>
              <div className="flex flex-wrap gap-1.5">
                {LICENSE_CATEGORIES.map((cat) => (
                  <button
                    key={cat}
                    type="button"
                    aria-pressed={category === cat}
                    onClick={() => setCategory(cat)}
                    className="min-h-[48px] px-3.5 rounded-full text-xs font-medium trackora-option-btn"
                  >
                    {cat}
                  </button>
                ))}
              </div>
            </div>
            <div>
              <label htmlFor="lic-total" className="text-xs font-medium trackora-field-label block mb-1">
                {t('purchasedSeatsLabel')}
              </label>
              <input
                id="lic-total"
                type="number"
                value={totalSeats}
                onChange={(e) => setTotalSeats(e.target.value)}
                className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm tabular-nums"
              />
            </div>
            <div>
              <label htmlFor="lic-used" className="text-xs font-medium trackora-field-label block mb-1">
                {t('usedSeatsLabel')}
              </label>
              <input
                id="lic-used"
                type="number"
                value={usedSeats}
                onChange={(e) => setUsedSeats(e.target.value)}
                className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm tabular-nums"
              />
            </div>
            <div>
              <label htmlFor="lic-cost" className="text-xs font-medium trackora-field-label block mb-1">
                {t('annualCostLabel')} ({currencyCode})
              </label>
              <input
                id="lic-cost" min="0" step="any" inputMode="decimal"
                type="number"
                value={annualCost}
                onChange={(e) => setAnnualCost(e.target.value)}
                className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm tabular-nums"
              />
            </div>
            <div>
              <label htmlFor="lic-renewal" className="text-xs font-medium trackora-field-label block mb-1">
                {t('renewalDateLabel')}
              </label>
              <input
                id="lic-renewal"
                type="text"
                inputMode="numeric"
                maxLength={10}
                placeholder="YYYY-MM-DD"
                value={renewalDate}
                onChange={(e) => setRenewalDate(e.target.value)}
                className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm font-mono tabular-nums"
              />
            </div>
          </div>
          <div className="flex justify-end gap-2 pt-1">
            <button
              type="button"
              onClick={() => setIsAdding(false)}
              className="min-h-[48px] px-4 py-2 rounded-full trackora-btn-surface text-xs font-semibold"
            >
              {t('cancel')}
            </button>
            <button
              type="submit"
              className="min-h-[48px] px-5 py-2 rounded-full trackora-btn-primary text-xs font-semibold"
            >
              {t('saveContract')}
            </button>
          </div>
        </form>
      )}

      {/* License List */}
      {licenses.length === 0 ? (
        <div className="trackora-card rounded-3xl p-8 text-center space-y-3">
          <div className="w-12 h-12 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center mx-auto">
            <KeyRound className="w-6 h-6" aria-hidden="true" />
          </div>
          <div className="space-y-1 max-w-xs mx-auto">
            <h3 className="text-base font-semibold text-[var(--m3-on-surface)]">
              {t('noLicensesTitle')}
            </h3>
            <p className="text-xs text-[var(--m3-on-surface-variant)] leading-relaxed">
              {t('noLicensesSubtitle')}
            </p>
          </div>
        </div>
      ) : (
        <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
          {licenses.map((lic) => {
            const utilizationPercent =
              lic.totalSeats > 0
                ? Math.min(100, Math.round((lic.usedSeats / lic.totalSeats) * 100))
                : 0;

            return (
              <div key={lic.id} className="p-4 space-y-2.5">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <h4 className="font-semibold text-[var(--m3-on-surface)] text-sm truncate">
                      {lic.name}
                    </h4>
                    <div className="text-xs text-[var(--m3-on-surface-variant)] flex items-center gap-2 mt-0.5 flex-wrap">
                      <span>{lic.vendor}</span>
                      <span>·</span>
                      <span>{lic.category}</span>
                      <span>·</span>
                      <span className="inline-flex items-center gap-1 tabular-nums">
                        <Calendar className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>{lic.renewalDate}</span>
                      </span>
                    </div>
                  </div>

                  <div className="text-end shrink-0">
                    <span className="text-sm font-bold text-[var(--m3-on-surface)] tabular-nums block">
                      {formatCurrency(lic.annualCost, currencyCode)}/yr
                    </span>
                    <span className="inline-flex items-center gap-1 text-xs text-[var(--m3-on-surface-variant)] tabular-nums">
                      <Users className="w-3.5 h-3.5" aria-hidden="true" />
                      <span>
                        {lic.usedSeats}/{lic.totalSeats}
                      </span>
                    </span>
                  </div>
                </div>

                {/* Clean Seat Utilization Bar */}
                <div className="w-full h-1.5 rounded-full bg-[var(--m3-surface-container-high)] overflow-hidden">
                  <div
                    className="h-full rounded-full bg-[var(--m3-primary)] transition-all"
                    style={{ width: `${utilizationPercent}%` }}
                  />
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
};


