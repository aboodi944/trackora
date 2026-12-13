import { useBackLayer, confirmDiscard } from '../utils/nativeAndroid';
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
import { ITAsset, MaintenanceLog, RepairInput } from '../types/asset';
import {
  calculateDepreciation,
  formatCurrency,
  getStatusDetails,
  getDaysUntilWarranty,
} from '../utils/assetCalculations';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';

export function pendingRepair(asset: ITAsset) {
  return asset.maintenanceHistory.find(ticket => ticket.status === 'open' || ticket.status === 'in_progress');
}

export function repairEligible(asset: ITAsset) {
  return !asset.deleted && !asset.assignedUser && !asset.assignedEmail && !activeLoan(asset) &&
    (asset.status === 'available' || asset.status === 'maintenance');
}

export function applyRepair(asset: ITAsset, input: RepairInput, newId: string, today: string, rtl: boolean): ITAsset {
  const fail = (en: string, ar: string): never => { throw new Error(rtl ? ar : en); };
  const history = asset.maintenanceHistory;
  const existing = input.ticketId ? history.find(item => item.id === input.ticketId) : undefined;
  const completedLog = !input.ticketId && input.status === 'resolved';
  const issue = existing?.issue || input.issue.trim();
  const technician = input.technician.trim();
  const note = input.note.trim();
  const amount = input.cost.trim().replace(/[٠-٩]/g, digit => String(digit.charCodeAt(0) - 1632)).replace(/[٫,]/, '.');
  if (asset.deleted || (input.ticketId && (!existing || existing.status === 'resolved')) ||
      (!existing && !completedLog && pendingRepair(asset))) {
    fail('This ticket changed. Reopen the device.', 'تغيّرت التذكرة. أعد فتح الجهاز.');
  }
  if (!completedLog && !repairEligible(asset)) {
    fail('Check the device back into stock before starting a repair.', 'أعد الجهاز إلى المخزون قبل بدء الصيانة.');
  }
  if (!existing && history.length >= 100) fail('Repair history is full. Existing records were preserved.', 'سجل الصيانة ممتلئ. تم الاحتفاظ بالسجلات السابقة.');
  if (!issue) fail('Describe the issue.', 'اكتب وصف المشكلة.');
  if (!['open','in_progress','resolved'].includes(input.status) || (existing?.status === 'in_progress' && input.status === 'open')) {
    fail('Choose a valid ticket status.', 'اختر حالة تذكرة صالحة.');
  }
  if (input.status === 'in_progress' && !technician) fail('Assign a technician to start work.', 'عيّن فنيًا لبدء العمل.');
  if (existing && input.status === 'resolved' && !note) fail('Describe the completed repair.', 'اكتب تفاصيل الإصلاح المنجز.');
  if (amount && !/^\d{1,10}(?:\.\d{1,3})?$/.test(amount)) fail('Enter a non-negative cost with up to three decimals.', 'أدخل تكلفة موجبة أو صفرًا بثلاث منازل عشرية كحد أقصى.');
  const cost = Number(amount || '0');
  if (existing && existing.cost === cost && existing.technician === technician && existing.status === input.status && !note) {
    fail('Change a field or add a note.', 'عدّل أحد الحقول أو أضف ملاحظة.');
  }
  const event = { date: today, status: input.status, technician, cost, note };
  const previous = existing?.activity || (existing ? [{ date: existing.date, status: existing.status,
    technician: existing.technician, cost: existing.cost, note: existing.notes || '' }] : []);
  const ticket: MaintenanceLog = {
    ...existing, id: existing?.id || newId, issue, technician, cost, status: input.status,
    date: existing?.date || today, activity: [...previous, event],
    ...(input.status === 'resolved' ? { resolvedDate: today } : {}),
  };
  const maintenanceHistory = existing ? history.map(item => item.id === ticket.id ? ticket : item) : [ticket, ...history];
  let status = asset.status;
  if (!completedLog) {
    const canRelease = input.status === 'resolved' && input.release && maintenanceHistory.every(item => item.status === 'resolved');
    status = canRelease ? 'available' : 'maintenance';
  }
  return { ...asset, maintenanceHistory, status };
}

export function repairStatus(status: MaintenanceLog['status'], rtl: boolean) {
  if (status === 'resolved') return rtl ? 'تم الإصلاح' : 'Resolved';
  if (status === 'in_progress') return rtl ? 'قيد الإصلاح' : 'In progress';
  return rtl ? 'مفتوحة' : 'Open';
}

