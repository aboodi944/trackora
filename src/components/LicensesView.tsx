import React, { useState } from 'react';
import { KeyRound, Plus, Calendar, AlertTriangle } from 'lucide-react';
import { SoftwareLicense } from '../types/asset';
import { formatCurrency } from '../utils/assetCalculations';
import { useLanguage } from '../i18n/LanguageContext';
import { generateStableId } from '../services/syncEngine';

interface LicensesViewProps {
  licenses: SoftwareLicense[];
  onAddLicense: (license: SoftwareLicense) => void;
}

const LICENSE_CATEGORIES: ('Productivity' | 'Security' | 'DevOps' | 'Design' | 'Infrastructure')[] = [
  'Security',
  'Productivity',
  'DevOps',
  'Design',
  'Infrastructure',
];

export const LicensesView: React.FC<LicensesViewProps> = ({
  licenses,
  onAddLicense,
}) => {
  const { t, isRtl } = useLanguage();
  const [showAddForm, setShowAddForm] = useState(false);
  const [name, setName] = useState('');
  const [vendor, setVendor] = useState('');
  const [category, setCategory] = useState<'Productivity' | 'Security' | 'DevOps' | 'Design' | 'Infrastructure'>('Security');
  const [totalSeats, setTotalSeats] = useState('');
  const [usedSeats, setUsedSeats] = useState('');
  const [annualCost, setAnnualCost] = useState('');
  const [renewalDate, setRenewalDate] = useState('');
  const [licenseKey, setLicenseKey] = useState('');

  const totalAnnualSpend = licenses.reduce((sum, l) => sum + l.annualCost, 0);
  const totalAllocatedSeats = licenses.reduce((sum, l) => sum + l.usedSeats, 0);
  const totalPurchasedSeats = licenses.reduce((sum, l) => sum + l.totalSeats, 0);
  const unusedSeats = Math.max(0, totalPurchasedSeats - totalAllocatedSeats);

  const handleCreateLicense = (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim() || !vendor.trim()) return;

    onAddLicense({
      id: generateStableId('lic'),
      name: name.trim(),
      vendor: vendor.trim(),
      category,
      totalSeats: Math.max(0, parseInt(totalSeats, 10) || 0),
      usedSeats: Math.max(0, parseInt(usedSeats, 10) || 0),
      annualCost: Math.max(0, parseFloat(annualCost) || 0),
      renewalDate: renewalDate.trim(),
      licenseKey: licenseKey.trim(),
      assignedUsers: [],
    });

    setName('');
    setVendor('');
    setTotalSeats('');
    setUsedSeats('');
    setAnnualCost('');
    setRenewalDate('');
    setLicenseKey('');
    setShowAddForm(false);
  };

  return (
    <div
      className="flex-1 overflow-y-auto p-3.5 sm:p-4 space-y-4 text-xs font-sans pb-24 md:pb-6"
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      {/* Top Spend Summary */}
      <div className="bg-[#171a22] p-4 sm:p-5 rounded-[28px] border border-white/[0.08] space-y-3 shadow-xl">
        <div className="flex items-center justify-between gap-2">
          <div className="text-start">
            <span className="text-[11px] text-purple-300 font-medium block">
              {t('softwareLicensesTitle')}
            </span>
            <div className="text-2xl font-extrabold text-slate-100 font-mono tracking-tight mt-0.5">
              {formatCurrency(totalAnnualSpend)}/yr
            </div>
          </div>
          <button
            type="button"
            onClick={() => setShowAddForm(!showAddForm)}
            className="px-4 py-2 rounded-full bg-purple-600 hover:bg-purple-500 text-white font-semibold text-xs flex items-center gap-1.5 shadow-md shadow-purple-500/25 active:scale-95 transition-all shrink-0"
          >
            <Plus className="w-3.5 h-3.5" />
            <span>{t('addContract')}</span>
          </button>
        </div>

        <div className="grid grid-cols-3 gap-2 pt-2 border-t border-slate-800/80">
          <div className="bg-slate-950/70 p-2 rounded-xl border border-slate-800/60 text-center">
            <span className="text-[10px] text-slate-400 block">Purchased</span>
            <span className="text-sm font-bold text-slate-200 font-mono">
              {totalPurchasedSeats}
            </span>
          </div>
          <div className="bg-slate-950/70 p-2 rounded-xl border border-slate-800/60 text-center">
            <span className="text-[10px] text-slate-400 block">Assigned</span>
            <span className="text-sm font-bold text-emerald-400 font-mono">
              {totalAllocatedSeats}
            </span>
          </div>
          <div className="bg-slate-950/70 p-2 rounded-xl border border-slate-800/60 text-center">
            <span className="text-[10px] text-slate-400 block">Available</span>
            <span className="text-sm font-bold text-amber-400 font-mono">
              {unusedSeats}
            </span>
          </div>
        </div>
      </div>

      {/* Add License Form */}
      {showAddForm && (
        <form
          onSubmit={handleCreateLicense}
          className="trackora-modal-card p-4 rounded-2xl border-purple-500/40 space-y-3 text-start"
        >
          <span className="font-bold trackora-modal-title text-xs block">
            {t('addContract')}
          </span>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
            <div>
              <label className="text-[10px] trackora-modal-muted block mb-1">Software Title *</label>
              <input
                type="text"
                placeholder="Software title"
                value={name}
                onChange={(e) => setName(e.target.value)}
                required
                className="w-full trackora-field rounded-xl px-3 py-2 text-xs"
              />
            </div>
            <div>
              <label className="text-[10px] trackora-modal-muted block mb-1">Vendor *</label>
              <input
                type="text"
                placeholder="Vendor name"
                value={vendor}
                onChange={(e) => setVendor(e.target.value)}
                required
                className="w-full trackora-field rounded-xl px-3 py-2 text-xs"
              />
            </div>
          </div>

          <div>
            <span className="text-[10px] trackora-modal-muted block mb-1.5">Category</span>
            <div className="flex flex-wrap gap-1.5">
              {LICENSE_CATEGORIES.map((cat) => (
                <button
                  key={cat}
                  type="button"
                  aria-pressed={category === cat}
                  onClick={() => setCategory(cat)}
                  className="px-2.5 py-1.5 rounded-lg text-[11px] font-semibold trackora-option-btn"
                >
                  {cat}
                </button>
              ))}
            </div>
          </div>

          <div className="grid grid-cols-3 gap-2">
            <div>
              <label className="text-[10px] trackora-modal-muted block mb-1">Total Seats</label>
              <input
                type="number"
                min={0}
                placeholder="0"
                value={totalSeats}
                onChange={(e) => setTotalSeats(e.target.value)}
                className="w-full trackora-field rounded-xl px-2.5 py-2 text-xs font-mono"
              />
            </div>
            <div>
              <label className="text-[10px] trackora-modal-muted block mb-1">Used Seats</label>
              <input
                type="number"
                min={0}
                placeholder="0"
                value={usedSeats}
                onChange={(e) => setUsedSeats(e.target.value)}
                className="w-full trackora-field rounded-xl px-2.5 py-2 text-xs font-mono"
              />
            </div>
            <div>
              <label className="text-[10px] trackora-modal-muted block mb-1">Annual Cost ($)</label>
              <input
                type="number"
                min={0}
                placeholder="0"
                value={annualCost}
                onChange={(e) => setAnnualCost(e.target.value)}
                className="w-full trackora-field rounded-xl px-2.5 py-2 text-xs font-mono"
              />
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
            <div>
              <label className="text-[10px] trackora-modal-muted block mb-1">Renewal Date (YYYY-MM-DD)</label>
              <input
                type="text"
                inputMode="numeric"
                maxLength={10}
                placeholder="YYYY-MM-DD"
                value={renewalDate}
                onChange={(e) => setRenewalDate(e.target.value)}
                className="w-full trackora-field rounded-xl px-3 py-2 text-xs font-mono"
              />
            </div>
            <div>
              <label className="text-[10px] trackora-modal-muted block mb-1">License Key / Reference</label>
              <input
                type="text"
                placeholder="License key (optional)"
                value={licenseKey}
                onChange={(e) => setLicenseKey(e.target.value)}
                className="w-full trackora-field rounded-xl px-3 py-2 text-xs font-mono"
              />
            </div>
          </div>

          <button
            type="submit"
            className="w-full py-2.5 bg-purple-600 hover:bg-purple-500 text-white font-semibold text-xs rounded-xl transition-colors"
          >
            {t('saveContract')}
          </button>
        </form>
      )}

      {/* Licenses List */}
      <div className="space-y-3">
        <span className="text-[10px] uppercase font-bold tracking-wider text-slate-500 block px-1">
          {t('tabLicenses')} ({licenses.length})
        </span>

        {licenses.length === 0 ? (
          <div className="text-center py-10 bg-[#171a22]/60 rounded-[28px] border border-dashed border-white/10 p-6 space-y-2.5">
            <KeyRound className="w-8 h-8 text-slate-400 mx-auto" />
            <div className="text-slate-100 font-semibold text-xs">
              {t('noLicensesTitle')}
            </div>
            <p className="text-[11px] text-slate-400 max-w-xs mx-auto leading-relaxed">
              {t('noLicensesSubtitle')}
            </p>
            <button
              type="button"
              onClick={() => setShowAddForm(true)}
              className="px-5 py-2 rounded-full bg-purple-600 hover:bg-purple-500 text-white text-xs font-semibold"
            >
              {t('addContract')}
            </button>
          </div>
        ) : (
          licenses.map((lic) => {
            const percentUsed = lic.totalSeats > 0 ? Math.round((lic.usedSeats / lic.totalSeats) * 100) : 0;
            const isOverCapacity = percentUsed >= 95;
            return (
              <div
                key={lic.id}
                className="bg-slate-900 border border-slate-800 p-3.5 rounded-2xl space-y-3 text-start"
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="flex items-center gap-2.5 min-w-0">
                    <div className="w-10 h-10 rounded-xl bg-purple-500/10 border border-purple-500/20 flex items-center justify-center text-purple-400 shrink-0">
                      <KeyRound className="w-5 h-5" />
                    </div>
                    <div className="min-w-0">
                      <div className="flex items-center gap-1.5 flex-wrap">
                        <h3 className="font-bold text-slate-100 text-xs truncate">
                          {lic.name}
                        </h3>
                        {lic.conflictCopyOf && (
                          <span className="text-[9px] px-2 py-0.5 rounded-full font-semibold border bg-amber-500/15 text-amber-400 border-amber-500/30 inline-flex items-center gap-1">
                            <AlertTriangle className="w-2.5 h-2.5" />
                            <span>{t('conflictCopyBadge')}</span>
                          </span>
                        )}
                      </div>
                      <div className="text-[11px] text-slate-400 truncate">
                        {lic.vendor} · {lic.category}
                      </div>
                    </div>
                  </div>

                  <div className="text-end shrink-0">
                    <span className="font-mono font-bold text-xs text-slate-200">
                      {formatCurrency(lic.annualCost)}
                    </span>
                    <span className="text-[10px] text-slate-500 block">/yr</span>
                  </div>
                </div>

                {/* Seat Capacity Bar */}
                <div>
                  <div className="flex justify-between text-[11px] mb-1">
                    <span className="text-slate-400">
                      {lic.usedSeats} / {lic.totalSeats} seats
                    </span>
                    <span className={`font-mono font-bold ${isOverCapacity ? 'text-rose-400' : 'text-emerald-400'}`}>
                      {percentUsed}%
                    </span>
                  </div>
                  <div className="w-full h-2 bg-slate-950 rounded-full overflow-hidden border border-slate-800">
                    <div
                      className={`h-full rounded-full transition-all ${
                        isOverCapacity
                          ? 'bg-rose-500'
                          : percentUsed > 80
                          ? 'bg-amber-500'
                          : 'bg-emerald-500'
                      }`}
                      style={{ width: `${Math.min(100, percentUsed)}%` }}
                    />
                  </div>
                </div>

                {(lic.licenseKey || lic.renewalDate) && (
                  <div className="flex items-center justify-between text-[11px] text-slate-400 pt-1 border-t border-slate-800/80 gap-2">
                    <span className="font-mono text-[10px] truncate max-w-[180px]">
                      {lic.licenseKey ? `Key: ${lic.licenseKey}` : '—'}
                    </span>
                    {lic.renewalDate && (
                      <span className="flex items-center gap-1 text-[10px] shrink-0">
                        <Calendar className="w-3 h-3 text-slate-500" />
                        <span>{lic.renewalDate}</span>
                      </span>
                    )}
                  </div>
                )}
              </div>
            );
          })
        )}
      </div>
    </div>
  );
};
