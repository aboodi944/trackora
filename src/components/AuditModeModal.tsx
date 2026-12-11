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
    confetti({
      particleCount: 70,
      spread: 70,
      origin: { y: 0.6 },
    });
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
      className="fixed inset-0 z-50 flex items-center justify-center p-2 sm:p-4 bg-black/75 backdrop-blur-xl"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="audit-modal-title"
    >
      <div className="w-full max-w-xl trackora-modal-shell rounded-[32px] border flex flex-col max-h-[92vh] overflow-hidden shadow-2xl">
        {/* Header */}
        <div className="h-16 px-5 trackora-modal-bar border-b flex items-center justify-between shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-full bg-emerald-500/15 border border-emerald-500/30 flex items-center justify-center text-emerald-500 shrink-0">
              <ClipboardCheck className="w-5 h-5" />
            </div>
            <div className="min-w-0 text-start">
              <h3 id="audit-modal-title" className="font-bold trackora-modal-title text-sm truncate">
                {t('auditTitle')}
              </h3>
              <p className="text-[11px] trackora-modal-muted truncate">
                {t('auditSubtitle')}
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

        {/* Content Body */}
        <div className="p-4 sm:p-5 overflow-y-auto space-y-4 text-xs text-start">
          {/* Audit Location Target */}
          <div className="trackora-modal-card p-4 rounded-3xl space-y-3">
            <div className="flex items-start gap-2.5">
              <MapPin className="w-4 h-4 text-blue-500 shrink-0 mt-0.5" />
              <div className="min-w-0 flex-1 space-y-2">
                <span className="text-[11px] trackora-modal-muted block">{t('targetZone')}</span>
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
                        className="px-3 py-1.5 rounded-xl text-[11px] font-semibold trackora-option-btn"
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

            {/* Quick Metrics */}
            <div className="grid grid-cols-3 gap-2">
              <div className="trackora-modal-card-alt px-3 py-2 rounded-2xl text-center">
                <span className="text-[10px] trackora-modal-muted block">{t('expected')}</span>
                <span className="text-sm font-bold trackora-modal-title font-mono">
                  {expectedAssets.length}
                </span>
              </div>
              <div className="bg-emerald-500/15 border border-emerald-500/30 px-3 py-2 rounded-2xl text-center">
                <span className="text-[10px] text-emerald-400 block">{t('verified')}</span>
                <span className="text-sm font-bold text-emerald-400 font-mono">
                  {verifiedCount}
                </span>
              </div>
              <div className="bg-rose-500/15 border border-rose-500/30 px-3 py-2 rounded-2xl text-center">
                <span className="text-[10px] text-rose-400 block">{t('unverified')}</span>
                <span className="text-sm font-bold text-rose-400 font-mono">
                  {missingCount}
                </span>
              </div>
            </div>
          </div>

          {scanError && (
            <div role="alert" className="trackora-form-error rounded-2xl px-3.5 py-2.5 flex items-center gap-2 text-xs font-medium">
              <AlertCircle className="w-4 h-4 shrink-0" />
              <span>{scanError}</span>
            </div>
          )}

          {/* Barcode Quick Trigger */}
          <div className="flex items-center gap-2">
            <input
              type="text"
              placeholder="TAG / SN"
              value={inputTag}
              onChange={(e) => setInputTag(e.target.value)}
              onKeyDown={(e) => e.key === 'Enter' && handleScanTag(inputTag)}
              className="flex-1 min-h-[42px] trackora-field rounded-full px-4 py-2 text-xs font-mono uppercase"
            />
            <button
              type="button"
              onClick={() => handleScanTag(inputTag)}
              className="min-h-[42px] px-5 py-2 bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold rounded-full flex items-center gap-1.5 transition-all shadow-md active:scale-95 shrink-0"
            >
              <Scan className="w-3.5 h-3.5" />
              <span>{t('verify')}</span>
            </button>
          </div>

          {/* Discrepancy Alerts */}
          {mismatchTags.length > 0 && (
            <div className="bg-amber-500/10 border border-amber-500/30 rounded-2xl p-4 space-y-2">
              <div className="flex items-center gap-2 text-amber-400 font-bold">
                <AlertCircle className="w-4 h-4 shrink-0" />
                <span>Location Mismatch ({mismatchTags.length})</span>
              </div>
              <div className="space-y-1.5">
                {mismatchTags.map((m) => (
                  <div
                    key={m.tag}
                    className="flex items-center justify-between trackora-modal-card p-2.5 rounded-xl gap-2"
                  >
                    <div className="min-w-0 truncate">
                      <span className="font-mono text-amber-400 font-bold">{m.tag}</span>
                      <span className="trackora-modal-muted ms-2">({m.originalLocation})</span>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleReconcileMismatch(m.tag)}
                      className="px-3 py-1 rounded-full bg-amber-600 hover:bg-amber-500 text-white font-semibold text-[11px] transition-colors shrink-0"
                    >
                      Update
                    </button>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Expected Assets Checklist */}
          <div>
            <div className="flex items-center justify-between mb-2">
              <span className="font-bold trackora-modal-title">
                {t('expected')} ({expectedAssets.length})
              </span>
            </div>

            {expectedAssets.length === 0 ? (
              <div className="text-center py-6 trackora-modal-card rounded-2xl trackora-modal-muted">
                {t('noAssetsTitle')}
              </div>
            ) : (
              <div className="space-y-2 max-h-60 overflow-y-auto pe-1">
                {expectedAssets.map((asset) => {
                  const isVerified = scannedTags.has(asset.tag);
                  return (
                    <div
                      key={asset.id}
                      onClick={() => handleScanTag(asset.tag)}
                      className={`p-3 rounded-2xl border transition-all cursor-pointer flex items-center justify-between gap-3 ${
                        isVerified
                          ? 'bg-emerald-500/15 border-emerald-500/40'
                          : 'trackora-modal-card'
                      }`}
                    >
                      <div className="flex items-center gap-3 min-w-0">
                        <div
                          className={`w-7 h-7 rounded-full flex items-center justify-center shrink-0 ${
                            isVerified
                              ? 'bg-emerald-500 text-slate-950'
                              : 'border border-slate-500/50'
                          }`}
                        >
                          {isVerified ? (
                            <Check className="w-4 h-4 stroke-[3]" />
                          ) : (
                            <div className="w-2 h-2 rounded-full bg-slate-500" />
                          )}
                        </div>
                        <div className="min-w-0">
                          <div className="flex items-center gap-2">
                            <span className="font-mono font-bold text-xs text-blue-400">{asset.tag}</span>
                            {asset.serialNumber && (
                              <span className="text-[10px] trackora-modal-muted font-mono">
                                SN: {asset.serialNumber}
                              </span>
                            )}
                          </div>
                          <div className="trackora-modal-title font-medium truncate mt-0.5">
                            {asset.manufacturer} {asset.model}
                          </div>
                        </div>
                      </div>

                      <div className="text-end shrink-0">
                        <span
                          className={`text-[10px] px-2.5 py-0.5 rounded-full font-bold ${
                            isVerified
                              ? 'bg-emerald-500/20 text-emerald-400'
                              : 'trackora-modal-card-alt trackora-modal-muted'
                          }`}
                        >
                          {isVerified ? t('verified') : t('unverified')}
                        </span>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </div>

        {/* Footer */}
        <div className="p-4 trackora-modal-bar border-t flex items-center justify-between gap-2 shrink-0">
          <button
            type="button"
            onClick={handleResetSession}
            className="flex items-center gap-1.5 px-3 py-2 rounded-full trackora-option-btn text-xs transition-colors"
          >
            <RefreshCw className="w-3.5 h-3.5" />
            <span>Reset</span>
          </button>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2.5 rounded-full trackora-option-btn text-xs font-semibold transition-colors"
            >
              {t('close')}
            </button>
            <button
              type="button"
              onClick={handleFinishSession}
              disabled={isFinished || assets.length === 0}
              className="px-5 py-2.5 rounded-full bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white text-xs font-semibold flex items-center gap-1.5 shadow-md shadow-emerald-500/25 active:scale-95 transition-all"
            >
              <CheckCircle2 className="w-4 h-4" />
              <span>{isFinished ? t('auditCompleted') : t('completeAudit')}</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
