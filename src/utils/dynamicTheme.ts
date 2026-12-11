import { registerPlugin } from '@capacitor/core';
import { isNativeAndroid } from './nativeAndroid';

export interface SystemWallpaperPalette {
  accent600: string;
  accent700: string;
  accent800: string;
  accent900: string;
  accent200: string;
  accent100: string;
  accent50: string;
  neutral10: string;
  neutral50: string;
  neutral100: string;
  neutral900: string;
  neutral800: string;
  neutral700: string;
}

interface DynamicThemePluginContract {
  getSystemPalette(): Promise<{
    supported: boolean;
    sdkInt?: number;
    palette?: SystemWallpaperPalette;
  }>;
}

const DynamicThemeNative = registerPlugin<DynamicThemePluginContract>('DynamicTheme');

const DYNAMIC_OPT_IN_KEY = 'trackora.dynamicColor.optIn.v1';

const DYNAMIC_CSS_VARS = [
  '--m3-primary',
  '--m3-on-primary',
  '--m3-primary-hover',
  '--m3-primary-container',
  '--m3-on-primary-container',
  '--m3-tone-cobalt-bg',
  '--m3-tone-cobalt-text',
  '--m3-focus-ring',
  '--trackora-form-caret',
  '--trackora-form-border-focus',
  '--trackora-form-accent-bg',
  '--trackora-form-accent-border',
  '--trackora-form-accent-text',
  '--trackora-form-tag-text',
  '--trackora-btn-primary-bg',
  '--trackora-btn-primary-hover',
  '--trackora-btn-primary-fg',
  '--trackora-brand-fill',
];

