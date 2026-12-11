import React, { useState, useEffect } from 'react';
import { X, ClipboardCheck, CheckCircle2, AlertCircle, MapPin, Scan, Check, RefreshCw } from 'lucide-react';
import { ITAsset } from '../types/asset';
import { playBeep } from '../utils/audio';
import confetti from 'canvas-confetti';
import { useLanguage } from '../i18n/LanguageContext';

interface AuditModeModalProps {
  isOpen: boolean;
  onClose: () => void;
  assets: ITAsset[];
  onCompleteAudit: (verifiedTagIds: string[], location: string) => void;
  onUpdateAssetLocation: (tag: string, newLocation: string) => void;
}

export const AuditModeModal: React.FC<AuditModeModalProps> = ({
  isOpen,
  onClose,
  assets,
  onCompleteAudit,
  onUpdateAssetLocation,
}) => {
  const { t, isRtl } = useLanguage();
  const locations = Array.from(new Set(assets.map((a) => a.location))).filter(Boolean);
  const [selectedLocation, setSelectedLocation] = useState<string>(() => locations[0] || '');

  useEffect(() => {
    if (!selectedLocation && locations.length > 0) {
      setSelectedLocation(locations[0]);
    }
  }, [locations, selectedLocation]);

  const expectedAssets = selectedLocation
    ? assets.filter((a) => a.location === selectedLocation)
    : assets;

  const [scannedTags, setScannedTags] = useState<Set<string>>(new Set());
  const [mismatchTags, setMismatchTags] = useState<{ tag: string; originalLocation: string }[]>([]);
  const [inputTag, setInputTag] = useState('');
  const [scanError, setScanError] = useState<string | null>(null);
  const [isFinished, setIsFinished] = useState(false);

  if (!isOpen) return null;

  const handleScanTag = (tagInput: string) => {
    const cleanTag = tagInput.trim().toUpperCase();
    if (!cleanTag) return;
    setScanError(null);

    const matchedAsset = assets.find(
      (a) => a.tag.toUpperCase() === cleanTag || a.serialNumber.toUpperCase() === cleanTag
    );

    if (!matchedAsset) {
      playBeep('error');
      setScanError(`${cleanTag}: ${t('unregisteredTag')}`);
      return;
    }

    if (!selectedLocation || matchedAsset.location === selectedLocation) {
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
  };

  const handleReconcileMismatch = (tag: string) => {
    if (!selectedLocation) return;
    onUpdateAssetLocation(tag, selectedLocation);
    setMismatchTags((prev) => prev.filter((m) => m.tag !== tag));
    playBeep('success');
  };

  const handleFinishSession = () => {
    setIsFinished(true);
    playBeep('success');
    const prefersReducedMotion =
      typeof window !== 'undefined' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (!prefersReducedMotion) {
      confetti({
        particleCount: 60,
        spread: 65,
        origin: { y: 0.6 },
      });
    }
    onCompleteAudit(Array.from(scannedTags), selectedLocation);
  };

  const handleResetSession = () => {
    setScannedTags(new Set());
    setMismatchTags([]);
    setScanError(null);
    setIsFinished(false);
  };

  const verifiedCount = expectedAssets.filter((a) => scannedTags.has(a.tag)).length;
  const missingCount = Math.max(0, expectedAssets.length - verifiedCount);

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="audit-modal-title"
    >
      <div className="w-full max-w-xl trackora-modal-shell rounded-t-[28px] sm:rounded-[28px] border flex flex-col max-h-[92dvh] overflow-hidden shadow-xl">
        <div className="h-14 px-4 trackora-modal-bar border-b flex items-center justify-between shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
              <ClipboardCheck className="w-5 h-5" aria-hidden="true" />
            </div>
            <h3 id="audit-modal-title" className="font-semibold trackora-modal-title text-sm truncate">
              {t('auditTitle')}
            </h3>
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

        <div className="p-4 sm:p-5 overflow-y-auto overscroll-contain space-y-4 text-xs text-start flex-1 min-h-0">
          <div className="trackora-modal-card p-4 rounded-3xl space-y-3">
            <div className="flex items-start gap-2.5">
              <MapPin className="w-4 h-4 text-[var(--m3-primary)] shrink-0 mt-0.5" aria-hidden="true" />
              <div className="min-w-0 flex-1 space-y-2">
                <span className="text-xs trackora-modal-muted block">{t('targetZone')}</span>
                {locations.length > 0 ? (
                  <div className="flex flex-wrap gap-1.5">
                    {locations.map((loc) => (
                      <button
                        key={loc}
                        type="button"
                        aria-pressed={selectedLocation === loc}
                        onClick={() => {
                          setSelectedLocation(loc);
                          handleResetSession();
                        }}
                        className="min-h-[38px] px-3.5 py-1.5 rounded-full text-xs font-medium trackora-option-btn"
                      >
                        {loc}
                      </button>
                    ))}
                  </div>
                ) : (
                  <p className="text-xs trackora-modal-muted">{t('noAssetsTitle')}</p>
                )}
              </div>
            </div>

            <div className="grid grid-cols-3 gap-2">
              <div className="trackora-modal-card-alt px-3 py-2.5 rounded-2xl text-center">
                <span className="text-[11px] trackora-modal-muted block">{t('expected')}</span>
                <span className="text-sm font-bold trackora-modal-title tabular-nums">
                  {expectedAssets.length}
                </span>
              </div>
              <div className="trackora-tone-success px-3 py-2.5 rounded-2xl text-center">
                <span className="text-[11px] block">{t('verified')}</span>
                <span className="text-sm font-bold tabular-nums">{verifiedCount}</span>
              </div>
              <div className="trackora-tone-amber px-3 py-2.5 rounded-2xl text-center">
                <span className="text-[11px] block">{t('unverified')}</span>
                <span className="text-sm font-bold tabular-nums">{missingCount}</span>
              </div>
            </div>
          </div>

          {scanError && (
            <div role="alert" className="trackora-form-error rounded-2xl px-4 py-3 flex items-center gap-2 text-xs font-medium">
              <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>{scanError}</span>
            </div>
          )}

          <div className="flex items-center gap-2">
            <input
              type="text"
              placeholder="TAG / SN"
              value={inputTag}
              onChange={(e) => setInputTag(e.target.value)}
              onKeyDown={(e) => e.key === 'Enter' && handleScanTag(inputTag)}
              className="flex-1 min-h-[48px] trackora-field rounded-full px-4 py-2 text-sm font-mono uppercase"
            />
            <button
              type="button"
              onClick={() => handleScanTag(inputTag)}
              className="min-h-[48px] px-5 trackora-btn-primary text-xs font-semibold rounded-full flex items-center gap-1.5 shrink-0"
            >
              <Scan className="w-4 h-4" aria-hidden="true" />
              <span>{t('verify')}</span>
            </button>
          </div>

          {mismatchTags.length > 0 && (
            <div className="trackora-tone-amber rounded-3xl p-4 space-y-2 border border-[var(--m3-outline-variant)]">
              <div className="flex items-center gap-2 font-semibold">
                <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
                <span>Location Mismatch ({mismatchTags.length})</span>
              </div>
              <div className="space-y-1.5">
                {mismatchTags.map((m) => (
                  <div
                    key={m.tag}
                    className="flex items-center justify-between trackora-modal-card p-3 rounded-2xl gap-2"
                  >
                    <div className="min-w-0 truncate">
                      <span className="font-mono text-[var(--m3-primary)] font-bold">{m.tag}</span>
                      <span className="trackora-modal-muted ms-2">({m.originalLocation})</span>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleReconcileMismatch(m.tag)}
                      className="min-h-[38px] px-3.5 rounded-full trackora-btn-tonal font-semibold text-xs shrink-0"
                    >
                      Update
                    </button>
                  </div>
                ))}
              </div>
            </div>
          )}

          <div>
            <div className="flex items-center justify-between mb-2 px-1">
              <span className="font-semibold trackora-modal-title text-sm">
                {t('expected')} ({expectedAssets.length})
              </span>
            </div>

            {expectedAssets.length === 0 ? (
              <div className="text-center py-6 trackora-modal-muted trackora-modal-card rounded-3xl">
                {t('noAssetsTitle')}
              </div>
            ) : (
              <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] max-h-60 overflow-y-auto">
                {expectedAssets.map((asset) => {
                  const isVerified = scannedTags.has(asset.tag);
                  return (
                    <button
                      key={asset.id}
                      type="button"
                      onClick={() => handleScanTag(asset.tag)}
                      className="w-full min-h-[56px] p-3.5 flex items-center justify-between gap-3 text-start hover:bg-[var(--m3-surface-container)]"
                    >
                      <div className="flex items-center gap-3 min-w-0">
                        <div
                          className={`w-7 h-7 rounded-full flex items-center justify-center shrink-0 ${
                            isVerified
                              ? 'bg-emerald-600 text-white'
                              : 'border-2 border-[var(--m3-outline)]'
                          }`}
                        >
                          {isVerified && <Check className="w-4 h-4 stroke-[2.5]" aria-hidden="true" />}
                        </div>
                        <div className="min-w-0">
                          <span className="font-mono font-bold text-xs text-[var(--m3-primary)] block">
                            {asset.tag}
                          </span>
                          <div className="trackora-modal-title font-medium truncate">
                            {asset.manufacturer} {asset.model}
                          </div>
                        </div>
                      </div>

                      <span
                        className={`text-xs px-2.5 py-0.5 rounded-full font-semibold shrink-0 ${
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
          </div>
        </div>

        <div className="p-4 trackora-modal-bar border-t pb-safe flex items-center justify-between gap-2 shrink-0">
          <button
            type="button"
            onClick={handleResetSession}
            className="min-h-[48px] flex items-center gap-1.5 px-4 rounded-full trackora-btn-surface text-xs font-semibold"
          >
            <RefreshCw className="w-4 h-4" aria-hidden="true" />
            <span>Reset</span>
          </button>

          <button
            type="button"
            onClick={handleFinishSession}
            disabled={isFinished || assets.length === 0}
            className="min-h-[48px] px-5 rounded-full trackora-btn-primary disabled:opacity-50 text-xs font-semibold flex items-center gap-1.5"
          >
            <CheckCircle2 className="w-4 h-4" aria-hidden="true" />
            <span>{isFinished ? t('auditCompleted') : t('completeAudit')}</span>
          </button>
        </div>
      </div>
    </div>
  );
};
