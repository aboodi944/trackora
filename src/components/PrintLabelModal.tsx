import React, { useState } from 'react';
import { X, Printer, Tag } from 'lucide-react';
import { registerPlugin } from '@capacitor/core';
import { ITAsset } from '../types/asset';
import { generateQRCodeGrid, generateBarcodeBars } from '../utils/qr';
import { useLanguage } from '../i18n/LanguageContext';
import { isNativeAndroid } from '../utils/nativeAndroid';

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
  barcodeBars: number[]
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

  const barsHtml = barcodeBars
    .map((w) => `<div style="background:#000;height:100%;width:${(w * 1.4).toFixed(2)}px"></div>`)
    .join('');

  const safeTag = escapeHtml(asset.tag || 'TAG');
  const safeDevice = escapeHtml(`${asset.manufacturer} ${asset.model}`.trim() || 'IT Asset');
  const safeSerial = escapeHtml(asset.serialNumber || '');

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
      <div class="barcode-wrap">
        <div class="bars">${barsHtml}</div>
        <div class="code-text">* ${safeTag} *</div>
      </div>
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

  if (!isOpen || !asset) return null;

  const qrGrid = generateQRCodeGrid(asset.tag, 21);
  const barcodeBars = generateBarcodeBars(asset.tag);

  const handlePrint = async () => {
    setPrintMessage(null);
    if (isNativeAndroid()) {
      setIsPrinting(true);
      try {
        const html = buildPrintableHtml(asset, labelSize, copies, qrGrid, barcodeBars);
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
      className={`bg-white text-slate-950 rounded-lg p-3.5 shadow-xl border-2 border-slate-300 font-mono flex flex-col justify-between select-none ${
        labelSize === 'standard' ? 'w-80 h-48' : 'w-72 h-36'
      }`}
    >
      {/* Sticker Top Header */}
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

      {/* Middle Row: Tag Number + QR Code */}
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

        {/* SVG QR Code */}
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

      {/* Barcode representation */}
      <div className="flex flex-col items-center justify-center pt-1 border-t border-black/15">
        <div className="flex items-end h-6 gap-[1.5px] justify-center overflow-hidden w-full px-2">
          {barcodeBars.map((width, idx) => (
            <div
              key={idx}
              className="bg-black h-full"
              style={{ width: `${width * 1.5}px` }}
            />
          ))}
        </div>
        <span className="text-[8px] tracking-widest text-slate-700 mt-0.5 font-bold">
          * {asset.tag} *
        </span>
      </div>
    </div>
  );

  return (
    <>
      <div
        className="fixed inset-0 z-50 flex items-center justify-center p-3 sm:p-4 bg-black/75 backdrop-blur-xl print:hidden"
        dir={isRtl ? 'rtl' : 'ltr'}
        role="dialog"
        aria-modal="true"
        aria-labelledby="print-label-title"
      >
        <div className="w-full max-w-md trackora-modal-shell rounded-[32px] border flex flex-col overflow-hidden shadow-2xl">
          {/* Header */}
          <div className="h-16 px-5 trackora-modal-bar border-b flex items-center justify-between shrink-0">
            <div className="flex items-center gap-2.5 min-w-0">
              <div className="w-9 h-9 rounded-full bg-blue-500/15 border border-blue-500/30 flex items-center justify-center text-blue-500 shrink-0">
                <Tag className="w-5 h-5" />
              </div>
              <div className="min-w-0 text-start">
                <h3 id="print-label-title" className="font-bold trackora-modal-title text-sm truncate">
                  {t('printSticker')}
                </h3>
                <p className="text-[11px] trackora-modal-muted truncate">
                  {t('printThermalReady')}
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

          {/* Content */}
          <div className="p-4 sm:p-5 space-y-4 text-xs">
            {/* Label Configuration */}
            <div className="flex flex-wrap items-center justify-between gap-3 trackora-modal-card p-3 rounded-2xl">
              <div>
                <span className="text-[11px] trackora-modal-muted block">{t('stickerFormat')}</span>
                <div className="flex items-center gap-1.5 mt-1">
                  <button
                    type="button"
                    aria-pressed={labelSize === 'standard'}
                    onClick={() => setLabelSize('standard')}
                    className={`px-2.5 py-1.5 rounded-lg text-[11px] font-semibold transition-colors ${
                      labelSize === 'standard'
                        ? 'bg-blue-600 text-white'
                        : 'trackora-option-btn'
                    }`}
                  >
                    {t('formatStandard')}
                  </button>
                  <button
                    type="button"
                    aria-pressed={labelSize === 'compact'}
                    onClick={() => setLabelSize('compact')}
                    className={`px-2.5 py-1.5 rounded-lg text-[11px] font-semibold transition-colors ${
                      labelSize === 'compact'
                        ? 'bg-blue-600 text-white'
                        : 'trackora-option-btn'
                    }`}
                  >
                    {t('formatCompact')}
                  </button>
                </div>
              </div>

              <div>
                <span className="text-[11px] trackora-modal-muted block">{t('copiesLabel')}</span>
                <div className="flex items-center gap-1 mt-1">
                  {[1, 2, 5].map((num) => (
                    <button
                      type="button"
                      key={num}
                      aria-pressed={copies === num}
                      onClick={() => setCopies(num)}
                      className={`w-8 h-8 rounded-lg text-xs font-semibold flex items-center justify-center transition-colors ${
                        copies === num
                          ? 'bg-blue-600 text-white'
                          : 'trackora-option-btn'
                      }`}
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
                className={`rounded-xl px-3 py-2 text-xs font-medium ${
                  printMessage.type === 'error'
                    ? 'trackora-form-error'
                    : 'trackora-modal-card text-emerald-400'
                }`}
              >
                {printMessage.text}
              </div>
            )}

            {/* Physical Asset Tag Preview (Always paper white + crisp black contrast) */}
            <div className="flex items-center justify-center py-2 overflow-x-auto">
              {renderStickerCard()}
            </div>
          </div>

          {/* Footer */}
          <div className="p-4 trackora-modal-bar border-t flex items-center justify-between gap-2 shrink-0">
            <span className="text-[11px] trackora-modal-muted">
              {copies} {copies === 1 ? t('stickerUnit') : t('stickersUnit')} · {t('queuedLabel')}
            </span>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onClose}
                className="px-3.5 py-2 rounded-xl trackora-option-btn text-xs font-semibold"
              >
                {t('cancel')}
              </button>
              <button
                type="button"
                disabled={isPrinting}
                onClick={() => void handlePrint()}
                className="px-4 py-2 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-xs font-semibold flex items-center gap-1.5 shadow-lg shadow-blue-500/20 active:scale-95 transition-all disabled:opacity-60"
              >
                <Printer className="w-4 h-4" />
                <span>{isPrinting ? t('printingLabel') : t('printOrSavePdf')}</span>
              </button>
            </div>
          </div>
        </div>
      </div>

      {/* Hidden printable sheet for Web/PWA print & Save as PDF */}
      <div id="trackora-print-sheet" aria-hidden="true">
        {Array.from({ length: copies }, (_, idx) => renderStickerCard(idx))}
      </div>
    </>
  );
};
