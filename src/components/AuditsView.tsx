import { useBackLayer, confirmDiscard } from '../utils/nativeAndroid';
import React, { useState, useMemo, useEffect } from 'react';
import {
  MapPin,
  ScanBarcode,
  Check,
  AlertCircle,
  RefreshCw,
  CheckCircle2,
  Camera,
  ShieldAlert,
  GitCompare,
} from 'lucide-react';
import { ITAsset } from '../types/asset';
import { playBeep } from '../utils/audio';
import confetti from 'canvas-confetti';
import { useLanguage } from '../i18n/LanguageContext';
import { triggerNativeHaptic } from '../utils/nativeAndroid';

const AuditCamera = React.lazy(() => import('./ScannerModal').then(m=>({default:m.ScannerModal})));

export type ExpectedItem = { id: string; tag: string; verified: boolean };
export type AuditReport = {
  date: string;
  location: string;
  expected?: ExpectedItem[];
  verifiedIds?: string[];
  missingIds?: string[];
  verified?: string[];
  missing?: string[];
  mismatches: string[];
  unknowns: string[];
};

export interface ScanRecord {
  id: string; // stable asset ID
  tag: string; // exact tag
  location: string; // observed location at scan time
}

interface AuditDraft {
  selectedLocation: string;
  scannedRecords?: ScanRecord[];
  scannedTags?: string[];
  unknownTags: string[];
  mismatchTags: { tag: string; originalLocation: string }[];
  isFinished: boolean;
}

interface AuditsViewProps {
  assets: ITAsset[];
  onCompleteAudit: (verifiedRecords: ScanRecord[], location: string) => void;
  onUpdateAssetLocation: (tag: string, newLocation: string) => void;
  scope: string;
}

export interface AuditSnapshot {
  date: string;
  location: string;
  expected?: ExpectedItem[];
}

export function compareAuditSnapshots(current: AuditSnapshot, previous: AuditSnapshot | undefined) {
  if (!previous || !Array.isArray(previous.expected) || !Array.isArray(current.expected)) {
    return {
      hasPrior: false,
      foundAgain: [] as string[],
      stillUnverified: [] as string[],
      newlyUnverified: [] as string[],
      addedToScope: [] as string[],
      leftScope: [] as string[],
    };
  }

  const prevMap = new Map(previous.expected.map((e) => [e.id, e]));
  const currMap = new Map(current.expected.map((e) => [e.id, e]));

  const foundAgain: string[] = [];
  const stillUnverified: string[] = [];
  const newlyUnverified: string[] = [];
  const addedToScope: string[] = [];
  const leftScope: string[] = [];

  for (const [id, curr] of currMap.entries()) {
    const prev = prevMap.get(id);
    if (prev) {
      if (!prev.verified && curr.verified) {
        foundAgain.push(curr.tag);
      } else if (!prev.verified && !curr.verified) {
        stillUnverified.push(curr.tag);
      } else if (prev.verified && !curr.verified) {
        newlyUnverified.push(curr.tag);
      }
    } else {
      addedToScope.push(curr.tag);
    }
  }

  for (const [id, prev] of prevMap.entries()) {
    if (!currMap.has(id)) {
      leftScope.push(prev.tag);
    }
  }

  return {
    hasPrior: true,
    foundAgain,
    stillUnverified,
    newlyUnverified,
    addedToScope,
    leftScope,
  };
}

