import React, { useRef, useState, useEffect } from 'react';
import { X, Check, RotateCcw, PenTool, ShieldCheck, Laptop, AlertCircle } from 'lucide-react';
import { ITAsset, Department } from '../types/asset';
import { playBeep } from '../utils/audio';
import { useLanguage } from '../i18n/LanguageContext';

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
  const [isDrawing, setIsDrawing] = useState(false);
  const [hasSignature, setHasSignature] = useState(false);

  const [employeeName, setEmployeeName] = useState('');
  const [employeeEmail, setEmployeeEmail] = useState('');
  const [department, setDepartment] = useState<Department>('IT & Infrastructure');
  const [condition, setCondition] = useState<'Brand New' | 'Excellent' | 'Good' | 'Fair'>('Excellent');
  const [notes, setNotes] = useState('');
  const [formError, setFormError] = useState<string | null>(null);

  // Setup clean white-paper signature pad so ink is always legible on both Light & Dark themes
  useEffect(() => {
    if (!isOpen) return;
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

  const getCoordinates = (
    e: React.PointerEvent<HTMLCanvasElement>
  ) => {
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
      department,
      condition,
      signatureDataUrl,
      notes: notes.trim() || undefined,
    });
    onClose();
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-2 sm:p-4 bg-black/75 backdrop-blur-xl"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="handover-modal-title"
    >
      <div className="w-full max-w-lg trackora-modal-shell rounded-[32px] border flex flex-col max-h-[92vh] overflow-hidden shadow-2xl">
        {/* Header */}
        <div className="h-16 px-5 trackora-modal-bar border-b flex items-center justify-between gap-2 shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-full bg-blue-500/15 border border-blue-500/30 flex items-center justify-center text-blue-500 shrink-0">
              <ShieldCheck className="w-5 h-5" />
            </div>
            <div className="min-w-0 text-start">
              <h3 id="handover-modal-title" className="font-bold trackora-modal-title text-sm truncate">
                {t('custodyTitle')}
              </h3>
              <p className="text-[11px] trackora-modal-muted truncate">
                {t('custodySubtitle')}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label={t('close')}
            className="w-9 h-9 rounded-full flex items-center justify-center trackora-option-btn shrink-0"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Scrollable Form Body */}
        <div className="p-4 sm:p-5 overflow-y-auto space-y-4 text-xs text-start">
          {formError && (
            <div role="alert" className="trackora-form-error rounded-2xl px-3.5 py-2.5 flex items-center gap-2 text-xs font-medium">
              <AlertCircle className="w-4 h-4 shrink-0" />
              <span>{formError}</span>
            </div>
          )}

          {/* Target Asset Summary */}
          <div className="trackora-modal-card p-3.5 rounded-2xl flex items-center gap-3">
            <div className="w-10 h-10 rounded-2xl bg-blue-500/15 border border-blue-500/30 flex items-center justify-center text-blue-500 shrink-0">
              <Laptop className="w-4 h-4" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2 flex-wrap">
                <span className="font-mono text-xs font-bold text-blue-400">
                  {asset.tag}
                </span>
                {asset.serialNumber && (
                  <span className="text-[10px] trackora-modal-muted font-mono">
                    SN: {asset.serialNumber}
                  </span>
                )}
              </div>
              <div className="trackora-modal-title font-semibold truncate mt-0.5">
                {asset.manufacturer} {asset.model}
              </div>
            </div>
          </div>

          {/* Recipient Inputs */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="handover-name" className="block text-[11px] font-semibold trackora-modal-title mb-1.5">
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
                className="w-full min-h-[44px] rounded-xl px-3.5 py-2 text-sm trackora-field"
              />
            </div>

            <div>
              <label htmlFor="handover-email" className="block text-[11px] font-semibold trackora-modal-title mb-1.5">
                {t('corporateEmail')}
              </label>
              <input
                id="handover-email"
                type="email"
                dir="ltr"
                placeholder={t('emailPlaceholder')}
                value={employeeEmail}
                onChange={(e) => setEmployeeEmail(e.target.value)}
                className="w-full min-h-[44px] rounded-xl px-3.5 py-2 text-sm trackora-field"
              />
            </div>
          </div>

          {/* Inline Department Selector (Replaces native select popup on Samsung Android) */}
          <div className="trackora-modal-card p-3.5 rounded-2xl space-y-2">
            <span id="handover-dept-label" className="block text-[11px] font-semibold trackora-modal-title">
              {t('department')}
            </span>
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
                    className="min-h-[38px] px-3 py-1.5 rounded-xl text-[11px] font-semibold trackora-option-btn"
                  >
                    {t(opt.key)}
                  </button>
                );
              })}
            </div>
          </div>

          {/* Inline Condition Selector */}
          <div className="trackora-modal-card p-3.5 rounded-2xl space-y-2">
            <span id="handover-cond-label" className="block text-[11px] font-semibold trackora-modal-title">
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
                    className="min-h-[40px] px-2.5 py-2 rounded-xl text-[11px] font-semibold flex items-center justify-center gap-1 trackora-option-btn"
                  >
                    {selected && <Check className="w-3.5 h-3.5 shrink-0" />}
                    <span>{t(opt.key)}</span>
                  </button>
                );
              })}
            </div>
          </div>

          {/* Handover Notes */}
          <div>
            <label htmlFor="handover-notes" className="block text-[11px] font-semibold trackora-modal-title mb-1.5">
              {t('handoverNotes')}
            </label>
            <input
              id="handover-notes"
              type="text"
              placeholder={t('handoverNotesPlaceholder')}
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              className="w-full min-h-[42px] rounded-xl px-3.5 py-2 text-xs trackora-field"
            />
          </div>

          {/* Legal Handover Notice */}
          <div className="trackora-modal-card p-3.5 rounded-2xl text-[11px] space-y-1">
            <span className="font-bold trackora-modal-title block">
              {t('custodyTitle')}
            </span>
            <p className="trackora-modal-muted leading-relaxed">
              {t('custodyNotice')}
            </p>
          </div>

          {/* Touch Signature Pad (always crisp paper-white pad + dark ink for Light & Dark readability) */}
          <div>
            <div className="flex items-center justify-between mb-1.5">
              <label className="flex items-center gap-1.5 text-[11px] font-semibold trackora-modal-title">
                <PenTool className="w-3.5 h-3.5 text-blue-500" />
                <span>{t('signaturePrompt')}</span>
              </label>
              <button
                type="button"
                onClick={clearCanvas}
                className="text-[11px] trackora-modal-muted hover:underline flex items-center gap-1"
              >
                <RotateCcw className="w-3 h-3" />
                <span>{t('clearSignature')}</span>
              </button>
            </div>

            <div className="relative border-2 border-dashed border-slate-400/60 rounded-3xl bg-white overflow-hidden h-36 shadow-inner">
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
                <div className="absolute inset-0 pointer-events-none flex items-center justify-center text-slate-500 text-xs italic px-4 text-center">
                  {t('signaturePrompt')}
                </div>
              )}
            </div>
          </div>
        </div>

        {/* Footer Actions */}
        <div className="p-4 trackora-modal-bar border-t flex items-center justify-end gap-2 shrink-0">
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2.5 rounded-full trackora-option-btn text-xs font-semibold transition-colors"
          >
            {t('cancel')}
          </button>
          <button
            type="button"
            onClick={handleConfirm}
            className="px-6 py-2.5 rounded-full bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold flex items-center gap-1.5 shadow-md shadow-blue-500/25 active:scale-95 transition-all"
          >
            <Check className="w-4 h-4" />
            <span>{t('confirmHandover')}</span>
          </button>
        </div>
      </div>
    </div>
  );
};