function Repairs({ asset, currency, onSave }: {
  asset: ITAsset;
  currency: string;
  onSave: (original: ITAsset, input: RepairInput) => void;
}) {
  const { isRtl } = useLanguage();
  const label = (en: string, ar: string) => isRtl ? ar : en;
  const [draft, setDraft] = useState<RepairInput | null>(null);
  const [original, setOriginal] = useState<ITAsset | null>(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  useBackLayer(!!draft, 62, () => { if (confirmDiscard(isRtl)) setDraft(null); });
  const open = pendingRepair(asset);
  const eligible = repairEligible(asset);
  const damage = asset.custodyHistory[0]?.loanDetails;
  const begin = (ticket?: MaintenanceLog, completed = false) => {
    setOriginal(asset);
    setNotice('');
    setError('');
    setDraft({ticketId: ticket?.id, issue: ticket?.issue || '', technician: ticket?.technician || '',
      cost: ticket ? String(ticket.cost) : '', status: ticket?.status || (completed ? 'resolved' : 'open'), note: '', release: false});
  };
  const submit = (event: React.FormEvent) => {
    event.preventDefault();
    if (!draft || !original) return;
    try {
      onSave(original, draft);
      setNotice(label('Repair saved.', 'تم حفظ الصيانة.'));
      setDraft(null);
      setOriginal(null);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : label('Could not save repair.', 'تعذّر حفظ الصيانة.'));
    }
  };
  const field = 'trackora-field mt-1 block w-full min-h-12 rounded-2xl px-3 py-2 text-sm';
  const button = 'min-h-12 px-4 rounded-full font-semibold text-sm';
  const finished = draft?.status === 'resolved';
  const editing = original?.maintenanceHistory.find(item => item.id === draft?.ticketId);
  const choices: MaintenanceLog['status'][] = editing?.status === 'in_progress' ? ['in_progress', 'resolved'] : ['open', 'in_progress', 'resolved'];
  if (draft) return <form onSubmit={submit} className="space-y-4 text-sm">
    <h3 className="text-lg font-semibold">{editing ? label('Update ticket','تحديث التذكرة') : finished ? label('Log completed work','تسجيل إصلاح سابق') : label('New repair ticket','تذكرة صيانة جديدة')}</h3>
    {editing ? <p className="break-words font-semibold">{editing.issue}</p> : <label className="block">{label('Issue','المشكلة')} *
      <textarea required maxLength={300} rows={2} className={field} value={draft.issue} onChange={e=>setDraft({...draft,issue:e.target.value})} />
    </label>}
    {editing && <fieldset><legend className="mb-2">{label('Ticket status','حالة التذكرة')}</legend>
      <div className="flex flex-wrap gap-2">{choices.map(status => <button key={status} type="button" aria-pressed={draft.status===status}
        className={button + ' trackora-option-btn'} onClick={()=>setDraft({...draft,status,release:false})}>{repairStatus(status,isRtl)}</button>)}</div>
    </fieldset>}
    <label className="block">{label('Technician','الفني')} {draft.status==='in_progress' && '*'}
      <input className={field} maxLength={120} value={draft.technician} required={draft.status==='in_progress'} onChange={e=>setDraft({...draft,technician:e.target.value})} />
    </label>
    <label className="block">{label('Total repair cost','إجمالي تكلفة الصيانة')} · {currency}
      <input dir="ltr" className={field} maxLength={14} inputMode="decimal" value={draft.cost} onChange={e=>setDraft({...draft,cost:e.target.value})} />
    </label>
    <label className="block">{finished ? label('Work completed','العمل المنجز') : label('Work notes','ملاحظات العمل')} {finished && editing && '*'}
      <textarea className={field} maxLength={1000} rows={3} required={Boolean(finished && editing)} value={draft.note} onChange={e=>setDraft({...draft,note:e.target.value})} />
    </label>
    {finished && editing && <label className="flex min-h-12 gap-3 items-center"><input type="checkbox" className="size-5" checked={draft.release} onChange={e=>setDraft({...draft,release:e.target.checked})} />
      {label('Tested and ready to return to stock','تم اختبار الجهاز وهو جاهز للإرجاع للمخزون')}</label>}
    {!editing && !finished && <p className="trackora-modal-muted">{label('Opening this ticket marks the device under repair.', 'سيتم وضع الجهاز قيد الصيانة عند فتح التذكرة.')}</p>}
    {error && <p role="alert" className="text-[var(--m3-error)]">{error}</p>}
    <div className="flex flex-wrap justify-end gap-2">
      <button type="button" className={button + ' trackora-btn-surface'} onClick={()=>setDraft(null)}>{label('Cancel','إلغاء')}</button>
      <button type="submit" className={button + ' trackora-btn-primary'}>{editing && finished ? label('Resolve ticket','إغلاق التذكرة') : label('Save repair','حفظ الصيانة')}</button>
    </div>
  </form>;
  return <section className="space-y-3 text-sm">
    <div className="flex flex-wrap gap-2 items-center justify-between">
      <h3 className="text-lg font-semibold">{label('Repairs','الصيانة')}</h3>
      {!open && eligible && <button type="button" className={button + ' trackora-btn-primary'} onClick={()=>begin()}>{label('New ticket','تذكرة جديدة')}</button>}
    </div>
    {notice && <p role="status" className="text-[var(--m3-primary)]">{notice}</p>}
    {!eligible && <p className="trackora-modal-muted">{label('To open a ticket, first return the device to stock.', 'لفتح تذكرة، أعد الجهاز إلى المخزون أولًا.')}</p>}
    {asset.status==='maintenance' && damage?.returnCondition==='Damaged' && damage.returnNotes && <p className="break-words trackora-modal-card p-3 rounded-2xl">{label('Damage reported','التلف المسجّل')} · {damage.returnNotes}</p>}
    {asset.maintenanceHistory.length === 0 && <p className="py-4 trackora-modal-muted">{label('No repair history yet.', 'لا توجد صيانة سابقة.')}</p>}
    {asset.maintenanceHistory.map(item => <article className="trackora-modal-card p-4 rounded-3xl space-y-2 break-words" key={item.id}>
      <div className="flex flex-wrap items-center justify-between gap-2 text-xs"><strong className="text-[var(--m3-primary)]">{repairStatus(item.status,isRtl)}</strong><bdi>{item.date}</bdi></div>
      <h4 className="font-semibold text-base">{item.issue}</h4>
      <p>{item.technician || label('Unassigned','غير مسندة')} · <bdi>{formatCurrency(item.cost,currency)}</bdi></p>
      {item.notes && <p>{item.notes}</p>}
      {item.resolvedDate && <p>{label('Closed','أُغلقت')} · <bdi>{item.resolvedDate}</bdi></p>}
      {item.activity?.length ? <details><summary className="cursor-pointer py-3 font-semibold">{label('Activity','سجل التحديثات')} ({item.activity.length})</summary>
        {item.activity.map((entry,index)=><div className="py-2 border-t border-[var(--m3-outline-variant)]" key={index}>
          <p><bdi>{entry.date}</bdi> · {repairStatus(entry.status,isRtl)}</p>
          <p>{entry.technician || label('Unassigned','غير مسندة')} · <bdi>{formatCurrency(entry.cost,currency)}</bdi></p>
          {entry.note && <p>{entry.note}</p>}
        </div>)}
      </details> : null}
      {item.status!=='resolved' && eligible && <button className={button + ' trackora-btn-tonal w-full'} type="button" onClick={()=>begin(item)}>{label('Update ticket','تحديث التذكرة')}</button>}
    </article>)}
    <button className={button + ' trackora-btn-surface'} type="button" onClick={()=>begin(undefined,true)}>{label('Log completed work','تسجيل إصلاح سابق')}</button>
  </section>;
}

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
  startInRepairs?: boolean;
  onRepair: (asset: ITAsset, input: RepairInput) => void;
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
  startInRepairs,
  onRepair,
}) => {
  const { t, isRtl } = useLanguage();
  const [activeTab, setActiveTab] = useState<'overview' | 'specs' | 'custody' | 'maintenance'>('overview');

  const [confirmingDelete, setConfirmingDelete] = useState(false);
  useBackLayer(isOpen && confirmingDelete, 63, () => setConfirmingDelete(false));
  const dialogRef = useRef<HTMLDivElement>(null);

  useFocusTrap(isOpen && Boolean(asset), dialogRef, onClose);

  useEffect(() => {
    setConfirmingDelete(false);
    setActiveTab(startInRepairs ? 'maintenance' : 'overview');
  }, [asset?.id, isOpen, startInRepairs]);

  useEffect(() => {
    if (isOpen) dialogRef.current?.querySelector('[role="tab"][aria-selected="true"]')?.scrollIntoView({block:'nearest', inline:'nearest'});
  }, [activeTab, isOpen]);

  if (!isOpen || !asset) return null;

  const dep = calculateDepreciation(asset);
  const statusInfo = getStatusDetails(asset.status);
  const hasWarranty = Boolean(asset.warrantyExpires && !Number.isNaN(new Date(asset.warrantyExpires).getTime()));
  const warranty = hasWarranty ? getDaysUntilWarranty(asset.warrantyExpires) : null;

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
            <Repairs key={asset.id} asset={asset} currency={currencyCode} onSave={onRepair} />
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
                {(asset.status === 'maintenance' || pendingRepair(asset)) ? (
                  <button type="button" className="min-h-12 px-4 rounded-full trackora-btn-tonal text-sm font-semibold inline-flex items-center gap-2" onClick={()=>setActiveTab('maintenance')}>
                    <Wrench className="size-4" aria-hidden="true" />{isRtl ? 'الصيانة' : 'Repairs'}
                  </button>
                ) : asset.status === 'available' ? (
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