function parseHexRgb(hex: string): [number, number, number] | null {
  const clean = hex.trim().replace(/^#/, '');
  if (!/^[0-9a-fA-F]{6}$/.test(clean)) return null;
  return [
    parseInt(clean.slice(0, 2), 16),
    parseInt(clean.slice(2, 4), 16),
    parseInt(clean.slice(4, 6), 16),
  ];
}

function relativeLuminance(rgb: [number, number, number]): number {
  const linear = rgb.map((c) => {
    const s = c / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2];
}

export function getContrastRatio(hexA: string, hexB: string): number {
  const rgbA = parseHexRgb(hexA);
  const rgbB = parseHexRgb(hexB);
  if (!rgbA || !rgbB) return 1;
  const lumA = relativeLuminance(rgbA);
  const lumB = relativeLuminance(rgbB);
  const bright = Math.max(lumA, lumB);
  const dark = Math.min(lumA, lumB);
  return (bright + 0.05) / (dark + 0.05);
}

function pickBestAccessiblePair(
  candidates: string[],
  surfaceHex: string,
  minRatio: number,
  fallbackHex: string
): string {
  for (const hex of candidates) {
    if (getContrastRatio(hex, surfaceHex) >= minRatio) {
      return hex;
    }
  }
  return fallbackHex;
}

export function getDynamicColorOptIn(): boolean {
  try {
    return localStorage.getItem(DYNAMIC_OPT_IN_KEY) === 'true';
  } catch {
    return false;
  }
}

export function setDynamicColorOptIn(enabled: boolean): void {
  try {
    localStorage.setItem(DYNAMIC_OPT_IN_KEY, enabled ? 'true' : 'false');
  } catch {
    // Ignore storage unavailable
  }
}

export async function isDynamicWallpaperColorSupported(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await DynamicThemeNative.getSystemPalette();
    return Boolean(res?.supported && res.palette);
  } catch {
    return false;
  }
}

export function clearDynamicColorOverrides(): void {
  if (typeof document === 'undefined') return;
  const rootStyle = document.documentElement.style;
  for (const prop of DYNAMIC_CSS_VARS) {
    rootStyle.removeProperty(prop);
  }
}

export function applyPaletteTokensForMode(
  palette: SystemWallpaperPalette,
  isDark: boolean
): void {
  if (typeof document === 'undefined') return;
  const rootStyle = document.documentElement.style;

  if (!isDark) {
    const lightPrimary = pickBestAccessiblePair(
      [palette.accent600, palette.accent700, palette.accent800],
      '#FFFFFF',
      4.5,
      '#0B57D0'
    );
    const lightPrimaryHover = pickBestAccessiblePair(
      [palette.accent700, palette.accent800, palette.accent900],
      '#FFFFFF',
      4.5,
      '#0842A0'
    );
    const lightContainer = parseHexRgb(palette.accent100) ? palette.accent100 : '#D3E3FD';
    const lightOnContainer = pickBestAccessiblePair(
      [palette.accent900, palette.accent800, '#0F172A'],
      lightContainer,
      4.5,
      '#041E49'
    );
    const lightSurfaceText = pickBestAccessiblePair(
      [lightPrimary, palette.accent700, palette.accent800],
      '#F8FAFD',
      4.5,
      '#0B57D0'
    );

    rootStyle.setProperty('--m3-primary', lightSurfaceText);
    rootStyle.setProperty('--m3-on-primary', '#FFFFFF');
    rootStyle.setProperty('--m3-primary-hover', lightPrimaryHover);
    rootStyle.setProperty('--m3-primary-container', lightContainer);
    rootStyle.setProperty('--m3-on-primary-container', lightOnContainer);
    rootStyle.setProperty('--m3-tone-cobalt-bg', lightContainer);
    rootStyle.setProperty('--m3-tone-cobalt-text', lightOnContainer);
    rootStyle.setProperty('--m3-focus-ring', `${lightPrimary}40`);
    rootStyle.setProperty('--trackora-form-caret', lightSurfaceText);
    rootStyle.setProperty('--trackora-form-border-focus', lightSurfaceText);
    rootStyle.setProperty('--trackora-form-accent-bg', lightContainer);
    rootStyle.setProperty('--trackora-form-accent-border', lightSurfaceText);
    rootStyle.setProperty('--trackora-form-accent-text', lightOnContainer);
    rootStyle.setProperty('--trackora-form-tag-text', lightSurfaceText);
    rootStyle.setProperty('--trackora-btn-primary-bg', lightPrimary);
    rootStyle.setProperty('--trackora-btn-primary-hover', lightPrimaryHover);
    rootStyle.setProperty('--trackora-btn-primary-fg', '#FFFFFF');
    rootStyle.setProperty('--trackora-brand-fill', lightPrimary);
  } else {
    const darkSurface = '#111318';
    const darkPrimary = pickBestAccessiblePair(
      [palette.accent200, palette.accent100, '#A8C7FA'],
      darkSurface,
      4.5,
      '#A8C7FA'
    );
    const darkOnPrimary = pickBestAccessiblePair(
      [palette.accent800, palette.accent900, '#062E6F'],
      darkPrimary,
      4.5,
      '#062E6F'
    );
    const darkContainer = parseHexRgb(palette.accent700) ? palette.accent700 : '#0842A0';
    const darkOnContainer = pickBestAccessiblePair(
      [palette.accent100, palette.accent50, '#FFFFFF'],
      darkContainer,
      4.5,
      '#D3E3FD'
    );
    const darkBtnPrimary = pickBestAccessiblePair(
      [palette.accent600, palette.accent700, '#0B57D0'],
      '#FFFFFF',
      4.5,
      '#0B57D0'
    );
    const darkBtnHover = pickBestAccessiblePair(
      [palette.accent700, palette.accent800, '#0842A0'],
      '#FFFFFF',
      4.5,
      '#0842A0'
    );

    rootStyle.setProperty('--m3-primary', darkPrimary);
    rootStyle.setProperty('--m3-on-primary', darkOnPrimary);
    rootStyle.setProperty('--m3-primary-hover', darkPrimary);
    rootStyle.setProperty('--m3-primary-container', darkContainer);
    rootStyle.setProperty('--m3-on-primary-container', darkOnContainer);
    rootStyle.setProperty('--m3-tone-cobalt-bg', `${darkPrimary}26`);
    rootStyle.setProperty('--m3-tone-cobalt-text', darkPrimary);
    rootStyle.setProperty('--m3-focus-ring', `${darkPrimary}4D`);
    rootStyle.setProperty('--trackora-form-caret', darkPrimary);
    rootStyle.setProperty('--trackora-form-border-focus', darkPrimary);
    rootStyle.setProperty('--trackora-form-accent-bg', darkContainer);
    rootStyle.setProperty('--trackora-form-accent-border', darkPrimary);
    rootStyle.setProperty('--trackora-form-accent-text', darkOnContainer);
    rootStyle.setProperty('--trackora-form-tag-text', darkPrimary);
    rootStyle.setProperty('--trackora-btn-primary-bg', darkBtnPrimary);
    rootStyle.setProperty('--trackora-btn-primary-hover', darkBtnHover);
    rootStyle.setProperty('--trackora-btn-primary-fg', '#FFFFFF');
    rootStyle.setProperty('--trackora-brand-fill', darkBtnPrimary);
  }
}

export async function syncDynamicWallpaperTheme(enabled: boolean): Promise<boolean> {
  if (!enabled || !isNativeAndroid()) {
    clearDynamicColorOverrides();
    return false;
  }

  try {
    const res = await DynamicThemeNative.getSystemPalette();
    if (!res?.supported || !res.palette) {
      clearDynamicColorOverrides();
      return false;
    }

    const isDark =
      typeof window !== 'undefined' &&
      window.matchMedia('(prefers-color-scheme: dark)').matches;
    applyPaletteTokensForMode(res.palette, isDark);
    return true;
  } catch {
    clearDynamicColorOverrides();
    return false;
  }
}
