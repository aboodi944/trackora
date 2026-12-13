import React, { useRef } from 'react';
import { X, Printer, ShieldCheck, Laptop, Building2, Mail, Calendar, UserCheck } from 'lucide-react';
import { ITAsset, CustodyRecord } from '../types/asset';
import { useLanguage } from '../i18n/LanguageContext';
import { triggerNativeHaptic } from '../utils/nativeAndroid';

interface CustodyDocumentModalProps {
  isOpen: boolean;
  onClose: () => void;
  employeeName: string;
  employeeEmail: string;
  department: string;
  assets: ITAsset[];
  custodyRecord?: CustodyRecord | null;
}

export const CustodyDocumentModal: React.FC<CustodyDocumentModalProps> = ({
  isOpen,
  onClose,
  employeeName,
  employeeEmail,
  department,
  assets,
  custodyRecord,
}) => {
  const { t, isRtl } = useLanguage();
  const printRef = useRef<HTMLDivElement | null>(null);

  if (!isOpen) return null;

  const handlePrint = () => {
    void triggerNativeHaptic('tap');
    try {
      window.print();
    } catch {
      window.alert(t('printFailed'));
    }
  };

  const currentDate = new Date().toISOString().slice(0, 10);
  const condition = custodyRecord?.conditionAtHandover || 'Excellent';
  const signature = custodyRecord?.signatureDataUrl;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="custody-doc-title"
    >
      <div className="w-full max-w-2xl max-h-[90dvh] rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] flex flex-col shadow-2xl border border-[var(--m3-outline-variant)] overflow-hidden">
        {/* Header */}
        <div className="h-14 px-6 border-b border-[var(--m3-outline-variant)] flex items-center justify-between shrink-0 bg-[var(--m3-surface-container)]">
          <div className="flex items-center gap-2.5">
            <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary)] text-white flex items-center justify-center">
              <ShieldCheck className="w-5 h-5" aria-hidden="true" />
            </div>
            <h3 id="custody-doc-title" className="text-sm font-bold">
              {t('printableCustodyDoc')}
            </h3>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={handlePrint}
              className="min-h-[40px] px-4 rounded-full trackora-btn-primary text-xs font-semibold flex items-center gap-1.5"
            >
              <Printer className="w-4 h-4" aria-hidden="true" />
              <span>{t('printCustodyDocument')}</span>
            </button>
            <button
              type="button"
              onClick={onClose}
              className="w-10 h-10 rounded-full flex items-center justify-center hover:bg-[var(--m3-surface-container-highest)] text-[var(--m3-on-surface-variant)]"
              aria-label={t('close')}
            >
              <X className="w-5 h-5" aria-hidden="true" />
            </button>
          </div>
        </div>

        {/* Scrollable Printable Area */}
        <div className="p-6 overflow-y-auto space-y-6 text-xs flex-1" ref={printRef}>
          <div className="text-center space-y-1 pb-4 border-b border-[var(--m3-outline-variant)]">
            <h2 className="text-lg font-bold text-[var(--m3-primary)]">{t('appName')} · {t('custodyTitle')}</h2>
            <p className="text-[var(--m3-on-surface-variant)]">{t('custodySubtitle')}</p>
          </div>

          {/* Employee & Date Details */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 rounded-2xl bg-[var(--m3-surface-container)] p-4">
            <div className="space-y-1">
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block">{t('assigneeName')}</span>
              <span className="text-sm font-bold block">{employeeName || t('unassigned')}</span>
            </div>
            <div className="space-y-1">
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block">{t('corporateEmail')}</span>
              <span className="text-xs font-mono font-medium block" dir="ltr">{employeeEmail || 'N/A'}</span>
            </div>
            <div className="space-y-1">
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block">{t('department')}</span>
              <span className="text-xs font-medium block">{department || 'N/A'}</span>
            </div>
            <div className="space-y-1">
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block">{t('condition')}</span>
              <span className="text-xs font-medium block">{condition}</span>
            </div>
          </div>

          {/* Assigned Equipment Table / List */}
          <div className="space-y-3">
            <h4 className="font-bold text-xs uppercase tracking-wider text-[var(--m3-primary)]">
              {t('assignedEquipment')} ({assets.length})
            </h4>
            <div className="space-y-2">
              {assets.map((asset) => (
                <div key={asset.id} className="rounded-2xl border border-[var(--m3-outline-variant)] p-3.5 flex items-center justify-between gap-3 bg-[var(--m3-surface)]">
                  <div className="flex items-center gap-3 min-w-0">
                    <div className="w-8 h-8 rounded-xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
                      <Laptop className="w-4 h-4" aria-hidden="true" />
                    </div>
                    <div className="min-w-0">
                      <div className="font-mono text-xs font-bold text-[var(--m3-primary)]">
                        {asset.tag} {asset.serialNumber ? `· SN: ${asset.serialNumber}` : ''}
                      </div>
                      <div className="text-xs font-medium truncate mt-0.5">
                        {asset.manufacturer} {asset.model} ({asset.category})
                      </div>
                    </div>
                  </div>
                  <div className="text-end text-[11px] text-[var(--m3-on-surface-variant)] shrink-0">
                    {asset.location}
                  </div>
                </div>
              ))}
              {!assets.length && (
                <p className="text-xs text-[var(--m3-on-surface-variant)] py-2 text-center">
                  {t('noCustodyHistory')}
                </p>
              )}
            </div>
          </div>

          {/* Legal Notice */}
          <div className="rounded-2xl bg-[var(--m3-surface-container)] p-4 text-[11px] text-[var(--m3-on-surface-variant)] leading-relaxed">
            {t('custodyNotice')}
          </div>

          {/* Signature Area */}
          <div className="pt-4 border-t border-[var(--m3-outline-variant)] flex items-center justify-between gap-4">
            <div>
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block">{t('signedTransfers')}</span>
              <span className="text-xs font-mono font-medium block">{custodyRecord?.assignedDate || currentDate}</span>
            </div>
            <div className="text-end">
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block mb-1">{t('signaturePrompt')}</span>
              {signature ? (
                <div className="h-16 w-48 border border-[var(--m3-outline-variant)] rounded-xl bg-white flex items-center justify-center overflow-hidden">
                  <img src={signature} alt="Signature" className="max-h-full max-w-full object-contain" />
                </div>
              ) : (
                <div className="h-16 w-48 border border-dashed border-[var(--m3-outline-variant)] rounded-xl flex items-center justify-center text-[10px] text-slate-400">
                  {t('unassigned')}
                </div>
              )}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
