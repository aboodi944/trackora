import { registerPlugin } from '@capacitor/core';

export interface RegionLocalePlugin {
  getDeviceCurrencyCode(): Promise<{ currencyCode: string; locale: string }>;
}

const RegionLocale = registerPlugin<RegionLocalePlugin>('RegionLocale');

export interface CurrencyInfo {
  code: string;
  symbol: string;
  nameEn: string;
  nameAr: string;
  decimals: number;
}

export const ISO_CURRENCIES: CurrencyInfo[] = [
  { code: 'USD', symbol: '$', nameEn: 'US Dollar', nameAr: 'دولار أمريكي', decimals: 2 },
  { code: 'EUR', symbol: '€', nameEn: 'Euro', nameAr: 'يورو', decimals: 2 },
  { code: 'GBP', symbol: '£', nameEn: 'British Pound', nameAr: 'جنيه إسترليني', decimals: 2 },
  { code: 'KWD', symbol: 'د.ك', nameEn: 'Kuwaiti Dinar', nameAr: 'دينار كويتي', decimals: 3 },
  { code: 'SAR', symbol: 'ر.س', nameEn: 'Saudi Riyal', nameAr: 'ريال سعودي', decimals: 2 },
  { code: 'AED', symbol: 'د.إ', nameEn: 'UAE Dirham', nameAr: 'درهم إماراتي', decimals: 2 },
  { code: 'QAR', symbol: 'ر.ق', nameEn: 'Qatari Riyal', nameAr: 'ريال قطري', decimals: 2 },
  { code: 'BHD', symbol: 'د.ب', nameEn: 'Bahraini Dinar', nameAr: 'دينار بحريني', decimals: 3 },
  { code: 'OMR', symbol: 'ر.ع', nameEn: 'Omani Rial', nameAr: 'ريال عماني', decimals: 3 },
  { code: 'JOD', symbol: 'د.أ', nameEn: 'Jordanian Dinar', nameAr: 'دينار أردني', decimals: 3 },
  { code: 'EGP', symbol: 'ج.م', nameEn: 'Egyptian Pound', nameAr: 'جنيه مصري', decimals: 2 },
  { code: 'JPY', symbol: '¥', nameEn: 'Japanese Yen', nameAr: 'ين ياباني', decimals: 0 },
  { code: 'CAD', symbol: 'CA$', nameEn: 'Canadian Dollar', nameAr: 'دولار كندي', decimals: 2 },
  { code: 'AUD', symbol: 'AU$', nameEn: 'Australian Dollar', nameAr: 'دولار أسترالي', decimals: 2 },
  { code: 'CHF', symbol: 'CHF', nameEn: 'Swiss Franc', nameAr: 'فرنك سويسري', decimals: 2 },
  { code: 'CNY', symbol: '¥', nameEn: 'Chinese Yuan', nameAr: 'يوان صيني', decimals: 2 },
  { code: 'INR', symbol: '₹', nameEn: 'Indian Rupee', nameAr: 'روبية هندية', decimals: 2 },
  { code: 'SGD', symbol: 'SG$', nameEn: 'Singapore Dollar', nameAr: 'دولار سنغافوري', decimals: 2 },
  { code: 'NZD', symbol: 'NZ$', nameEn: 'New Zealand Dollar', nameAr: 'دولار نيوزيلندي', decimals: 2 },
  { code: 'SEK', symbol: 'kr', nameEn: 'Swedish Krona', nameAr: 'كرونة سويدية', decimals: 2 },
  { code: 'NOK', symbol: 'kr', nameEn: 'Norwegian Krone', nameAr: 'كرونة نرويجية', decimals: 2 },
  { code: 'KRW', symbol: '₩', nameEn: 'South Korean Won', nameAr: 'وون كوري', decimals: 0 },
  { code: 'TRY', symbol: '₺', nameEn: 'Turkish Lira', nameAr: 'ليرة تركية', decimals: 2 },
  { code: 'BRL', symbol: 'R$', nameEn: 'Brazilian Real', nameAr: 'ريال برازيلي', decimals: 2 },
  { code: 'MXN', symbol: 'MX$', nameEn: 'Mexican Peso', nameAr: 'بيزو مكسيكي', decimals: 2 },
  { code: 'ZAR', symbol: 'R', nameEn: 'South African Rand', nameAr: 'راند جنوب أفريقي', decimals: 2 },
];

const CURRENCY_MAP = new Map<string, CurrencyInfo>(
  ISO_CURRENCIES.map((c) => [c.code, c])
);

