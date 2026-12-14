import React, { useState, useRef } from 'react';
import { useBackLayer } from '../utils/nativeAndroid';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';
import { Check, ShieldCheck, QrCode, ClipboardCheck, ArrowRight, ArrowLeft } from 'lucide-react';

const steps = [
  {
    key: 'scan',
    titleEn: 'Scan Barcode & Register',
    titleAr: 'مسح الباركود وتسجيل المعدات',
    subtitleEn: 'Capture hardware instantly with your camera',
    subtitleAr: 'التقط الأجهزة فوراً بالكاميرا',
    detailEn: 'Scan asset tags or serial numbers to catalog laptops, servers, and peripherals in seconds with automatic form parsing.',
    detailAr: 'امسح وسوم الأجهزة أو الأرقام التسلسلية لفهرسة الحواسيب والخوادم في ثوانٍ مع تحليل تلقائي للبيانات.',
  },
  {
    key: 'custody',
    titleEn: 'Assign with Signed Custody',
    titleAr: 'تسهيل التسليم بالتوقيع الرقمي',
    subtitleEn: 'Secure handovers with verifiable signatures',
    subtitleAr: 'توثيق العهد بسلامة وتواقيع رقمية معتمدة',
    detailEn: 'Assign equipment to employees with department tracking, handover condition checklists, and touch-screen digital signatures.',
    detailAr: 'تعيين المعدات للموظفين مع تتبع الأقسام، فحوصات الحالة عند التسليم، وتواقيع رقمية عبر الشاشة.',
  },
  {
    key: 'audit',
    titleEn: 'Scan Location & Audit',
    titleAr: 'جرد المواقع ومراجعة التناقضات',
    subtitleEn: 'Verify room inventories effortlessly',
    subtitleAr: 'تحقق من مخزون الغرف والمواقع بكل سهولة',
    detailEn: 'Walk storage zones and rooms, scan tags, review verified counts, and flag wrong-location discrepancies in real time.',
    detailAr: 'قم بزيارة غرف التخزين، امسح الوسوم، راجع العد المعتمد، وحدد المواقع الخاطئة في الوقت الفعلي.',
  },
  {
    key: 'sync',
    titleEn: 'Secure Cloud Sync & Google',
    titleAr: 'المزامنة السحابية وحساب جوجل',
    subtitleEn: 'Work offline with encrypted backups',
    subtitleAr: 'اعمل بدون إنترنت مع نسخ مشفرة وآمنة',
    detailEn: 'Your offline inventory works instantly, automatically syncing to your private owner-scoped Firestore records and Google backups when connected.',
    detailAr: 'يعمل مخزونك المحلي فوراً دون إنترنت، ويسام بشكل آمن مع حسابك الخاص وسجلاتك السحابية عند الاتصال.',
  },
] as const;

interface FirstRunGuideProps {
  isOpen?: boolean;
  onClose?: () => void;
}

