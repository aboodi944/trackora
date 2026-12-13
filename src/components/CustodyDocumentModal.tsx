import React, { useState } from 'react';
import { X, Printer, ShieldCheck, Laptop, Download, AlertCircle } from 'lucide-react';
import { ITAsset, CustodyRecord } from '../types/asset';
import { useLanguage } from '../i18n/LanguageContext';
import { isNativeAndroid, triggerNativeHaptic } from '../utils/nativeAndroid';
import { registerPlugin } from '@capacitor/core';

interface LabelPrintPlugin {
  printHtml(options: { html: string; jobName: string }): Promise<{ started: boolean }>;
}
const LabelPrint = registerPlugin<LabelPrintPlugin>('LabelPrint');

interface BackupFilePlugin {
  save(options: { name: string; base64: string }): Promise<{ saved: boolean }>;
}
const BackupFile = registerPlugin<BackupFilePlugin>('BackupFile');

interface CustodyDocumentModalProps {
  isOpen: boolean;
  onClose: () => void;
  employeeName: string;
  employeeEmail: string;
  department: string;
  assets: ITAsset[];
  custodyRecord?: CustodyRecord | null;
}

function escapePrintText(value: string): string {
  return value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

function buildCustodyPrintableHtml(
  employeeName: string,
  employeeEmail: string,
  department: string,
  assets: ITAsset[],
  custodyRecord?: CustodyRecord | null,
  isRtl: boolean = false
): string {
  const date = custodyRecord?.assignedDate || new Date().toISOString().slice(0, 10);
  const condition = custodyRecord?.conditionAtHandover || 'Excellent';
  const imageData = custodyRecord?.signatureDataUrl || '';
  const signature = /^data:image\/png;base64,[A-Za-z0-9+/]+={0,2}$/.test(imageData) ? imageData : '';
  const notes = custodyRecord?.notes;

  const assetsRows = assets.map(a => `
    <tr>
      <td style="padding: 10px; border-bottom: 1px solid #e2e8f0; font-family: monospace; font-weight: bold; color: #0B57D0;">${escapePrintText(a.tag)}</td>
      <td style="padding: 10px; border-bottom: 1px solid #e2e8f0;">${escapePrintText(a.manufacturer)} ${escapePrintText(a.model)}</td>
      <td style="padding: 10px; border-bottom: 1px solid #e2e8f0; font-family: monospace;">${escapePrintText(a.serialNumber || 'N/A')}</td>
      <td style="padding: 10px; border-bottom: 1px solid #e2e8f0;">${escapePrintText(a.location || 'N/A')}</td>
    </tr>
  `).join('');

  return `<!DOCTYPE html>
<html lang="${isRtl ? 'ar' : 'en'}" dir="${isRtl ? 'rtl' : 'ltr'}">
<head>
  <meta charset="utf-8">
  <title>Trackora Custody Transfer - ${escapePrintText(employeeName)}</title>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; margin: 0; padding: 24px; color: #111827; background: #ffffff; }
    .header { text-align: center; border-bottom: 2px solid #0B57D0; padding-bottom: 16px; margin-bottom: 24px; }
    .header h1 { font-size: 20px; color: #0B57D0; margin: 0 0 4px 0; }
    .header p { font-size: 12px; color: #475569; margin: 0; }
    .grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; background: #f8fafc; padding: 16px; border-radius: 12px; margin-bottom: 24px; }
    .field label { font-size: 10px; text-transform: uppercase; color: #64748b; display: block; margin-bottom: 2px; font-weight: bold; }
    .field span { font-size: 13px; font-weight: 600; color: #0f172a; }
    table { width: 100%; border-collapse: collapse; margin-bottom: 24px; font-size: 12px; }
    th { background: #f1f5f9; padding: 10px; text-align: ${isRtl ? 'right' : 'left'}; font-weight: 600; color: #334155; border-bottom: 2px solid #cbd5e1; }
    .notice { background: #f8fafc; border-left: 4px solid #0B57D0; padding: 12px; font-size: 11px; line-height: 1.5; color: #334155; border-radius: 0 8px 8px 0; margin-bottom: 24px; }
    .footer { display: flex; justify-content: space-between; align-items: flex-end; margin-top: 32px; border-top: 1px solid #e2e8f0; padding-top: 16px; }
    .sig-box { border: 1px solid #cbd5e1; border-radius: 8px; width: 200px; height: 70px; display: flex; align-items: center; justify-content: center; background: #fff; margin-top: 4px; }
    .sig-box img { max-height: 60px; max-width: 190px; object-fit: contain; }
  </style>
</head>
<body>
  <div class="header">
    <h1>Trackora Enterprise IT Operations</h1>
    <p>Official IT Equipment Custody Handover &amp; Responsibility Transfer</p>
  </div>

  <div class="grid">
    <div class="field">
      <label>Assignee Name</label>
      <span>${escapePrintText(employeeName || 'N/A')}</span>
    </div>
    <div class="field">
      <label>Corporate Email</label>
      <span style="font-family: monospace;">${escapePrintText(employeeEmail || 'N/A')}</span>
    </div>
    <div class="field">
      <label>Department</label>
      <span>${escapePrintText(department || 'N/A')}</span>
    </div>
    <div class="field">
      <label>Condition at Handover</label>
      <span>${escapePrintText(condition)}</span>
    </div>
  </div>

  <h3 style="font-size: 13px; color: #0B57D0; text-transform: uppercase; margin-bottom: 8px;">Assigned Equipment (${assets.length})</h3>
  <table>
    <thead>
      <tr>
        <th>Asset Tag</th>
        <th>Manufacturer / Model</th>
        <th>Serial Number</th>
        <th>Location</th>
      </tr>
    </thead>
    <tbody>
      ${assetsRows || '<tr><td colspan="4" style="text-align:center; padding:12px; color:#64748b;">No assets assigned</td></tr>'}
    </tbody>
  </table>

  ${notes ? `<div style="margin-bottom: 24px; font-size: 11px;"><strong>Notes:</strong> ${escapePrintText(notes)}</div>` : ''}

  <div class="notice">
    By signing on this Android device or custody document, the recipient acknowledges receipt of the corporate IT equipment listed above in the condition stated and agrees to return upon separation or request.
  </div>

  <div class="footer">
    <div>
      <span style="font-size: 10px; color: #64748b; display: block;">Handover Date</span>
      <span style="font-size: 12px; font-family: monospace; font-weight: bold;">${escapePrintText(date)}</span>
    </div>
    <div style="text-align: right;">
      <span style="font-size: 10px; color: #64748b; display: block;">Employee Signature</span>
      <div class="sig-box">
        ${signature ? `<img src="${signature}" alt="Signature" />` : '<span style="font-size: 10px; color: #94a3b8;">Unsigned</span>'}
      </div>
    </div>
  </div>
</body>
</html>`;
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
  const [feedback, setFeedback] = useState<{ type: 'status' | 'error'; text: string } | null>(null);
  const [isProcessing, setIsProcessing] = useState(false);

  if (!isOpen) return null;

  const htmlContent = buildCustodyPrintableHtml(employeeName, employeeEmail, department, assets, custodyRecord, isRtl);

  const handlePrint = async () => {
    void triggerNativeHaptic('tap');
    setFeedback(null);
    if (isNativeAndroid()) {
      setIsProcessing(true);
      try {
        const result = await LabelPrint.printHtml({
          html: htmlContent,
          jobName: `Trackora-Custody-${employeeName.replace(/\s+/g, '-')}`,
        });
        if (!result.started) throw new Error(t('printFailed'));
        setFeedback({ type: 'status', text: t('printStarted') });
      } catch (err: unknown) {
        setFeedback({
          type: 'error',
          text: err instanceof Error ? err.message : t('printFailed'),
        });
      } finally {
        setIsProcessing(false);
      }
      return;
    }

    try {
      window.print();
    } catch {
      setFeedback({ type: 'error', text: t('printFailed') });
    }
  };

  const handleDownloadHtml = async () => {
    void triggerNativeHaptic('tap');
    setFeedback(null);
    setIsProcessing(true);
    try {
      if (isNativeAndroid()) {
        const base64 = btoa(unescape(encodeURIComponent(htmlContent)));
        const fileName = `Trackora-Custody-${(employeeName || 'Employee').replace(/\s+/g, '_')}.html`;
        await BackupFile.save({ name: fileName, base64 });
        setFeedback({ type: 'status', text: t('backupExported') });
      } else {
        const blob = new Blob([htmlContent], { type: 'text/html' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `Trackora-Custody-${(employeeName || 'Employee').replace(/\s+/g, '_')}.html`;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        URL.revokeObjectURL(url);
        setFeedback({ type: 'status', text: t('backupExported') });
      }
    } catch (err: unknown) {
      setFeedback({
        type: 'error',
        text: err instanceof Error ? err.message : t('backupExportFailed'),
      });
    } finally {
      setIsProcessing(false);
    }
  };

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
              disabled={isProcessing}
              onClick={handleDownloadHtml}
              className="min-h-[40px] px-3.5 rounded-full trackora-btn-surface text-xs font-semibold flex items-center gap-1.5 disabled:opacity-50"
            >
              <Download className="w-4 h-4" aria-hidden="true" />
              <span>{isRtl ? 'تنزيل HTML' : 'Download HTML'}</span>
            </button>
            <button
              type="button"
              disabled={isProcessing}
              onClick={handlePrint}
              className="min-h-[40px] px-4 rounded-full trackora-btn-primary text-xs font-semibold flex items-center gap-1.5 disabled:opacity-50"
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

        {feedback && (
          <div
            role="status"
            aria-live="polite"
            className={`mx-6 mt-4 p-3 rounded-2xl text-xs font-medium flex items-center gap-2 ${
              feedback.type === 'error' ? 'bg-rose-500/10 text-rose-600' : 'bg-emerald-500/10 text-emerald-600'
            }`}
          >
            {feedback.type === 'error' && <AlertCircle className="w-4 h-4 shrink-0" aria-hidden="true" />}
            <span>{feedback.text}</span>
          </div>
        )}

        {/* Scrollable Printable Area */}
        <div className="p-6 overflow-y-auto space-y-6 text-xs flex-1">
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
              <span className="text-xs font-medium block">{custodyRecord?.conditionAtHandover || 'Excellent'}</span>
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
              <span className="text-xs font-mono font-medium block">{custodyRecord?.assignedDate || new Date().toISOString().slice(0, 10)}</span>
            </div>
            <div className="text-end">
              <span className="text-[11px] text-[var(--m3-on-surface-variant)] block mb-1">{t('signaturePrompt')}</span>
              {custodyRecord?.signatureDataUrl ? (
                <div className="h-16 w-48 border border-[var(--m3-outline-variant)] rounded-xl bg-white flex items-center justify-center overflow-hidden">
                  <img src={custodyRecord.signatureDataUrl} alt="Signature" className="max-h-full max-w-full object-contain" />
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
