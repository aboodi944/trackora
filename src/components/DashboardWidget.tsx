import React, { useState } from 'react';
import {
  PieChart,
  Pie,
  Cell,
  ResponsiveContainer,
  Tooltip,
  BarChart,
  Bar,
  XAxis,
  YAxis,
} from 'recharts';
import { ITAsset, AssetStatus } from '../types/asset';
import { PieChart as PieIcon, BarChart3, ShieldCheck } from 'lucide-react';
import { useLanguage } from '../i18n/LanguageContext';

interface DashboardWidgetProps {
  assets: ITAsset[];
}

interface StatusItem {
  name: string;
  statusKey: AssetStatus;
  value: number;
  color: string;
  percentage: number;
}

const STATUS_KEYS: Record<AssetStatus, { translationKey: string; color: string }> = {
  in_use: { translationKey: 'statusInUse', color: '#137333' },
  available: { translationKey: 'statusAvailable', color: '#0B57D0' },
  maintenance: { translationKey: 'statusMaintenance', color: '#D97706' },
  reserved: { translationKey: 'statusReserved', color: '#7E22CE' },
  missing: { translationKey: 'statusMissing', color: '#DC2626' },
  retired: { translationKey: 'statusRetired', color: '#64748B' },
};

export const DashboardWidget: React.FC<DashboardWidgetProps> = ({ assets }) => {
  const { t, isRtl } = useLanguage();
  const [chartType, setChartType] = useState<'donut' | 'bar'>('donut');

  const total = assets.length;

  const statusCounts = assets.reduce<Record<AssetStatus, number>>(
    (acc, asset) => {
      acc[asset.status] = (acc[asset.status] || 0) + 1;
      return acc;
    },
    {
      in_use: 0,
      available: 0,
      maintenance: 0,
      reserved: 0,
      missing: 0,
      retired: 0,
    }
  );

  const chartData: StatusItem[] = (Object.keys(STATUS_KEYS) as AssetStatus[])
    .map((statusKey) => {
      const count = statusCounts[statusKey] || 0;
      return {
        name: t(STATUS_KEYS[statusKey].translationKey),
        statusKey,
        value: count,
        color: STATUS_KEYS[statusKey].color,
        percentage: total > 0 ? Math.round((count / total) * 100) : 0,
      };
    })
    .filter((item) => item.value > 0);

  const inUseCount = statusCounts.in_use || 0;
  const utilizationRate = total > 0 ? Math.round((inUseCount / total) * 100) : 0;

  interface CustomTooltipProps {
    active?: boolean;
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    payload?: any[];
  }

  const CustomTooltip: React.FC<CustomTooltipProps> = ({ active, payload }) => {
    if (active && payload && payload.length) {
      const data = payload[0].payload as StatusItem;
      return (
        <div className="trackora-card px-3 py-2 rounded-2xl shadow-md text-xs select-none">
          <div className="flex items-center gap-2 mb-0.5">
            <span
              className="w-2.5 h-2.5 rounded-full inline-block"
              style={{ backgroundColor: data.color }}
            />
            <span className="font-semibold text-[var(--m3-on-surface)]">{data.name}</span>
          </div>
          <div className="text-[var(--m3-on-surface-variant)] tabular-nums text-xs flex items-center justify-between gap-4">
            <span>{data.value}</span>
            <span>{data.percentage}%</span>
          </div>
        </div>
      );
    }
    return null;
  };

  return (
    <div className="space-y-4">
      {/* Header & Chart Switcher */}
      <div className="flex items-center justify-between gap-2">
        <div className="min-w-0">
          <h4 className="font-semibold text-[var(--m3-on-surface)] text-sm truncate">
            {t('widgetTitle')}
          </h4>
          <p className="text-xs text-[var(--m3-on-surface-variant)] truncate">
            {t('widgetSubtitle')}
          </p>
        </div>

        <div className="flex items-center bg-[var(--m3-surface-container)] p-1 rounded-full border border-[var(--m3-outline-variant)] shrink-0">
          <button
            type="button"
            onClick={() => setChartType('donut')}
            className={`min-h-[36px] min-w-[36px] px-2.5 rounded-full flex items-center justify-center transition-colors ${
              chartType === 'donut'
                ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)]'
                : 'text-[var(--m3-on-surface-variant)]'
            }`}
            title={t('donutView')}
            aria-label={t('donutView')}
            aria-pressed={chartType === 'donut'}
          >
            <PieIcon className="w-4 h-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={() => setChartType('bar')}
            className={`min-h-[36px] min-w-[36px] px-2.5 rounded-full flex items-center justify-center transition-colors ${
              chartType === 'bar'
                ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)]'
                : 'text-[var(--m3-on-surface-variant)]'
            }`}
            title={t('barView')}
            aria-label={t('barView')}
            aria-pressed={chartType === 'bar'}
          >
            <BarChart3 className="w-4 h-4" aria-hidden="true" />
          </button>
        </div>
      </div>

      {/* Main Chart Graphic Area */}
      <div className="grid grid-cols-1 sm:grid-cols-12 gap-4 items-center">
        <div className="sm:col-span-6 h-44 relative flex items-center justify-center">
          {chartData.length > 0 ? (
            <>
              <ResponsiveContainer width="100%" height="100%">
                {chartType === 'donut' ? (
                  <PieChart>
                    <Tooltip content={<CustomTooltip />} />
                    <Pie
                      data={chartData}
                      dataKey="value"
                      nameKey="name"
                      cx="50%"
                      cy="50%"
                      innerRadius={48}
                      outerRadius={70}
                      paddingAngle={3}
                      stroke="none"
                    >
                      {chartData.map((entry) => (
                        <Cell key={entry.statusKey} fill={entry.color} />
                      ))}
                    </Pie>
                  </PieChart>
                ) : (
                  <BarChart
                    data={chartData}
                    layout="vertical"
                    margin={{ top: 4, right: 12, left: isRtl ? 12 : -10, bottom: 0 }}
                  >
                    <XAxis type="number" hide />
                    <YAxis
                      dataKey="name"
                      type="category"
                      axisLine={false}
                      tickLine={false}
                      tick={{ fill: 'currentColor', fontSize: 11 }}
                      width={76}
                    />
                    <Tooltip content={<CustomTooltip />} />
                    <Bar dataKey="value" radius={[0, 6, 6, 0]}>
                      {chartData.map((entry) => (
                        <Cell key={entry.statusKey} fill={entry.color} />
                      ))}
                    </Bar>
                  </BarChart>
                )}
              </ResponsiveContainer>

              {chartType === 'donut' && (
                <div className="absolute inset-0 flex flex-col items-center justify-center pointer-events-none select-none">
                  <span className="text-xl font-bold text-[var(--m3-on-surface)] tabular-nums leading-none">
                    {utilizationRate}%
                  </span>
                  <span className="text-[11px] text-[var(--m3-on-surface-variant)] font-medium mt-1">
                    {t('deployed')}
                  </span>
                </div>
              )}
            </>
          ) : (
            <div className="text-center text-[var(--m3-on-surface-variant)] text-xs">
              {t('noAssetsTitle')}
            </div>
          )}
        </div>

        {/* Legend List */}
        <div className="sm:col-span-6 space-y-2">
          {chartData.map((item) => (
            <div
              key={item.statusKey}
              className="flex items-center justify-between px-3 py-2 rounded-2xl bg-[var(--m3-surface-container)] text-xs"
            >
              <div className="flex items-center gap-2 min-w-0">
                <span
                  className="w-2.5 h-2.5 rounded-full shrink-0"
                  style={{ backgroundColor: item.color }}
                />
                <span className="text-[var(--m3-on-surface)] font-medium truncate">
                  {item.name}
                </span>
              </div>

              <div className="flex items-center gap-2 shrink-0 tabular-nums">
                <span className="text-[var(--m3-on-surface)] font-semibold">{item.value}</span>
                <span className="text-[var(--m3-on-surface-variant)] text-[11px]">
                  ({item.percentage}%)
                </span>
              </div>
            </div>
          ))}
        </div>
      </div>

      {/* Footer Note */}
      <div className="flex items-center justify-between text-xs text-[var(--m3-on-surface-variant)] pt-2 border-t border-[var(--m3-outline-variant)]">
        <span className="flex items-center gap-1.5 font-medium">
          <ShieldCheck className="w-4 h-4 text-[var(--m3-primary)]" aria-hidden="true" />
          <span>{t('fleetHealthNominal')}</span>
        </span>
        <span className="tabular-nums">
          {inUseCount} / {total} {t('inActiveCustody')}
        </span>
      </div>
    </div>
  );
};
