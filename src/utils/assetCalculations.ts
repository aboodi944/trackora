import { ITAsset, AssetStatus, AssetCategory } from '../types/asset';

/**
 * Straight-line depreciation calculation based on GAAP/IFRS standards
 */
export function calculateDepreciation(asset: ITAsset) {
  const purchase = new Date(asset.purchaseDate);
  const now = new Date();
  const validPurchase = !Number.isNaN(purchase.getTime());

  // Calculate elapsed months
  const monthsDiff = validPurchase
    ? (now.getFullYear() - purchase.getFullYear()) * 12 + (now.getMonth() - purchase.getMonth())
    : 0;
  const elapsedMonths = Math.max(0, monthsDiff);
  
  const depreciableBase = Math.max(0, asset.purchaseCost - asset.residualValue);
  const monthlyDepreciation = asset.lifespanMonths > 0 ? depreciableBase / asset.lifespanMonths : 0;
  
  const accumulatedDepreciation = Math.min(depreciableBase, monthlyDepreciation * elapsedMonths);
  const currentBookValue = Math.max(asset.residualValue, asset.purchaseCost - accumulatedDepreciation);
  
  const percentDepreciated = depreciableBase > 0 ? Math.min(100, Math.round((accumulatedDepreciation / depreciableBase) * 100)) : 0;
  
  return {
    elapsedMonths,
    monthlyDepreciation: Math.round(monthlyDepreciation),
    accumulatedDepreciation: Math.round(accumulatedDepreciation),
    currentBookValue: Math.round(currentBookValue),
    percentDepreciated,
    isFullyDepreciated: elapsedMonths >= asset.lifespanMonths,
  };
}

export function formatCurrency(amount: number): string {
  return new Intl.NumberFormat('en-US', {
    style: 'currency',
    currency: 'USD',
    maximumFractionDigits: 0,
  }).format(Number.isFinite(amount) ? amount : 0);
}

export function getStatusDetails(status: AssetStatus) {
  switch (status) {
    case 'in_use':
      return {
        label: 'In Use',
        bg: 'trackora-tone-success',
        text: 'text-[var(--m3-tone-success-text)]',
        dot: 'bg-emerald-600 dark:bg-emerald-400',
      };
    case 'available':
      return {
        label: 'Available (Stock)',
        bg: 'trackora-tone-cobalt',
        text: 'text-[var(--m3-tone-cobalt-text)]',
        dot: 'bg-blue-600 dark:bg-blue-400',
      };
    case 'maintenance':
      return {
        label: 'Under Repair',
        bg: 'trackora-tone-amber',
        text: 'text-[var(--m3-tone-amber-text)]',
        dot: 'bg-amber-600 dark:bg-amber-400',
      };
    case 'reserved':
      return {
        label: 'Reserved (Staging)',
        bg: 'trackora-tone-purple',
        text: 'text-[var(--m3-tone-purple-text)]',
        dot: 'bg-purple-600 dark:bg-purple-400',
      };
    case 'missing':
      return {
        label: 'Missing / Lost',
        bg: 'trackora-tone-danger',
        text: 'text-[var(--m3-tone-danger-text)]',
        dot: 'bg-rose-600 dark:bg-rose-400',
      };
    case 'retired':
      return {
        label: 'Disposed / Retired',
        bg: 'trackora-tone-neutral',
        text: 'text-[var(--m3-tone-neutral-text)]',
        dot: 'bg-slate-500',
      };
  }
}

export function getCategoryLabel(cat: AssetCategory): string {
  switch (cat) {
    case 'laptop': return 'Laptop';
    case 'desktop': return 'Workstation';
    case 'server': return 'Server';
    case 'network': return 'Networking';
    case 'monitor': return 'Display';
    case 'mobile': return 'Mobile Device';
    case 'peripheral': return 'Peripheral';
  }
}

export function getDaysUntilWarranty(warrantyDate: string): { days: number; isExpired: boolean; isNear: boolean } {
  if (!warrantyDate || !warrantyDate.trim()) {
    return { days: 0, isExpired: false, isNear: false };
  }
  const target = new Date(warrantyDate);
  if (Number.isNaN(target.getTime())) {
    return { days: 0, isExpired: false, isNear: false };
  }
  const now = new Date();
  const diffTime = target.getTime() - now.getTime();
  const days = Math.ceil(diffTime / (1000 * 60 * 60 * 24));
  return {
    days,
    isExpired: days < 0,
    isNear: days >= 0 && days <= 60,
  };
}