// Map common locale codes to default regional currencies when native plugin is unavailable
const LOCALE_CURRENCY_MAP: Record<string, string> = {
  'en-US': 'USD',
  'es-US': 'USD',
  'en-GB': 'GBP',
  'en-KW': 'KWD',
  'ar-KW': 'KWD',
  'ar-SA': 'SAR',
  'en-SA': 'SAR',
  'ar-AE': 'AED',
  'en-AE': 'AED',
  'ar-QA': 'QAR',
  'ar-BH': 'BHD',
  'ar-OM': 'OMR',
  'ar-EG': 'EGP',
  'ar-JO': 'JOD',
  'en-EU': 'EUR',
  'de-DE': 'EUR',
  'fr-FR': 'EUR',
  'it-IT': 'EUR',
  'es-ES': 'EUR',
  'ja-JP': 'JPY',
  'en-IN': 'INR',
  'hi-IN': 'INR',
  'en-AU': 'AUD',
  'en-CA': 'CAD',
  'zh-CN': 'CNY',
};

const COUNTRY_CURRENCY_MAP: Record<string, string> = {
  US: 'USD',
  GB: 'GBP',
  KW: 'KWD',
  SA: 'SAR',
  AE: 'AED',
  QA: 'QAR',
  BH: 'BHD',
  OM: 'OMR',
  EG: 'EGP',
  JO: 'JOD',
  DE: 'EUR',
  FR: 'EUR',
  IT: 'EUR',
  ES: 'EUR',
  JP: 'JPY',
  IN: 'INR',
  AU: 'AUD',
  CA: 'CAD',
  CN: 'CNY',
};

export async function detectRegionalCurrency(): Promise<string> {
  try {
    if (typeof window !== 'undefined') {
      const res = await RegionLocale.getDeviceCurrencyCode();
      if (res && res.currencyCode && /^[A-Z]{3}$/.test(res.currencyCode)) {
        return res.currencyCode;
      }
    }
  } catch {
    // Native plugin unavailable
  }

  try {
    if (typeof navigator !== 'undefined') {
      const lang = navigator.language || 'en-US';
      if (LOCALE_CURRENCY_MAP[lang]) {
        return LOCALE_CURRENCY_MAP[lang];
      }
      const parts = lang.split('-');
      if (parts.length > 1) {
        const country = parts[parts.length - 1].toUpperCase();
        if (COUNTRY_CURRENCY_MAP[country]) {
          return COUNTRY_CURRENCY_MAP[country];
        }
      }
    }
  } catch {
    // ignore
  }

  return 'USD';
}

export function getCurrencyDecimals(currencyCode: string): number {
  const code = (currencyCode || '').trim().toUpperCase();
  const info = CURRENCY_MAP.get(code);
  if (info) return info.decimals;

  try {
    const fmt = new Intl.NumberFormat(undefined, { style: 'currency', currency: code });
    const resolved = fmt.resolvedOptions().minimumFractionDigits;
    return typeof resolved === 'number' ? resolved : 2;
  } catch {
    return 2;
  }
}

export function getExcelCurrencyFormat(currencyCode: string): string {
  const decimals = getCurrencyDecimals(currencyCode);
  if (decimals === 0) return '#,##0';
  if (decimals === 3) return '#,##0.000';
  return '#,##0.00';
}

export function formatCurrency(
  amount: number,
  currencyCode = 'USD',
  locale?: string
): string {
  const num = Number.isFinite(amount) ? amount : 0;
  const safeCurrency = /^[A-Z]{3}$/.test(currencyCode) ? currencyCode : 'USD';
  try {
    return new Intl.NumberFormat(locale || undefined, {
      style: 'currency',
      currency: safeCurrency,
    }).format(num);
  } catch {
    const decimals = getCurrencyDecimals(safeCurrency);
    return `${safeCurrency} ${num.toFixed(decimals)}`;
  }
}

const STORAGE_CURRENCY_PREFIX = 'trackora_currency_v1_';
const STORAGE_LOCAL_CURRENCY = 'trackora_currency_local_v1';

export function getWorkspaceCurrencyStorageKey(uid?: string | null): string {
  return uid ? `${STORAGE_CURRENCY_PREFIX}${uid}` : STORAGE_LOCAL_CURRENCY;
}

export function getWorkspaceCurrency(uid?: string | null): string {
  try {
    if (typeof localStorage === 'undefined') return 'USD';
    const key = getWorkspaceCurrencyStorageKey(uid);
    const saved = localStorage.getItem(key);
    if (saved && /^[A-Z]{3}$/.test(saved)) {
      return saved;
    }
  } catch {
    // ignore
  }
  return 'USD';
}

export function setWorkspaceCurrency(currency: string, uid?: string | null): void {
  const code = (currency || '').trim().toUpperCase();
  if (!/^[A-Z]{3}$/.test(code)) return;
  try {
    if (typeof localStorage === 'undefined') return;
    const key = getWorkspaceCurrencyStorageKey(uid);
    localStorage.setItem(key, code);
  } catch {
    // ignore
  }
}
