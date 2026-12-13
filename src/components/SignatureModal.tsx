import { useBackLayer, confirmDiscard } from '../utils/nativeAndroid';
// Use the asset department when available and allow handover to a new team.
import React, { useRef, useState, useEffect } from 'react';
import { X, Check, RotateCcw, PenTool, ShieldCheck, Laptop, AlertCircle } from 'lucide-react';
import { ITAsset, Department, LoanDetails, CustodyRecord, Reservation, ReservationAction } from '../types/asset';
import { playBeep } from '../utils/audio';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';

interface SignatureModalProps {
  booking?: Reservation;
  isOpen: boolean;
  onClose: () => void;
  asset: ITAsset | null;
  onConfirmHandover: (custodyData: {
    assignedTo: string;
    employeeEmail: string;
    department: Department;
    condition: 'Brand New' | 'Excellent' | 'Good' | 'Fair';
    signatureDataUrl: string;
    notes?: string;
    loanDetails?: LoanDetails;
  }) => void;
}

const DEPARTMENT_CHOICES: { value: Department; key: string }[] = [
  { value: 'Engineering', key: 'deptEngineering' },
  { value: 'Product & Design', key: 'deptProductDesign' },
  { value: 'Sales & Marketing', key: 'deptSalesMarketing' },
  { value: 'Finance & Legal', key: 'deptFinanceLegal' },
  { value: 'IT & Infrastructure', key: 'deptItInfra' },
  { value: 'Executive', key: 'deptExecutive' },
  { value: 'Operations', key: 'deptOperations' },
];

const CONDITION_CHOICES: { value: 'Brand New' | 'Excellent' | 'Good' | 'Fair'; key: string }[] = [
  { value: 'Brand New', key: 'condBrandNew' },
  { value: 'Excellent', key: 'condExcellent' },
  { value: 'Good', key: 'condGood' },
  { value: 'Fair', key: 'condFair' },
];

