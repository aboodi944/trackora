import { useBackLayer, confirmDiscard } from '../utils/nativeAndroid';
import React, { useState, useMemo } from 'react';
import {
  MapPin,
  ScanBarcode,
  Check,
  AlertCircle,
  RefreshCw,
  CheckCircle2,
  Camera,
} from 'lucide-react';
import { ITAsset } from '../types/asset';
import { playBeep } from '../utils/audio';
import confetti from 'canvas-confetti';
import { useLanguage } from '../i18n/LanguageContext';
import { triggerNativeHaptic } from '../utils/nativeAndroid';

const AuditCamera = React.lazy(() => import('./ScannerModal').then(m=>({default:m.ScannerModal})));
type AuditReport = { date:string; location:string; verified:string[]; missing:string[]; mismatches:string[] };
interface AuditsViewProps {
  assets: ITAsset[];
  onCompleteAudit: (verifiedTagIds: string[], location: string) => void;
  onUpdateAssetLocation: (tag: string, newLocation: string) => void;
  scope: string;
}

export const AuditsView: React.FC<AuditsViewProps> = ({
  assets,
  onCompleteAudit,
  onUpdateAssetLocation,
  scope,
}) => {
  const { t, isRtl } = useLanguage();
  const [camera,setCamera] = useState(false);
  const key = 'trackora.audit.history.'+scope;
  const [reports,setReports] = useState<AuditReport[]>(()=>{try { const rows=JSON.parse(localStorage.getItem(key)||'[]');return Array.isArray(rows)?rows:[];} catch{return [];} });
  const locations = useMemo(
    () => Array.from(new Set(assets.map((a) => a.location).filter(Boolean))),
    [assets]
  );

  const [selectedLocation, setSelectedLocation] = useState<string>('');
  const [scannedTags, setScannedTags] = useState<Set<string>>(new Set());
  const [mismatchTags, setMismatchTags] = useState<{ tag: string; originalLocation: string }[]>([]);
  const [inputTag, setInputTag] = useState('');
  const [scanError, setScanError] = useState<string | null>(null);
  const [isFinished, setIsFinished] = useState(false);

  const activeLocation = selectedLocation && locations.includes(selectedLocation)
    ? selectedLocation
    : '';

  const expectedAssets = activeLocation
    ? assets.filter((a) => a.location === activeLocation)
    : assets;

  const handleResetSession = () => {
    setScannedTags(new Set());
    setMismatchTags([]);
    setScanError(null);
    setIsFinished(false);
  };

  useBackLayer(camera, 51, () => setCamera(false));
  useBackLayer(isFinished || !!selectedLocation || scannedTags.size>0 || !!inputTag, 30, () => {
    if (!isFinished && (scannedTags.size || inputTag) && !confirmDiscard(isRtl)) return;
    handleResetSession();setSelectedLocation('');setInputTag('');
  });
  const handleScanTag = (tagInput: string) => {
    const cleanTag = tagInput.trim().toUpperCase();
    if (!cleanTag || isFinished) return '';
    setScanError(null);

    const matches = assets.filter(
      (a) => a.tag.toUpperCase() === cleanTag || a.serialNumber.toUpperCase() === cleanTag
    );

    const matchedAsset = matches.length === 1 ? matches[0] : undefined;
    if (!matchedAsset) {
      playBeep('error');
      const msg = matches.length ? (isRtl?'رمز مكرر':'Ambiguous identifier') : t('unregisteredTag');
      setScanError(cleanTag+' · '+msg); return cleanTag+' · '+msg;
    }

    if (scannedTags.has(matchedAsset.tag)) return matchedAsset.tag+' · '+(isRtl?'مسجل مسبقاً':'Already counted');
    if (!activeLocation || matchedAsset.location === activeLocation) {
      playBeep('success');
      setScannedTags((prev) => new Set([...prev, matchedAsset.tag]));
    } else {
      playBeep('warning');
      if (!mismatchTags.some((m) => m.tag === matchedAsset.tag)) {
        setMismatchTags((prev) => [
          ...prev,
          { tag: matchedAsset.tag, originalLocation: matchedAsset.location },
        ]);
      }
      setScannedTags((prev) => new Set([...prev, matchedAsset.tag]));
    }

    setInputTag('');
    return matchedAsset.tag+' · '+(activeLocation && matchedAsset.location !== activeLocation ? (isRtl?'موقع مختلف':'Wrong location') : (isRtl?'تم التحقق':'Verified'));
  };

  const handleReconcileMismatch = (tag: string) => {
    if (!activeLocation || isFinished || !window.confirm((isRtl?'نقل الأصل؟ ':'Move asset? ')+tag+' → '+activeLocation)) return;
    try {onUpdateAssetLocation(tag,activeLocation);}catch(err){setScanError(err instanceof Error?err.message:'Move failed');return;}
    setMismatchTags((prev) => prev.filter((m) => m.tag !== tag));
    playBeep('success');
  };

  const handleFinishSession = () => {
    if (isFinished) return;
    const verified = expectedAssets.filter(a=>scannedTags.has(a.tag)).map(a=>a.tag);
    const report = {date:new Date().toISOString(),location:activeLocation,verified,missing:expectedAssets.filter(a=>!scannedTags.has(a.tag)).map(a=>a.tag),mismatches:mismatchTags.map(m=>m.tag+' · '+m.originalLocation)};
    const next = [report,...reports];
    try {localStorage.setItem(key,JSON.stringify(next));} catch {setScanError(isRtl?'تعذر حفظ التقرير':'Report could not be saved. Check storage.');return;}
    try {onCompleteAudit(verified,activeLocation);}catch(err){
      localStorage.setItem(key,JSON.stringify(reports));setScanError(err instanceof Error?err.message:'Audit could not be saved');return;
    }
    setReports(next);
    setIsFinished(true);
    playBeep('success');
    const prefersReducedMotion =
      typeof window !== 'undefined' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (!prefersReducedMotion) {
      confetti({
        particleCount: 55,
        spread: 65,
        origin: { y: 0.65 },
      });
    }

  };

  const verifiedCount = expectedAssets.filter((a) => scannedTags.has(a.tag)).length;
  const missingCount = Math.max(0, expectedAssets.length - verifiedCount);

  return (
    <div
      className="flex-1 overflow-y-auto px-4 py-4 pb-6"
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      <div className="mx-auto max-w-5xl space-y-4">
        {camera && <React.Suspense fallback={<p>…</p>}><AuditCamera isOpen assets={assets} onClose={()=>setCamera(false)} onAuditScan={handleScanTag} onSelectAsset={()=>{}} onQuickCheckIn={()=>{}} onQuickCheckOut={()=>{}} onAddNewWithSerial={()=>{}} /></React.Suspense>}
        {reports.length>0 && <details className="trackora-card rounded-3xl p-4"><summary className="cursor-pointer font-semibold">{isRtl?'سجل الجرد على هذا الجهاز':'Audit history on this device'} ({reports.length})</summary>
          {reports.map(r=><details key={r.date} className="py-3 text-sm break-words"><summary className="cursor-pointer">{new Date(r.date).toLocaleString()} · {r.location || (isRtl?'الكل':'All')} · {r.verified.length}/{r.verified.length+r.missing.length}</summary>
          <p>{isRtl?'مفقود':'Missing'} · {r.missing.join(', ') || '—'}</p><p>{isRtl?'موقع مختلف':'Location mismatch'} · {r.mismatches.join(', ') || '—'}</p><p>{isRtl?'تم التحقق':'Verified'} · {r.verified.join(', ') || '—'}</p></details>)}
        </details>}
        {/* Audit Zone Selector & Live Counters */}
        <section className="trackora-card rounded-3xl p-4 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <div>
              <h2 className="text-base font-semibold text-[var(--m3-on-surface)]">
                {t('auditTitle')}
              </h2>
              <p className="text-xs text-[var(--m3-on-surface-variant)] mt-0.5">
                {t('auditSubtitle')}
              </p>
            </div>
            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                if (!isFinished) setCamera(true);
              }}
              disabled={isFinished} aria-label={t('scanWithCamera')}
              className="min-h-[48px] trackora-btn-tonal rounded-full px-4 py-2 text-xs font-semibold flex items-center gap-1.5 shrink-0"
            >
              <Camera className="w-4 h-4" aria-hidden="true" />
              <span className="hidden sm:inline">{t('scanWithCamera')}</span>
            </button>
          </div>

          {/* Zone Chips */}
          <div className="space-y-1.5">
            <div className="flex items-center gap-1.5 text-xs font-medium text-[var(--m3-on-surface-variant)]">
              <MapPin className="w-3.5 h-3.5 text-[var(--m3-primary)]" aria-hidden="true" />
              <span>{t('targetZone')}</span>
            </div>
            <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar py-0.5">
              <button
                type="button"
                aria-pressed={activeLocation === ''}
                onClick={() => {
                  setSelectedLocation('');
                  handleResetSession();
                }}
                className={`min-h-[48px] px-4 py-2 rounded-full text-xs font-medium whitespace-nowrap shrink-0 transition-colors ${
                  activeLocation === ''
                    ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                    : 'bg-[var(--m3-surface-container)] text-[var(--m3-on-surface-variant)]'
                }`}
              >
                {t('allZones')}
              </button>
              {locations.map((loc) => (
                <button
                  key={loc}
                  type="button"
                  aria-pressed={activeLocation === loc}
                  onClick={() => {
                    setSelectedLocation(loc);
                    handleResetSession();
                  }}
                  className={`min-h-[48px] px-4 py-2 rounded-full text-xs font-medium whitespace-nowrap shrink-0 transition-colors ${
                    activeLocation === loc
                      ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                      : 'bg-[var(--m3-surface-container)] text-[var(--m3-on-surface-variant)]'
                  }`}
                >
                  {loc}
                </button>
              ))}
            </div>
          </div>

          {/* Live Counters */}
          <div className="grid grid-cols-3 gap-2 pt-1">
            <div className="rounded-2xl bg-[var(--m3-surface-container)] p-3 text-center">
              <span className="text-[11px] font-medium text-[var(--m3-on-surface-variant)] block">
                {t('expected')}
              </span>
              <span className="text-lg font-bold text-[var(--m3-on-surface)] tabular-nums">
                {expectedAssets.length}
              </span>
            </div>
            <div className="rounded-2xl trackora-tone-success p-3 text-center">
              <span className="text-[11px] font-medium block">{t('verified')}</span>
              <span className="text-lg font-bold tabular-nums">{verifiedCount}</span>
            </div>
            <div className="rounded-2xl trackora-tone-amber p-3 text-center">
              <span className="text-[11px] font-medium block">{t('unverified')}</span>
              <span className="text-lg font-bold tabular-nums">{missingCount}</span>
            </div>
          </div>
        </section>

        {scanError && (
          <div role="alert" className="trackora-form-error rounded-2xl px-4 py-3 flex items-center gap-2 text-xs font-medium">
            <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
            <span>{scanError}</span>
          </div>
        )}

        {/* Quick Tag / Serial Verify Input */}
        <div className="flex items-center gap-2">
          <input
            type="text"
            dir="auto"
            placeholder="TAG / SN"
            aria-label="TAG / SN"
            value={inputTag}
            onChange={(e) => setInputTag(e.target.value)}
            onKeyDown={(e) => e.key === 'Enter' && handleScanTag(inputTag)}
            className="flex-1 min-w-0 min-h-[48px] trackora-field rounded-full px-4 py-2.5 text-sm font-mono uppercase"
          />
          <button
            type="button"
            onClick={() => handleScanTag(inputTag)}
            className="trackora-btn-primary rounded-full px-5 py-2.5 text-sm font-semibold flex items-center gap-1.5 shrink-0"
          >
            <ScanBarcode className="w-4 h-4" aria-hidden="true" />
            <span>{t('verify')}</span>
          </button>
        </div>

        {/* Location Discrepancies */}
        {mismatchTags.length > 0 && (
          <div className="trackora-tone-amber rounded-3xl p-4 space-y-2.5 border border-[var(--m3-outline-variant)]">
            <div className="flex items-center gap-2 text-xs font-semibold">
              <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>Location Mismatch ({mismatchTags.length})</span>
            </div>
            <div className="space-y-2">
              {mismatchTags.map((m) => (
                <div
                  key={m.tag}
                  className="flex items-center justify-between bg-[var(--m3-surface-container-low)] text-[var(--m3-on-surface)] p-3 rounded-2xl gap-2"
                >
                  <div className="min-w-0 truncate text-xs">
                    <span className="font-mono font-bold text-[var(--m3-primary)]">{m.tag}</span>
                    <span className="text-[var(--m3-on-surface-variant)] ms-2">({m.originalLocation})</span>
                  </div>
                  <button
                    type="button"
                    onClick={() => handleReconcileMismatch(m.tag)}
                    className="min-h-[48px] px-4 py-2 rounded-full trackora-btn-tonal text-xs font-semibold shrink-0"
                  >
                    {isRtl?'نقل':'Move'}
                  </button>
                </div>
              ))}
            </div>
          </div>
        )}

        {/* Expected Hardware Checklist */}
        <section className="space-y-2">
          <div className="flex items-center justify-between px-1">
            <h3 className="text-sm font-semibold text-[var(--m3-on-surface)]">
              {t('expected')} ({expectedAssets.length})
            </h3>
            {(isFinished || scannedTags.size > 0) && (
              <button
                type="button"
                onClick={handleResetSession}
                className="min-h-[48px] px-3 rounded-full text-xs font-medium text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)] flex items-center gap-1"
              >
                <RefreshCw className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Reset</span>
              </button>
            )}
          </div>

          {expectedAssets.length === 0 ? (
            <div className="trackora-card rounded-3xl p-8 text-center text-xs text-[var(--m3-on-surface-variant)]">
              {t('noAssetsTitle')}
            </div>
          ) : (
            <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
              {expectedAssets.map((asset) => {
                const isVerified = scannedTags.has(asset.tag);
                return (
                  <button
                    key={asset.id}
                    type="button"
                    onClick={() => handleScanTag(asset.tag)}
                    className={`w-full min-h-[64px] px-4 py-3 flex items-center justify-between gap-3 text-start transition-colors ${
                      isVerified
                        ? 'bg-[var(--m3-tone-success-bg)]/50'
                        : 'hover:bg-[var(--m3-surface-container)]'
                    }`}
                  >
                    <div className="flex items-center gap-3 min-w-0">
                      <div
                        className={`w-8 h-8 rounded-full flex items-center justify-center shrink-0 ${
                          isVerified
                            ? 'bg-emerald-600 text-white'
                            : 'border-2 border-[var(--m3-outline)]'
                        }`}
                      >
                        {isVerified && <Check className="w-4 h-4 stroke-[2.5]" aria-hidden="true" />}
                      </div>

                      <div className="min-w-0">
                        <div className="text-sm font-semibold text-[var(--m3-on-surface)] truncate">
                          {asset.manufacturer} {asset.model}
                        </div>
                        <div className="text-xs text-[var(--m3-on-surface-variant)] flex items-center gap-1.5 mt-0.5 truncate">
                          <span className="font-mono font-medium text-[var(--m3-primary)]">
                            {asset.tag}
                          </span>
                          {asset.location && (
                            <>
                              <span>·</span>
                              <span className="truncate">{asset.location}</span>
                            </>
                          )}
                        </div>
                      </div>
                    </div>

                    <span
                      className={`text-xs px-2.5 py-1 rounded-full font-semibold shrink-0 ${
                        isVerified ? 'trackora-tone-success' : 'trackora-tone-neutral'
                      }`}
                    >
                      {isVerified ? t('verified') : t('unverified')}
                    </span>
                  </button>
                );
              })}
            </div>
          )}
        </section>

        {/* Complete Audit CTA */}
        {expectedAssets.length > 0 && (
          <button
            type="button"
            onClick={handleFinishSession}
            disabled={isFinished || !expectedAssets.length}
            className="w-full min-h-[48px] rounded-full trackora-btn-primary px-6 py-3 text-sm font-semibold flex items-center justify-center gap-2 disabled:opacity-60"
          >
            <CheckCircle2 className="w-5 h-5" aria-hidden="true" />
            <span>{isFinished ? t('auditCompleted') : t('completeAudit')}</span>
          </button>
        )}
      </div>
    </div>
  );
};
