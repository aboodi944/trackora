// Use the asset department when available and allow handover to a new team.
import React, { useRef, useState, useEffect } from 'react';
import { X, Check, RotateCcw, PenTool, ShieldCheck, Laptop, AlertCircle } from 'lucide-react';
import { ITAsset, Department } from '../types/asset';
import { playBeep } from '../utils/audio';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';

interface SignatureModalProps {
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
  isOpen,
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
  const [formError, setFormError] = useState<string | null>(null);

  useEffect(() => {
    if (!isOpen) return;
    setDepartment(asset?.department || '');
    setHasSignature(false);
    setEmployeeName('');
    setEmployeeEmail('');
    setNotes('');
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
  }, [isOpen]);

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
    setHasSignature(true);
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
    const canvas = canvasRef.current;
    const signatureDataUrl = hasSignature && canvas ? canvas.toDataURL('image/png') : '';

    playBeep('success');
    onConfirmHandover({
      assignedTo: employeeName.trim(),
      employeeEmail: employeeEmail.trim(),
      department: department.trim(),
      condition,
      signatureDataUrl,
      notes: notes.trim() || undefined,
    });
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
                id="handover-name"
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
            <input aria-labelledby="handover-dept-label" maxLength={80} className="trackora-field w-full min-h-12 px-3 rounded-2xl" value={department} onChange={e=>setDepartment(e.target.value)} />
            <div role="radiogroup" aria-labelledby="handover-dept-label" className="flex flex-wrap gap-1.5">
              {DEPARTMENT_CHOICES.map((opt) => {
                const selected = department === opt.value;
                return (
                  <button
                    key={opt.value}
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