export const SignatureModal: React.FC<SignatureModalProps> = ({
  isOpen, booking,
  onClose,
  asset,
  onConfirmHandover,
}) => {
  const { t, isRtl } = useLanguage();
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const nameInputRef = useRef<HTMLInputElement | null>(null);
  const dialogRef = useRef<HTMLDivElement | null>(null);
  const [isDrawing, setIsDrawing] = useState(false);

  useFocusTrap(isOpen && Boolean(asset), dialogRef, onClose);
  const [hasSignature, setHasSignature] = useState(false);

  const [employeeName, setEmployeeName] = useState('');
  const [employeeEmail, setEmployeeEmail] = useState('');
  const [department, setDepartment] = useState<Department>('');
  const [condition, setCondition] = useState<'Brand New' | 'Excellent' | 'Good' | 'Fair'>('Excellent');
  const [notes, setNotes] = useState('');
  const [isLoan, setIsLoan] = useState(false);
  const [returnByDate, setReturnByDate] = useState('');
  const [formError, setFormError] = useState<string | null>(null);

  useBackLayer(isOpen && !!asset, 71, () => {
    if (!(hasSignature || employeeEmail || notes || employeeName !== (booking?.kind==='employee'?booking.recipient:'')) || confirmDiscard(isRtl)) onClose();
  });
  useEffect(() => {
    if (!isOpen) return;
    setDepartment(booking?.kind === 'department' ? booking.recipient : asset?.department || '');
    setHasSignature(false);
    setEmployeeName(booking?.kind === 'employee' ? booking.recipient : '');
    setEmployeeEmail('');
    setNotes('');
    setIsLoan(Boolean(booking));
    setReturnByDate(booking?.due || '');
    setFormError(null);

    const timer = setTimeout(() => {
      const canvas = canvasRef.current;
      if (!canvas) return;
      const ctx = canvas.getContext('2d');
      if (!ctx) return;
      const rect = canvas.getBoundingClientRect();
      canvas.width = Math.max(1, Math.round(rect.width * 2));
      canvas.height = Math.max(1, Math.round(rect.height * 2));
      ctx.scale(2, 2);
      ctx.strokeStyle = '#0f172a';
      ctx.lineWidth = 2.6;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
    }, 80);

    return () => clearTimeout(timer);
  }, [isOpen, booking?.id]);

  if (!isOpen || !asset) return null;

  const getCoordinates = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const canvas = canvasRef.current;
    if (!canvas) return { x: 0, y: 0 };
    const rect = canvas.getBoundingClientRect();
    return {
      x: e.clientX - rect.left,
      y: e.clientY - rect.top,
    };
  };

  const startDrawing = (e: React.PointerEvent<HTMLCanvasElement>) => {
    e.preventDefault();
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    try {
      canvas.setPointerCapture(e.pointerId);
    } catch {
      // Ignore if pointer capture is unsupported
    }

    const { x, y } = getCoordinates(e);
    ctx.beginPath();
    ctx.moveTo(x, y);
    setIsDrawing(true);

  };

  const draw = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!isDrawing) return;
    e.preventDefault();
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    const { x, y } = getCoordinates(e);
    ctx.lineTo(x, y);
    ctx.stroke();
    setHasSignature(true);
  };

  const stopDrawing = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!isDrawing) return;
    setIsDrawing(false);
    try {
      canvasRef.current?.releasePointerCapture(e.pointerId);
    } catch {
      // Ignore
    }
  };

  const clearCanvas = () => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.clearRect(0, 0, canvas.width, canvas.height);
    ctx.restore();
    setHasSignature(false);
  };

  const handleConfirm = () => {
    if (!department.trim()) {setFormError(t('department')); return;}
    if (!employeeName.trim()) {
      setFormError(t('enterEmployeeName'));
      nameInputRef.current?.focus();
      return;
    }

    if (isLoan) {
      if (!validLoanDay(returnByDate)) {
        setFormError(t('loanErrorDate'));
        return;
      }
      if (!hasSignature) {
        setFormError(t('signaturePrompt'));
        return;
      }
    }
    const canvas = canvasRef.current;
    const signatureDataUrl = hasSignature && canvas ? canvas.toDataURL('image/png') : '';

    try {
      onConfirmHandover({
      assignedTo: employeeName.trim(),
      employeeEmail: employeeEmail.trim(),
      department: department.trim(),
      condition,
      signatureDataUrl,
      notes: notes.trim() || undefined,
      loanDetails: isLoan ? { isLoan: true, returnByDate } : undefined,
      });
    } catch (err) {
      setFormError(err instanceof Error ? err.message : t('loanErrorDate'));
      return;
    }
    playBeep('success');
    onClose();
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="handover-modal-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        ref={dialogRef}
        tabIndex={-1}
        className="trackora-sheet-enter w-full max-w-xl trackora-modal-shell rounded-t-[28px] sm:rounded-[28px] border flex flex-col max-h-[94dvh] overflow-hidden shadow-xl outline-none"
      >
        {/* Header */}
        <div className="h-14 px-4 trackora-modal-bar border-b flex items-center justify-between gap-2 shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
              <ShieldCheck className="w-5 h-5" aria-hidden="true" />
            </div>
            <div className="min-w-0 text-start">
              <h3 id="handover-modal-title" className="font-semibold trackora-modal-title text-sm truncate">
                {t('custodyTitle')}
              </h3>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label={t('close')}
            className="trackora-header-button shrink-0"
          >
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </div>

        {/* Scrollable Body */}
        <div className="p-4 sm:p-5 overflow-y-auto overscroll-contain space-y-4 text-xs flex-1 min-h-0 text-start">
          {formError && (
            <div role="alert" className="trackora-form-error rounded-2xl px-4 py-3 flex items-center gap-2 text-xs font-medium">
              <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>{formError}</span>
            </div>
          )}

          {/* Target Asset */}
          <div className="trackora-modal-card p-3.5 rounded-3xl flex items-center gap-3">
            <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
              <Laptop className="w-5 h-5" aria-hidden="true" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2 flex-wrap">
                <span className="font-mono text-xs font-bold text-[var(--m3-primary)] select-text">
                  {asset.tag}
                </span>
                {asset.serialNumber && (
                  <span className="text-[11px] trackora-modal-muted font-mono select-text">
                    SN: {asset.serialNumber}
                  </span>
                )}
              </div>
              <div className="trackora-modal-title text-sm font-semibold truncate mt-0.5">
                {asset.manufacturer} {asset.model}
              </div>
            </div>
          </div>

          {/* Recipient Inputs */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="handover-name" className="block text-xs font-semibold trackora-modal-title mb-1.5">
                {t('assigneeName')} *
              </label>
              <input
                id="handover-name" readOnly={booking?.kind === 'employee'}
                ref={nameInputRef}
                type="text"
                placeholder={t('assigneePlaceholder')}
                value={employeeName}
                onChange={(e) => {
                  setEmployeeName(e.target.value);
                  if (formError) setFormError(null);
                }}
                className="w-full min-h-[48px] rounded-2xl px-3.5 py-2 text-sm trackora-field"
              />
            </div>

            <div>
              <label htmlFor="handover-email" className="block text-xs font-semibold trackora-modal-title mb-1.5">
                {t('corporateEmail')}
              </label>
              <input
                id="handover-email"
                type="email"
                dir="ltr"
                placeholder={t('emailPlaceholder')}
                value={employeeEmail}
                onChange={(e) => setEmployeeEmail(e.target.value)}
                className="w-full min-h-[48px] rounded-2xl px-3.5 py-2 text-sm trackora-field"
              />
            </div>
          </div>

          {/* Inline Department Selector */}
          <div className="trackora-modal-card p-3.5 rounded-3xl space-y-2.5">
            <span id="handover-dept-label" className="block text-xs font-semibold trackora-modal-title">
              {t('department')}
            </span>
            <input aria-labelledby="handover-dept-label" maxLength={80} className="trackora-field w-full min-h-12 px-3 rounded-2xl" value={department} readOnly={booking?.kind === 'department'} onChange={e=>setDepartment(e.target.value)} />
            <div role="radiogroup" aria-labelledby="handover-dept-label" className="flex flex-wrap gap-1.5">
              {DEPARTMENT_CHOICES.map((opt) => {
                const selected = department === opt.value;
                return (
                  <button
                    key={opt.value} disabled={booking?.kind === 'department'}
                    type="button"
                    role="radio"
                    aria-checked={selected}
                    onClick={() => setDepartment(opt.value)}
                    className="min-h-[48px] px-4 py-2 rounded-full text-xs font-medium trackora-option-btn"
                  >
                    {t(opt.key)}
                  </button>
                );
              })}
            </div>
          </div>

          {/* Inline Condition Selector */}
          <div className="trackora-modal-card p-3.5 rounded-3xl space-y-2.5">
            <span id="handover-cond-label" className="block text-xs font-semibold trackora-modal-title">
              {t('condition')}
            </span>
            <div role="radiogroup" aria-labelledby="handover-cond-label" className="grid grid-cols-2 sm:grid-cols-4 gap-2">
              {CONDITION_CHOICES.map((opt) => {
                const selected = condition === opt.value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    role="radio"
                    aria-checked={selected}
                    onClick={() => setCondition(opt.value)}
                    className="min-h-[48px] px-2.5 py-2 rounded-2xl text-xs font-medium flex items-center justify-center gap-1 trackora-option-btn"
                  >
                    {selected && <Check className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />}
                    <span>{t(opt.key)}</span>
                  </button>
                );
              })}
            </div>
          </div>

          {/* Handover Notes */}
          <div>
            <label htmlFor="handover-notes" className="block text-xs font-semibold trackora-modal-title mb-1.5">
              {t('handoverNotes')}
            </label>
            <input
              id="handover-notes"
              type="text"
              placeholder={t('handoverNotesPlaceholder')}
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              className="w-full min-h-[48px] rounded-2xl px-3.5 py-2 text-sm trackora-field"
            />
          </div>

          {/* Temporary Equipment Loan Option */}
          <div className="trackora-modal-card p-3.5 rounded-3xl space-y-3">
            <label className="flex items-center gap-2.5 cursor-pointer">
              <input
                type="checkbox"
                checked={isLoan} disabled={!!booking}
                onChange={(e) => setIsLoan(e.target.checked)}
                className="w-4 h-4 rounded text-[var(--m3-primary)]"
              />
              <span className="font-semibold trackora-modal-title">{t('isTemporaryLoan')}</span>
            </label>
            {isLoan && (
              <div>
                <label htmlFor="return-by-date" className="block text-xs font-semibold trackora-modal-title mb-1.5">
                  {t('returnByDate')} *
                </label>
                <input
                  id="return-by-date" readOnly={!!booking} min={localDay()}
                  type="date"
                  value={returnByDate}
                  onChange={(e) => setReturnByDate(e.target.value)}
                  className="w-full min-h-[48px] rounded-2xl px-3.5 py-2 text-sm trackora-field"
                />
              </div>
            )}
          </div>

          {/* Legal Handover Notice */}
          <div className="trackora-modal-card p-3.5 rounded-3xl text-xs space-y-1">
            <span className="font-semibold trackora-modal-title block">{t('custodyTitle')}</span>
            <p className="trackora-modal-muted leading-relaxed">{t('custodyNotice')}</p>
          </div>

          {/* Touch Signature Pad */}
          <div>
            <div className="flex items-center justify-between mb-1.5">
              <label className="flex items-center gap-1.5 text-xs font-semibold trackora-modal-title">
                <PenTool className="w-4 h-4 text-[var(--m3-primary)]" aria-hidden="true" />
                <span>{t('signaturePrompt')}</span>
              </label>
              <button
                type="button"
                onClick={clearCanvas}
                className="min-h-[48px] px-3 rounded-full text-xs trackora-modal-muted hover:text-[var(--m3-on-surface)] flex items-center gap-1"
              >
                <RotateCcw className="w-3.5 h-3.5" aria-hidden="true" />
                <span>{t('clearSignature')}</span>
              </button>
            </div>

            <div className="relative rounded-3xl trackora-signature-pad overflow-hidden h-36">
              <canvas
                ref={canvasRef}
                onPointerDown={startDrawing}
                onPointerMove={draw}
                onPointerUp={stopDrawing}
                onPointerCancel={stopDrawing}
                onPointerLeave={stopDrawing}
                className="w-full h-full cursor-crosshair touch-none"
              />
              {!hasSignature && (
                <div className="absolute inset-0 pointer-events-none flex items-center justify-center text-slate-500 text-xs px-4 text-center">
                  {t('signaturePrompt')}
                </div>
              )}
            </div>
          </div>
        </div>

        {/* Footer Actions */}
        <div className="p-4 trackora-modal-bar border-t pb-safe flex items-center justify-end gap-2 shrink-0">
          <button
            type="button"
            onClick={onClose}
            className="min-h-[48px] px-5 rounded-full trackora-btn-surface text-xs font-semibold"
          >
            {t('cancel')}
          </button>
          <button
            type="button"
            onClick={handleConfirm}
            className="min-h-[48px] px-6 rounded-full trackora-btn-primary text-xs font-semibold flex items-center gap-1.5"
          >
            <Check className="w-4 h-4" aria-hidden="true" />
            <span>{t('confirmHandover')}</span>
          </button>
        </div>
      </div>
    </div>
  );
};

