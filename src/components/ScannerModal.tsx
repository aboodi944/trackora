import { useBackLayer } from '../utils/nativeAndroid';
import React, { useState, useEffect, useRef, useCallback } from 'react';
import {
  X,
  Flashlight,
  Camera,
  CheckCircle2,
  AlertTriangle,
  ArrowRight,
  CornerDownRight,
  User,
  MapPin,
  SwitchCamera,
  RefreshCw,
  ImagePlus,
} from 'lucide-react';
import { BrowserMultiFormatReader, IScannerControls } from '@zxing/browser';
import { DecodeHintType } from '@zxing/library';
import { ITAsset } from '../types/asset';
import { playBeep } from '../utils/audio';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';

interface ScannerModalProps {
  onAuditScan?: (text: string) => string;
  isOpen: boolean;
  onClose: () => void;
  assets: ITAsset[];
  onSelectAsset: (asset: ITAsset) => void;
  onQuickCheckIn: (asset: ITAsset) => void;
  onQuickCheckOut: (asset: ITAsset) => void;
  onAddNewWithSerial: (serial: string) => void;
}

export const ScannerModal: React.FC<ScannerModalProps> = ({
  isOpen,
  onClose, onAuditScan,
  assets,
  onSelectAsset,
  onQuickCheckIn,
  onQuickCheckOut,
  onAddNewWithSerial,
}) => {
  const { t, isRtl } = useLanguage();
  const [torchOn, setTorchOn] = useState(false);
  const [torchSupported, setTorchSupported] = useState(false);
  const [facingMode, setFacingMode] = useState<'environment' | 'user'>('environment');
  const [manualInput, setManualInput] = useState('');
  const [scannedAsset, setScannedAsset] = useState<ITAsset | null>(null);
  const [unrecognizedTag, setUnrecognizedTag] = useState<string | null>(null);
  const [lastDecodedText, setLastDecodedText] = useState<string | null>(null);
  const [cameraActive, setCameraActive] = useState<boolean>(false);
  const [isInitializing, setIsInitializing] = useState<boolean>(false);
  const [cameraError, setCameraError] = useState<string | null>(null);

  const videoRef = useRef<HTMLVideoElement | null>(null);
  const controlsRef = useRef<IScannerControls | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const dialogRef = useRef<HTMLDivElement | null>(null);
  const auditScan = useRef(onAuditScan);
  auditScan.current = onAuditScan;
  const assetsRef = useRef<ITAsset[]>(assets);

  useFocusTrap(isOpen, dialogRef, onClose);
  const lastScanRef = useRef<{ code: string; time: number }>({ code: '', time: 0 });
  const isPausedRef = useRef<boolean>(false);

  useEffect(() => {
    assetsRef.current = assets;
  }, [assets]);

  const stopCamera = useCallback(() => {
    if (controlsRef.current) {
      try {
        controlsRef.current.stop();
      } catch {
        // Ignore stop errors
      }
      controlsRef.current = null;
    }

    if (videoRef.current && videoRef.current.srcObject) {
      const stream = videoRef.current.srcObject as MediaStream;
      stream.getTracks().forEach((track) => track.stop());
      videoRef.current.srcObject = null;
    }

    setCameraActive(false);
    setTorchOn(false);
    setTorchSupported(false);
  }, []);

  const handleProcessTag = useCallback((tagInput: string) => {
    const cleanTag = tagInput.trim().toUpperCase();
    if (!cleanTag) return;

    if (auditScan.current) {
      setLastDecodedText(auditScan.current(tagInput.trim()));
      setManualInput('');
      return;
    }
    setLastDecodedText(tagInput.trim());

    const match = assetsRef.current.find(
      (a) =>
        a.tag.toUpperCase() === cleanTag ||
        a.serialNumber.toUpperCase() === cleanTag
    );

    if (match) {
      playBeep('success');
      setScannedAsset(match);
      setUnrecognizedTag(null);
      isPausedRef.current = true;
    } else {
      playBeep('warning');
      setScannedAsset(null);
      setUnrecognizedTag(tagInput.trim());
      isPausedRef.current = true;
    }
  }, []);

  const startCamera = useCallback(async (requestedFacing: 'environment' | 'user') => {
    stopCamera();
    setCameraError(null);
    setIsInitializing(true);

    try {
      if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        throw new Error('Camera access requires HTTPS or native Android permissions.');
      }

      if (!videoRef.current) {
        throw new Error('Camera viewfinder element is not ready.');
      }

      const hints = new Map();
      hints.set(DecodeHintType.TRY_HARDER, true);

      const reader = new BrowserMultiFormatReader(hints, {
        delayBetweenScanAttempts: 180,
        delayBetweenScanSuccess: 1200,
      });

      const constraints: MediaStreamConstraints = {
        video: {
          facingMode: { ideal: requestedFacing },
          width: { ideal: 1280 },
          height: { ideal: 720 },
        },
        audio: false,
      };

      const controls = await reader.decodeFromConstraints(
        constraints,
        videoRef.current,
        (result) => {
          if (!result || isPausedRef.current) return;
          const text = result.getText()?.trim();
          if (!text) return;

          const now = Date.now();
          if (
            lastScanRef.current.code === text &&
            now - lastScanRef.current.time < 2000
          ) {
            return;
          }
          lastScanRef.current = { code: text, time: now };
          handleProcessTag(text);
        }
      );

      controlsRef.current = controls;
      setCameraActive(true);
      setIsInitializing(false);

      const stream = videoRef.current?.srcObject as MediaStream | null;
      const track = stream?.getVideoTracks()?.[0];
      if (track && typeof track.getCapabilities === 'function') {
        try {
          const caps = track.getCapabilities() as MediaTrackCapabilities & { torch?: boolean };
          setTorchSupported(Boolean(caps?.torch));
        } catch {
          setTorchSupported(false);
        }
      }
    } catch (err: unknown) {
      stopCamera();
      setIsInitializing(false);
      const message =
        err instanceof Error
          ? err.message
          : 'Unable to open camera. Grant camera permission or scan from photo.';
      setCameraError(message);
    }
  }, [handleProcessTag, stopCamera]);

  useEffect(() => {
    if (!isOpen) {
      stopCamera();
      setScannedAsset(null);
      setUnrecognizedTag(null);
      setLastDecodedText(null);
      isPausedRef.current = false;
      return;
    }

    isPausedRef.current = false;
    const timer = setTimeout(() => {
      void startCamera(facingMode);
    }, 60);

    return () => {
      clearTimeout(timer);
      stopCamera();
    };
  }, [isOpen, facingMode, startCamera, stopCamera]);

  const toggleTorch = async () => {
    const stream = videoRef.current?.srcObject as MediaStream | null;
    const track = stream?.getVideoTracks()?.[0];
    if (!track || !('applyConstraints' in track)) return;

    try {
      const nextState = !torchOn;
      await track.applyConstraints({
        advanced: [{ torch: nextState } as MediaTrackConstraintSet],
      });
      setTorchOn(nextState);
    } catch {
      setTorchSupported(false);
    }
  };

  const handleFlipCamera = () => {
    setFacingMode((prev) => (prev === 'environment' ? 'user' : 'environment'));
  };

  const handleScanNext = () => {
    setScannedAsset(null);
    setUnrecognizedTag(null);
    setLastDecodedText(null);
    isPausedRef.current = false;
  };

  const handleImageUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;

    const objectUrl = URL.createObjectURL(file);
    try {
      const hints = new Map();
      hints.set(DecodeHintType.TRY_HARDER, true);
      const reader = new BrowserMultiFormatReader(hints);
      const result = await reader.decodeFromImageUrl(objectUrl);
      const text = result.getText()?.trim();
      if (text) {
        handleProcessTag(text);
      }
    } catch {
      playBeep('error');
      setCameraError('No barcode or QR code detected in that photo. Try a clearer, closer shot.');
    } finally {
      URL.revokeObjectURL(objectUrl);
    }
  };

  useBackLayer(isOpen && !!(scannedAsset || unrecognizedTag), 52, handleScanNext);
  if (!isOpen) return null;

  const quickFleetAssets = assets.slice(0, 4);

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe pb-safe"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="scanner-modal-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        ref={dialogRef}
        tabIndex={-1}
        className="trackora-sheet-enter w-full max-w-md h-full md:h-[690px] trackora-modal-shell md:rounded-[28px] border flex flex-col overflow-hidden shadow-xl relative outline-none"
      >
        {/* Top Header */}
        <div className="h-14 px-4 trackora-modal-bar border-b flex items-center justify-between z-20 shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
              <Camera className="w-5 h-5" aria-hidden="true" />
            </div>
            <span id="scanner-modal-title" className="font-semibold trackora-modal-title text-sm truncate">
              {t('scannerTitle')}
            </span>
          </div>

          <div className="flex items-center shrink-0">
            <button
              type="button"
              onClick={handleFlipCamera}
              className="trackora-header-button"
              title="Switch Camera"
              aria-label="Switch Camera"
            >
              <SwitchCamera className="w-5 h-5" aria-hidden="true" />
            </button>

            {torchSupported && (
              <button
                type="button"
                onClick={() => void toggleTorch()}
                className={`trackora-header-button ${
                  torchOn ? 'trackora-tone-amber' : ''
                }`}
                title="Flashlight"
                aria-label="Flashlight"
              >
                <Flashlight className="w-5 h-5" aria-hidden="true" />
              </button>
            )}

            <button
              type="button"
              onClick={onClose}
              className="trackora-header-button"
              title={t('close')}
              aria-label={t('close')}
            >
              <X className="w-5 h-5" aria-hidden="true" />
            </button>
          </div>
        </div>

        {/* Viewfinder Viewport */}
        <div className="relative flex-1 min-h-0 bg-slate-950 flex items-center justify-center overflow-hidden">
          <video
            ref={videoRef}
            playsInline
            muted
            autoPlay
            className={`w-full h-full object-cover transition-opacity duration-200 ${
              cameraActive ? 'opacity-100' : 'opacity-0 pointer-events-none'
            }`}
          />

          {!cameraActive && (
            <div className="absolute inset-0 bg-[var(--m3-surface-container)] flex flex-col items-center justify-center p-6 text-center z-10">
              <div className="w-16 h-16 rounded-3xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center mb-3">
                <Camera className={`w-8 h-8 ${isInitializing ? 'animate-pulse' : ''}`} aria-hidden="true" />
              </div>
              <p className="text-sm font-semibold text-[var(--m3-on-surface)] max-w-xs">
                {isInitializing ? 'Starting camera...' : t('scannerTitle')}
              </p>
              <p className="text-xs text-[var(--m3-on-surface-variant)] mt-1.5 max-w-xs leading-relaxed">
                {cameraError || t('scannerPrompt')}
              </p>

              {!isInitializing && (
                <div className="flex flex-wrap items-center justify-center gap-2 mt-4">
                  <button
                    type="button"
                    onClick={() => void startCamera(facingMode)}
                    className="min-h-[48px] trackora-btn-primary rounded-full px-5 py-2.5 text-xs font-semibold flex items-center gap-1.5"
                  >
                    <RefreshCw className="w-4 h-4" aria-hidden="true" />
                    <span>Retry Camera</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => fileInputRef.current?.click()}
                    className="min-h-[48px] trackora-btn-surface rounded-full px-5 py-2.5 text-xs font-semibold flex items-center gap-1.5"
                  >
                    <ImagePlus className="w-4 h-4" aria-hidden="true" />
                    <span>Scan Photo</span>
                  </button>
                </div>
              )}
            </div>
          )}

          {/* Clean Viewfinder Frame (No harsh neon glow) */}
          {cameraActive && (
            <div className="absolute inset-0 pointer-events-none flex flex-col items-center justify-center">
              <div className="relative w-[min(65vw,250px,40dvh)] aspect-square border-2 border-white/70 rounded-3xl flex items-center justify-center">
                <div className="absolute -top-0.5 -left-0.5 w-6 h-6 border-t-4 border-l-4 border-[#A8C7FA] rounded-tl-2xl" />
                <div className="absolute -top-0.5 -right-0.5 w-6 h-6 border-t-4 border-r-4 border-[#A8C7FA] rounded-tr-2xl" />
                <div className="absolute -bottom-0.5 -left-0.5 w-6 h-6 border-b-4 border-l-4 border-[#A8C7FA] rounded-bl-2xl" />
                <div className="absolute -bottom-0.5 -right-0.5 w-6 h-6 border-b-4 border-r-4 border-[#A8C7FA] rounded-br-2xl" />
              </div>

              {lastDecodedText && (
                <p
                  role="status"
                  className="mt-3 max-w-[90%] truncate rounded-full bg-slate-900/80 px-3.5 py-1 text-xs font-mono text-white"
                >
                  {lastDecodedText}
                </p>
              )}
            </div>
          )}

          <input
            ref={fileInputRef}
            type="file"
            accept="image/*"
            capture="environment"
            onChange={handleImageUpload}
            className="hidden"
          />
        </div>

        {/* Bottom Drawer */}
        <div className="p-4 trackora-modal-bar border-t shrink-0 max-h-[45dvh] overflow-y-auto overscroll-contain">
          {scannedAsset ? (
            <div className="trackora-modal-card rounded-3xl p-4 space-y-3">
              <div className="flex items-start gap-3">
                <div className="w-10 h-10 rounded-2xl trackora-tone-success flex items-center justify-center shrink-0">
                  <CheckCircle2 className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2 flex-wrap">
                    <span className="font-mono text-xs font-bold text-[var(--m3-tone-success-text)] select-text">
                      {scannedAsset.tag}
                    </span>
                    <span className="text-[11px] trackora-tone-neutral px-2 py-0.5 rounded-full font-semibold capitalize">
                      {scannedAsset.status.replace('_', ' ')}
                    </span>
                  </div>
                  <h4 className="text-sm font-semibold trackora-modal-title truncate mt-0.5">
                    {scannedAsset.manufacturer} {scannedAsset.model}
                  </h4>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-2 text-xs trackora-modal-muted trackora-modal-card-alt p-3 rounded-2xl">
                <div className="flex items-center gap-1.5 truncate">
                  <User className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                  <span className="truncate">{scannedAsset.assignedUser || t('unassigned')}</span>
                </div>
                <div className="flex items-center gap-1.5 truncate">
                  <MapPin className="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
                  <span className="truncate">{scannedAsset.location || '—'}</span>
                </div>
              </div>

              <div className="flex items-center gap-2 flex-wrap">
                <button
                  type="button"
                  onClick={() => {
                    onSelectAsset(scannedAsset);
                    onClose();
                  }}
                  className="flex-1 min-h-[48px] px-4 rounded-full trackora-btn-primary text-xs font-semibold flex items-center justify-center gap-1.5"
                >
                  <span>{t('openDossier')}</span>
                  <ArrowRight className={`w-4 h-4 ${isRtl ? 'rotate-180' : ''}`} aria-hidden="true" />
                </button>

                {scannedAsset.status === 'available' ? (
                  <button
                    type="button"
                    onClick={() => {
                      onQuickCheckOut(scannedAsset);
                      onClose();
                    }}
                    className="min-h-[48px] px-4 rounded-full trackora-btn-tonal text-xs font-semibold"
                  >
                    {t('checkout')}
                  </button>
                ) : (
                  <button
                    type="button"
                    onClick={() => {
                      onQuickCheckIn(scannedAsset);
                      onClose();
                    }}
                    className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                  >
                    {t('returnToStock')}
                  </button>
                )}

                <button
                  type="button"
                  onClick={handleScanNext}
                  className="min-h-[48px] px-3 rounded-full text-xs font-medium trackora-modal-muted hover:text-[var(--m3-on-surface)]"
                >
                  {t('scanNext')}
                </button>
              </div>
            </div>
          ) : unrecognizedTag ? (
            <div className="trackora-modal-card rounded-3xl p-4 space-y-3">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-2xl trackora-tone-amber flex items-center justify-center shrink-0">
                  <AlertTriangle className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0">
                  <h4 className="text-sm font-semibold trackora-modal-title">
                    {t('unregisteredTag')}:{' '}
                    <span className="font-mono text-[var(--m3-primary)] select-text">{unrecognizedTag}</span>
                  </h4>
                </div>
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => {
                    onAddNewWithSerial(unrecognizedTag);
                    onClose();
                  }}
                  className="flex-1 min-h-[48px] px-4 rounded-full trackora-btn-primary text-xs font-semibold flex items-center justify-center gap-1.5"
                >
                  <span>{t('registerHardware')}</span>
                  <CornerDownRight className="w-4 h-4" aria-hidden="true" />
                </button>
                <button
                  type="button"
                  onClick={handleScanNext}
                  className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                >
                  {t('dismiss')}
                </button>
              </div>
            </div>
          ) : (
            <div className="space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <label htmlFor="scanner-manual-tag" className="text-xs font-semibold trackora-modal-title">
                  Asset tag or serial number
                </label>
                <button
                  type="button"
                  onClick={() => fileInputRef.current?.click()}
                  className="min-h-[48px] flex items-center gap-1.5 rounded-full px-4 text-xs font-medium trackora-btn-tonal"
                >
                  <ImagePlus size={16} aria-hidden="true" />
                  <span>Scan photo</span>
                </button>
              </div>

              <div className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-2">
                <input
                  type="text"
                  id="scanner-manual-tag"
                  dir="auto"
                  autoComplete="off"
                  placeholder="TAG / SN"
                  value={manualInput}
                  onChange={(e) => setManualInput(e.target.value)}
                  onKeyDown={(e) => e.key === 'Enter' && handleProcessTag(manualInput)}
                  className="min-w-0 w-full min-h-[48px] trackora-field rounded-full px-4 py-2.5 text-sm font-mono uppercase"
                />
                <button
                  type="button"
                  onClick={() => handleProcessTag(manualInput)}
                  className="min-h-[48px] px-5 rounded-full trackora-btn-primary text-xs font-semibold"
                >
                  {t('verify')}
                </button>
              </div>

              {quickFleetAssets.length > 0 && (
                <div>
                  <span className="text-[11px] font-semibold trackora-modal-muted block mb-1.5 px-1">
                    {t('recentAssets')}
                  </span>
                  <div className="grid grid-cols-2 gap-2 max-h-24 overflow-y-auto">
                    {quickFleetAssets.map((a) => (
                      <button
                        key={a.id}
                        type="button"
                        onClick={() => handleProcessTag(a.tag)}
                        className="text-start p-2.5 min-h-[48px] rounded-2xl trackora-modal-card-alt hover:bg-[var(--m3-surface-container-high)] transition-colors"
                      >
                        <div className="font-mono text-xs text-[var(--m3-primary)] font-semibold truncate">
                          {a.tag}
                        </div>
                        <div className="text-[11px] trackora-modal-muted truncate">
                          {a.manufacturer} {a.model}
                        </div>
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
