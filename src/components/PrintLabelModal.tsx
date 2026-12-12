import React, { useState, useRef } from 'react';
import { X, Printer, Tag } from 'lucide-react';
import { registerPlugin } from '@capacitor/core';
import { ITAsset } from '../types/asset';
import { generateQRCodeGrid, generateBarcodeModules } from '../utils/qr';
import { useLanguage } from '../i18n/LanguageContext';
import { isNativeAndroid } from '../utils/nativeAndroid';
import { useFocusTrap } from '../utils/useFocusTrap';

interface LabelPrintPlugin {
  printHtml(options: { html: string; jobName: string }): Promise<{ started: boolean }>;
}

const LabelPrint = registerPlugin<LabelPrintPlugin>('LabelPrint');

interface PrintLabelModalProps {
  isOpen: boolean;
  onClose: () => void;
  asset: ITAsset | null;
}

function escapeHtml(input: string): string {
  return input
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function buildPrintableHtml(
  asset: ITAsset,
  labelSize: 'standard' | 'compact',
  copies: number,
  qrGrid: boolean[][],
  barcodeModules: boolean[] | null
): string {
  const widthMm = labelSize === 'standard' ? 76 : 51;
  const heightMm = labelSize === 'standard' ? 51 : 26;
  const qrSizePx = labelSize === 'standard' ? 58 : 42;
  const qrSize = qrGrid.length || 21;

  const rects: string[] = [];
  for (let r = 0; r < qrGrid.length; r += 1) {
    for (let c = 0; c < qrGrid[r].length; c += 1) {
      if (qrGrid[r][c]) {
        rects.push(`<rect x="${c}" y="${r}" width="1" height="1" fill="#000"/>`);
      }
    }
  }

  const safeTag = escapeHtml(asset.tag || 'TAG');
  const safeDevice = escapeHtml(`${asset.manufacturer} ${asset.model}`.trim() || 'IT Asset');
  const safeSerial = escapeHtml(asset.serialNumber || '');

  const barcodeSection = barcodeModules && barcodeModules.length > 0 ? `
      <div class="barcode-wrap">
        <div class="bars">
          <svg viewBox="0 0 ${barcodeModules.length} 30" width="100%" height="${labelSize === 'standard' ? 16 : 11}px" preserveAspectRatio="none" shape-rendering="crispEdges">
            ${barcodeModules.map((isBar, idx) => isBar ? `<rect x="${idx}" y="0" width="1" height="30" fill="#000"/>` : '').join('')}
          </svg>
        </div>
        <div class="code-text">* ${safeTag} *</div>
      </div>
  ` : `
      <div class="barcode-wrap">
        <div class="code-text" style="font-size: 8px;">* ${safeTag} *</div>
      </div>
  `;

  const singleSticker = `
    <div class="sticker">
      <div class="top-row">
        <span class="brand">TRACKORA IT</span>
        <span class="type">ASSET TAG</span>
      </div>
      <div class="mid-row">
        <div class="meta">
          <div class="tag">${safeTag}</div>
          <div class="model">${safeDevice}</div>
          ${safeSerial ? `<div class="serial">SN: ${safeSerial}</div>` : ''}
        </div>
        <div class="qr">
          <svg viewBox="0 0 ${qrSize} ${qrSize}" width="${qrSizePx}" height="${qrSizePx}" shape-rendering="crispEdges">
            ${rects.join('')}
          </svg>
        </div>
      </div>
      ${barcodeSection}
    </div>
  `;

  const stickersHtml = Array.from({ length: copies }, () => singleSticker).join('');

  return `<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<style>
  @page { margin: 8mm; }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    padding: 6mm;
    background: #ffffff;
    color: #000000;
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    display: flex;
    flex-wrap: wrap;
    gap: 5mm;
  }
  .sticker {
    width: ${widthMm}mm;
    height: ${heightMm}mm;
    border: 1.5px solid #111111;
    border-radius: 3mm;
    padding: 2.5mm;
    display: flex;
    flex-direction: column;
    justify-content: space-between;
    page-break-inside: avoid;
    background: #ffffff;
  }
  .top-row {
    display: flex;
    justify-content: space-between;
    align-items: center;
    border-bottom: 1px solid #cbd5e1;
    padding-bottom: 1mm;
    font-family: system-ui, -apple-system, sans-serif;
    font-size: 8px;
    font-weight: 800;
    letter-spacing: 0.04em;
  }
  .type { color: #334155; }
  .mid-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 2mm;
    margin: auto 0;
  }
  .meta { min-width: 0; flex: 1; }
  .tag {
    font-size: ${labelSize === 'standard' ? '15px' : '12px'};
    font-weight: 900;
    line-height: 1.1;
    color: #000000;
    word-break: break-all;
  }
  .model {
    font-size: ${labelSize === 'standard' ? '9px' : '8px'};
    font-weight: 700;
    color: #1e293b;
    margin-top: 1mm;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .serial {
    font-size: 8px;
    color: #475569;
    margin-top: 0.5mm;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .qr {
    border: 1px solid #000000;
    padding: 1px;
    background: #ffffff;
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: center;
  }
  .barcode-wrap {
    border-top: 1px solid #e2e8f0;
    padding-top: 1mm;
    text-align: center;
  }
  .bars {
    display: flex;
    align-items: flex-end;
    justify-content: center;
    gap: 1.5px;
    height: ${labelSize === 'standard' ? '16px' : '11px'};
    overflow: hidden;
  }
  .code-text {
    font-size: 7px;
    font-weight: 700;
    letter-spacing: 0.12em;
    margin-top: 1px;
    color: #334155;
  }
</style>
</head>
<body>${stickersHtml}</body>
</html>`;
}

export const PrintLabelModal: React.FC<PrintLabelModalProps> = ({
  isOpen,
  onClose,
  asset,
}) => {
  const { t, isRtl } = useLanguage();
  const [labelSize, setLabelSize] = useState<'standard' | 'compact'>('standard');
  const [copies, setCopies] = useState<number>(1);
  const [isPrinting, setIsPrinting] = useState(false);
  const [printMessage, setPrintMessage] = useState<{ type: 'status' | 'error'; text: string } | null>(null);
  const dialogRef = useRef<HTMLDivElement | null>(null);

  useFocusTrap(isOpen && Boolean(asset), dialogRef, onClose);

  if (!isOpen || !asset) return null;

  const qrGrid = generateQRCodeGrid(asset.tag);
  const barcodeModules = generateBarcodeModules(asset.tag);

  const handlePrint = async () => {
    setPrintMessage(null);
    if (isNativeAndroid()) {
      setIsPrinting(true);
      try {
        const html = buildPrintableHtml(asset, labelSize, copies, qrGrid, barcodeModules);
        await LabelPrint.printHtml({
          html,
          jobName: `Trackora-${asset.tag}`,
        });
        setPrintMessage({ type: 'status', text: t('printStarted') });
      } catch (err: unknown) {
        setPrintMessage({
          type: 'error',
          text: err instanceof Error ? err.message : t('printFailed'),
        });
      } finally {
        setIsPrinting(false);
      }
      return;
    }

    window.print();
  };

  const renderStickerCard = (key?: number) => (
    <div
      key={key}
      dir="ltr"
      className={`bg-white text-slate-950 rounded-xl p-3.5 shadow-sm border border-slate-300 font-mono flex flex-col justify-between select-none ${
        labelSize === 'standard' ? 'w-80 h-48' : 'w-72 h-36'
      }`}
    >
      <div className="flex items-center justify-between border-b border-black/20 pb-1">
        <div className="flex items-center gap-1">
          <div className="w-2.5 h-2.5 bg-black rounded-xs" />
          <span className="text-[10px] font-extrabold tracking-wider uppercase font-sans">
            Trackora IT
          </span>
        </div>
        <span className="text-[9px] font-bold tracking-tight text-slate-700 font-sans">
          ASSET TAG
        </span>
      </div>

      <div className="flex items-center justify-between gap-3 my-auto">
        <div className="flex-1 min-w-0">
          <div className="text-xl font-black tracking-tight text-black leading-none truncate">
            {asset.tag}
          </div>
          <div className="text-[10px] font-bold text-slate-800 truncate mt-1">
            {asset.manufacturer} {asset.model}
          </div>
          {asset.serialNumber && (
            <div className="text-[9px] text-slate-600 truncate mt-0.5">
              SN: {asset.serialNumber}
            </div>
          )}
        </div>

        <div className="w-16 h-16 shrink-0 bg-white p-0.5 border border-black flex items-center justify-center">
          <svg
            viewBox={`0 0 ${qrGrid.length} ${qrGrid.length}`}
            className="w-full h-full shape-rendering-crispEdges"
          >
            {qrGrid.map((row, r) =>
              row.map((cell, c) =>
                cell ? (
                  <rect
                    key={`${r}-${c}`}
                    x={c}
                    y={r}
                    width="1"
                    height="1"
                    fill="#000"
                  />
                ) : null
              )
            )}
          </svg>
        </div>
      </div>

      <div className="flex flex-col items-center justify-center pt-1 border-t border-black/15">
        {barcodeModules && barcodeModules.length > 0 ? (
          <div className="w-full h-6 px-2 flex items-center justify-center overflow-hidden">
            <svg
              viewBox={`0 0 ${barcodeModules.length} 30`}
              preserveAspectRatio="none"
              className="w-full h-full shape-rendering-crispEdges"
            >
              {barcodeModules.map((isBar, idx) =>
                isBar ? (
                  <rect key={idx} x={idx} y={0} width={1} height={30} fill="#000" />
                ) : null
              )}
            </svg>
          </div>
        ) : null}
        <span className="text-[8px] tracking-widest text-slate-700 mt-0.5 font-bold">
          * {asset.tag} *
        </span>
      </div>
    </div>
  );

  return (
    <>
      <div
        className="fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe print:hidden"
        dir={isRtl ? 'rtl' : 'ltr'}
        role="dialog"
        aria-modal="true"
        aria-labelledby="print-label-title"
        onClick={(e) => {
          if (e.target === e.currentTarget) onClose();
        }}
      >
        <div
          ref={dialogRef}
          tabIndex={-1}
          className="trackora-sheet-enter w-full max-w-md trackora-modal-shell rounded-t-[28px] sm:rounded-[28px] border flex flex-col max-h-[92dvh] overflow-hidden shadow-xl outline-none"
        >
          <div className="h-14 px-4 trackora-modal-bar border-b flex items-center justify-between shrink-0">
            <div className="flex items-center gap-2.5 min-w-0">
              <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
                <Tag className="w-5 h-5" aria-hidden="true" />
              </div>
              <div className="min-w-0 text-start">
                <h3 id="print-label-title" className="font-semibold trackora-modal-title text-sm truncate">
                  {t('printSticker')}
                </h3>
              </div>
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

          <div className="p-4 sm:p-5 space-y-4 text-xs overflow-y-auto overscroll-contain">
            <div className="flex flex-wrap items-center justify-between gap-3 trackora-modal-card p-3.5 rounded-3xl">
              <div>
                <span className="text-xs trackora-modal-muted block mb-1.5">{t('stickerFormat')}</span>
                <div className="flex items-center gap-1.5">
                  <button
                    type="button"
                    aria-pressed={labelSize === 'standard'}
                    onClick={() => setLabelSize('standard')}
                    className="min-h-[48px] px-3.5 rounded-full text-xs font-medium trackora-option-btn"
                  >
                    {t('formatStandard')}
                  </button>
                  <button
                    type="button"
                    aria-pressed={labelSize === 'compact'}
                    onClick={() => setLabelSize('compact')}
                    className="min-h-[48px] px-3.5 rounded-full text-xs font-medium trackora-option-btn"
                  >
                    {t('formatCompact')}
                  </button>
                </div>
              </div>

              <div>
                <span className="text-xs trackora-modal-muted block mb-1.5">{t('copiesLabel')}</span>
                <div className="flex items-center gap-1.5">
                  {[1, 2, 5].map((num) => (
                    <button
                      type="button"
                      key={num}
                      aria-pressed={copies === num}
                      onClick={() => setCopies(num)}
                      className="min-w-[48px] min-h-[48px] rounded-full text-xs font-semibold flex items-center justify-center trackora-option-btn tabular-nums"
                    >
                      {num}
                    </button>
                  ))}
                </div>
              </div>
            </div>

            {printMessage && (
              <div
                role={printMessage.type === 'error' ? 'alert' : 'status'}
                className={`rounded-2xl px-3.5 py-2.5 text-xs font-medium ${
                  printMessage.type === 'error' ? 'trackora-form-error' : 'trackora-tone-success'
                }`}
              >
                {printMessage.text}
              </div>
            )}

            <div className="flex items-center justify-center py-2 overflow-x-auto">
              {renderStickerCard()}
            </div>
          </div>

          <div className="p-4 trackora-modal-bar border-t pb-safe flex items-center justify-between gap-2 shrink-0">
            <span className="text-xs trackora-modal-muted tabular-nums">
              {copies} {copies === 1 ? t('stickerUnit') : t('stickersUnit')}
            </span>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onClose}
                className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
              >
                {t('cancel')}
              </button>
              <button
                type="button"
                disabled={isPrinting}
                onClick={() => void handlePrint()}
                className="min-h-[48px] px-5 rounded-full trackora-btn-primary text-xs font-semibold flex items-center gap-1.5 disabled:opacity-60"
              >
                <Printer className="w-4 h-4" aria-hidden="true" />
                <span>{isPrinting ? t('printingLabel') : t('printOrSavePdf')}</span>
              </button>
            </div>
          </div>
        </div>
      </div>

      <div id="trackora-print-sheet" aria-hidden="true">
        {Array.from({ length: copies }, (_, idx) => renderStickerCard(idx))}
      </div>
    </>
  );
};
