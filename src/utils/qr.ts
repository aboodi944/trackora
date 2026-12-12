/**
 * Authentic QR code and Code-128 barcode generation utilities for Trackora IT asset tags.
 * Uses @zxing/library encoding algorithms to guarantee real decode roundtrips with leading zeros.
 */

import { QRCodeWriter, BarcodeFormat, Code128Reader } from '@zxing/library';

/**
 * Generates an authentic variable-geometry QR code grid (2D array of black/white modules).
 * Includes standard quiet zones and real Reed-Solomon error correction.
 */
export function generateQRCodeGrid(text: string): boolean[][] {
  const safeText = (text || '').trim();
  if (!safeText) return [];

  try {
    const writer = new QRCodeWriter();
    const matrix = writer.encode(safeText, BarcodeFormat.QR_CODE, 0, 0, new Map());
    const width = matrix.getWidth();
    const height = matrix.getHeight();
    const grid: boolean[][] = [];

    for (let y = 0; y < height; y++) {
      const row: boolean[] = [];
      for (let x = 0; x < width; x++) {
        row.push(matrix.get(x, y));
      }
      grid.push(row);
    }

    return grid;
  } catch (err) {
    console.warn('QR code generation failed for text:', safeText, err);
    return [];
  }
}

/**
 * Checks whether text can be encoded in Code-128 (ASCII 32 to 126).
 */
export function isCode128Supported(text: string): boolean {
  if (!text || text.length === 0) return false;
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c < 32 || c > 126) return false;
  }
  return true;
}

interface Code128Statics {
  CODE_START_B: number;
  CODE_STOP: number;
  CODE_PATTERNS: Int32Array[];
}
const Code128 = Code128Reader as unknown as Code128Statics;

/**
 * Generates genuine Code-128 B barcode boolean modules with standard 10-module quiet zones.
 * Returns null if the text contains non-ASCII characters that cannot be encoded.
 */
export function generateBarcodeModules(text: string): boolean[] | null {
  const clean = (text || '').trim();
  if (!clean || !isCode128Supported(clean)) return null;

  const codes: number[] = [Code128.CODE_START_B]; // 104
  let checksum = Code128.CODE_START_B;

  for (let i = 0; i < clean.length; i++) {
    const val = clean.charCodeAt(i) - 32;
    codes.push(val);
    checksum += (i + 1) * val;
  }

  codes.push(checksum % 103);
  codes.push(Code128.CODE_STOP); // 106

  const modules: boolean[] = [];

  // Leading 10-module quiet zone
  for (let i = 0; i < 10; i++) modules.push(false);

  for (const code of codes) {
    const pattern = Code128.CODE_PATTERNS[code];
    let isBar = true;
    for (let i = 0; i < pattern.length; i++) {
      const width = pattern[i];
      for (let w = 0; w < width; w++) {
        modules.push(isBar);
      }
      isBar = !isBar;
    }
  }

  // Trailing 10-module quiet zone
  for (let i = 0; i < 10; i++) modules.push(false);

  return modules;
}

/**
 * Legacy barcode bars width helper (alternating bar widths) for backward compatibility.
 */
export function generateBarcodeBars(text: string): number[] {
  const modules = generateBarcodeModules(text);
  if (!modules || modules.length === 0) return [];

  const bars: number[] = [];
  let currentVal = modules[0];
  let currentCount = 0;

  for (const m of modules) {
    if (m === currentVal) {
      currentCount++;
    } else {
      bars.push(currentCount);
      currentVal = m;
      currentCount = 1;
    }
  }
  if (currentCount > 0) bars.push(currentCount);

  return bars;
}
