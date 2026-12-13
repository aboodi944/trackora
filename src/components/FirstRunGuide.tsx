import { useBackLayer } from '../utils/nativeAndroid';
import { useState, useRef } from 'react';
import { Home, Laptop, ClipboardCheck, LayoutGrid } from 'lucide-react';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';

const steps = [
  {
    title: 'Home',
    detail: 'Check your fleet total, book value, status summary, and scan or add hardware quickly.',
    Icon: Home,
  },
  {
    title: 'Assets',
    detail: 'Search, filter, and open any device to review specs, custody history, labels, and repairs.',
    Icon: Laptop,
  },
  {
    title: 'Audits',
    detail: 'Verify rooms and storage zones with live barcode or serial checks.',
    Icon: ClipboardCheck,
  },
  {
    title: 'More',
    detail: 'Manage software licenses, ROI plans, backups, and language preferences.',
    Icon: LayoutGrid,
  },
] as const;

const seenKey = 'trackora.firstRunGuide.v1';

export function FirstRunGuide() {
  const { isRtl } = useLanguage();
  const [open, setOpen] = useState(() => {
    try {
      return localStorage.getItem(seenKey) !== 'done';
    } catch {
      return true;
    }
  });
  const [index, setIndex] = useState(0);
  const dialogRef = useRef<HTMLElement>(null);

  const finish = () => {
    try {
      localStorage.setItem(seenKey, 'done');
    } catch {
      // Keep the current session usable
    }
    setOpen(false);
  };

  useBackLayer(open, 100, () => index ? setIndex(index-1) : finish());
  useFocusTrap(open, dialogRef, finish);

  if (!open) return null;

  const { title, detail, Icon } = steps[index];

  return (
    <div
      className="fixed inset-0 z-50 grid place-items-center bg-[var(--m3-scrim)] p-4"
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      <section
        ref={dialogRef}
        tabIndex={-1}
        role="dialog"
        aria-modal="true"
        aria-labelledby="trackora-guide-title"
        className="trackora-sheet-enter w-full max-w-sm rounded-[28px] trackora-modal-card p-6 shadow-xl outline-none"
      >
        <div key={index} className="trackora-screen grid gap-3" aria-live="polite">
          <div className="grid size-12 place-items-center rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)]">
            <Icon size={22} aria-hidden="true" />
          </div>
          <p className="text-xs text-[var(--m3-on-surface-variant)] tabular-nums">
            Trackora guide · {index + 1} / {steps.length}
          </p>
          <h2 id="trackora-guide-title" className="text-xl font-semibold text-[var(--m3-on-surface)]">
            {title}
          </h2>
          <p className="text-sm text-[var(--m3-on-surface-variant)] leading-relaxed">{detail}</p>
        </div>
        <div className="mt-6 flex flex-wrap items-center justify-end gap-2">
          <button
            type="button"
            className="min-h-[48px] px-4 rounded-full text-xs font-semibold text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-container)]"
            onClick={finish}
          >
            Skip
          </button>
          {index > 0 && (
            <button
              type="button"
              className="min-h-[48px] px-4 rounded-full text-xs font-semibold trackora-btn-surface"
              onClick={() => setIndex(index - 1)}
            >
              Back
            </button>
          )}
          <button
            type="button"
            className="min-h-[48px] rounded-full trackora-btn-primary px-6 text-xs font-semibold"
            onClick={index === steps.length - 1 ? finish : () => setIndex(index + 1)}
          >
            {index === steps.length - 1 ? 'Get started' : 'Next'}
          </button>
        </div>
      </section>
    </div>
  );
}