export const AuditsView: React.FC<AuditsViewProps> = ({
  assets,
  onCompleteAudit,
  onUpdateAssetLocation,
  scope,
}) => {
  const { t, isRtl } = useLanguage();
  const [camera, setCamera] = useState(false);
  const historyKey = 'trackora.audit.history.' + scope;
  const draftKey = 'trackora.audit.draft.' + scope;

  const [reports, setReports] = useState<AuditReport[]>(() => {
    try {
      const rows = JSON.parse(localStorage.getItem(historyKey) || '[]');
      return Array.isArray(rows) ? rows : [];
    } catch {
      return [];
    }
  });

  const locations = useMemo(
    () => Array.from(new Set(assets.filter((a) => !a.deleted).map((a) => a.location).filter(Boolean))),
    [assets]
  );

  const [selectedLocation, setSelectedLocation] = useState<string>(() => {
    try {
      const raw = localStorage.getItem(draftKey);
      if (raw) {
        const draft: AuditDraft = JSON.parse(raw);
        if (draft && typeof draft === 'object' && typeof draft.selectedLocation === 'string') {
          return draft.selectedLocation;
        }
      }
    } catch {}
    return '';
  });

  const [scannedRecords, setScannedRecords] = useState<ScanRecord[]>(() => {
    try {
      const raw = localStorage.getItem(draftKey);
      if (raw) {
        const draft: AuditDraft = JSON.parse(raw);
        if (draft && typeof draft === 'object') {
          if (Array.isArray(draft.scannedRecords)) {
            return draft.scannedRecords.filter((r): r is ScanRecord => Boolean(r && typeof r.id === 'string' && typeof r.tag === 'string'));
          }
        }
      }
    } catch {}
    return [];
  });

  const [unknownTags, setUnknownTags] = useState<Set<string>>(() => {
    try {
      const raw = localStorage.getItem(draftKey);
      if (raw) {
        const draft: AuditDraft = JSON.parse(raw);
        if (draft && typeof draft === 'object' && Array.isArray(draft.unknownTags)) {
          return new Set(draft.unknownTags);
        }
      }
    } catch {}
    return new Set();
  });

  const [mismatchTags, setMismatchTags] = useState<{ tag: string; originalLocation: string }[]>(() => {
    try {
      const raw = localStorage.getItem(draftKey);
      if (raw) {
        const draft: AuditDraft = JSON.parse(raw);
        if (draft && typeof draft === 'object' && Array.isArray(draft.mismatchTags)) {
          return draft.mismatchTags;
        }
      }
    } catch {}
    return [];
  });

  const [isFinished, setIsFinished] = useState<boolean>(() => {
    try {
      const raw = localStorage.getItem(draftKey);
      if (raw) {
        const draft: AuditDraft = JSON.parse(raw);
        if (draft && typeof draft === 'object') {
          return !!draft.isFinished;
        }
      }
    } catch {}
    return false;
  });

  const [inputTag, setInputTag] = useState('');
  const [scanError, setScanError] = useState<string | null>(null);
  const [showReviewModal, setShowReviewModal] = useState(false);
  const [draftSavedStatus, setDraftSavedStatus] = useState(false);

  useEffect(() => {
    try {
      const draft: AuditDraft = {
        selectedLocation,
        scannedRecords,
        unknownTags: Array.from(unknownTags),
        mismatchTags,
        isFinished,
      };
      localStorage.setItem(draftKey, JSON.stringify(draft));
      setDraftSavedStatus(true);
      const timer = setTimeout(() => setDraftSavedStatus(false), 2500);
      return () => clearTimeout(timer);
    } catch {
      setScanError(isRtl ? 'تعذر حفظ المسودة على هذا الجهاز' : 'Storage quota exceeded: Draft could not be saved to device.');
    }
  }, [selectedLocation, scannedRecords, unknownTags, mismatchTags, isFinished, draftKey, isRtl]);

  const activeLocation = selectedLocation;

  // Strict validation enforcing live.tag === r.tag AND (live.location ?? '') === (r.location ?? '')
  const revalidatedRecords = useMemo(() => {
    const liveMap = new Map(assets.filter((a) => !a.deleted).map((a) => [a.id, a]));
    return scannedRecords.filter((record) => {
      const live = liveMap.get(record.id);
      if (!live || live.tag.toUpperCase() !== record.tag.toUpperCase()) return false;
      if ((live.location ?? '') !== (record.location ?? '')) return false;
      if (activeLocation && live.location !== activeLocation) return false;
      if (!activeLocation && record.location && live.location !== record.location) return false;
      return true;
    });
  }, [scannedRecords, assets, activeLocation]);

  const verifiedIdSet = useMemo(() => new Set(revalidatedRecords.map((r) => r.id)), [revalidatedRecords]);

  const expectedAssets = activeLocation
    ? assets.filter((a) => !a.deleted && a.location === activeLocation)
    : assets.filter((a) => !a.deleted);

  const handleResetSession = () => {
    setScannedRecords([]);
    setUnknownTags(new Set());
    setMismatchTags([]);
    setScanError(null);
    setIsFinished(false);
    setShowReviewModal(false);
    try {
      localStorage.removeItem(draftKey);
    } catch {}
  };

  useBackLayer(camera, 51, () => setCamera(false));
  useBackLayer(showReviewModal, 55, () => setShowReviewModal(false));
  useBackLayer(isFinished || !!selectedLocation || scannedRecords.length > 0 || unknownTags.size > 0 || !!inputTag, 30, () => {
    if (!isFinished && (scannedRecords.length || unknownTags.size || inputTag) && !confirmDiscard(isRtl)) return;
    handleResetSession();
    setSelectedLocation('');
    setInputTag('');
  });

  const handleScanTag = (tagInput: string) => {
    const cleanTag = tagInput.trim().toUpperCase();
    if (!cleanTag || isFinished) return '';
    setScanError(null);

    const matches = assets.filter(
      (a) => !a.deleted && (a.tag.toUpperCase() === cleanTag || a.serialNumber.toUpperCase() === cleanTag)
    );

    const matchedAsset = matches.length === 1 ? matches[0] : undefined;
    if (!matchedAsset) {
      playBeep('error');
      if (matches.length > 1) {
        const msg = isRtl ? 'رمز مكرر · تطابق متعدد' : 'Ambiguous identifier · Multiple matches';
        setScanError(cleanTag + ' · ' + msg);
        return cleanTag + ' · ' + msg;
      }
      if (!unknownTags.has(cleanTag)) {
        setUnknownTags((prev) => new Set([...prev, cleanTag]));
      }
      const msg = t('unregisteredTag');
      setScanError(cleanTag + ' · ' + msg);
      setInputTag('');
      return cleanTag + ' · ' + msg;
    }

    const newRecord: ScanRecord = {
      id: matchedAsset.id,
      tag: matchedAsset.tag,
      location: matchedAsset.location,
    };

    // Duplicate scan guard using revalidatedRecords / scannedRecords, replacing stale same ID or tag rather than appending
    if (!activeLocation || matchedAsset.location === activeLocation) {
      playBeep('success');
      setScannedRecords((prev) => {
        const filtered = prev.filter((r) => r.id !== matchedAsset.id && r.tag.toUpperCase() !== matchedAsset.tag.toUpperCase());
        return [...filtered, newRecord];
      });
    } else {
      playBeep('warning');
      if (!mismatchTags.some((m) => m.tag.toUpperCase() === matchedAsset.tag.toUpperCase())) {
        setMismatchTags((prev) => [
          ...prev,
          { tag: matchedAsset.tag, originalLocation: matchedAsset.location },
        ]);
      }
      setScannedRecords((prev) => {
        const filtered = prev.filter((r) => r.id !== matchedAsset.id && r.tag.toUpperCase() !== matchedAsset.tag.toUpperCase());
        return [...filtered, newRecord];
      });
    }

    setInputTag('');
    return matchedAsset.tag + ' · ' + (activeLocation && matchedAsset.location !== activeLocation ? (isRtl ? 'موقع مختلف' : 'Wrong location') : (isRtl ? 'تم التحقق' : 'Verified'));
  };

  const handleReconcileMismatch = (tag: string) => {
    if (!activeLocation || isFinished || !window.confirm((isRtl ? 'نقل الأصل؟ ' : 'Move asset? ') + tag + ' → ' + activeLocation)) return;
    try {
      onUpdateAssetLocation(tag, activeLocation);
    } catch (err) {
      setScanError(err instanceof Error ? err.message : 'Move failed');
      return;
    }
    setMismatchTags((prev) => prev.filter((m) => m.tag !== tag));
    playBeep('success');
  };

  const handleCommitAudit = () => {
    if (isFinished) return;
    const liveMap = new Map(assets.filter((a) => !a.deleted).map((a) => [a.id, a]));

    const validRecords = revalidatedRecords.filter((r) => {
      const live = liveMap.get(r.id);
      if (!live || live.tag.toUpperCase() !== r.tag.toUpperCase()) return false;
      if ((live.location ?? '') !== (r.location ?? '')) return false;
      if (activeLocation && live.location !== activeLocation) return false;
      return true;
    });

    const validIdSet = new Set(validRecords.map((r) => r.id));

    const expected: ExpectedItem[] = expectedAssets.map((a) => ({
      id: a.id,
      tag: a.tag,
      verified: validIdSet.has(a.id),
    }));

    const verifiedIds = validRecords.map((r) => r.id);
    const unknowns = Array.from(unknownTags);
    const mismatches = mismatchTags.map((m) => m.tag + ' · ' + m.originalLocation);
    const missing = expectedAssets.filter((a) => !validIdSet.has(a.id)).map((a) => a.tag);

    const report: AuditReport = {
      date: new Date().toISOString(),
      location: activeLocation,
      expected,
      verifiedIds,
      missingIds: missing,
      mismatches,
      unknowns,
    };

    const nextReports = [report, ...reports];
    try {
      localStorage.setItem(historyKey, JSON.stringify(nextReports));
    } catch {
      setScanError(isRtl ? 'تعذر حفظ التقرير · مساحة التخزين ممتلئة' : 'Report could not be saved. Check storage.');
      return;
    }

    try {
      onCompleteAudit(validRecords, activeLocation);
    } catch (err) {
      localStorage.setItem(historyKey, JSON.stringify(reports));
      setScanError(err instanceof Error ? err.message : 'Audit could not be saved');
      return;
    }

    setReports(nextReports);
    setIsFinished(true);
    setShowReviewModal(false);
    try {
      localStorage.removeItem(draftKey);
    } catch {}

    playBeep('success');
    const prefersReducedMotion =
      typeof window !== 'undefined' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (!prefersReducedMotion) {
      confetti({ particleCount: 55, spread: 65, origin: { y: 0.65 } });
    }
  };

  const verifiedCount = expectedAssets.filter((a) => verifiedIdSet.has(a.id)).length;
  const missingCount = Math.max(0, expectedAssets.length - verifiedCount);
  const unverifiedAssets = expectedAssets.filter((a) => !verifiedIdSet.has(a.id));

  return (
    <div
      className="flex-1 overflow-y-auto px-4 py-4 pb-6"
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      <div className="mx-auto max-w-5xl space-y-4">
        {camera && (
          <React.Suspense fallback={<p>…</p>}>
            <AuditCamera isOpen assets={assets} onClose={() => setCamera(false)} onAuditScan={handleScanTag} onSelectAsset={() => {}} onQuickCheckIn={() => {}} onQuickCheckOut={() => {}} onAddNewWithSerial={() => {}} />
          </React.Suspense>
        )}

        {draftSavedStatus && (
          <div role="status" className="text-xs text-[var(--m3-primary)] font-semibold px-1">
            {isRtl ? '✓ محفوظة على هذا الجهاز' : '✓ Draft saved on this device'}
          </div>
        )}

        {/* Audit History & Comparison */}
        {reports.length > 0 && (
          <details className="trackora-card rounded-3xl p-4">
            <summary className="cursor-pointer font-semibold">
              {isRtl ? 'سجل الجرد على هذا الجهاز' : 'Audit history on this device'} ({reports.length})
            </summary>
            <div className="mt-3 space-y-4 divide-y">
              {reports.map((r, reportIndex) => {
                const priorReport = reports.slice(reportIndex + 1).find((prev) => prev.location === r.location);
                const comparison = compareAuditSnapshots(r, priorReport);

                const expectedList = Array.isArray(r.expected) ? r.expected : [];
                const verifiedCountReport = expectedList.length ? expectedList.filter((e) => e.verified).length : (r.verifiedIds?.length || r.verified?.length || 0);
                const totalExpectedReport = expectedList.length || (verifiedCountReport + (r.missingIds?.length || r.missing?.length || 0));
                // Render missing tag labels from expected.filter(e=>!e.verified).map(e=>e.tag), not internal IDs
                const missingTagsReport = expectedList.length
                  ? expectedList.filter((e) => !e.verified).map((e) => e.tag)
                  : (r.missingIds || r.missing || []);

                return (
                  <div key={r.date} className="pt-3 first:pt-0 text-sm break-words space-y-2">
                    <div className="flex items-center justify-between">
                      <span className="font-medium">
                        {new Date(r.date).toLocaleString()} · {r.location || (isRtl ? 'الكل' : 'All')} · {verifiedCountReport}/{totalExpectedReport}
                      </span>
                    </div>
                    <p className="text-xs">{isRtl ? 'مفقود' : 'Missing'} · {missingTagsReport.join(', ') || '—'}</p>
                    <p className="text-xs">{isRtl ? 'موقع مختلف' : 'Location mismatch'} · {r.mismatches.join(', ') || '—'}</p>
                    {r.unknowns && r.unknowns.length > 0 && <p className="text-xs">{isRtl ? 'غير معروف' : 'Unknown tags'} · {r.unknowns.join(', ')}</p>}

                    {/* Expandable Compare with previous audit */}
                    <details className="rounded-2xl bg-[var(--m3-surface-container)] p-3 text-xs">
                      <summary className="cursor-pointer font-semibold flex items-center gap-2 text-[var(--m3-primary)] min-h-12 py-1">
                        <GitCompare size={14} aria-hidden="true" />
                        <span>{isRtl ? 'مقارنة مع الجرد السابق' : 'Compare with previous audit'}</span>
                      </summary>

                      <div className="mt-3 space-y-2 pt-2 border-t border-[var(--m3-outline-variant)]">
                        {!comparison.hasPrior ? (
                          <p className="text-[var(--m3-on-surface-variant)] italic">
                            {isRtl
                              ? 'لا يوجد تقرير جرد سابق متوافق لهذا الموقع للمقارنة.'
                              : 'No earlier compatible audit snapshot found for this location.'}
                          </p>
                        ) : (
                          <div className="space-y-2">
                            <div>
                              <span className="font-semibold text-emerald-600 dark:text-emerald-400">
                                {isRtl ? 'تم العثور عليها مجدداً' : 'Found again'} ({comparison.foundAgain.length}):
                              </span>{' '}
                              <span className="font-mono">{comparison.foundAgain.join(', ') || '—'}</span>
                            </div>
                            <div>
                              <span className="font-semibold text-amber-600 dark:text-amber-400">
                                {isRtl ? 'لا تزال غير محققة' : 'Still unverified'} ({comparison.stillUnverified.length}):
                              </span>{' '}
                              <span className="font-mono">{comparison.stillUnverified.join(', ') || '—'}</span>
                            </div>
                            <div>
                              <span className="font-semibold text-rose-600 dark:text-rose-400">
                                {isRtl ? 'أصبحت غير محققة حديثاً' : 'Newly unverified'} ({comparison.newlyUnverified.length}):
                              </span>{' '}
                              <span className="font-mono">{comparison.newlyUnverified.join(', ') || '—'}</span>
                            </div>
                            <div>
                              <span className="font-semibold text-indigo-600 dark:text-indigo-400">
                                {isRtl ? 'أضيفت إلى نطاق الجرد' : 'Added to scope'} ({comparison.addedToScope.length}):
                              </span>{' '}
                              <span className="font-mono">{comparison.addedToScope.join(', ') || '—'}</span>
                            </div>
                            <div>
                              <span className="font-semibold text-slate-500">
                                {isRtl ? 'غادرت نطاق الجرد' : 'Left scope'} ({comparison.leftScope.length}):
                              </span>{' '}
                              <span className="font-mono">{comparison.leftScope.join(', ') || '—'}</span>
                            </div>
                          </div>
                        )}
                      </div>
                    </details>
                  </div>
                );
              })}
            </div>
          </details>
        )}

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
              disabled={isFinished}
              aria-label={t('scanWithCamera')}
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
          <div className="grid grid-cols-4 gap-2 pt-1">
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
            <div className="rounded-2xl bg-rose-500/10 text-rose-600 dark:text-rose-400 p-3 text-center">
              <span className="text-[11px] font-medium block">{isRtl ? 'غير معروف' : 'Unknown'}</span>
              <span className="text-lg font-bold tabular-nums">{unknownTags.size}</span>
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

        {/* Unknown Tags Banner */}
        {unknownTags.size > 0 && (
          <div className="rounded-3xl bg-rose-500/10 border border-rose-500/30 p-4 space-y-2">
            <div className="flex items-center gap-2 text-xs font-semibold text-rose-600 dark:text-rose-400">
              <ShieldAlert className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>{isRtl ? 'رموز غير معروفة في هذه الجلسة' : 'Unknown Scanned Tags'} ({unknownTags.size})</span>
            </div>
            <div className="flex flex-wrap gap-1.5">
              {Array.from(unknownTags).map(tag => (
                <span key={tag} className="font-mono text-xs px-2.5 py-1 rounded-xl bg-rose-500/20 text-rose-700 dark:text-rose-300">
                  {tag}
                </span>
              ))}
            </div>
          </div>
        )}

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
                    {isRtl ? 'نقل' : 'Move'}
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
            {(isFinished || scannedRecords.length > 0 || unknownTags.size > 0) && (
              <button
                type="button"
                onClick={handleResetSession}
                className="min-h-[48px] px-3 rounded-full text-xs font-medium text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)] flex items-center gap-1"
              >
                <RefreshCw className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Reset Draft</span>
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
                const isVerified = verifiedIdSet.has(asset.id);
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
            onClick={() => setShowReviewModal(true)}
            disabled={isFinished}
            className="w-full min-h-[48px] rounded-full trackora-btn-primary px-6 py-3 text-sm font-semibold flex items-center justify-center gap-2 disabled:opacity-60"
          >
            <CheckCircle2 className="w-5 h-5" aria-hidden="true" />
            <span>{isFinished ? t('auditCompleted') : t('completeAudit')}</span>
          </button>
        )}

        {/* Review & Feedback Modal Step */}
        {showReviewModal && (
          <div
            role="dialog"
            aria-modal="true"
            className="fixed inset-0 z-60 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs"
          >
            <div
              dir={isRtl ? 'rtl' : 'ltr'}
              className="w-full max-w-lg rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] p-6 space-y-4 shadow-xl border border-[var(--m3-outline-variant)] max-h-[90dvh] overflow-y-auto"
            >
              <div className="flex items-center justify-between">
                <div className="flex items-center gap-2.5">
                  <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center">
                    <CheckCircle2 className="w-5 h-5" aria-hidden="true" />
                  </div>
                  <h3 className="text-base font-bold">{isRtl ? 'مراجعة نتائج الجرد' : 'Audit Review & Summary'}</h3>
                </div>
                <button
                  type="button"
                  onClick={() => setShowReviewModal(false)}
                  className="trackora-header-button"
                >
                  <RefreshCw className="w-5 h-5" aria-hidden="true" />
                </button>
              </div>

              <div className="space-y-3 text-xs">
                <div className="rounded-2xl bg-[var(--m3-surface-container)] p-3 space-y-1">
                  <p className="font-semibold">{isRtl ? 'المنطقة المستهدفة: ' : 'Target Zone: '} {activeLocation || (isRtl ? 'جميع المناطق' : 'All Zones')}</p>
                  <p>{isRtl ? 'تم العثور (تم التحقق): ' : 'Found & Verified: '} <strong className="text-emerald-600 dark:text-emerald-400">{verifiedCount}</strong></p>
                  <p>{isRtl ? 'غير محقق بعد (غير مسحوظ): ' : 'Still Unverified: '} <strong className="text-amber-600 dark:text-amber-400">{missingCount}</strong></p>
                  <p>{isRtl ? 'رموز غير معروفة: ' : 'Unknown Tags: '} <strong className="text-rose-600 dark:text-rose-400">{unknownTags.size}</strong></p>
                  <p>{isRtl ? 'مواقع مختلفة (تضارب): ' : 'Location Mismatches: '} <strong className="text-amber-600 dark:text-amber-400">{mismatchTags.length}</strong></p>
                </div>

                {unverifiedAssets.length > 0 && (
                  <div className="space-y-1">
                    <span className="font-semibold text-[var(--m3-on-surface-variant)]">{isRtl ? 'الأجهزة التي لم يتم مسحها في هذه الجلسة:' : 'Unscanned expected items:'}</span>
                    <div className="max-h-32 overflow-y-auto space-y-1 bg-[var(--m3-surface-container-low)] p-2 rounded-xl font-mono">
                      {unverifiedAssets.map(a => (
                        <div key={a.id}>{a.tag} · {a.manufacturer} {a.model}</div>
                      ))}
                    </div>
                  </div>
                )}

                <p className="text-[var(--m3-on-surface-variant)] leading-relaxed">
                  {isRtl ? 'النقر على تأكيد سيقوم بتحديث تواريخ آخر جرد للأصول التي تم التحقق منها بحضورها.' : 'Confirming will update the last audit date for verified assets without auto-marking unscanned items as missing.'}
                </p>
              </div>

              <div className="flex justify-end gap-2 pt-2 border-t">
                <button
                  type="button"
                  onClick={() => setShowReviewModal(false)}
                  className="trackora-btn-surface min-h-[44px] px-4 rounded-full text-xs font-semibold"
                >
                  {t('cancel')}
                </button>
                <button
                  type="button"
                  onClick={handleCommitAudit}
                  className="trackora-btn-primary min-h-[44px] px-5 rounded-full text-xs font-semibold flex items-center gap-1.5"
                >
                  <Check className="w-4 h-4" aria-hidden="true" />
                  <span>{isRtl ? 'تأكيد وإتمام الجرد' : 'Confirm & Complete Audit'}</span>
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