export function FirstRunGuide({ isOpen: propIsOpen, onClose: propOnClose }: FirstRunGuideProps) {
  const { isRtl } = useLanguage();
  const [internalOpen, setInternalOpen] = useState(() => {
    if (propIsOpen !== undefined) return propIsOpen;
    try {
      return localStorage.getItem('trackora.firstRunGuide.v1') !== 'done';
    } catch {
      return true;
    }
  });

  const isOpen = propIsOpen !== undefined ? propIsOpen : internalOpen;
  const [index, setIndex] = useState(0);
  const dialogRef = useRef<HTMLElement>(null);

  const finish = () => {
    try {
      localStorage.setItem('trackora.firstRunGuide.v1', 'done');
    } catch {
      // Keep session usable
    }
    if (propOnClose) {
      propOnClose();
    } else {
      setInternalOpen(false);
    }
  };

  useBackLayer(isOpen, 100, () => (index > 0 ? setIndex(index - 1) : finish()));
  useFocusTrap(isOpen, dialogRef, finish);

  if (!isOpen) return null;

  const currentStep = steps[index];
  const title = isRtl ? currentStep.titleAr : currentStep.titleEn;
  const subtitle = isRtl ? currentStep.subtitleAr : currentStep.subtitleEn;
  const detail = isRtl ? currentStep.detailAr : currentStep.detailEn;

  return (
    <div
      className="fixed inset-0 z-50 grid place-items-center bg-black/60 backdrop-blur-xs p-4 sm:p-6"
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      <section
        ref={dialogRef}
        tabIndex={-1}
        role="dialog"
        aria-modal="true"
        aria-labelledby="trackora-guide-title"
        className="trackora-sheet-enter w-full max-w-lg rounded-[32px] bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] p-6 sm:p-8 shadow-2xl outline-none border border-[var(--m3-outline-variant)] flex flex-col justify-between"
      >
        {/* Header: Trackora Logo & Progress */}
        <div className="flex items-center justify-between pb-6 border-b border-[var(--m3-outline-variant)]/40">
          <div className="flex items-center gap-3">
            <div
              className="w-10 h-10 rounded-2xl flex items-center justify-center shadow-sm shrink-0"
              style={{ backgroundColor: 'var(--trackora-brand-fill, #0B57D0)' }}
              aria-hidden="true"
            >
              <svg className="w-6 h-6" viewBox="0 0 32 32" fill="none">
                <rect x="6.5" y="7.5" width="16.5" height="3.2" rx="1.2" fill="#FFFFFF" />
                <rect x="12.6" y="12.2" width="2.1" height="12.5" rx="1" fill="#FFFFFF" />
                <rect x="16" y="12.2" width="2.9" height="12.5" rx="1" fill="#FFFFFF" />
                <path
                  d="M21 5.5H25A1.5 1.5 0 0 1 26.5 7V11"
                  stroke="#22D3EE"
                  strokeWidth="2.3"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                />
              </svg>
            </div>
            <div>
              <h2 className="text-sm font-bold tracking-tight">Trackora Enterprise</h2>
              <p className="text-xs text-[var(--m3-on-surface-variant)] tabular-nums">
                {isRtl ? `الخطوة ${index + 1} من ${steps.length}` : `Step ${index + 1} of ${steps.length}`}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={finish}
            className="min-h-[36px] px-3 rounded-full text-xs font-semibold text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-container)] transition-colors"
          >
            {isRtl ? 'تخطي الجولة' : 'Skip tour'}
          </button>
        </div>

        {/* Animated App UI Miniature Illustration */}
        <div className="my-6 py-6 px-4 rounded-2xl bg-[var(--m3-surface)] border border-[var(--m3-outline-variant)]/60 relative overflow-hidden flex items-center justify-center min-h-[160px]">
          {currentStep.key === 'scan' && (
            <div className="w-full max-w-xs space-y-3">
              <div className="flex items-center justify-between text-xs text-[var(--m3-on-surface-variant)] px-1">
                <span className="font-mono flex items-center gap-1.5"><QrCode size={14} className="text-[var(--m3-primary)]" /> CAMERA_VIEWFINDER</span>
                <span className="text-emerald-600 dark:text-emerald-400 font-semibold flex items-center gap-1"><Check size={12} /> Ready</span>
              </div>
              <div className="h-24 rounded-xl bg-[var(--m3-surface-container-high)] border-2 border-dashed border-[var(--m3-primary)]/40 relative flex items-center justify-center overflow-hidden">
                <div className="absolute inset-x-0 h-0.5 bg-cyan-400 motion-safe:animate-pulse shadow-[0_0_8px_rgba(34,211,238,0.8)]" style={{ top: '45%' }} />
                <div className="text-center px-4">
                  <p className="text-xs font-mono font-bold text-[var(--m3-on-surface)]">TAG-101 · 00123AB</p>
                  <p className="text-[11px] text-[var(--m3-on-surface-variant)] mt-0.5">Lenovo ThinkPad X1 Carbon</p>
                </div>
              </div>
            </div>
          )}

          {currentStep.key === 'custody' && (
            <div className="w-full max-w-xs space-y-2.5">
              <div className="flex items-center justify-between text-xs text-[var(--m3-on-surface-variant)] px-1">
                <span className="font-semibold text-[var(--m3-on-surface)]">Handover & Custody</span>
                <span className="text-[11px] px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-600 dark:text-emerald-400">Signed</span>
              </div>
              <div className="p-3 rounded-xl bg-[var(--m3-surface-container-high)] border border-[var(--m3-outline-variant)] space-y-2 text-xs">
                <div className="flex items-center justify-between">
                  <span className="text-[var(--m3-on-surface-variant)]">Recipient:</span>
                  <span className="font-semibold text-[var(--m3-on-surface)]">Alice Smith (Engineering)</span>
                </div>
                <div className="flex items-center justify-between">
                  <span className="text-[var(--m3-on-surface-variant)]">Condition:</span>
                  <span className="text-emerald-600 font-medium">Excellent (5/5)</span>
                </div>
                <div className="pt-1.5 border-t border-[var(--m3-outline-variant)] flex items-center justify-between font-mono text-[10px] text-[var(--m3-on-surface-variant)]">
                  <span>Signed: A. Smith</span>
                  <span className="text-[var(--m3-primary)]">Verified 🔒</span>
                </div>
              </div>
            </div>
          )}

          {currentStep.key === 'audit' && (
            <div className="w-full max-w-xs space-y-2.5">
              <div className="flex items-center justify-between text-xs text-[var(--m3-on-surface-variant)] px-1">
                <span className="font-semibold flex items-center gap-1.5"><ClipboardCheck size={14} className="text-[var(--m3-primary)]" /> Room 204 Audit</span>
                <span className="text-xs font-mono">12 / 12 Scanned</span>
              </div>
              <div className="p-3 rounded-xl bg-[var(--m3-surface-container-high)] border border-[var(--m3-outline-variant)] space-y-2 text-xs">
                <div className="w-full bg-[var(--m3-surface)] rounded-full h-2 overflow-hidden">
                  <div className="bg-[var(--m3-primary)] h-full rounded-full" style={{ width: '100%' }} />
                </div>
                <div className="flex items-center justify-between text-[11px] text-amber-600 dark:text-amber-400">
                  <span>⚠ 1 wrong-location discrepancy</span>
                  <span className="font-medium underline cursor-pointer">Resolve</span>
                </div>
              </div>
            </div>
          )}

          {currentStep.key === 'sync' && (
            <div className="w-full max-w-xs space-y-2.5">
              <div className="flex items-center justify-between text-xs text-[var(--m3-on-surface-variant)] px-1">
                <span className="font-semibold flex items-center gap-1.5"><ShieldCheck size={14} className="text-emerald-600" /> Cloud & Offline</span>
                <span className="text-xs text-emerald-600 font-medium">Synced</span>
              </div>
              <div className="p-3 rounded-xl bg-[var(--m3-surface-container-high)] border border-[var(--m3-outline-variant)] space-y-2 text-xs">
                <div className="flex items-center justify-between">
                  <span className="text-[var(--m3-on-surface-variant)]">Storage Mode:</span>
                  <span className="font-semibold text-[var(--m3-on-surface)]">Private Owner Uid</span>
                </div>
                <div className="flex items-center justify-between">
                  <span className="text-[var(--m3-on-surface-variant)]">Offline Outbox:</span>
                  <span className="font-mono text-emerald-600">0 pending</span>
                </div>
              </div>
            </div>
          )}
        </div>

        {/* Content Section */}
        <div className="space-y-3" aria-live="polite">
          <h3 id="trackora-guide-title" className="text-xl sm:text-2xl font-bold tracking-tight text-[var(--m3-on-surface)]">
            {title}
          </h3>
          <p className="text-sm font-medium text-[var(--m3-primary)]">{subtitle}</p>
          <p className="text-sm text-[var(--m3-on-surface-variant)] leading-relaxed">{detail}</p>
        </div>

        {/* Footer Navigation Controls */}
        <div className="mt-8 flex items-center justify-between pt-4 border-t border-[var(--m3-outline-variant)]/40">
          <div className="flex items-center gap-1.5">
            {steps.map((s, i) => (
              <button
                key={s.key}
                type="button"
                onClick={() => setIndex(i)}
                aria-label={`Go to step ${i + 1}`}
                className={`h-2 rounded-full transition-all ${
                  i === index ? 'w-8 bg-[var(--m3-primary)]' : 'w-2 bg-[var(--m3-outline-variant)]'
                }`}
              />
            ))}
          </div>

          <div className="flex items-center gap-2">
            {index > 0 && (
              <button
                type="button"
                className="min-h-[44px] px-4 rounded-full text-xs font-semibold trackora-btn-surface flex items-center gap-1.5"
                onClick={() => setIndex(index - 1)}
              >
                {isRtl ? <ArrowRight size={14} /> : <ArrowLeft size={14} />}
                <span>{isRtl ? 'السابق' : 'Back'}</span>
              </button>
            )}
            <button
              type="button"
              className="min-h-[44px] rounded-full trackora-btn-primary px-6 text-xs font-semibold flex items-center gap-1.5 shadow-sm"
              onClick={index === steps.length - 1 ? finish : () => setIndex(index + 1)}
            >
              <span>{index === steps.length - 1 ? (isRtl ? 'ابدأ الاستخدام' : 'Get started') : (isRtl ? 'التالي' : 'Next')}</span>
              {index < steps.length - 1 && (isRtl ? <ArrowLeft size={14} /> : <ArrowRight size={14} />)}
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}
