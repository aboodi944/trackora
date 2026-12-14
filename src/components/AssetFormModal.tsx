import { useBackLayer, confirmDiscard } from '../utils/nativeAndroid';
import React, { useState, useEffect, useRef } from 'react';
import {
  X,
  Save,
  Tag,
  DollarSign,
  Cpu,
  Check,
  AlertCircle,
  Calendar,
  Layers,
  ShieldCheck,
  Sparkles,
  Camera,
  Upload,
} from 'lucide-react';
import { ITAsset, AssetCategory, AssetStatus, Department } from '../types/asset';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';
import { auth as labelAuth } from '../services/firebaseAuth';

interface AssetFormModalProps {
  isOpen: boolean;
  onClose: () => void;
  onSave: (assetData: Partial<ITAsset>) => void;
  initialAsset?: ITAsset | null;
  initialSerial?: string | null;
  assets?: ITAsset[];
  currencyCode?: string;
}

const CATEGORY_OPTIONS: { value: AssetCategory; label: string; hint: string }[] = [
  { value: 'laptop', label: 'Laptop', hint: 'Portable notebook' },
  { value: 'desktop', label: 'Workstation', hint: 'Desktop tower / mini' },
  { value: 'server', label: 'Server', hint: 'Rack / blade host' },
  { value: 'network', label: 'Network Switch', hint: 'Router / switch / AP' },
  { value: 'monitor', label: 'Display / Monitor', hint: 'External screen' },
  { value: 'mobile', label: 'Mobile / Tablet', hint: 'Phone / rugged tablet' },
  { value: 'peripheral', label: 'Peripheral', hint: 'Dock / scanner / printer' },
];

const STATUS_OPTIONS: { value: AssetStatus; label: string; hint: string }[] = [
  { value: 'available', label: 'Available in Stock', hint: 'Ready to assign' },
  { value: 'in_use', label: 'In Use / Assigned', hint: 'Deployed to staff' },
  { value: 'maintenance', label: 'Under Repair', hint: 'In service queue' },
  { value: 'reserved', label: 'Reserved Staging', hint: 'Held for onboarding' },
  { value: 'retired', label: 'Disposed / Retired', hint: 'Decommissioned' },
];

const LIFESPAN_OPTIONS: { value: string; label: string }[] = [
  { value: '24', label: '24 Mos (2 Yrs)' },
  { value: '36', label: '36 Mos (3 Yrs)' },
  { value: '48', label: '48 Mos (4 Yrs)' },
  { value: '60', label: '60 Mos (5 Yrs)' },
];

function getTodayIso(): string {
  return new Date().toISOString().split('T')[0];
}

function addYearsToIsoDate(baseIso: string, years: number): string {
  const isoRegex = /^\d{4}-\d{2}-\d{2}$/;
  const parsed = isoRegex.test(baseIso) ? new Date(`${baseIso}T00:00:00Z`) : new Date();
  const safeDate = Number.isNaN(parsed.getTime()) ? new Date() : parsed;
  safeDate.setUTCFullYear(safeDate.getUTCFullYear() + years);
  return safeDate.toISOString().split('T')[0];
}

function isValidIsoDate(value: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const [y, m, d] = value.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d));
  return (
    dt.getUTCFullYear() === y &&
    dt.getUTCMonth() === m - 1 &&
    dt.getUTCDate() === d
  );
}

