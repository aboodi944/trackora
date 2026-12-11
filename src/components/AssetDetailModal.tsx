import React, { useState, useEffect } from 'react';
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

interface AssetDetailModalProps {
  isOpen: boolean;
  onClose: () => void;
  asset: ITAsset | null;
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
  onCheckOut,
  onCheckIn,
  onPrintLabel,
  onEdit,
  onDelete,
  onAddMaintenance,
}) => {
  const { t, isRtl } = useLanguage();
  const [activeTab, setActiveTab] = useState<'overview' | 'specs' | 'custody' | 'maintenance'>('overview');

  // Maintenance entry form state
  const [showMntForm, setShowMntForm] = useState(false);
  const [mntIssue, setMntIssue] = useState('');
  const [mntCost, setMntCost] = useState('0');
  const [mntTech, setMntTech] = useState('');
  const [mntNotes, setMntNotes] = useState('');
  const [confirmingDelete, setConfirmingDelete] = useState(false);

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
      className="fixed inset-0 z-50 flex items-center justify-center p-2 sm:p-4 bg-black/75 backdrop-blur-xl"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="asset-detail-title"
    >
      <div className="w-full max-w-2xl trackora-modal-shell rounded-[32px] border flex flex-col max-h-[94vh] overflow-hidden shadow-2xl">
        {/* Header */}
        <div className="p-4 sm:p-5 trackora-modal-bar border-b flex items-start justify-between gap-3 shrink-0">
          <div className="flex items-start gap-3 min-w-0">
            <div className="w-12 h-12 rounded-2xl bg-blue-600/15 border border-blue-500/30 flex items-center justify-center text-blue-500 shrink-0 mt-0.5">
              <Tag className="w-6 h-6" />
            </div>
            <div className="min-w-0 text-start">
              <div className="flex items-center gap-2 flex-wrap">
                <span className="font-mono text-xs font-bold text-blue-400 bg-blue-500/10 px-2 py-0.5 rounded border border-blue-500/25">
                  {asset.tag}
                </span>
                <span className={`text-[10px] px-2 py-0.5 rounded-full font-semibold border ${statusInfo.bg}`}>
                  {statusInfo.label}
                </span>
                {asset.conflictCopyOf && (
                  <span className="text-[10px] px-2 py-0.5 rounded-full font-semibold border bg-amber-500/15 text-amber-400 border-amber-500/30 inline-flex items-center gap-1">
                    <AlertTriangle className="w-3 h-3" />
                    <span>{t('conflictCopyBadge')}</span>
                  </span>
                )}
                {asset.serialNumber && (
                  <span className="text-[11px] trackora-modal-muted font-mono">
                    SN: {asset.serialNumber}
                  </span>
                )}
              </div>
              <h2 id="asset-detail-title" className="text-base sm:text-lg font-bold trackora-modal-title truncate mt-1">
                {asset.manufacturer} {asset.model}
              </h2>
              <div className="flex items-center gap-2 text-xs trackora-modal-muted mt-0.5 flex-wrap">
                {asset.location && (
                  <>
                    <span className="flex items-center gap-1">
                      <MapPin className="w-3.5 h-3.5 opacity-75 shrink-0" />
                      <span>{asset.location}</span>
                    </span>
                    <span>·</span>
                  </>
                )}
                <span className="capitalize">{asset.category}</span>
              </div>
            </div>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              onClick={() => onPrintLabel(asset)}
              className="w-9 h-9 rounded-xl trackora-option-btn flex items-center justify-center"
              title={t('printSticker')}
              aria-label={t('printSticker')}
            >
              <Printer className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={() => onEdit(asset)}
              className="w-9 h-9 rounded-xl trackora-option-btn flex items-center justify-center"
              title={t('edit')}
              aria-label={t('edit')}
            >
              <Edit3 className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={onClose}
              className="w-9 h-9 rounded-xl trackora-option-btn flex items-center justify-center"
              title={t('close')}
              aria-label={t('close')}
            >
              <X className="w-5 h-5" />
            </button>
          </div>
        </div>

        {/* Tab Strip */}
        <div
          role="tablist"
          className="flex items-center gap-1.5 px-4 py-2.5 trackora-modal-card border-b text-xs overflow-x-auto shrink-0"
        >
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'overview'}
            onClick={() => setActiveTab('overview')}
            className={`px-3 py-1.5 rounded-lg font-semibold transition-colors whitespace-nowrap ${
              activeTab === 'overview'
                ? 'bg-blue-600 text-white'
                : 'trackora-option-btn'
            }`}
          >
            {t('overviewAndValuation')}
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'specs'}
            onClick={() => setActiveTab('specs')}
            className={`px-3 py-1.5 rounded-lg font-semibold transition-colors whitespace-nowrap ${
              activeTab === 'specs'
                ? 'bg-blue-600 text-white'
                : 'trackora-option-btn'
            }`}
          >
            {t('hardwareSpecs')}
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'custody'}
            onClick={() => setActiveTab('custody')}
            className={`px-3 py-1.5 rounded-lg font-semibold transition-colors whitespace-nowrap ${
              activeTab === 'custody'
                ? 'bg-blue-600 text-white'
                : 'trackora-option-btn'
            }`}
          >
            {t('custodyHandover')} ({asset.custodyHistory.length})
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'maintenance'}
            onClick={() => setActiveTab('maintenance')}
            className={`px-3 py-1.5 rounded-lg font-semibold transition-colors whitespace-nowrap ${
              activeTab === 'maintenance'
                ? 'bg-blue-600 text-white'
                : 'trackora-option-btn'
            }`}
          >
            {t('repairsAndRma')} ({asset.maintenanceHistory.length})
          </button>
        </div>

        {/* Tab Body */}
        <div className="p-4 sm:p-5 overflow-y-auto space-y-4 text-xs flex-1 text-start">
          {activeTab === 'overview' && (
            <div className="space-y-4">
              {/* Financial Depreciation Card */}
              <div className="trackora-modal-card p-4 rounded-2xl space-y-3">
                <div className="flex items-center justify-between gap-2 flex-wrap">
                  <span className="font-bold trackora-modal-title text-xs flex items-center gap-1.5">
                    <DollarSign className="w-4 h-4 text-emerald-500 shrink-0" />
                    <span>{t('depreciationLedger')}</span>
                  </span>
                  <span className="text-[11px] font-mono trackora-modal-muted">
                    {dep.elapsedMonths} / {asset.lifespanMonths} {t('monthsAmortized')}
                  </span>
                </div>

                <div className="grid grid-cols-3 gap-2 text-center pt-1">
                  <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                    <span className="text-[10px] trackora-modal-muted block">{t('purchaseCost')}</span>
                    <span className="text-sm font-bold trackora-modal-title font-mono">
                      {formatCurrency(asset.purchaseCost)}
                    </span>
                  </div>
                  <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                    <span className="text-[10px] trackora-modal-muted block">{t('depreciation')}</span>
                    <span className="text-sm font-bold text-rose-400 font-mono">
                      -{formatCurrency(dep.accumulatedDepreciation)}
                    </span>
                  </div>
                  <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                    <span className="text-[10px] trackora-modal-muted block">{t('currentBookValue')}</span>
                    <span className="text-sm font-bold text-emerald-400 font-mono">
                      {formatCurrency(dep.currentBookValue)}
                    </span>
                  </div>
                </div>

                {/* Progress bar */}
                <div>
                  <div className="flex justify-between text-[11px] trackora-modal-muted mb-1">
                    <span>{t('depreciationLifespan')}</span>
                    <span className="font-mono">{dep.percentDepreciated}% {t('amortizedLabel')}</span>
                  </div>
                  <div className="w-full h-2 trackora-modal-card-alt rounded-full overflow-hidden">
                    <div
                      className="h-full bg-gradient-to-r from-blue-500 to-indigo-500 rounded-full transition-all duration-500"
                      style={{ width: `${dep.percentDepreciated}%` }}
                    />
                  </div>
                </div>
              </div>

              {/* Assignment & Warranty Grid */}
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                {/* Assignment Info */}
                <div className="trackora-modal-card p-3.5 rounded-2xl space-y-2">
                  <span className="font-bold trackora-modal-title text-xs flex items-center gap-1.5">
                    <User className="w-4 h-4 text-blue-500 shrink-0" />
                    <span>{t('currentCustody')}</span>
                  </span>
                  {asset.assignedUser ? (
                    <div>
                      <div className="text-sm font-semibold trackora-modal-title">
                        {asset.assignedUser}
                      </div>
                      {asset.assignedEmail && (
                        <div className="text-[11px] trackora-modal-muted font-mono">
                          {asset.assignedEmail}
                        </div>
                      )}
                      <div className="text-[11px] text-blue-400 font-medium mt-1">
                        {t('department')}: {asset.department || t('unassigned')}
                      </div>
                    </div>
                  ) : (
                    <div className="trackora-modal-muted text-xs py-1">
                      {t('inStorageStock')}
                    </div>
                  )}
                </div>

                {/* Warranty Info */}
                <div className="trackora-modal-card p-3.5 rounded-2xl space-y-2">
                  <span className="font-bold trackora-modal-title text-xs flex items-center gap-1.5">
                    <Shield className="w-4 h-4 text-amber-500 shrink-0" />
                    <span>{t('warrantyAndSupport')}</span>
                  </span>
                  {warranty ? (
                    <div>
                      <div className="text-xs trackora-modal-title font-medium font-mono">
                        {t('expiresLabel')}: {asset.warrantyExpires}
                      </div>
                      <div className="mt-1.5">
                        {warranty.isExpired ? (
                          <span className="inline-block text-[11px] font-semibold text-rose-400 bg-rose-500/10 px-2 py-0.5 rounded border border-rose-500/25">
                            {t('expired')} ({Math.abs(warranty.days)} {t('warrantyExpiredDaysAgo')})
                          </span>
                        ) : (
                          <span className="inline-block text-[11px] font-semibold text-emerald-400 bg-emerald-500/10 px-2 py-0.5 rounded border border-emerald-500/25">
                            {t('activeWarrantyRemaining')} ({warranty.days} {t('daysRemaining')})
                          </span>
                        )}
                      </div>
                    </div>
                  ) : (
                    <div className="trackora-modal-muted text-xs py-1">
                      {t('noWarrantyDate')}
                    </div>
                  )}
                </div>
              </div>

              {/* Notes */}
              {asset.notes && (
                <div className="trackora-modal-card p-3.5 rounded-2xl">
                  <span className="text-[10px] uppercase font-bold trackora-modal-muted block mb-1">
                    {t('technicianNotes')}
                  </span>
                  <p className="text-xs trackora-modal-title whitespace-pre-wrap leading-relaxed">
                    {asset.notes}
                  </p>
                </div>
              )}
            </div>
          )}

          {activeTab === 'specs' && (
            <div className="trackora-modal-card p-4 rounded-2xl space-y-3">
              <span className="font-bold trackora-modal-title text-xs flex items-center gap-1.5">
                <Cpu className="w-4 h-4 text-blue-500 shrink-0" />
                <span>{t('technicalSpecs')}</span>
              </span>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
                <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                  <span className="text-[10px] trackora-modal-muted block">{t('processorSoc')}</span>
                  <span className="font-semibold trackora-modal-title">{asset.processor || '—'}</span>
                </div>
                <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                  <span className="text-[10px] trackora-modal-muted block">{t('memoryRam')}</span>
                  <span className="font-semibold trackora-modal-title">{asset.ram || '—'}</span>
                </div>
                <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                  <span className="text-[10px] trackora-modal-muted block">{t('primaryStorage')}</span>
                  <span className="font-semibold trackora-modal-title">{asset.storage || '—'}</span>
                </div>
                <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                  <span className="text-[10px] trackora-modal-muted block">{t('operatingSystem')}</span>
                  <span className="font-semibold trackora-modal-title">{asset.operatingSystem || '—'}</span>
                </div>
                <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                  <span className="text-[10px] trackora-modal-muted block">{t('macAddress')}</span>
                  <span className="font-mono trackora-modal-title">{asset.macAddress || '—'}</span>
                </div>
                <div className="trackora-modal-card-alt p-2.5 rounded-xl">
                  <span className="text-[10px] trackora-modal-muted block">{t('networkIp')}</span>
                  <span className="font-mono trackora-modal-title">{asset.ipAddress || 'DHCP'}</span>
                </div>
              </div>
            </div>
          )}

          {activeTab === 'custody' && (
            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <span className="font-bold trackora-modal-title text-xs">
                  {t('custodyHistoryTitle')}
                </span>
                <span className="text-[11px] trackora-modal-muted">
                  {asset.custodyHistory.length} {t('signedTransfers')}
                </span>
              </div>

              {asset.custodyHistory.length > 0 ? (
                <div className="space-y-2.5">
                  {asset.custodyHistory.map((rec) => (
                    <div
                      key={rec.id}
                      className="trackora-modal-card p-3.5 rounded-2xl space-y-2.5"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0">
                          <div className="font-semibold trackora-modal-title text-xs">
                            {rec.assignedTo} ({rec.department})
                          </div>
                          {rec.employeeEmail && (
                            <div className="text-[11px] trackora-modal-muted font-mono truncate">
                              {rec.employeeEmail}
                            </div>
                          )}
                        </div>
                        <span className="text-[10px] trackora-modal-card-alt px-2 py-0.5 rounded font-mono shrink-0">
                          {rec.assignedDate}
                        </span>
                      </div>

                      <div className="flex items-center gap-2 text-[11px] trackora-modal-muted flex-wrap">
                        <span>{t('conditionAtHandover')}:</span>
                        <span className="font-semibold text-blue-400">{rec.conditionAtHandover}</span>
                      </div>

                      {rec.notes && (
                        <p className="text-[11px] trackora-modal-muted leading-relaxed">
                          {rec.notes}
                        </p>
                      )}

                      {rec.signatureDataUrl && (
                        <div className="trackora-modal-card-alt p-2.5 rounded-xl flex items-center justify-between gap-3">
                          <span className="text-[10px] trackora-modal-muted flex items-center gap-1.5">
                            <PenTool className="w-3.5 h-3.5 text-blue-500 shrink-0" />
                            <span>{t('digitalSignatureCaptured')}</span>
                          </span>
                          <img
                            src={rec.signatureDataUrl}
                            alt={t('digitalSignatureCaptured')}
                            className="h-9 max-w-[140px] object-contain trackora-signature-preview px-2 py-1 rounded-lg"
                          />
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              ) : (
                <div className="text-center py-6 trackora-modal-muted trackora-modal-card rounded-2xl">
                  {t('noCustodyHistory')}
                </div>
              )}
            </div>
          )}

          {activeTab === 'maintenance' && (
            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <span className="font-bold trackora-modal-title text-xs">
                  {t('maintenanceTickets')}
                </span>
                <button
                  type="button"
                  onClick={() => setShowMntForm(!showMntForm)}
                  className="px-3 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-500 text-white text-[11px] font-semibold transition-colors flex items-center gap-1.5"
                >
                  <Wrench className="w-3.5 h-3.5" />
                  <span>{showMntForm ? t('cancel') : t('logRepairRma')}</span>
                </button>
              </div>

              {/* Repair Form */}
              {showMntForm && (
                <form
                  onSubmit={handleCreateMaintenance}
                  className="trackora-modal-card p-3.5 rounded-2xl border-blue-500/40 space-y-3"
                >
                  <span className="text-xs font-bold trackora-modal-title block">
                    {t('recordServiceIncident')}
                  </span>
                  <div>
                    <label className="text-[11px] trackora-modal-muted block mb-1">
                      {t('issueDescription')} *
                    </label>
                    <input
                      type="text"
                      placeholder={t('issuePlaceholder')}
                      value={mntIssue}
                      onChange={(e) => setMntIssue(e.target.value)}
                      required
                      className="w-full trackora-field rounded-xl px-3 py-2 text-xs"
                    />
                  </div>
                  <div className="grid grid-cols-2 gap-2">
                    <div>
                      <label className="text-[11px] trackora-modal-muted block mb-1">
                        {t('repairCost')}
                      </label>
                      <input
                        type="number"
                        value={mntCost}
                        onChange={(e) => setMntCost(e.target.value)}
                        className="w-full trackora-field rounded-xl px-3 py-2 text-xs font-mono"
                      />
                    </div>
                    <div>
                      <label className="text-[11px] trackora-modal-muted block mb-1">
                        {t('servicingTech')}
                      </label>
                      <input
                        type="text"
                        placeholder={t('techPlaceholder')}
                        value={mntTech}
                        onChange={(e) => setMntTech(e.target.value)}
                        className="w-full trackora-field rounded-xl px-3 py-2 text-xs"
                      />
                    </div>
                  </div>
                  <button
                    type="submit"
                    className="w-full py-2.5 bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold rounded-xl transition-colors"
                  >
                    {t('saveMaintenance')}
                  </button>
                </form>
              )}

              {/* Maintenance History List */}
              {asset.maintenanceHistory.length > 0 ? (
                <div className="space-y-2">
                  {asset.maintenanceHistory.map((m) => (
                    <div
                      key={m.id}
                      className="trackora-modal-card p-3 rounded-2xl space-y-1.5"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <span className="font-semibold trackora-modal-title text-xs">
                          {m.issue}
                        </span>
                        <span className="font-mono text-emerald-400 font-bold text-xs shrink-0">
                          {formatCurrency(m.cost)}
                        </span>
                      </div>
                      <div className="flex items-center justify-between text-[11px] trackora-modal-muted">
                        <span>{m.technician || '—'}</span>
                        <span className="font-mono">{m.date}</span>
                      </div>
                      {m.notes && <p className="text-[11px] trackora-modal-muted italic">{m.notes}</p>}
                    </div>
                  ))}
                </div>
              ) : (
                <div className="text-center py-6 trackora-modal-muted trackora-modal-card rounded-2xl">
                  {t('noMaintenanceHistory')}
                </div>
              )}
            </div>
          )}
        </div>

        {/* Footer Quick Action Bar */}
        <div className="p-4 trackora-modal-bar border-t flex flex-wrap items-center justify-between gap-2 shrink-0">
          {confirmingDelete ? (
            <div className="flex items-center gap-2 flex-wrap w-full justify-between">
              <span className="text-xs font-medium text-rose-400">
                {t('deleteAssetConfirm')}
              </span>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setConfirmingDelete(false)}
                  className="px-3.5 py-2 rounded-full trackora-option-btn text-xs font-semibold"
                >
                  {t('cancel')}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    onDelete(asset.id);
                    onClose();
                  }}
                  className="px-4 py-2 rounded-full bg-rose-600 hover:bg-rose-500 text-white text-xs font-semibold"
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
                className="w-10 h-10 rounded-full text-rose-400 hover:bg-rose-500/15 flex items-center justify-center transition-colors"
                title={t('delete')}
                aria-label={t('delete')}
              >
                <Trash2 className="w-4 h-4" />
              </button>

              <div className="flex items-center gap-2">
                {asset.status === 'available' ? (
                  <button
                    type="button"
                    onClick={() => {
                      onCheckOut(asset);
                    }}
                    className="px-5 py-2.5 rounded-full bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold flex items-center gap-1.5 shadow-md shadow-blue-500/25 active:scale-95 transition-all"
                  >
                    <User className="w-3.5 h-3.5" />
                    <span>{t('checkout')}</span>
                  </button>
                ) : (
                  <button
                    type="button"
                    onClick={() => {
                      onCheckIn(asset);
                      onClose();
                    }}
                    className="px-5 py-2.5 rounded-full trackora-option-btn text-xs font-semibold flex items-center gap-1.5 transition-colors"
                  >
                    <Check className="w-3.5 h-3.5" />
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
