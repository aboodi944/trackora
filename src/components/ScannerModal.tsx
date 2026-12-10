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

interface ScannerModalProps {
  isOpen: boolean;
  onClose: () => void;
  assets: ITAsset[];
  onSelectAsset: (asset: ITAsset) => void;
  onQuickCheckIn: (asset: ITAsset) => void;
  onQuickCheckOut: (asset: ITAsset) => void;
  onAddNewWithTag: (tag: string) => void;
}

export const ScannerModal: React.FC<ScannerModalProps> = ({
  isOpen,
  onClose,
  assets,
  onSelectAsset,
  onQuickCheckIn,
  onQuickCheckOut,
  onAddNewWithTag,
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
  const assetsRef = useRef<ITAsset[]>(assets);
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

    setLastDecodedText(cleanTag);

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
      setUnrecognizedTag(cleanTag);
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

      // Check torch capability on active video track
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

  if (!isOpen) return null;

  const quickFleetAssets = assets.slice(0, 4);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-2 pt-[max(8px,env(safe-area-inset-top,0px))] pb-[max(16px,env(safe-area-inset-bottom,0px))] sm:px-4 bg-black/70 backdrop-blur-xl">
      <div className="w-full max-w-md h-full md:h-[690px] bg-[#141720] md:rounded-[36px] border border-white/10 flex flex-col overflow-hidden shadow-2xl relative">
        {/* Material 3 Top Header */}
        <div className="h-16 px-5 bg-[var(--m3-surface-container-high)] border-b border-white/[0.08] flex items-center justify-between z-20 shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-full bg-blue-500/15 border border-blue-500/30 flex items-center justify-center text-blue-400 shrink-0">
              <Camera className="w-5 h-5" />
            </div>
            <span className="font-bold text-slate-100 text-sm truncate">
              {t('scannerTitle')}
            </span>
          </div>

          <div className="flex items-center gap-1 shrink-0">
            <button
              onClick={handleFlipCamera}
              className="w-9 h-9 rounded-full flex items-center justify-center text-slate-300 hover:text-white hover:bg-white/10 transition-colors"
              title="Switch Camera"
              aria-label="Switch Camera"
            >
              <SwitchCamera className="w-4 h-4" />
            </button>

            {torchSupported && (
              <button
                onClick={toggleTorch}
                className={`w-9 h-9 rounded-full flex items-center justify-center transition-colors ${
                  torchOn ? 'bg-amber-500/20 text-amber-400' : 'text-slate-300 hover:text-white hover:bg-white/10'
                }`}
                title="Flashlight"
                aria-label="Flashlight"
              >
                <Flashlight className="w-4 h-4" />
              </button>
            )}

            <button
              onClick={onClose}
              className="w-9 h-9 rounded-full flex items-center justify-center text-slate-400 hover:text-slate-200 hover:bg-white/10 transition-colors"
              title={t('close')}
              aria-label={t('close')}
            >
              <X className="w-5 h-5" />
            </button>
          </div>
        </div>

        {/* Viewfinder Viewport */}
        <div className="relative flex-1 min-h-0 bg-black flex items-center justify-center overflow-hidden">
          {/* Always keep <video> mounted so videoRef.current is valid during camera init */}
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
            <div className="absolute inset-0 bg-radial from-[#181d28] to-black flex flex-col items-center justify-center p-6 text-center z-10">
              <div className="w-16 h-16 rounded-3xl bg-blue-500/10 border border-blue-500/25 flex items-center justify-center mb-3 shadow-lg">
                <Camera className={`w-8 h-8 text-blue-400 ${isInitializing ? 'animate-pulse' : ''}`} />
              </div>
              <p className="text-xs font-semibold text-slate-200 max-w-xs">
                {isInitializing ? 'Starting camera...' : t('scannerTitle')}
              </p>
              <p className="text-[11px] text-slate-400 mt-1.5 max-w-xs leading-relaxed">
                {cameraError || t('scannerPrompt')}
              </p>

              {!isInitializing && (
                <div className="flex flex-wrap items-center justify-center gap-2 mt-4">
                  <button
                    onClick={() => void startCamera(facingMode)}
                    className="px-4 py-2 rounded-full bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold flex items-center gap-1.5 shadow-md active:scale-95 transition-all"
                  >
                    <RefreshCw className="w-3.5 h-3.5" />
                    <span>Retry Camera</span>
                  </button>
                  <button
                    onClick={() => fileInputRef.current?.click()}
                    className="px-4 py-2 rounded-full bg-white/10 hover:bg-white/15 text-slate-200 text-xs font-semibold flex items-center gap-1.5 border border-white/10 active:scale-95 transition-all"
                  >
                    <ImagePlus className="w-3.5 h-3.5" />
                    <span>Scan Photo</span>
                  </button>
                </div>
              )}
            </div>
          )}

          {/* Viewfinder HUD Overlay (shown when camera stream is live) */}
          {cameraActive && (
            <div className="absolute inset-0 pointer-events-none flex flex-col items-center justify-center">
              <div className="relative w-[min(65vw,260px,42dvh)] aspect-square border-2 border-blue-400/80 rounded-3xl shadow-[0_0_30px_rgba(59,130,246,0.35)] flex items-center justify-center">
                <div className="absolute -top-1 -left-1 w-6 h-6 border-t-4 border-l-4 border-blue-400 rounded-tl-xl" />
                <div className="absolute -top-1 -right-1 w-6 h-6 border-t-4 border-r-4 border-blue-400 rounded-tr-xl" />
                <div className="absolute -bottom-1 -left-1 w-6 h-6 border-b-4 border-l-4 border-blue-400 rounded-bl-xl" />
                <div className="absolute -bottom-1 -right-1 w-6 h-6 border-b-4 border-r-4 border-blue-400 rounded-br-xl" />

                <div className="w-full h-0.5 bg-gradient-to-r from-transparent via-red-500 to-transparent shadow-[0_0_10px_#ef4444] animate-pulse" />
              </div>

              {lastDecodedText && <p role="status" className="mt-3 max-w-[90%] truncate rounded-xl bg-black/70 px-3 py-1 text-xs text-white">{lastDecodedText}</p>}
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

        {/* Material 3 Bottom Drawer */}
        <div className="p-3 bg-[var(--m3-surface-container)] border-t border-[var(--m3-outline-variant)] shrink-0 max-h-[44dvh] overflow-y-auto">
          {scannedAsset ? (
            <div className="bg-[#1c212d] border border-emerald-500/30 rounded-3xl p-4 space-y-3 shadow-lg">
              <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-3">
                  <div className="w-10 h-10 rounded-2xl bg-emerald-500/15 border border-emerald-500/30 flex items-center justify-center text-emerald-400 shrink-0">
                    <CheckCircle2 className="w-5 h-5" />
                  </div>
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="font-mono text-xs font-bold text-emerald-400">
                        {scannedAsset.tag}
                      </span>
                      <span className="text-[10px] bg-slate-800 text-slate-300 px-2 py-0.5 rounded-full uppercase font-bold">
                        {scannedAsset.status.replace('_', ' ')}
                      </span>
                    </div>
                    <h4 className="text-sm font-semibold text-slate-100 truncate mt-0.5">
                      {scannedAsset.manufacturer} {scannedAsset.model}
                    </h4>
                  </div>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-2 text-[11px] text-slate-400 bg-[#12151d] p-3 rounded-2xl border border-white/[0.05]">
                <div className="flex items-center gap-1.5 truncate">
                  <User className="w-3.5 h-3.5 text-slate-500 shrink-0" />
                  <span className="truncate">
                    {scannedAsset.assignedUser || 'In Stock'}
                  </span>
                </div>
                <div className="flex items-center gap-1.5 truncate">
                  <MapPin className="w-3.5 h-3.5 text-slate-500 shrink-0" />
                  <span className="truncate">{scannedAsset.location}</span>
                </div>
              </div>

              <div className="flex items-center gap-2 pt-1">
                <button
                  onClick={() => {
                    onSelectAsset(scannedAsset);
                    onClose();
                  }}
                  className="flex-1 py-2.5 px-3 rounded-full bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold flex items-center justify-center gap-1.5 transition-all shadow-md active:scale-95"
                >
                  <span>{t('openDossier')}</span>
                  <ArrowRight className={`w-3.5 h-3.5 ${isRtl ? 'rotate-180' : ''}`} />
                </button>

                {scannedAsset.status === 'available' ? (
                  <button
                    onClick={() => {
                      onQuickCheckOut(scannedAsset);
                      onClose();
                    }}
                    className="py-2.5 px-3.5 rounded-full bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold transition-all active:scale-95 shadow-md"
                  >
                    {t('checkout')}
                  </button>
                ) : (
                  <button
                    onClick={() => {
                      onQuickCheckIn(scannedAsset);
                      onClose();
                    }}
                    className="py-2.5 px-3.5 rounded-full bg-white/10 hover:bg-white/15 text-slate-200 text-xs font-semibold transition-all active:scale-95"
                  >
                    {t('returnToStock')}
                  </button>
                )}

                <button
                  onClick={handleScanNext}
                  className="py-2 px-3 rounded-full text-slate-400 hover:text-slate-200 text-xs"
                >
                  {t('scanNext')}
                </button>
              </div>
            </div>
          ) : unrecognizedTag ? (
            <div className="bg-[#1c212d] border border-amber-500/30 rounded-3xl p-4 space-y-3 shadow-lg">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-2xl bg-amber-500/15 border border-amber-500/30 flex items-center justify-center text-amber-400 shrink-0">
                  <AlertTriangle className="w-5 h-5" />
                </div>
                <div>
                  <h4 className="text-xs font-bold text-slate-100">
                    {t('unregisteredTag')}: <span className="font-mono text-amber-400">{unrecognizedTag}</span>
                  </h4>
                  <p className="text-[11px] text-slate-400 mt-0.5">
                    This barcode is not yet linked in inventory.
                  </p>
                </div>
              </div>

              <div className="flex items-center gap-2">
                <button
                  onClick={() => {
                    onAddNewWithTag(unrecognizedTag);
                    onClose();
                  }}
                  className="flex-1 py-2.5 px-4 rounded-full bg-amber-600 hover:bg-amber-500 text-white text-xs font-semibold flex items-center justify-center gap-1.5 transition-all shadow-md active:scale-95"
                >
                  <span>{t('registerHardware')}</span>
                  <CornerDownRight className="w-3.5 h-3.5" />
                </button>
                <button
                  onClick={handleScanNext}
                  className="py-2 px-4 rounded-full bg-white/10 hover:bg-white/15 text-slate-300 text-xs font-medium"
                >
                  {t('dismiss')}
                </button>
              </div>
            </div>
          ) : (
            <div className="space-y-2">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <label htmlFor="scanner-manual-tag" className="text-xs font-semibold text-slate-200">Asset tag or serial number</label>
                <button type="button" onClick={() => fileInputRef.current?.click()} className="flex items-center gap-1 rounded-xl px-2 py-2 text-xs text-slate-200"><ImagePlus size={16} aria-hidden="true" /> Scan photo</button>
              </div>
              <div className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-2">
                <input
                  type="text"
                  id="scanner-manual-tag"
                  dir="auto"
                  autoComplete="off"
                  placeholder="e.g. AST-12345"
                  value={manualInput}
                  onChange={(e) => setManualInput(e.target.value)}
                  onKeyDown={(e) => e.key === 'Enter' && handleProcessTag(manualInput)}
                  className="min-w-0 w-full min-h-11 bg-[var(--m3-surface-container-high)] border border-[var(--m3-outline-variant)] rounded-xl px-3 py-2.5 text-xs text-slate-100 placeholder-slate-400 focus:outline-none focus:border-blue-500 font-mono uppercase"
                />
                <button
                  onClick={() => handleProcessTag(manualInput)}
                  className="min-h-11 px-4 py-2.5 bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold rounded-xl shadow-md active:scale-95 transition-all"
                >
                  {t('verify')}
                </button>
              </div>

              {quickFleetAssets.length > 0 && (
                <div>
                  <span className="text-[10px] uppercase font-bold tracking-wider text-slate-400 block mb-1.5 px-1">
                    {t('featuredFleetTitle')}
                  </span>
                  <div className="grid grid-cols-2 gap-1.5 max-h-24 overflow-y-auto pr-1">
                    {quickFleetAssets.map((a) => (
                      <button
                        key={a.id}
                        onClick={() => handleProcessTag(a.tag)}
                        className="text-left p-2 rounded-xl bg-[#1c212d] hover:bg-[#252b3a] border border-white/[0.06] hover:border-blue-400/40 transition-all group"
                      >
                        <div className="font-mono text-[10px] text-blue-400 group-hover:text-blue-300 font-semibold truncate">
                          {a.tag}
                        </div>
                        <div className="text-[10px] text-slate-400 truncate">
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
