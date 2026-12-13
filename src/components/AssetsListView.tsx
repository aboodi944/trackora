// Include custom categories found in this inventory in the filter chips.
import React, { useState, useRef, useEffect, useCallback, useMemo } from 'react';
import {
  Search,
  Plus,
  Laptop,
  Server,
  Router,
  Monitor,
  Smartphone,
  HardDrive,
  ScanBarcode,
  ChevronRight,
  AlertTriangle,
  X,
} from 'lucide-react';
import { ITAsset, AssetCategory, AssetStatus } from '../types/asset';
import {
  calculateDepreciation,
  formatCurrency,
  getStatusDetails,
} from '../utils/assetCalculations';
import { useLanguage } from '../i18n/LanguageContext';
import { triggerNativeHaptic } from '../utils/nativeAndroid';

const ESTIMATED_ROW_HEIGHT = 76;
const VIRTUAL_OVERSCAN = 6;

type InventoryColumn = 'tag' | 'model' | 'serialNumber' | 'location' | 'status' | 'value';

function DesktopInventory({ assets, currencyCode, onSelectAsset, isRtl }: {
  assets: ITAsset[];
  currencyCode: string;
  onSelectAsset: (asset: ITAsset) => void;
  isRtl: boolean;
}) {
  const [sort, setSort] = useState<{ column: InventoryColumn; descending: boolean }>({ column: 'tag', descending: false });
  const [page, setPage] = useState(0);
  const locale = isRtl ? 'ar' : 'en';
  const label = (english: string, arabic: string) => isRtl ? arabic : english;
  const columns: { id: InventoryColumn; title: string }[] = [
    { id: 'tag', title: label('Asset tag', 'رمز الأصل') },
    { id: 'model', title: label('Equipment', 'الجهاز') },
    { id: 'serialNumber', title: label('Serial number', 'الرقم التسلسلي') },
    { id: 'location', title: label('Location', 'الموقع') },
    { id: 'status', title: label('Status', 'الحالة') },
    { id: 'value', title: label('Book value', 'القيمة الدفترية') },
  ];
  const statusLabels: Record<AssetStatus, string> = {
    available: label('Available', 'متاح'), in_use: label('In use', 'قيد الاستخدام'),
    reserved: label('Reserved', 'محجوز'), retired: label('Retired', 'مستبعد'),
    maintenance: label('Maintenance', 'صيانة'), missing: label('Missing', 'مفقود'),
  };
  const rows = useMemo(() => {
    const collator = new Intl.Collator(locale, { numeric: true, sensitivity: 'base' });
    return assets.map(asset => ({ asset, model: [asset.manufacturer, asset.model].filter(Boolean).join(' '), value: calculateDepreciation(asset).currentBookValue })).sort((a, b) => {
      if (sort.column === 'value') {
        const order = a.value - b.value;
        return (sort.descending ? -order : order) || collator.compare(a.asset.tag, b.asset.tag);
      }
      const left = sort.column === 'model' ? a.model : a.asset[sort.column];
      const right = sort.column === 'model' ? b.model : b.asset[sort.column];
      const order = collator.compare(left || '', right || '');
      return (sort.descending ? -order : order) || collator.compare(a.asset.tag, b.asset.tag);
    });
  }, [assets, sort, locale]);
  const pageSize = 30;
  const lastPage = Math.max(0, Math.ceil(rows.length / pageSize) - 1);
  const currentPage = Math.min(page, lastPage);
  const start = currentPage * pageSize;
  const end = Math.min(start + pageSize, rows.length);
  return <div className="trackora-card rounded-3xl">
    <div className="overflow-x-auto rounded-t-3xl">
      <table className="w-full min-w-[850px] border-collapse text-start text-sm" aria-label={label('Equipment inventory', 'جرد الأجهزة')}>
        <thead className="bg-[var(--m3-surface-container)] text-[var(--m3-on-surface)]">
          <tr>{columns.map(column => <th key={column.id} scope="col" aria-sort={sort.column === column.id ? (sort.descending ? 'descending' : 'ascending') : 'none'} className="px-3 text-start">
            <button type="button" className="flex min-h-12 items-center gap-2 whitespace-nowrap font-semibold hover:underline" onClick={() => {
              setSort(previous => ({ column: column.id, descending: previous.column === column.id && !previous.descending }));
              setPage(0);
            }}>{column.title}<span aria-hidden="true">{sort.column === column.id ? (sort.descending ? '↓' : '↑') : '↕'}</span></button>
          </th>)}</tr>
        </thead>
        <tbody>{rows.slice(start, end).map(({ asset, model, value }) => <tr key={asset.id} className="border-b border-[var(--m3-outline-variant)] hover:bg-[var(--m3-surface-container)]">
          <th scope="row" className="px-3 text-start"><button type="button" className="min-h-12 font-mono font-semibold text-[var(--m3-primary)] hover:underline" onClick={() => onSelectAsset(asset)}>{asset.tag || label('Open asset', 'فتح الأصل')}</button></th>
          <td className="px-3 py-2">{model || '—'}</td><td className="px-3 py-2 font-mono" dir="ltr">{asset.serialNumber || '—'}</td>
          <td className="px-3 py-2">{asset.location || '—'}</td><td className="px-3 py-2 whitespace-nowrap">{statusLabels[asset.status] || asset.status}</td>
          <td className="px-3 py-2 whitespace-nowrap tabular-nums">{formatCurrency(value, currencyCode)}</td>
        </tr>)}</tbody>
      </table>
    </div>
    <div className="flex items-center justify-between gap-3 border-t border-[var(--m3-outline-variant)] px-4 py-2">
      <p role="status" className="text-sm">{start + 1}–{end} / {rows.length}</p>
      <div className="flex gap-2"><button type="button" className="trackora-btn-tonal min-h-12 rounded-full px-4 disabled:opacity-40" disabled={currentPage === 0} onClick={() => setPage(currentPage - 1)}>{label('Previous', 'السابق')}</button><button type="button" className="trackora-btn-tonal min-h-12 rounded-full px-4 disabled:opacity-40" disabled={currentPage >= lastPage} onClick={() => setPage(currentPage + 1)}>{label('Next', 'التالي')}</button></div>
    </div>
  </div>;
}

