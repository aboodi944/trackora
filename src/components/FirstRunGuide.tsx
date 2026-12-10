import { useState } from 'react';
import { LayoutDashboard, Laptop, ScanBarcode, ClipboardCheck, KeyRound, Sparkles, Settings } from 'lucide-react';

const steps = [
  { title: 'Overview', detail: 'See fleet value, stock levels, and asset status at a glance.', Icon: LayoutDashboard, color: 'bg-blue-600' },
  { title: 'Hardware', detail: 'Tap Add Asset to register equipment. Open a record to review specs, maintenance, and custody history.', Icon: Laptop, color: 'bg-indigo-600' },
  { title: 'Scan', detail: 'Scan a barcode or QR code, choose a photo, or enter an asset tag or serial number manually.', Icon: ScanBarcode, color: 'bg-cyan-700' },
  { title: 'Floor Audit', detail: 'Check equipment against your inventory during a room or floor audit.', Icon: ClipboardCheck, color: 'bg-emerald-700' },
  { title: 'Licenses', detail: 'Track software subscriptions, seat counts, and renewal dates.', Icon: KeyRound, color: 'bg-violet-700' },
  { title: 'Plans and ROI', detail: 'Explore the ROI calculator to estimate the value of your asset management workflow.', Icon: Sparkles, color: 'bg-amber-700' },
  { title: 'Settings', detail: 'Choose a language and export a JSON backup. Appearance follows your device.', Icon: Settings, color: 'bg-teal-700' },
] as const;

const seenKey = 'trackora.firstRunGuide.v1';

export function FirstRunGuide() {
  const [open, setOpen] = useState(() => {
    try { return localStorage.getItem(seenKey) !== 'done'; } catch { return true; }
  });
  const [index, setIndex] = useState(0);
  if (!open) return null;
  const { title, detail, Icon, color } = steps[index];
  const finish = () => {
    try { localStorage.setItem(seenKey, 'done'); } catch { /* keep the current session usable */ }
    setOpen(false);
  };
  return (
    <div className="fixed inset-0 z-50 grid place-items-center bg-black/65 p-4">
      <section role="dialog" aria-modal="true" aria-labelledby="trackora-guide-title"
        className="w-full max-w-sm rounded-[28px] bg-[var(--m3-surface-container)] p-6 text-[var(--trackora-heading,#f3f6ff)] shadow-xl">
        <div key={index} className="trackora-screen grid gap-3" aria-live="polite">
          <div className={`grid size-14 place-items-center rounded-2xl text-white ${color}`}><Icon aria-hidden="true" /></div>
          <p className="text-xs text-slate-400">Trackora guide · {index + 1} / {steps.length}</p>
          <h2 id="trackora-guide-title" className="text-2xl font-semibold">{title}</h2>
          <p className="text-sm leading-relaxed">{detail}</p>
        </div>
        <div className="mt-6 flex flex-wrap items-center justify-end gap-2">
          <button type="button" className="min-h-11 px-3" onClick={finish}>Skip</button>
          {index > 0 && <button type="button" className="min-h-11 px-3" onClick={() => setIndex(index - 1)}>Back</button>}
          <button type="button" className="min-h-11 rounded-full bg-blue-600 px-5 text-white"
            onClick={index === steps.length - 1 ? finish : () => setIndex(index + 1)}>
            {index === steps.length - 1 ? 'Get started' : 'Next'}
          </button>
        </div>
      </section>
    </div>
  );
}
