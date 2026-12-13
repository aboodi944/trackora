import { activeLoan, LoanHistory } from './SignatureModal';
import React, { useState, useEffect, useRef } from 'react';
import {
  X,
  Tag,
  DollarSign,
  Shield,
  Cpu,
  MapPin,
  User,
  PenTool,
  Wrench,
  Printer,
  Trash2,
  Edit3,
  Check,
  AlertTriangle,
} from 'lucide-react';
import { ITAsset, MaintenanceLog } from '../types/asset';
import {
  calculateDepreciation,
  formatCurrency,
  getStatusDetails,
  getDaysUntilWarranty,
} from '../utils/assetCalculations';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';

interface AssetDetailModalProps {
  isOpen: boolean;
  onClose: () => void;
  asset: ITAsset | null;
  currencyCode?: string;
  onCheckOut: (asset: ITAsset) => void;
  onCheckIn: (asset: ITAsset) => void;
  onPrintLabel: (asset: ITAsset) => void;
  onEdit: (asset: ITAsset) => void;
  onDelete: (id: string) => void;
  onAddMaintenance: (assetId: string, log: Omit<MaintenanceLog, 'id'>) => void;
}

export const AssetDetailModal: React.FC<AssetDetailModalProps> = ({
  isOpen,
  onClose,
  asset,
  currencyCode = 'USD',
  onCheckOut,
  onCheckIn,
  onPrintLabel,
  onEdit,
  onDelete,
  onAddMaintenance,
}) => {
  const { t, isRtl } = useLanguage();
  const [activeTab, setActiveTab] = useState<'overview' | 'specs' | 'custody' | 'maintenance'>('overview');

  const [showMntForm, setShowMntForm] = useState(false);
  const [mntIssue, setMntIssue] = useState('');
  const [mntCost, setMntCost] = useState('0');
  const [mntTech, setMntTech] = useState('');
  const [mntNotes, setMntNotes] = useState('');
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  const dialogRef = useRef<HTMLDivElement>(null);

  useFocusTrap(isOpen && Boolean(asset), dialogRef, onClose);

  useEffect(() => {
    setConfirmingDelete(false);
    setShowMntForm(false);
  }, [asset?.id, isOpen]);

  if (!isOpen || !asset) return null;

  const dep = calculateDepreciation(asset);
  const statusInfo = getStatusDetails(asset.status);
  const hasWarranty = Boolean(asset.warrantyExpires && !Number.isNaN(new Date(asset.warrantyExpires).getTime()));
  const warranty = hasWarranty ? getDaysUntilWarranty(asset.warrantyExpires) : null;

  const handleCreateMaintenance = (e: React.FormEvent) => {
    e.preventDefault();
    if (!mntIssue.trim()) return;
    onAddMaintenance(asset.id, {
      date: new Date().toISOString().split('T')[0],
      issue: mntIssue.trim(),
      technician: mntTech.trim(),
      cost: parseFloat(mntCost) || 0,
      status: 'resolved',
      notes: mntNotes.trim(),
    });
    setMntIssue('');
    setMntCost('0');
    setMntTech('');
    setMntNotes('');
    setShowMntForm(false);
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="asset-detail-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        ref={dialogRef}
        tabIndex={-1}
        className="trackora-sheet-enter w-full max-w-3xl trackora-modal-shell rounded-t-[28px] sm:rounded-[28px] border flex flex-col max-h-[94dvh] overflow-hidden shadow-xl outline-none"
      >
        {/* Google Wallet Pass-Style Header */}
        <div className="p-4 sm:p-5 trackora-modal-bar border-b flex items-start justify-between gap-2 shrink-0">
          <div className="flex items-start gap-3 min-w-0">
            <div className="w-11 h-11 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0 mt-0.5">
              <Tag className="w-5 h-5" aria-hidden="true" />
            </div>

            <div className="min-w-0 text-start">
              <div className="flex items-center gap-1.5 flex-wrap">
                <span className="font-mono text-xs font-bold trackora-tone-cobalt px-2 py-0.5 rounded-lg select-text">
                  {asset.tag}
                </span>
                <span className={`text-[11px] px-2.5 py-0.5 rounded-full font-semibold ${statusInfo.bg}`}>
                  {statusInfo.label}
                </span>
                {asset.conflictCopyOf && (
                  <span className="text-[11px] px-2.5 py-0.5 rounded-full font-semibold trackora-tone-amber inline-flex items-center gap-1">
                    <AlertTriangle className="w-3 h-3" aria-hidden="true" />
                    <span>{t('conflictCopyBadge')}</span>
                  </span>
                )}
              </div>

              <h2
                id="asset-detail-title"
                className="text-lg font-bold trackora-modal-title truncate mt-1 select-text"
              >
                {asset.manufacturer} {asset.model}
              </h2>

              <div className="flex items-center gap-2 text-xs trackora-modal-muted mt-0.5 flex-wrap">
                {asset.serialNumber && (
                  <span className="font-mono select-text">SN: {asset.serialNumber}</span>
                )}
                {asset.location && (
                  <span className="inline-flex items-center gap-1 select-text">
                    <MapPin className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                    <span>{asset.location}</span>
                  </span>
                )}
                <span className="capitalize">{asset.category}</span>
              </div>
            </div>
          </div>

          <div className="flex items-center shrink-0 -me-1">
            <button
              type="button"
              onClick={() => onPrintLabel(asset)}
              className="trackora-header-button"
              title={t('printSticker')}
              aria-label={t('printSticker')}
            >
              <Printer className="w-5 h-5" aria-hidden="true" />
            </button>
            <button
              type="button"
              onClick={() => onEdit(asset)}
              className="trackora-header-button"
              title={t('edit')}
              aria-label={t('edit')}
            >
              <Edit3 className="w-5 h-5" aria-hidden="true" />
            </button>
            <button
              type="button"
              onClick={onClose}
              className="trackora-header-button"
              title={t('close')}
              aria-label={t('close')}
            >
              <X className="w-5 h-5" aria-hidden="true" />
            </button>
          </div>
        </div>

        {/* Section Tabs */}
        <div
          role="tablist"
          className="flex items-center gap-1.5 px-4 py-2.5 bg-[var(--m3-surface)] border-b border-[var(--m3-outline-variant)] text-xs overflow-x-auto no-scrollbar shrink-0"
        >
          {(
            [
              { id: 'overview', label: t('overviewAndValuation') },
              { id: 'specs', label: t('hardwareSpecs') },
              { id: 'custody', label: `${t('custodyHandover')} (${asset.custodyHistory.length})` },
              { id: 'maintenance', label: `${t('repairsAndRma')} (${asset.maintenanceHistory.length})` },
            ] as const
          ).map((tab) => (
            <button
              key={tab.id}
              type="button"
              role="tab"
              aria-selected={activeTab === tab.id}
              onClick={() => setActiveTab(tab.id)}
              className={`min-h-[48px] px-4 py-2 rounded-full font-medium transition-colors whitespace-nowrap shrink-0 ${
                activeTab === tab.id
                  ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                  : 'text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-container)]'
              }`}
            >
              {tab.label}
            </button>
          ))}
        </div>

        {/* Scrollable Content */}
        <div className="p-4 sm:p-5 overflow-y-auto overscroll-contain space-y-4 text-xs flex-1 min-h-0 text-start">
          {activeTab === 'overview' && (
            <div className="space-y-4">
              {/* Valuation Card */}
              <div className="trackora-modal-card p-4 rounded-3xl space-y-3">
                <div className="flex items-center justify-between gap-2 flex-wrap">
                  <span className="font-semibold trackora-modal-title text-sm flex items-center gap-1.5">
                    <DollarSign className="w-4 h-4 text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                    <span>{t('depreciationLedger')}</span>
                  </span>
                  <span className="text-xs tabular-nums trackora-modal-muted">
                    {dep.elapsedMonths} / {asset.lifespanMonths} {t('monthsAmortized')}
                  </span>
                </div>

                <div className="grid grid-cols-3 gap-2 text-center pt-1">
                  <div className="trackora-modal-card-alt p-3 rounded-2xl">
                    <span className="text-[11px] trackora-modal-muted block">{t('purchaseCost')}</span>
                    <span className="text-sm font-semibold trackora-modal-title tabular-nums mt-0.5 block">
                      {formatCurrency(asset.purchaseCost, currencyCode)}
                    </span>
                  </div>
                  <div className="trackora-modal-card-alt p-3 rounded-2xl">
                    <span className="text-[11px] trackora-modal-muted block">{t('depreciation')}</span>
                    <span className="text-sm font-semibold text-[var(--m3-tone-danger-text)] tabular-nums mt-0.5 block">
                      -{formatCurrency(dep.accumulatedDepreciation, currencyCode)}
                    </span>
                  </div>
                  <div className="trackora-modal-card-alt p-3 rounded-2xl">
                    <span className="text-[11px] trackora-modal-muted block">{t('currentBookValue')}</span>
                    <span className="text-sm font-semibold text-[var(--m3-tone-success-text)] tabular-nums mt-0.5 block">
                      {formatCurrency(dep.currentBookValue, currencyCode)}
                    </span>
                  </div>
                </div>

                <div>
                  <div className="flex justify-between text-xs trackora-modal-muted mb-1.5">
                    <span>{t('depreciationLifespan')}</span>
                    <span className="tabular-nums font-medium">
                      {dep.percentDepreciated}% {t('amortizedLabel')}
                    </span>
                  </div>
                  <div className="w-full h-2 bg-[var(--m3-surface-container-high)] rounded-full overflow-hidden">
                    <div
                      className="h-full bg-[var(--m3-primary)] rounded-full transition-all"
                      style={{ width: `${dep.percentDepreciated}%` }}
                    />
                  </div>
                </div>
              </div>

              {/* Assignment & Warranty Cards */}
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <div className="trackora-modal-card p-4 rounded-3xl space-y-2">
                  <span className="font-semibold trackora-modal-title text-sm flex items-center gap-1.5">
                    <User className="w-4 h-4 text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                    <span>{t('currentCustody')}</span>
                  </span>
                  {activeLoan(asset) && <LoanHistory loan={activeLoan(asset)?.loanDetails} />}
                  {asset.assignedUser ? (
                    <div className="space-y-0.5">
                      <div className="text-sm font-semibold trackora-modal-title select-text">
                        {asset.assignedUser}
                      </div>
                      {asset.assignedEmail && (
                        <div className="text-xs trackora-modal-muted font-mono select-text break-all">
                          {asset.assignedEmail}
                        </div>
                      )}
                      <div className="text-xs text-[var(--m3-primary)] font-medium pt-1">
                        {t('department')}: {asset.department || t('unassigned')}
                      </div>
                    </div>
                  ) : (
                    <div className="trackora-modal-muted text-xs py-1">{t('inStorageStock')}</div>
                  )}
                </div>

                <div className="trackora-modal-card p-4 rounded-3xl space-y-2">
                  <span className="font-semibold trackora-modal-title text-sm flex items-center gap-1.5">
                    <Shield className="w-4 h-4 text-[var(--m3-tone-amber-text)] shrink-0" aria-hidden="true" />
                    <span>{t('warrantyAndSupport')}</span>
                  </span>
                  {warranty ? (
                    <div>
                      <div className="text-xs trackora-modal-title font-medium tabular-nums select-text">
                        {t('expiresLabel')}: {asset.warrantyExpires}
                      </div>
                      <div className="mt-2">
                        {warranty.isExpired ? (
                          <span className="inline-block text-xs font-semibold trackora-tone-danger px-2.5 py-1 rounded-full">
                            {t('expired')} ({Math.abs(warranty.days)} {t('warrantyExpiredDaysAgo')})
                          </span>
                        ) : (
                          <span className="inline-block text-xs font-semibold trackora-tone-success px-2.5 py-1 rounded-full">
                            {t('activeWarrantyRemaining')} ({warranty.days} {t('daysRemaining')})
                          </span>
                        )}
                      </div>
                    </div>
                  ) : (
                    <div className="trackora-modal-muted text-xs py-1">{t('noWarrantyDate')}</div>
                  )}
                </div>
              </div>

              {asset.notes && (
                <div className="trackora-modal-card p-4 rounded-3xl space-y-1.5">
                  <span className="text-xs font-semibold trackora-modal-muted block">
                    {t('technicianNotes')}
                  </span>
                  <p className="text-sm trackora-modal-title whitespace-pre-wrap leading-relaxed select-text">
                    {asset.notes}
                  </p>
                </div>
              )}
            </div>
          )}

          {activeTab === 'specs' && (
            <div className="trackora-modal-card p-4 rounded-3xl space-y-3">
              <span className="font-semibold trackora-modal-title text-sm flex items-center gap-1.5">
                <Cpu className="w-4 h-4 text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                <span>{t('technicalSpecs')}</span>
              </span>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5 text-xs">
                {[
                  { label: t('processorSoc'), val: asset.processor || '—', mono: false },
                  { label: t('memoryRam'), val: asset.ram || '—', mono: false },
                  { label: t('primaryStorage'), val: asset.storage || '—', mono: false },
                  { label: t('operatingSystem'), val: asset.operatingSystem || '—', mono: false },
                  { label: t('macAddress'), val: asset.macAddress || '—', mono: true },
                  { label: t('networkIp'), val: asset.ipAddress || '—', mono: true },
                ].map((spec) => (
                  <div key={spec.label} className="trackora-modal-card-alt p-3 rounded-2xl">
                    <span className="text-[11px] trackora-modal-muted block">{spec.label}</span>
                    <span
                      className={`text-sm font-semibold trackora-modal-title select-text mt-0.5 block ${
                        spec.mono ? 'font-mono' : ''
                      }`}
                    >
                      {spec.val}
                    </span>
                  </div>
                ))}
              </div>
            </div>
          )}

          {activeTab === 'custody' && (
            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2 px-1">
                <span className="font-semibold trackora-modal-title text-sm">
                  {t('custodyHistoryTitle')}
                </span>
                <span className="text-xs trackora-modal-muted tabular-nums">
                  {asset.custodyHistory.length} {t('signedTransfers')}
                </span>
              </div>

              {asset.custodyHistory.length > 0 ? (
                <div className="space-y-3">
                  {asset.custodyHistory.map((rec) => (
                    <div key={rec.id} className="trackora-modal-card p-4 rounded-3xl space-y-2.5">
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0">
                          <div className="font-semibold trackora-modal-title text-sm select-text">
                            {rec.assignedTo} ({rec.department})
                          </div>
                          {rec.employeeEmail && (
                            <div className="text-xs trackora-modal-muted font-mono break-all select-text">
                              {rec.employeeEmail}
                            </div>
                          )}
                        </div>
                        <span className="text-xs trackora-modal-card-alt px-2.5 py-1 rounded-full tabular-nums shrink-0">
                          {rec.assignedDate}
                        </span>
                      </div>

                      <div className="flex items-center gap-2 text-xs trackora-modal-muted flex-wrap">
                        <span>{t('conditionAtHandover')}:</span>
                        <span className="font-semibold text-[var(--m3-primary)]">
                          {rec.conditionAtHandover}
                        </span>
                      </div>

                      {rec.notes && (
                        <p className="text-xs trackora-modal-muted leading-relaxed select-text">
                          {rec.notes}
                        </p>
                      )}

                      <LoanHistory loan={rec.loanDetails} />
                      {rec.signatureDataUrl && (
                        <div className="trackora-modal-card-alt p-3 rounded-2xl flex flex-wrap items-center justify-between gap-3">
                          <span className="text-xs trackora-modal-muted flex items-center gap-1.5">
                            <PenTool className="w-4 h-4 text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                            <span>{t('digitalSignatureCaptured')}</span>
                          </span>
                          <img
                            src={rec.signatureDataUrl}
                            alt={t('digitalSignatureCaptured')}
                            className="h-10 max-w-[140px] object-contain trackora-signature-preview px-2 py-1 rounded-xl"
                          />
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              ) : (
                <div className="text-center py-8 trackora-modal-muted trackora-modal-card rounded-3xl">
                  {t('noCustodyHistory')}
                </div>
              )}
            </div>
          )}

          {activeTab === 'maintenance' && (
            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <span className="font-semibold trackora-modal-title text-sm">
                  {t('maintenanceTickets')}
                </span>
                <button
                  type="button"
                  onClick={() => setShowMntForm((prev) => !prev)}
                  className="min-h-[48px] px-4 rounded-full trackora-btn-tonal text-xs font-semibold flex items-center gap-1.5"
                >
                  <Wrench className="w-4 h-4" aria-hidden="true" />
                  <span>{showMntForm ? t('cancel') : t('logRepairRma')}</span>
                </button>
              </div>

              {showMntForm && (
                <form
                  onSubmit={handleCreateMaintenance}
                  className="trackora-modal-card p-4 rounded-3xl space-y-3"
                >
                  <span className="text-sm font-semibold trackora-modal-title block">
                    {t('recordServiceIncident')}
                  </span>
                  <div>
                    <label htmlFor="mnt-issue" className="text-xs trackora-modal-muted block mb-1">
                      {t('issueDescription')} *
                    </label>
                    <input
                      id="mnt-issue"
                      type="text"
                      placeholder={t('issuePlaceholder')}
                      value={mntIssue}
                      onChange={(e) => setMntIssue(e.target.value)}
                      required
                      className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm"
                    />
                  </div>
                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label htmlFor="mnt-cost" className="text-xs trackora-modal-muted block mb-1">
                        {t('repairCost')}
                      </label>
                      <input
                        id="mnt-cost"
                        type="number"
                        value={mntCost}
                        onChange={(e) => setMntCost(e.target.value)}
                        className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm tabular-nums"
                      />
                    </div>
                    <div>
                      <label htmlFor="mnt-tech" className="text-xs trackora-modal-muted block mb-1">
                        {t('servicingTech')}
                      </label>
                      <input
                        id="mnt-tech"
                        type="text"
                        placeholder={t('techPlaceholder')}
                        value={mntTech}
                        onChange={(e) => setMntTech(e.target.value)}
                        className="w-full min-h-[48px] trackora-field rounded-2xl px-3.5 py-2 text-sm"
                      />
                    </div>
                  </div>
                  <button
                    type="submit"
                    className="w-full min-h-[48px] trackora-btn-primary text-sm font-semibold rounded-full"
                  >
                    {t('saveMaintenance')}
                  </button>
                </form>
              )}

              {asset.maintenanceHistory.length > 0 ? (
                <div className="space-y-2.5">
                  {asset.maintenanceHistory.map((m) => (
                    <div key={m.id} className="trackora-modal-card p-4 rounded-3xl space-y-1.5">
                      <div className="flex items-start justify-between gap-2">
                        <span className="font-semibold trackora-modal-title text-sm select-text">
                          {m.issue}
                        </span>
                        <span className="tabular-nums text-[var(--m3-tone-success-text)] font-bold text-sm shrink-0">
                          {formatCurrency(m.cost, currencyCode)}
                        </span>
                      </div>
                      <div className="flex items-center justify-between text-xs trackora-modal-muted">
                        <span className="select-text">{m.technician || '—'}</span>
                        <span className="tabular-nums">{m.date}</span>
                      </div>
                      {m.notes && (
                        <p className="text-xs trackora-modal-muted italic select-text">{m.notes}</p>
                      )}
                    </div>
                  ))}
                </div>
              ) : (
                <div className="text-center py-8 trackora-modal-muted trackora-modal-card rounded-3xl">
                  {t('noMaintenanceHistory')}
                </div>
              )}
            </div>
          )}
        </div>

        {/* Footer Quick Action Bar */}
        <div className="p-4 trackora-modal-bar border-t pb-safe flex flex-wrap items-center justify-between gap-2 shrink-0">
          {confirmingDelete ? (
            <div className="flex items-center gap-2 flex-wrap w-full justify-between">
              <span className="text-xs font-medium text-[var(--m3-tone-danger-text)]">
                {t('deleteAssetConfirm')}
              </span>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setConfirmingDelete(false)}
                  className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                >
                  {t('cancel')}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    onDelete(asset.id);
                    onClose();
                  }}
                  className="min-h-[48px] px-5 rounded-full bg-rose-600 text-white text-xs font-semibold"
                >
                  {t('confirmDelete')}
                </button>
              </div>
            </div>
          ) : (
            <>
              <button
                type="button"
                onClick={() => setConfirmingDelete(true)}
                className="w-12 h-12 rounded-full text-[var(--m3-tone-danger-text)] hover:bg-[var(--m3-tone-danger-bg)] flex items-center justify-center transition-colors"
                title={t('delete')}
                aria-label={t('delete')}
              >
                <Trash2 className="w-5 h-5" aria-hidden="true" />
              </button>

              <div className="flex items-center gap-2">
                {asset.status === 'available' ? (
                  <button
                    type="button"
                    onClick={() => onCheckOut(asset)}
                    className="min-h-[48px] px-6 rounded-full trackora-btn-primary text-sm font-semibold flex items-center gap-2"
                  >
                    <User className="w-4 h-4" aria-hidden="true" />
                    <span>{t('checkout')}</span>
                  </button>
                ) : (
                  <button
                    type="button"
                    onClick={() => {
                      onCheckIn(asset);
                      onClose();
                    }}
                    className="min-h-[48px] px-6 rounded-full trackora-btn-tonal text-sm font-semibold flex items-center gap-2"
                  >
                    <Check className="w-4 h-4" aria-hidden="true" />
                    <span>{t('returnToStock')}</span>
                  </button>
                )}
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  );
};