type Attention = 'all' | 'overdue' | 'pickup' | 'repair' | 'audit';
type SavedView = { name: string; query: string; category: AssetCategory | 'all'; status: AssetStatus | 'all'; warranty: 'all' | 'expired' | 'expiring_30'; attention: Attention };

interface AssetsListViewProps {
  workspaceId: string | null;
  assets: ITAsset[];
  currencyCode?: string;
  onSelectAsset: (asset: ITAsset) => void;
  onOpenAddModal: () => void;
  onOpenScanner: () => void;
}

export const AssetsListView: React.FC<AssetsListViewProps> = ({
  assets,
  currencyCode = 'USD',
  workspaceId,
  onSelectAsset,
  onOpenAddModal,
  onOpenScanner,
}) => {
  const { t, isRtl } = useLanguage();
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedCategory, setSelectedCategory] = useState<AssetCategory | 'all'>('all');
  const [selectedStatus, setSelectedStatus] = useState<AssetStatus | 'all'>('all');
  const [selectedWarrantyFilter, setSelectedWarrantyFilter] = useState<'all' | 'expired' | 'expiring_30'>('all');

  const label = (en: string, ar: string) => isRtl ? ar : en;
  const storageKey = 'trackora.saved-asset-views.v1.' + (workspaceId ? 'account.' + workspaceId : 'guest');
  const [attention, setAttention] = useState<Attention>('all');
  const [viewName, setViewName] = useState('');
  const [activeView, setActiveView] = useState('');
  const [viewError, setViewError] = useState('');
  const [views, setViews] = useState<SavedView[]>(() => {
    try {
      const saved = JSON.parse(localStorage.getItem(storageKey) ?? '[]');
      return Array.isArray(saved) ? saved.filter(item => item && typeof item.name === 'string' && typeof item.query === 'string') : [];
    } catch { return []; }
  });
  const persistViews = (next: SavedView[]) => {
    try { localStorage.setItem(storageKey, JSON.stringify(next)); setViews(next); setViewError(''); return true; }
    catch { setViewError(label('Could not save views on this device.', 'تعذر حفظ طرق العرض على هذا الجهاز.')); return false; }
  };
  const saveView = () => {
    const name = viewName.trim();
    if (!name) return;
    if (views.some(view => view.name.toLowerCase() === name.toLowerCase())) {
      setViewError(label('A view with this name already exists.', 'توجد طريقة عرض بهذا الاسم.'));
      return;
    }
    if (persistViews([...views, { name, query: searchQuery, category: selectedCategory, status: selectedStatus, warranty: selectedWarrantyFilter, attention }])) {
      setActiveView(name);
      setViewName('');
    }
  };
  const applyView = (name: string) => {
    const view = views.find(item => item.name === name);
    setActiveView(name);
    setSearchQuery(view?.query ?? '');
    setSelectedCategory(view?.category ?? 'all');
    setSelectedStatus(view?.status ?? 'all');
    setSelectedWarrantyFilter(view?.warranty ?? 'all');
    setAttention(view?.attention ?? 'all');
  };
  const localDate = new Date();
  const localDay = [localDate.getFullYear(), String(localDate.getMonth() + 1).padStart(2, '0'), String(localDate.getDate()).padStart(2, '0')].join('-');
  const attentionViews: { id: Attention; title: string }[] = [
    { id: 'all', title: label('All assets', 'كل الأصول') },
    { id: 'overdue', title: label('Overdue returns', 'إرجاعات متأخرة') },
    { id: 'pickup', title: label('Pickups today', 'استلام اليوم') },
    { id: 'repair', title: label('In repair', 'قيد الصيانة') },
    { id: 'audit', title: label('Never audited', 'لم يتم الجرد') },
  ];

  const scrollContainerRef = useRef<HTMLDivElement | null>(null);
  const [scrollTop, setScrollTop] = useState(0);
  const [viewportHeight, setViewportHeight] = useState(600);

  const handleScroll = useCallback(() => {
    if (scrollContainerRef.current) {
      setScrollTop(scrollContainerRef.current.scrollTop);
    }
  }, []);

  useEffect(() => {
    const el = scrollContainerRef.current;
    if (!el) return;
    setViewportHeight(el.clientHeight || 600);
    const observer = new ResizeObserver((entries) => {
      for (const entry of entries) {
        if (entry.contentRect.height > 0) {
          setViewportHeight(entry.contentRect.height);
        }
      }
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const todayIso = new Date().toISOString().split('T')[0];
  const thirtyDaysIso = new Date(Date.now() + 30 * 86400000).toISOString().split('T')[0];

  const isWarrantyExpired = (dateStr?: string) => {
    if (!dateStr || !/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) return false;
    return dateStr < todayIso;
  };

  const isExpiringIn30 = (dateStr?: string) => {
    if (!dateStr || !/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) return false;
    return dateStr >= todayIso && dateStr <= thirtyDaysIso;
  };

  const expiredCount = assets.filter((a) => isWarrantyExpired(a.warrantyExpires)).length;
  const expiring30Count = assets.filter((a) => isExpiringIn30(a.warrantyExpires)).length;

  const categories: { id: AssetCategory | 'all'; label: string }[] = [
    { id: 'all', label: t('catAll') },
    { id: 'laptop', label: t('catLaptops') },
    { id: 'desktop', label: t('catWorkstation') },
    { id: 'server', label: t('catServers') },
    { id: 'network', label: t('catNetwork') },
    { id: 'monitor', label: t('catMonitors') },
    { id: 'mobile', label: t('catMobile') },
  ];

  for (const id of new Set(assets.map(a=>a.category))) {
    if (!categories.some(c=>c.id===id)) categories.push({id,label:id});
  }
  const statuses: { id: AssetStatus | 'all'; label: string }[] = [
    { id: 'all', label: t('allStatuses') },
    { id: 'in_use', label: t('statusInUse') },
    { id: 'available', label: t('statusAvailable') },
    { id: 'maintenance', label: t('statusMaintenance') },
    { id: 'reserved', label: t('statusReserved') },
    { id: 'missing', label: t('statusMissing') },
  ];

  const filteredAssets = useMemo(() => assets.filter((asset) => {
    const q = searchQuery.toLowerCase().trim();
    const matchesSearch =
      !q ||
      asset.tag.toLowerCase().includes(q) ||
      asset.model.toLowerCase().includes(q) ||
      asset.manufacturer.toLowerCase().includes(q) ||
      asset.serialNumber.toLowerCase().includes(q) ||
      (asset.assignedUser && asset.assignedUser.toLowerCase().includes(q)) ||
      asset.location.toLowerCase().includes(q);

    const matchesCategory = selectedCategory === 'all' || asset.category === selectedCategory;
    const matchesStatus = selectedStatus === 'all' || asset.status === selectedStatus;
    const matchesWarranty =
      selectedWarrantyFilter === 'all' ||
      (selectedWarrantyFilter === 'expired' && isWarrantyExpired(asset.warrantyExpires)) ||
      (selectedWarrantyFilter === 'expiring_30' && isExpiringIn30(asset.warrantyExpires));

    const matchesAttention = attention === 'all' ||
      (attention === 'overdue' && asset.status === 'in_use' && !!asset.custodyHistory?.[0]?.loanDetails?.isLoan &&
        !asset.custodyHistory[0].loanDetails.returnedAt && !asset.custodyHistory[0].returnedDate &&
        !!asset.custodyHistory[0].loanDetails.returnByDate && asset.custodyHistory[0].loanDetails.returnByDate < localDay) ||
      (attention === 'pickup' && asset.reservations?.some(booking => booking.state === 'booked' && booking.pickup === localDay)) ||
      (attention === 'repair' && asset.status === 'maintenance') ||
      (attention === 'audit' && asset.status !== 'retired' && !asset.lastAuditedDate);
    return matchesSearch && matchesCategory && matchesStatus && matchesWarranty && matchesAttention;
  }), [assets, searchQuery, selectedCategory, selectedStatus, selectedWarrantyFilter, attention, localDay]);
  React.useLayoutEffect(() => {
    if (scrollContainerRef.current) scrollContainerRef.current.scrollTop = 0;
    setScrollTop(0);
  }, [searchQuery, selectedCategory, selectedStatus, selectedWarrantyFilter, attention, localDay]);
  const isVirtualized = filteredAssets.length > 25;
  const { visibleSlice, topSpacerHeight, bottomSpacerHeight } = useMemo(() => {
    if (!isVirtualized) {
      return {
        visibleSlice: filteredAssets,
        topSpacerHeight: 0,
        bottomSpacerHeight: 0,
      };
    }
    const startIndex = Math.max(0, Math.min(filteredAssets.length - Math.ceil(viewportHeight / ESTIMATED_ROW_HEIGHT), Math.floor(scrollTop / ESTIMATED_ROW_HEIGHT)) - VIRTUAL_OVERSCAN);
    const endIndex = Math.min(
      filteredAssets.length,
      Math.ceil((scrollTop + viewportHeight) / ESTIMATED_ROW_HEIGHT) + VIRTUAL_OVERSCAN
    );
    return {
      visibleSlice: filteredAssets.slice(startIndex, endIndex),
      topSpacerHeight: startIndex * ESTIMATED_ROW_HEIGHT,
      bottomSpacerHeight: Math.max(0, (filteredAssets.length - endIndex) * ESTIMATED_ROW_HEIGHT),
    };
  }, [filteredAssets, isVirtualized, scrollTop, viewportHeight]);

  const renderCategoryIcon = (cat: AssetCategory) => {
    switch (cat) {
      case 'laptop':
        return <Laptop className="w-5 h-5" aria-hidden="true" />;
      case 'server':
        return <Server className="w-5 h-5" aria-hidden="true" />;
      case 'network':
        return <Router className="w-5 h-5" aria-hidden="true" />;
      case 'monitor':
        return <Monitor className="w-5 h-5" aria-hidden="true" />;
      case 'mobile':
        return <Smartphone className="w-5 h-5" aria-hidden="true" />;
      default:
        return <HardDrive className="w-5 h-5" aria-hidden="true" />;
    }
  };

  return (
    <div className="flex-1 flex flex-col overflow-hidden" dir={isRtl ? 'rtl' : 'ltr'}>
      {/* Search, Filter Chips & Contextual Actions */}
      <div className="px-4 pt-3 pb-2.5 space-y-2.5 border-b border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] shrink-0">
        <div className="mx-auto max-w-5xl space-y-2.5">
          {/* Search + Scan + Add Row */}
          <div className="flex items-center gap-2">
            <div className="relative flex-1 min-w-0">
              <Search
                className="w-4 h-4 text-[var(--m3-on-surface-variant)] absolute start-4 top-1/2 -translate-y-1/2 pointer-events-none"
                aria-hidden="true"
              />
              <input
                type="search"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder={t('searchPlaceholder')}
                aria-label={t('searchPlaceholder')}
                className="w-full min-h-[48px] trackora-field rounded-full ps-10 pe-12 py-2.5 text-sm"
              />
              {searchQuery && (
                <button
                  type="button"
                  onClick={() => setSearchQuery('')}
                  aria-label={t('close')}
                  className="w-12 h-12 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-container-high)] absolute end-0 top-1/2 -translate-y-1/2"
                >
                  <X className="w-4 h-4" aria-hidden="true" />
                </button>
              )}
            </div>

            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                onOpenScanner();
              }}
              aria-label={t('scanBarcode')}
              title={t('scanBarcode')}
              className="w-12 h-12 rounded-full trackora-btn-tonal flex items-center justify-center shrink-0"
            >
              <ScanBarcode className="w-5 h-5" aria-hidden="true" />
            </button>

            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                onOpenAddModal();
              }}
              aria-label={t('addAsset')}
              title={t('addAsset')}
              className="w-12 h-12 rounded-full trackora-btn-primary flex items-center justify-center shrink-0"
            >
              <Plus className="w-5 h-5" aria-hidden="true" />
            </button>
          </div>

          <details className="trackora-card rounded-2xl p-3">
            <summary className="cursor-pointer min-h-10 font-semibold">{label('Saved views & needs attention', 'طرق العرض المحفوظة والمتابعة')}</summary>
            <div className="flex flex-wrap gap-2 py-2" aria-label={label('Needs attention', 'المتابعة')}>
              {attentionViews.map(view => <button key={view.id} type="button" aria-pressed={attention === view.id} className="trackora-option-btn min-h-12 rounded-full px-3 text-sm" onClick={() => { applyView(''); setAttention(view.id); }}>{view.title}</button>)}
            </div>
            <label className="block text-sm">{label('Saved views on this device', 'طرق العرض المحفوظة على هذا الجهاز')}
              <select className="trackora-field block w-full rounded-xl min-h-12 px-3" value={activeView} onChange={event => applyView(event.target.value)}>
                <option value="">{label('Choose a saved view', 'اختر طريقة عرض')}</option>
                {views.map(view => <option key={view.name} value={view.name}>{view.name}</option>)}
              </select>
            </label>
            <div className="flex flex-wrap items-end gap-2 mt-2">
              <label className="flex-1 min-w-36 text-sm">{label('View name', 'اسم طريقة العرض')}
                <input className="trackora-field block w-full rounded-xl min-h-12 px-3" value={viewName} maxLength={48} onChange={event => setViewName(event.target.value)} />
              </label>
              <button type="button" className="trackora-btn-tonal min-h-12 rounded-xl px-3" onClick={saveView} disabled={!viewName.trim()}>{label('Save current filters', 'حفظ التصفية الحالية')}</button>
              {activeView && <button type="button" className="trackora-option-btn min-h-12 rounded-xl px-3" onClick={() => { if (persistViews(views.filter(view => view.name !== activeView))) setActiveView(''); }}>{label('Remove saved view', 'إزالة طريقة العرض')}</button>}
            </div>
            {viewError && <p role="alert" className="trackora-form-error mt-2">{viewError}</p>}
          </details>

          {/* Category Filter Chips */}
          <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar py-0.5">
            {categories.map((cat) => {
              const active = selectedCategory === cat.id;
              return (
                <button
                  key={cat.id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setSelectedCategory(cat.id)}
                  className={`min-h-[48px] px-4 py-2 rounded-full text-xs font-medium whitespace-nowrap transition-colors shrink-0 ${
                    active
                      ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                      : 'bg-[var(--m3-surface-container)] text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-container-high)]'
                  }`}
                >
                  {cat.label}
                </button>
              );
            })}
          </div>

          {/* Status Filter Chips */}
          <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
            {statuses.map((st) => {
              const active = selectedStatus === st.id;
              return (
                <button
                  key={st.id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setSelectedStatus(st.id)}
                  className={`min-h-[48px] px-4 py-2 rounded-2xl text-xs font-medium whitespace-nowrap transition-colors shrink-0 border ${
                    active
                      ? 'border-[var(--m3-primary)] bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                      : 'border-[var(--m3-outline-variant)] bg-transparent text-[var(--m3-on-surface-variant)]'
                  }`}
                >
                  {st.label}
                </button>
              );
            })}
          </div>

          {/* Warranty Filter Chips */}
          <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
            {[
              { id: 'all', label: t('allStatuses') },
              { id: 'expired', label: `${t('warrantyExpiredFilter')} (${expiredCount})` },
              { id: 'expiring_30', label: `${t('expiringIn30Days')} (${expiring30Count})` },
            ].map((wf) => {
              const active = selectedWarrantyFilter === wf.id;
              return (
                <button
                  key={wf.id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setSelectedWarrantyFilter(wf.id as any)}
                  className={`min-h-[48px] px-4 py-2 rounded-2xl text-xs font-medium whitespace-nowrap transition-colors shrink-0 border ${
                    active
                      ? 'border-amber-500 bg-amber-500/10 text-amber-700 dark:text-amber-300 font-semibold'
                      : 'border-[var(--m3-outline-variant)] bg-transparent text-[var(--m3-on-surface-variant)]'
                  }`}
                >
                  {wf.label}
                </button>
              );
            })}
          </div>
        </div>
      </div>

      {/* Drive-Style Hardware List */}
      <div
        ref={scrollContainerRef}
        onScroll={handleScroll}
        className="flex-1 overflow-y-auto px-4 py-4 pb-6"
      >
        <div className="mx-auto max-w-screen-2xl">
          {filteredAssets.length === 0 ? (
            <div className="trackora-card rounded-3xl p-8 text-center space-y-3 mt-2">
              <div className="w-12 h-12 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center mx-auto">
                <Laptop className="w-6 h-6" aria-hidden="true" />
              </div>
              <div className="space-y-1 max-w-xs mx-auto">
                <h3 className="text-base font-semibold text-[var(--m3-on-surface)]">
                  {assets.length === 0 ? t('noAssetsTitle') : t('noAssetsFilterMatch')}
                </h3>
                <p className="text-xs text-[var(--m3-on-surface-variant)] leading-relaxed">
                  {assets.length === 0 ? t('noAssetsSubtitle') : ''}
                </p>
              </div>
              {assets.length === 0 && (
                <button
                  type="button"
                  onClick={onOpenAddModal}
                  className="min-h-[48px] trackora-btn-primary rounded-full px-5 py-2.5 text-sm font-semibold inline-flex items-center gap-2"
                >
                  <Plus className="w-4 h-4" aria-hidden="true" />
                  <span>{t('addAsset')}</span>
                </button>
              )}
            </div>
          ) : (
            <>
              <div className="hidden lg:block"><DesktopInventory key={JSON.stringify([searchQuery, selectedCategory, selectedStatus, selectedWarrantyFilter, attention, localDay])} assets={filteredAssets} currencyCode={currencyCode} onSelectAsset={onSelectAsset} isRtl={isRtl} /></div>
              <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden lg:hidden">
              {topSpacerHeight > 0 && <div style={{ height: topSpacerHeight }} aria-hidden="true" />}
              {visibleSlice.map((asset) => {
                const statusInfo = getStatusDetails(asset.status);
                const dep = calculateDepreciation(asset);

                return (
                  <button
                    key={asset.id}
                    type="button"
                    onClick={() => onSelectAsset(asset)}
                    className="w-full h-[76px] px-4 py-2 flex items-center gap-3 text-start hover:bg-[var(--m3-surface-container)] transition-colors"
                  >
                    <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                      {renderCategoryIcon(asset.category)}
                    </div>

                    <div className="min-w-0 flex-1">
                      <div className="flex items-center gap-2 min-w-0">
                        <span className="text-sm font-semibold text-[var(--m3-on-surface)] truncate">
                          {asset.manufacturer} {asset.model}
                        </span>
                        {asset.conflictCopyOf && (
                          <span className="trackora-tone-amber text-[10px] px-2 py-0.5 rounded-full font-semibold inline-flex items-center gap-1 shrink-0">
                            <AlertTriangle className="w-3 h-3" aria-hidden="true" />
                            <span>{t('conflictCopyBadge')}</span>
                          </span>
                        )}
                      </div>

                      <div className="text-xs text-[var(--m3-on-surface-variant)] flex items-center gap-1.5 mt-0.5 truncate">
                        <span className="font-mono font-medium text-[var(--m3-primary)]">
                          {asset.tag}
                        </span>
                        <span>·</span>
                        <span className="truncate">
                          {asset.assignedUser || asset.location || t('unassigned')}
                        </span>
                        <span>·</span>
                        <span className={`font-medium ${statusInfo.text}`}>{statusInfo.label}</span>
                      </div>
                    </div>

                    <div className="flex items-center gap-1.5 shrink-0">
                      <span className="text-sm font-semibold text-[var(--m3-on-surface)] tabular-nums">
                        {formatCurrency(dep.currentBookValue, currencyCode)}
                      </span>
                      <ChevronRight
                        className={`w-4 h-4 text-[var(--m3-on-surface-subtle)] ${isRtl ? 'rotate-180' : ''}`}
                        aria-hidden="true"
                      />
                    </div>
                  </button>
                );
              })}
              {bottomSpacerHeight > 0 && <div style={{ height: bottomSpacerHeight }} aria-hidden="true" />}
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  );
};