export const AssetFormModal: React.FC<AssetFormModalProps> = ({
  isOpen,
  onClose,
  onSave,
  initialAsset,
  initialSerial,
  assets = [],
  currencyCode = 'USD',
}) => {
  const { t, isRtl } = useLanguage();

  const [tag, setTag] = useState('');
  const [serialNumber, setSerialNumber] = useState('');
  const [manufacturer, setManufacturer] = useState('');
  const [model, setModel] = useState('');
  const [category, setCategory] = useState<AssetCategory | ''>('');
  const [status, setStatus] = useState<AssetStatus | ''>('');
  const [location, setLocation] = useState('');
  const [purchaseDate, setPurchaseDate] = useState('');
  const [purchaseCost, setPurchaseCost] = useState('');
  const [residualValue, setResidualValue] = useState('');
  const [lifespanMonths, setLifespanMonths] = useState('');
  const [warrantyExpires, setWarrantyExpires] = useState('');
  const [processor, setProcessor] = useState('');
  const [ram, setRam] = useState('');
  const [storage, setStorage] = useState('');
  const [operatingSystem, setOperatingSystem] = useState('');
  const [assignedUser, setAssignedUser] = useState('');
  const [department, setDepartment] = useState<Department | ''>('');
  const [notes, setNotes] = useState('');
  const [formError, setFormError] = useState<string | null>(null);

  // Keep the preview opt-in. Packaged apps have no same-origin backend.
  const canScanLabel = (import.meta as any).env.DEV && (import.meta as any).env.VITE_TRACKORA_LABEL_SCAN === 'enabled' &&
    window.location.protocol === 'https:' && !!labelAuth.currentUser;
  const [isScanningLabel, setIsScanningLabel] = useState(false);
  const [selectedLabelImage, setSelectedLabelImage] = useState<string | null>(null);
  const [labelMimeType, setLabelMimeType] = useState('image/jpeg');
  const [isAnalyzingLabel, setIsAnalyzingLabel] = useState(false);
  const [scanSuggestions, setScanSuggestions] = useState<any | null>(null);
  const [scanError, setScanError] = useState<string | null>(null);

  const handleFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    if (file.size > 5 * 1024 * 1024) {
      setScanError('Image size exceeds maximum allowed limit (5MB)');
      return;
    }
    setLabelMimeType(file.type || 'image/jpeg');
    setScanError(null);
    const reader = new FileReader();
    reader.onload = () => {
      const result = reader.result as string;
      const base64 = result.includes(',') ? result.split(',')[1] : result;
      setSelectedLabelImage(base64);
      setScanSuggestions(null);
    };
    reader.onerror = () => {
      setScanError('Failed to read image file');
    };
    reader.readAsDataURL(file);
  };

  const handleAnalyzeLabel = async () => {
    if (!canScanLabel || !selectedLabelImage || !labelAuth.currentUser) return;
    if (!navigator.onLine) {
      setScanError(t('offlineScanError'));
      return;
    }
    setIsAnalyzingLabel(true);
    setScanError(null);
    try {
      const user = labelAuth.currentUser;
      const token = await user.getIdToken();
      if (!token || labelAuth.currentUser?.uid !== user.uid) throw new Error(t('labelScanError'));
      const res = await fetch('/api/scan-label', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          ...(token ? { 'Authorization': `Bearer ${token}` } : {}),
        },
        body: JSON.stringify({
          imageBase64: selectedLabelImage,
          mimeType: labelMimeType,
        }),
      });

      const data = await res.json();
      if (!res.ok || !data.success) {
        throw new Error(data.error || t('labelScanError'));
      }
      if (labelAuth.currentUser?.uid !== user.uid) return;
      setScanSuggestions(data.data);
    } catch (err: any) {
      setScanError(err.message || t('labelScanError'));
    } finally {
      setIsAnalyzingLabel(false);
    }
  };

  const handleApplySuggestions = () => {
    if (!scanSuggestions) return;
    if (!manufacturer && scanSuggestions.manufacturer) setManufacturer(scanSuggestions.manufacturer);
    if (!model && scanSuggestions.model) setModel(scanSuggestions.model);
    if (!serialNumber && scanSuggestions.serialNumber) setSerialNumber(scanSuggestions.serialNumber);
    if (!category && scanSuggestions.category && ['laptop', 'desktop', 'server', 'network', 'monitor', 'mobile', 'peripheral'].includes(scanSuggestions.category)) {
      setCategory(scanSuggestions.category as AssetCategory);
    }
    if (!processor && scanSuggestions.processor) setProcessor(scanSuggestions.processor);
    if (!ram && scanSuggestions.ram) setRam(scanSuggestions.ram);
    if (!storage && scanSuggestions.storage) setStorage(scanSuggestions.storage);
    if (!operatingSystem && scanSuggestions.operatingSystem) setOperatingSystem(scanSuggestions.operatingSystem);

    setIsScanningLabel(false);
    setSelectedLabelImage(null);
    setScanSuggestions(null);
  };

  const initSessionRef = useRef<string | null>(null);
  const tagInputRef = useRef<HTMLInputElement | null>(null);
  const manufacturerInputRef = useRef<HTMLInputElement | null>(null);
  const modelInputRef = useRef<HTMLInputElement | null>(null);
  const warrantyInputRef = useRef<HTMLInputElement | null>(null);
  const scrollContainerRef = useRef<HTMLDivElement | null>(null);
  const dialogRef = useRef<HTMLDivElement | null>(null);

  const changed = useRef(false);
  useBackLayer(isOpen, 75, () => { if (!changed.current || confirmDiscard(isRtl)) onClose(); });
  useFocusTrap(isOpen, dialogRef, onClose);

  useEffect(() => {
    if (!isOpen) {
      initSessionRef.current = null;
      return;
    }

    const sessionKey = initialAsset
      ? `edit:${initialAsset.id}`
      : `new:${initialSerial || ''}`;

    // Initialize only when opening or switching target record so typing is never reset
    if (initSessionRef.current === sessionKey) {
      return;
    }
    initSessionRef.current = sessionKey;
    changed.current = false;
    setFormError(null);

    if (initialAsset) {
      setTag(initialAsset.tag);
      setSerialNumber(initialAsset.serialNumber);
      setModel(initialAsset.model);
      setManufacturer(initialAsset.manufacturer);
      setCategory(initialAsset.category);
      setStatus(initialAsset.status);
      setLocation(initialAsset.location);
      setPurchaseDate(initialAsset.purchaseDate);
      setPurchaseCost(initialAsset.purchaseCost ? initialAsset.purchaseCost.toString() : '');
      setResidualValue(initialAsset.residualValue ? initialAsset.residualValue.toString() : '');
      setLifespanMonths(initialAsset.lifespanMonths.toString());
      setWarrantyExpires(initialAsset.warrantyExpires);
      setProcessor(initialAsset.processor || '');
      setRam(initialAsset.ram || '');
      setStorage(initialAsset.storage || '');
      setOperatingSystem(initialAsset.operatingSystem || '');
      setAssignedUser(initialAsset.assignedUser || '');
      setDepartment(initialAsset.department || '');
      setNotes(initialAsset.notes || '');
    } else {
      setTag('');
      setSerialNumber(initialSerial || '');
      setModel('');
      setManufacturer('');
      setCategory('');
      setStatus('');
      setLocation('');
      setPurchaseDate('');
      setPurchaseCost('');
      setResidualValue('');
      setLifespanMonths('');
      setWarrantyExpires('');
      setProcessor('');
      setRam('');
      setStorage('');
      setOperatingSystem('');
      setAssignedUser('');
      setDepartment('');
      setNotes('');
    }
  }, [isOpen, initialAsset, initialSerial]);

  if (!isOpen) return null;

  const sanitizeDecimal = (val: string) => val.replace(/[^0-9.]/g, '');

  const handleGenerateTag = () => {
    const suffix = Math.floor(10000 + Math.random() * 90000);
    setTag(`TAG-${suffix}`);
    if (formError) setFormError(null);
  };

  const handleWarrantyYearsPreset = (years: number) => {
    const base = isValidIsoDate(purchaseDate.trim()) ? purchaseDate.trim() : getTodayIso();
    setWarrantyExpires(addYearsToIsoDate(base, years));
    setFormError(null);
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();

    const trimmedTag = tag.trim();
    const trimmedManufacturer = manufacturer.trim();
    const trimmedModel = model.trim();
    const trimmedPurchaseDate = purchaseDate.trim();
    const trimmedWarranty = warrantyExpires.trim();

    if (!trimmedTag) {
      setFormError('Please enter an Asset Barcode Tag.');
      tagInputRef.current?.focus();
      tagInputRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      return;
    }

    if (!trimmedManufacturer) {
      setFormError('Please enter a Manufacturer.');
      manufacturerInputRef.current?.focus();
      manufacturerInputRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      return;
    }

    if (!trimmedModel) {
      setFormError('Please enter a Model Name.');
      modelInputRef.current?.focus();
      modelInputRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      return;
    }

    if (!category.trim() || category.trim().toLowerCase()==='all' || !status) {
      setFormError(isRtl ? 'اختر الفئة والحالة قبل الحفظ.' : 'Choose a category and status before saving.');
      return;
    }
    if (trimmedPurchaseDate && !isValidIsoDate(trimmedPurchaseDate)) {
      setFormError('Purchase Date must use YYYY-MM-DD format.');
      scrollContainerRef.current?.scrollTo({ top: 0, behavior: 'smooth' });
      return;
    }

    if (trimmedWarranty && !isValidIsoDate(trimmedWarranty)) {
      setFormError('Warranty Expires date must use YYYY-MM-DD format or tap a preset.');
      warrantyInputRef.current?.focus();
      warrantyInputRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      return;
    }

    const safePurchaseDate = trimmedPurchaseDate || getTodayIso();

    onSave({
      tag: trimmedTag.toUpperCase(),
      serialNumber: serialNumber.trim(),
      model: trimmedModel,
      manufacturer: trimmedManufacturer,
      category: category.trim(),
      status,
      location: location.trim(),
      purchaseDate: safePurchaseDate,
      purchaseCost: parseFloat(purchaseCost) || 0,
      residualValue: parseFloat(residualValue) || 0,
      lifespanMonths: parseInt(lifespanMonths, 10) || 36,
      warrantyExpires: trimmedWarranty,
      processor: processor.trim(),
      ram: ram.trim(),
      storage: storage.trim(),
      operatingSystem: operatingSystem.trim(),
      assignedUser: assignedUser.trim() || undefined,
      department: department.trim() || undefined,
      notes: notes.trim(),
    });
    onClose();
  };

  return (
    <div
      ref={dialogRef}
      onChangeCapture={() => { changed.current = true; }}
      onClickCapture={e => { if ((e.target as Element).closest('button[aria-pressed],button[role="radio"]')) changed.current = true; }}
      tabIndex={-1}
      className="trackora-sheet-enter fixed inset-0 z-50 flex flex-col trackora-asset-modal pt-safe outline-none"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="asset-form-title"
    >
      {/* Sticky Top Header */}
      <header className="h-14 px-4 sm:px-6 border-b trackora-asset-modal-bar flex items-center justify-between shrink-0">
        <div className="flex items-center gap-3 min-w-0">
          <div className="w-10 h-10 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
            <Tag className="w-5 h-5" aria-hidden="true" />
          </div>
          <div className="min-w-0 text-start">
            <h2 id="asset-form-title" className="font-semibold text-base truncate trackora-field-label">
              {initialAsset ? t('edit') : t('addAsset')}
            </h2>
          </div>
        </div>
        <div className="flex items-center gap-2">
          {canScanLabel && (
          <button
            type="button"
            onClick={() => setIsScanningLabel(true)}
            className="trackora-btn-tonal rounded-full px-3.5 py-1.5 text-xs font-semibold flex items-center gap-1.5 shrink-0"
          >
            <Sparkles className="w-4 h-4 text-[var(--m3-primary)]" aria-hidden="true" />
            <span>{t('scanLabelWithAI')}</span>
          </button>
          )}
          <button
            type="button"
            onClick={onClose}
            aria-label={t('close')}
            className="trackora-header-button shrink-0"
          >
            <X className="w-5 h-5" aria-hidden="true" />
          </button>
        </div>
      </header>

      {/* Single-Column Scrollable Form + Sticky Action Bar */}
      <form onSubmit={handleSubmit} noValidate className="flex-1 min-h-0 flex flex-col overflow-hidden">
        <div
          ref={scrollContainerRef}
          className="flex-1 min-h-0 overflow-y-auto overscroll-contain px-4 sm:px-6 py-5"
        >
          <div className="w-full max-w-2xl mx-auto space-y-5 pb-4 text-start">
            {formError && (
              <div
                role="alert"
                className="trackora-form-error rounded-2xl px-4 py-3 flex items-start gap-2.5 text-sm font-medium"
              >
                <AlertCircle className="w-5 h-5 shrink-0 mt-0.5" />
                <span>{formError}</span>
              </div>
            )}

            {/* Section 1: Identity */}
            <section className="trackora-asset-modal-card rounded-3xl p-4 space-y-4">
              <div className="flex items-center gap-2">
                <Tag className="w-4 h-4 text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                <h3 className="text-sm font-semibold trackora-field-label">Hardware Identity</h3>
              </div>

              <div className="space-y-4">
                <div>
                  <div className="flex items-center justify-between gap-2 mb-1.5">
                    <label htmlFor="asset-tag" className="text-xs font-semibold trackora-field-label">
                      Asset Barcode Tag *
                    </label>
                    {!initialAsset && (
                      <button
                        type="button"
                        onClick={handleGenerateTag}
                        className="min-h-[48px] px-3.5 py-2 rounded-xl text-xs font-semibold trackora-option-btn"
                      >
                        {t('autoTag')}
                      </button>
                    )}
                  </div>
                  <input
                    id="asset-tag"
                    ref={tagInputRef}
                    type="text"
                    value={tag}
                    onChange={(e) => {
                      setTag(e.target.value);
                      if (formError) setFormError(null);
                    }}
                    placeholder="Asset tag"
                    autoComplete="off"
                    autoCorrect="off"
                    spellCheck={false}
                    required
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] font-mono uppercase font-bold trackora-field trackora-field-tag"
                  />
                </div>

                <div>
                  <label htmlFor="asset-serial" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Manufacturer Serial No.
                  </label>
                  <input
                    id="asset-serial"
                    type="text"
                    value={serialNumber}
                    onChange={(e) => setSerialNumber(e.target.value)}
                    placeholder="Serial number"
                    autoComplete="off"
                    autoCorrect="off"
                    spellCheck={false}
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] font-mono trackora-field"
                  />
                  {(() => {
                    const trimmedSerial = serialNumber.trim();
                    const duplicateAsset = assets.find(
                      (a) =>
                        a.serialNumber.trim().toLowerCase() === trimmedSerial.toLowerCase() &&
                        trimmedSerial !== '' &&
                        (!initialAsset || a.id !== initialAsset.id)
                    );
                    return duplicateAsset ? (
                      <div className="mt-1.5 p-2 rounded-xl bg-amber-500/10 text-amber-600 dark:text-amber-400 text-xs font-semibold flex items-center gap-1.5" role="alert">
                        <span>Warning: Serial number "{serialNumber}" is already assigned to asset {duplicateAsset.tag}.</span>
                      </div>
                    ) : null;
                  })()}
                </div>

                <div>
                  <label htmlFor="asset-manufacturer" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Manufacturer *
                  </label>
                  <input
                    id="asset-manufacturer"
                    ref={manufacturerInputRef}
                    type="text"
                    value={manufacturer}
                    onChange={(e) => {
                      setManufacturer(e.target.value);
                      if (formError) setFormError(null);
                    }}
                    placeholder="Manufacturer name"
                    autoComplete="off"
                    autoCapitalize="words"
                    spellCheck={false}
                    required
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] trackora-field"
                  />
                </div>

                <div>
                  <label htmlFor="asset-model" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Model Name *
                  </label>
                  <input
                    id="asset-model"
                    ref={modelInputRef}
                    type="text"
                    value={model}
                    onChange={(e) => {
                      setModel(e.target.value);
                      if (formError) setFormError(null);
                    }}
                    placeholder="Model name"
                    autoComplete="off"
                    autoCapitalize="words"
                    spellCheck={false}
                    required
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] trackora-field"
                  />
                </div>

                <div>
                  <label htmlFor="asset-location" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Location
                  </label>
                  <input
                    id="asset-location"
                    type="text"
                    value={location}
                    onChange={(e) => setLocation(e.target.value)}
                    placeholder="Office, room, or rack"
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] trackora-field"
                  />
                </div>
              </div>
            </section>

            {/* Section 2: Inline Category Selection */}
            <section className="trackora-asset-modal-card rounded-3xl p-4 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <Layers className="w-4 h-4 text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                  <h3 id="asset-category-label" className="text-sm font-semibold trackora-field-label">
                    Category
                  </h3>
                </div>
                <span className="text-xs font-medium trackora-field-muted">
                  {CATEGORY_OPTIONS.find((c) => c.value === category)?.label || category}
                </span>
              </div>

              <div
                role="radiogroup"
                aria-labelledby="asset-category-label"
                className="space-y-2"
              >
                {CATEGORY_OPTIONS.map((opt) => {
                  const selected = category === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      role="radio"
                      aria-checked={selected}
                      onClick={() => setCategory(opt.value)}
                      className="w-full min-h-[48px] rounded-2xl px-3.5 py-2.5 flex items-center justify-between gap-3 text-start trackora-option-btn"
                    >
                      <div className="min-w-0">
                        <div className="text-sm font-semibold leading-tight">{opt.label}</div>
                        <div className="text-xs trackora-field-muted mt-0.5">{opt.hint}</div>
                      </div>
                      <span
                        className={`w-5 h-5 rounded-full flex items-center justify-center shrink-0 border ${
                          selected
                            ? 'bg-[var(--m3-primary)] border-[var(--m3-primary)] text-[var(--m3-on-primary)]'
                            : 'border-[var(--m3-outline)] text-transparent'
                        }`}
                      >
                        <Check className="w-3.5 h-3.5" aria-hidden="true" />
                      </span>
                    </button>
                  );
                })}
              </div>
            </section>

            <section className="trackora-asset-modal-card rounded-3xl p-4 space-y-3">
              <label className="block text-sm font-semibold">{isRtl?'فئة مخصصة':'Custom category'}
                <input className="trackora-field mt-2 w-full min-h-12 rounded-2xl px-3" maxLength={48} value={CATEGORY_OPTIONS.some(o=>o.value===category)?'':category} onChange={e=>setCategory(e.target.value)} />
              </label>
              <div className="flex flex-wrap gap-2">{Array.from(new Set(assets.map(a=>a.category))).filter(c=>!CATEGORY_OPTIONS.some(o=>o.value===c)).map(c=><button type="button" key={c} aria-pressed={category===c} className="trackora-option-btn rounded-full min-h-12 px-4" onClick={()=>setCategory(c)}>{c}</button>)}</div>
              <label className="block text-sm font-semibold">{t('department')}<input maxLength={80} className="trackora-field mt-2 w-full min-h-12 rounded-2xl px-3" value={department} onChange={e=>setDepartment(e.target.value)} /></label>
              <div className="flex flex-wrap gap-2">{Array.from(new Set(assets.map(a=>a.department).filter(Boolean))).map(d=><button type="button" key={d} className="trackora-option-btn rounded-full min-h-12 px-4" onClick={()=>setDepartment(d!)}>{d}</button>)}</div>
            </section>
            {/* Section 3: Inline Status Selection */}
            <section className="trackora-asset-modal-card rounded-3xl p-4 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <ShieldCheck className="w-4 h-4 text-[var(--m3-tone-success-text)] shrink-0" aria-hidden="true" />
                  <h3 id="asset-status-label" className="text-sm font-semibold trackora-field-label">
                    Initial Status
                  </h3>
                </div>
                <span className="text-xs font-medium trackora-field-muted">
                  {STATUS_OPTIONS.find((s) => s.value === status)?.label}
                </span>
              </div>

              <div
                role="radiogroup"
                aria-labelledby="asset-status-label"
                className="space-y-2"
              >
                {STATUS_OPTIONS.map((opt) => {
                  const selected = status === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      role="radio"
                      aria-checked={selected}
                      onClick={() => setStatus(opt.value)}
                      className="w-full min-h-[48px] rounded-2xl px-3.5 py-2.5 flex items-center justify-between gap-3 text-start trackora-option-btn"
                    >
                      <div className="min-w-0">
                        <div className="text-sm font-semibold leading-tight">{opt.label}</div>
                        <div className="text-xs trackora-field-muted mt-0.5">{opt.hint}</div>
                      </div>
                      <span
                        className={`w-5 h-5 rounded-full flex items-center justify-center shrink-0 border ${
                          selected
                            ? 'bg-[var(--m3-primary)] border-[var(--m3-primary)] text-[var(--m3-on-primary)]'
                            : 'border-[var(--m3-outline)] text-transparent'
                        }`}
                      >
                        <Check className="w-3.5 h-3.5" aria-hidden="true" />
                      </span>
                    </button>
                  );
                })}
              </div>
            </section>

            {/* Section 4: Financials, Lifespan & Warranty */}
            <section className="trackora-asset-modal-card rounded-3xl p-4 space-y-4">
              <div className="flex items-center gap-2">
                <DollarSign className="w-4 h-4 text-[var(--m3-tone-success-text)] shrink-0" aria-hidden="true" />
                <h3 className="text-sm font-semibold trackora-field-label">
                  Capital Expenditure &amp; Depreciation
                </h3>
              </div>

              <div className="space-y-4">
                <div>
                  <label htmlFor="asset-purchase-cost" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Purchase Price ({currencyCode})
                  </label>
                  <input
                    id="asset-purchase-cost"
                    type="text"
                    inputMode="decimal"
                    value={purchaseCost}
                    onChange={(e) => setPurchaseCost(sanitizeDecimal(e.target.value))}
                    placeholder="0"
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] font-mono trackora-field"
                  />
                </div>

                <div>
                  <label htmlFor="asset-residual-value" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Salvage Value ({currencyCode})
                  </label>
                  <input
                    id="asset-residual-value"
                    type="text"
                    inputMode="decimal"
                    value={residualValue}
                    onChange={(e) => setResidualValue(sanitizeDecimal(e.target.value))}
                    placeholder="0"
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] font-mono trackora-field"
                  />
                </div>

                {/* Inline Lifespan Options */}
                <div>
                  <p className="text-xs trackora-field-label mb-2">{isRtl ? 'إذا تركت المدة أو تاريخ الشراء فارغًا، يُستخدم ٣٦ شهرًا أو تاريخ اليوم عند الحفظ.' : 'Leave blank to use 36 months for lifespan and today for the purchase date when saving.'}</p>
                  <span id="asset-lifespan-label" className="block text-xs font-semibold trackora-field-label mb-2">
                    Depreciation Lifespan (Months)
                  </span>
                  <div
                    role="radiogroup"
                    aria-labelledby="asset-lifespan-label"
                    className="grid grid-cols-2 gap-2"
                  >
                    {LIFESPAN_OPTIONS.map((opt) => {
                      const selected = lifespanMonths === opt.value;
                      return (
                        <button
                          key={opt.value}
                          type="button"
                          role="radio"
                          aria-checked={selected}
                          onClick={() => setLifespanMonths(opt.value)}
                          className="min-h-[48px] rounded-xl px-3 py-2 text-xs font-semibold flex items-center justify-between gap-2 trackora-option-btn"
                        >
                          <span>{opt.label}</span>
                          {selected && <Check className="w-4 h-4 shrink-0" />}
                        </button>
                      );
                    })}
                  </div>
                </div>

                {/* Inline Purchase Date */}
                <div>
                  <div className="flex items-center justify-between gap-2 mb-1.5">
                    <label htmlFor="asset-purchase-date" className="text-xs font-semibold trackora-field-label flex items-center gap-1.5">
                      <Calendar className="w-3.5 h-3.5 text-blue-500" />
                      <span>Purchase Date (YYYY-MM-DD)</span>
                    </label>
                    <button
                      type="button"
                      onClick={() => {
                        setPurchaseDate(getTodayIso());
                        if (formError) setFormError(null);
                      }}
                      className="min-h-[48px] px-3.5 py-2 rounded-xl text-xs font-semibold trackora-option-btn"
                    >
                      Today
                    </button>
                  </div>
                  <input
                    id="asset-purchase-date"
                    type="text"
                    inputMode="numeric"
                    maxLength={10}
                    value={purchaseDate}
                    onChange={(e) => {
                      setPurchaseDate(e.target.value);
                      if (formError) setFormError(null);
                    }}
                    placeholder="YYYY-MM-DD"
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] font-mono trackora-field"
                  />
                </div>

                {/* Inline Warranty Expiration */}
                <div>
                  <div className="flex items-center justify-between gap-2 mb-1.5">
                    <label htmlFor="asset-warranty-expires" className="text-xs font-semibold trackora-field-label flex items-center gap-1.5">
                      <Calendar className="w-3.5 h-3.5 text-emerald-500" />
                      <span>Warranty Expires (YYYY-MM-DD)</span>
                    </label>
                    {warrantyExpires && (
                      <button
                        type="button"
                        onClick={() => {
                          setWarrantyExpires('');
                          if (formError) setFormError(null);
                        }}
                        className="min-h-[48px] px-3.5 py-2 rounded-xl text-xs font-semibold trackora-option-btn"
                      >
                        Clear
                      </button>
                    )}
                  </div>

                  <div className="grid grid-cols-4 gap-2 mb-2.5">
                    {[1, 2, 3, 5].map((yrs) => {
                      const base = isValidIsoDate(purchaseDate.trim())
                        ? purchaseDate.trim()
                        : getTodayIso();
                      const target = addYearsToIsoDate(base, yrs);
                      const isPresetActive = warrantyExpires === target;
                      return (
                        <button
                          key={yrs}
                          type="button"
                          aria-pressed={isPresetActive}
                          onClick={() => handleWarrantyYearsPreset(yrs)}
                          className="min-h-[48px] rounded-xl px-2 py-1.5 text-xs font-semibold trackora-option-btn"
                        >
                          +{yrs} {yrs === 1 ? 'Yr' : 'Yrs'}
                        </button>
                      );
                    })}
                  </div>

                  <input
                    id="asset-warranty-expires"
                    ref={warrantyInputRef}
                    type="text"
                    inputMode="numeric"
                    maxLength={10}
                    value={warrantyExpires}
                    onChange={(e) => {
                      setWarrantyExpires(e.target.value);
                      if (formError) setFormError(null);
                    }}
                    placeholder="YYYY-MM-DD"
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] font-mono trackora-field"
                  />
                </div>
              </div>
            </section>

            {/* Section 5: Hardware Specs (Optional) */}
            <section className="trackora-asset-modal-card rounded-2xl p-4 space-y-4">
              <div className="flex items-center gap-2">
                <Cpu className="w-4 h-4 text-blue-500 shrink-0" />
                <h3 className="text-sm font-bold trackora-field-label">
                  Hardware Specs (Optional)
                </h3>
              </div>

              <div className="space-y-4">
                <div>
                  <label htmlFor="asset-cpu" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    CPU / Chip
                  </label>
                  <input
                    id="asset-cpu"
                    type="text"
                    placeholder="Processor model"
                    value={processor}
                    onChange={(e) => setProcessor(e.target.value)}
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] trackora-field"
                  />
                </div>

                <div>
                  <label htmlFor="asset-ram" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    RAM
                  </label>
                  <input
                    id="asset-ram"
                    type="text"
                    placeholder="Memory capacity"
                    value={ram}
                    onChange={(e) => setRam(e.target.value)}
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] trackora-field"
                  />
                </div>

                <div>
                  <label htmlFor="asset-storage" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Storage
                  </label>
                  <input
                    id="asset-storage"
                    type="text"
                    placeholder="Storage capacity"
                    value={storage}
                    onChange={(e) => setStorage(e.target.value)}
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] trackora-field"
                  />
                </div>

                <div>
                  <label htmlFor="asset-os" className="block text-xs font-semibold trackora-field-label mb-1.5">
                    Operating System
                  </label>
                  <input
                    id="asset-os"
                    type="text"
                    placeholder="OS version"
                    value={operatingSystem}
                    onChange={(e) => setOperatingSystem(e.target.value)}
                    autoComplete="off"
                    className="w-full min-h-[46px] rounded-xl px-3.5 py-2.5 text-[15px] trackora-field"
                  />
                </div>
              </div>
            </section>

            {/* Section 6: Notes */}
            <section className="trackora-asset-modal-card rounded-2xl p-4 space-y-2">
              <label htmlFor="asset-notes" className="block text-xs font-semibold trackora-field-label">
                Deployment &amp; Security Notes
              </label>
              <textarea
                id="asset-notes"
                rows={3}
                value={notes}
                onChange={(e) => setNotes(e.target.value)}
                placeholder="Additional deployment or security notes"
                className="w-full rounded-xl px-3.5 py-2.5 text-[15px] trackora-field resize-y min-h-[88px]"
              />
            </section>
          </div>
        </div>

        {/* Sticky Bottom Footer */}
        <footer className="px-4 sm:px-6 py-3 border-t trackora-asset-modal-bar pb-safe shrink-0">
          <div className="w-full max-w-2xl mx-auto flex items-center gap-3">
            <button
              type="button"
              onClick={onClose}
              className="px-5 min-h-[48px] rounded-full text-sm font-semibold trackora-btn-surface shrink-0"
            >
              {t('cancel')}
            </button>
            <button
              type="submit"
              className="flex-1 min-h-[48px] px-5 rounded-full trackora-btn-primary font-semibold text-sm flex items-center justify-center gap-2"
            >
              <Save className="w-4 h-4 shrink-0" aria-hidden="true" />
              <span>{initialAsset ? t('save') : t('registerHardware')}</span>
            </button>
          </div>
        </footer>
      </form>

      {/* Label Scan AI Modal */}
      {canScanLabel && isScanningLabel && (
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
                  <Sparkles className="w-5 h-5" aria-hidden="true" />
                </div>
                <h3 className="text-base font-bold">{t('scanLabelWithAI')}</h3>
              </div>
              <button
                type="button"
                onClick={() => { setIsScanningLabel(false); setSelectedLabelImage(null); setScanSuggestions(null); setScanError(null); }}
                className="trackora-header-button"
              >
                <X className="w-5 h-5" aria-hidden="true" />
              </button>
            </div>

            {scanError && (
              <div role="alert" className="trackora-form-error rounded-2xl px-4 py-3 text-xs font-medium flex items-center gap-2">
                <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />
                <span>{scanError}</span>
              </div>
            )}

            {!selectedLabelImage ? (
              <div className="border-2 border-dashed border-[var(--m3-outline)] rounded-3xl p-8 text-center space-y-4">
                <div className="w-12 h-12 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center mx-auto">
                  <Camera className="w-6 h-6" aria-hidden="true" />
                </div>
                <div className="space-y-1">
                  <p className="text-sm font-semibold">{isRtl ? 'التقاط أو اختيار صورة ملصق الجهاز' : 'Capture or select device label photo'}</p>
                  <p className="text-xs text-[var(--m3-on-surface-variant)]">{isRtl ? 'استخدم كاميرا الجهاز أو ارفع صورة واضحة لملصق الباركود أو العتاد.' : 'Use your camera or upload a clear photo of the asset placard or barcode label.'}</p>
                </div>
                <label className="trackora-btn-primary inline-flex items-center gap-2 px-5 py-3 rounded-full text-xs font-semibold cursor-pointer">
                  <Upload className="w-4 h-4" aria-hidden="true" />
                  <span>{isRtl ? 'اختيار صورة الملصق' : 'Select Label Image'}</span>
                  <input
                    type="file"
                    accept="image/*"
                    capture="environment"
                    className="hidden"
                    onChange={handleFileChange}
                  />
                </label>
              </div>
            ) : (
              <div className="space-y-4">
                <div className="relative rounded-2xl overflow-hidden bg-black/10 h-48 flex items-center justify-center">
                  <img
                    src={`data:${labelMimeType};base64,${selectedLabelImage}`}
                    alt="Label preview"
                    className="max-h-full max-w-full object-contain"
                  />
                </div>

                {!scanSuggestions && !isAnalyzingLabel && (
                  <div className="flex gap-2 justify-end">
                    <button
                      type="button"
                      onClick={() => setSelectedLabelImage(null)}
                      className="trackora-btn-surface min-h-[44px] px-4 rounded-full text-xs font-semibold"
                    >
                      {t('cancel')}
                    </button>
                    <button
                      type="button"
                      onClick={handleAnalyzeLabel}
                      className="trackora-btn-primary min-h-[44px] px-5 rounded-full text-xs font-semibold flex items-center gap-1.5"
                    >
                      <Sparkles className="w-4 h-4" aria-hidden="true" />
                      <span>{t('analyzeLabel')}</span>
                    </button>
                  </div>
                )}

                {isAnalyzingLabel && (
                  <div className="text-center py-6 space-y-2">
                    <div className="w-8 h-8 border-3 border-[var(--m3-primary)] border-t-transparent rounded-full animate-spin mx-auto" />
                    <p className="text-xs font-medium text-[var(--m3-on-surface-variant)]">{t('analyzingLabel')}</p>
                  </div>
                )}

                {scanSuggestions && (
                  <div className="space-y-3 border-t pt-4">
                    <h4 className="text-xs font-bold text-[var(--m3-primary)]">{isRtl ? 'النتائج المستخرجة' : 'Extracted Label Data'}</h4>
                    <div className="grid grid-cols-2 gap-2 text-xs bg-[var(--m3-surface-container)] p-3 rounded-2xl">
                      <div><span className="text-[var(--m3-on-surface-variant)]">Manufacturer:</span> <span className="font-semibold">{scanSuggestions.manufacturer || '—'}</span></div>
                      <div><span className="text-[var(--m3-on-surface-variant)]">Model:</span> <span className="font-semibold">{scanSuggestions.model || '—'}</span></div>
                      <div><span className="text-[var(--m3-on-surface-variant)]">Serial:</span> <span className="font-semibold font-mono">{scanSuggestions.serialNumber || '—'}</span></div>
                      <div><span className="text-[var(--m3-on-surface-variant)]">Category:</span> <span className="font-semibold">{scanSuggestions.category || '—'}</span></div>
                      <div><span className="text-[var(--m3-on-surface-variant)]">CPU:</span> <span className="font-semibold">{scanSuggestions.processor || '—'}</span></div>
                      <div><span className="text-[var(--m3-on-surface-variant)]">RAM:</span> <span className="font-semibold">{scanSuggestions.ram || '—'}</span></div>
                    </div>
                    <div className="flex justify-end gap-2 pt-2">
                      <button
                        type="button"
                        onClick={() => { setSelectedLabelImage(null); setScanSuggestions(null); }}
                        className="trackora-btn-surface min-h-[44px] px-4 rounded-full text-xs font-semibold"
                      >
                        {t('cancel')}
                      </button>
                      <button
                        type="button"
                        onClick={handleApplySuggestions}
                        className="trackora-btn-primary min-h-[44px] px-5 rounded-full text-xs font-semibold flex items-center gap-1.5"
                      >
                        <Check className="w-4 h-4" aria-hidden="true" />
                        <span>{t('applyToBlankFields')}</span>
                      </button>
                    </div>
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
};