export function localDay(date = new Date()) {
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return [date.getFullYear(), month, day].join('-');
}

export function validLoanDay(value: string, today = localDay()) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value < today) return false;
  const date = new Date(value + 'T00:00:00Z');
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value;
}

export function useLocalDay() {
  const [today, setToday] = useState(localDay);
  useEffect(() => {
    const refresh = () => setToday(localDay());
    const timer = window.setInterval(refresh, 30000);
    document.addEventListener('visibilitychange', refresh);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, []);
  return today;
}

export function activeLoan(asset: ITAsset) {
  const record = asset.custodyHistory?.[0];
  if (asset.deleted || record?.returnedDate || !record?.loanDetails?.isLoan || record.loanDetails.returnedAt) return undefined;
  return record;
}

export function scheduled(asset: ITAsset, today = localDay()) {
  return (asset.reservations || []).filter(r => r?.state === 'booked' && r.due >= today);
}

export function canReserve(asset: ITAsset) {
  return !asset.deleted && !asset.conflictCopyOf && asset.status === 'available' && !asset.assignedUser && !asset.assignedEmail &&
    !activeLoan(asset) && !asset.maintenanceHistory?.some(m => m.status === 'open' || m.status === 'in_progress');
}

// Reservation dates are inclusive. A return occupies the entire local calendar day. Do not assume a time of handback.
export function overlap(asset: ITAsset, start: string, end: string, except?: string) {
  return scheduled(asset, start).find(r => r.id !== except && r.pickup <= end);
}

export function changeReservation(asset: ITAsset, action: ReservationAction, id: string, today: string, rtl: boolean): Reservation[] {
  const previous = asset.reservations || [];
  const current = action.action === 'create' ? undefined : previous.find(r => r.id === action.id && r.state === 'booked');
  if (asset.deleted || asset.conflictCopyOf || (action.action !== 'create' && !current)) throw Error(rtl ? 'تغيّر الحجز. حدّث القائمة.' : 'Booking changed. Refresh the list.');
  if (action.action === 'cancel') return previous.map(r => r === current ? {...r, state: 'cancelled'} : r);
  if (!canReserve(asset)) throw Error(rtl ? 'الجهاز غير متاح.' : 'Device unavailable.');
  const { pickup, due } = action;
  if (!validLoanDay(pickup, today) || !validLoanDay(due, pickup)) throw Error(rtl ? 'تحقق من تاريخي الاستلام والإرجاع.' : 'Check pickup and return dates.');
  const clash = overlap(asset, pickup, due, current?.id);
  if (clash) throw Error((rtl ? 'محجوز بالفعل ' : 'Already booked ') + clash.pickup + ' – ' + clash.due);
  if (action.action === 'reschedule') return previous.map(r => r === current ? {...r, pickup, due} : r);
  if (!action.recipient.trim() || action.recipient.trim().length > 80) throw Error(rtl ? 'أدخل الاسم.' : 'Enter a name.');
  if (previous.length >= 250 || previous.some(r=>r.id===id)) throw Error(rtl ? 'تعذر إضافة الحجز. تم الاحتفاظ بالسجل.' : 'Cannot add booking. History preserved.');
  return [...previous, {id, kind: action.kind, recipient: action.recipient.trim(), pickup, due, state: 'booked'}];
}

export function issueReservation(asset: ITAsset, record: CustodyRecord, bookingId: string | undefined, today: string, rtl: boolean) {
  const loan = record.loanDetails;
  const due = loan?.isLoan ? loan.returnByDate : '9999-12-31';
  if (asset.conflictCopyOf || overlap(asset, today, due, bookingId)) throw Error(rtl ? 'راجع الحجوزات قبل التسليم.' : 'Check Reservations before handing over this device.');
  if (!bookingId) return asset.reservations;
  const r = scheduled(asset, today).find(b => b.id === bookingId);
  if (!r || !canReserve(asset) || r.pickup > today || !loan?.isLoan || !record.signatureDataUrl || due !== r.due ||
      (r.kind === 'employee' ? record.assignedTo : record.department) !== r.recipient) {
    throw Error(rtl ? 'راجع تاريخ الحجز والمستلم والتوقيع.' : 'Check the booking dates, recipient and signature.');
  }
  return asset.reservations!.map(b => b.id === r.id ? {...b, state: 'issued' as const, custodyId: record.id} : b);
}

export type LoanAction = 'extend' | 'return';
export type OpenLoan = (asset: ITAsset, action: LoanAction) => void;
export type LoanChange = { action: 'extend'; date: string; reason: string } |
  { action: 'return'; condition: NonNullable<LoanDetails['returnCondition']>; notes: string; signature: string };

export function applyLoanChange(asset: ITAsset, change: LoanChange, today = localDay()): ITAsset {
  const record = activeLoan(asset);
  const loan = record?.loanDetails;
  if (!record || !loan || asset.status !== 'in_use') throw Error('stale');
  const history = asset.custodyHistory.slice(1);
  if (change.action === 'extend') {
    if (!validLoanDay(change.date, today) || change.date <= loan.returnByDate || !change.reason.trim()) throw Error('extension');
    const entry = { oldDate: loan.returnByDate, newDate: change.date, reason: change.reason.trim(), extendedAt: today };
    const loanDetails = { ...loan, returnByDate: change.date, extensions: [...(loan.extensions || []), entry] };
    return { ...asset, custodyHistory: [{ ...record, loanDetails }, ...history] };
  }
  const damaged = change.condition === 'Damaged';
  if (!change.condition || !change.signature || (damaged && !change.notes.trim())) throw Error('return');
  const loanDetails = { ...loan, returnedAt: today, returnCondition: change.condition,
    returnSignatureDataUrl: change.signature, returnNotes: change.notes.trim() || undefined };
  return { ...asset, status: damaged ? 'maintenance' : 'available', assignedUser: undefined,
    assignedEmail: undefined, department: undefined,
    custodyHistory: [{ ...record, returnedDate: today, loanDetails }, ...history] };
}

export function LoanSignature({ label, clear, onChange }: {
  label: string;
  clear: string;
  onChange: (data: string) => void;
}) {
  const pad = React.useRef<HTMLCanvasElement>(null);
  const pen = React.useRef<{ id: number; x: number; y: number } | null>(null);
  const ink = React.useRef(false);
  const point = (event: React.PointerEvent<HTMLCanvasElement>) => {
    const canvas = event.currentTarget;
    const rect = canvas.getBoundingClientRect();
    return { id: event.pointerId, x: (event.clientX - rect.left) * canvas.width / rect.width,
      y: (event.clientY - rect.top) * canvas.height / rect.height };
  };
  const finish = (event: React.PointerEvent<HTMLCanvasElement>) => {
    if (pen.current?.id !== event.pointerId) return;
    pen.current = null;
    onChange(ink.current ? event.currentTarget.toDataURL('image/png') : '');
  };
  return <div>
    <div className="flex items-center justify-between gap-3">
      <span className="text-sm font-semibold">{label}</span>
      <button type="button" className="min-h-12 px-3 text-[var(--m3-primary)]" onClick={() => {
        const canvas = pad.current;
        if (canvas) canvas.getContext('2d')?.clearRect(0, 0, canvas.width, canvas.height);
        pen.current = null;
        ink.current = false;
        onChange('');
      }}>{clear}</button>
    </div>
    <canvas ref={pad} width={640} height={256} aria-label={label}
      className="block w-full touch-none rounded-2xl border bg-white" style={{backgroundColor:'#fff'}}
      onPointerDown={event => {
        if (!event.isPrimary) return;
        event.currentTarget.setPointerCapture(event.pointerId);
        pen.current = point(event);
      }}
      onPointerMove={event => {
        const prev = pen.current;
        if (!prev || prev.id !== event.pointerId) return;
        const next = point(event);
        if (Math.hypot(next.x - prev.x, next.y - prev.y) < 2) return;
        const ctx = event.currentTarget.getContext('2d');
        if (!ctx) return;
        ctx.lineWidth = 4;
        ctx.lineCap = 'round';
        ctx.strokeStyle = '#17243b';
        ctx.beginPath();
        ctx.moveTo(prev.x, prev.y);
        ctx.lineTo(next.x, next.y);
        ctx.stroke();
        pen.current = next;
        ink.current = true;
      }} onPointerUp={finish} onPointerCancel={finish} onLostPointerCapture={finish} />
  </div>;
}

const conditionLabels = { 'Brand New': 'جديد', Excellent: 'ممتاز', Good: 'جيد', Fair: 'مقبول', Damaged: 'تالف' };
export function LoanHistory({ loan }: { loan?: LoanDetails }) {
  const { isRtl } = useLanguage();
  if (!loan?.isLoan) return null;
  return <div className="mt-2 space-y-1 text-sm break-words text-[var(--m3-on-surface)]">
    <p>{isRtl ? 'موعد الإرجاع' : 'Return by'} <bdi>{loan.returnByDate}</bdi></p>
    {loan.extensions?.map((entry, i) => <p key={i}>
      {isRtl ? 'تم التمديد في' : 'Extended on'} <bdi>{entry.extendedAt}</bdi> · <bdi>{entry.oldDate} → {entry.newDate}</bdi> · {entry.reason}
    </p>)}
    {loan.returnedAt && <p>{isRtl ? 'أُعيد في' : 'Returned'} <bdi>{loan.returnedAt}</bdi> · {isRtl && loan.returnCondition ? conditionLabels[loan.returnCondition] : loan.returnCondition}</p>}
    {loan.returnNotes && <p>{loan.returnNotes}</p>}
    {loan.returnSignatureDataUrl && <details><summary className="py-3 cursor-pointer">{isRtl ? 'توقيع الإرجاع' : 'Return signature'}</summary>
      <img className="w-full max-w-60 rounded-lg" style={{backgroundColor:'#fff'}} src={loan.returnSignatureDataUrl} alt={isRtl ? 'توقيع الإرجاع' : 'Return signature'} />
    </details>}
  </div>;
}

export function LoanDialog({asset, action, onClose, onSave}: {
  asset: ITAsset; action: LoanAction; onClose: () => void; onSave: (change: LoanChange) => void;
}) {
  const { t, isRtl } = useLanguage();
  const label = (en: string, ar: string) => isRtl ? ar : en;
  const [date, setDate] = useState('');
  const [notes, setNotes] = useState('');
  const [signature, setSignature] = useState('');
  const [condition, setCondition] = useState<LoanDetails['returnCondition']>();
  const [error, setError] = useState('');
  const root = useRef<HTMLDivElement>(null);
  useBackLayer(true, 73, () => {if (!(notes || signature || date || condition) || confirmDiscard(isRtl)) onClose();});
  useFocusTrap(true, root, onClose);
  const loan = activeLoan(asset)?.loanDetails;
  const extend = action === 'extend';
  const submit = () => {
    if (extend && (!validLoanDay(date) || date <= (loan?.returnByDate || '') || !notes.trim())) {
      setError(label('Choose a later date and enter a reason.', 'اختر تاريخًا لاحقًا واكتب السبب.')); return;
    }
    if (!extend && (!condition || !signature || (condition === 'Damaged' && !notes.trim()))) {
      setError(label('Select a condition, sign and describe any damage.', 'اختر الحالة ووقّع واذكر أي تلف.')); return;
    }
    try {
      if (extend) onSave({action, date, reason: notes});
      else if (condition) onSave({action, condition, notes, signature});
    } catch (err) {
      setError(err instanceof Error ? err.message : label('Unable to save.', 'تعذّر الحفظ.'));
    }
  };
  return <div className="fixed inset-0 z-[150] flex items-end sm:items-center justify-center bg-[var(--m3-scrim)] pt-safe" dir={isRtl ? 'rtl' : 'ltr'}>
    <div ref={root} role="dialog" aria-modal="true" aria-labelledby="loan-title" className="trackora-modal-shell w-full max-w-lg max-h-[92dvh] flex flex-col rounded-t-3xl sm:rounded-3xl overflow-hidden">
      <div className="p-4 trackora-modal-bar"><h2 className="font-bold text-lg" id="loan-title">{extend ? t('extendLoan') : t('returnLoan')}</h2>
        <p className="break-words">{asset.tag} · {asset.assignedUser}</p></div>
      <div className="overflow-y-auto overscroll-contain p-4 space-y-4 text-sm">
        <LoanHistory loan={loan} />
        {extend ? <label className="block">{label('New return date', 'تاريخ الإرجاع الجديد')}
          <input type="date" min={localDay()} value={date} onChange={e=>setDate(e.target.value)} className="block trackora-field w-full rounded-2xl px-3 min-h-12" />
        </label> : <fieldset><legend className="mb-2">{label('Return condition', 'حالة الجهاز عند الإرجاع')}</legend>
          <div className="flex flex-wrap gap-2">{(Object.keys(conditionLabels) as (keyof typeof conditionLabels)[]).map(key =>
            <button key={key} type="button" className="trackora-option-btn min-h-12 rounded-full px-4" aria-pressed={key===condition} onClick={()=>setCondition(key)}>{isRtl ? conditionLabels[key] : key}</button>)}
          </div></fieldset>}
        <label className="block">{extend ? label('Reason for extension *','سبب التمديد *') : condition === 'Damaged' ? label('Damage notes *','تفاصيل التلف *') : label('Return notes','ملاحظات الإرجاع')}
          <textarea className="trackora-field rounded-2xl block w-full mt-1 p-3" maxLength={1000} rows={2} value={notes} onChange={e=>setNotes(e.target.value)} />
        </label>
        {!extend && <LoanSignature label={label('Return signature *','توقيع الإرجاع *')} clear={t('clearSignature')} onChange={setSignature} />}
      </div>
      <div className="trackora-modal-bar p-4 pb-safe border-t">
        {error && <p role="alert" className="text-sm mb-2 text-[var(--m3-error)]">{error}</p>}
        <div className="flex justify-end gap-2"><button type="button" className="trackora-btn-surface rounded-full px-4 min-h-12" onClick={onClose}>{t('cancel')}</button>
          <button type="button" className="trackora-btn-primary rounded-full px-4 min-h-12" onClick={submit}>{extend ? t('extendLoan') : label('Confirm return','تأكيد الإرجاع')}</button></div>
      </div>
    </div>
  </div>;
}
