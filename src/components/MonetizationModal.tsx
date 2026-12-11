import React, { useState, useRef } from 'react';
import { X, Sparkles, Check, Calculator } from 'lucide-react';
import { PricingTier } from '../types/asset';
import { formatCurrency } from '../utils/assetCalculations';
import confetti from 'canvas-confetti';
import { useLanguage } from '../i18n/LanguageContext';
import { useFocusTrap } from '../utils/useFocusTrap';

interface MonetizationModalProps {
  isOpen: boolean;
  onClose: () => void;
  currentTier: PricingTier;
  onSelectTier: (tier: PricingTier) => void;
  totalAssetsCount: number;
}

export const MonetizationModal: React.FC<MonetizationModalProps> = ({
  isOpen,
  onClose,
  currentTier,
  onSelectTier,
  totalAssetsCount,
}) => {
  const { t, isRtl } = useLanguage();
  const [billingCycle, setBillingCycle] = useState<'monthly' | 'annual'>('annual');
  const [fleetSize, setFleetSize] = useState<number>(Math.max(150, totalAssetsCount * 15));
  const [avgCostPerDevice, setAvgCostPerDevice] = useState<number>(1850);
  const [showSavedFeedback, setShowSavedFeedback] = useState(false);
  const dialogRef = useRef<HTMLDivElement | null>(null);

  useFocusTrap(isOpen, dialogRef, onClose);

  if (!isOpen) return null;

  const estimatedHardwareLossPrevented = Math.round(fleetSize * 0.09 * avgCostPerDevice);
  const estimatedSaaSSaved = Math.round(fleetSize * 0.22 * 420);
  const totalAnnualSavings = estimatedHardwareLossPrevented + estimatedSaaSSaved;

  const annualAppCost = billingCycle === 'annual' ? 1490 : 149 * 12;
  const netROI = Math.round(((totalAnnualSavings - annualAppCost) / annualAppCost) * 100);

  const handleActivatePlan = (tier: PricingTier) => {
    onSelectTier(tier);
    const prefersReducedMotion =
      typeof window !== 'undefined' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (!prefersReducedMotion) {
      confetti({
        particleCount: 45,
        spread: 60,
        origin: { y: 0.7 },
      });
    }
    setShowSavedFeedback(true);
    setTimeout(() => setShowSavedFeedback(false), 2500);
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center sm:p-4 bg-[var(--m3-scrim)] pt-safe"
      dir={isRtl ? 'rtl' : 'ltr'}
      role="dialog"
      aria-modal="true"
      aria-labelledby="plans-modal-title"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        ref={dialogRef}
        tabIndex={-1}
        className="trackora-sheet-enter w-full max-w-2xl trackora-modal-shell rounded-t-[28px] sm:rounded-[28px] border flex flex-col max-h-[94dvh] overflow-hidden shadow-xl outline-none"
      >
        {/* Header */}
        <div className="h-14 px-4 trackora-modal-bar border-b flex items-center justify-between shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
              <Sparkles className="w-5 h-5" aria-hidden="true" />
            </div>
            <h3 id="plans-modal-title" className="font-semibold trackora-modal-title text-sm truncate">
              {t('tabPlans')}
            </h3>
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

        {/* Scrollable Body */}
        <div className="p-4 sm:p-5 overflow-y-auto overscroll-contain space-y-5 text-xs flex-1 min-h-0 text-start">
          {showSavedFeedback && (
            <div role="status" className="trackora-tone-success p-3 rounded-2xl flex items-center justify-between text-xs font-semibold">
              <span>Plan tier updated.</span>
              <Check className="w-4 h-4" aria-hidden="true" />
            </div>
          )}

          {/* Interactive ROI Calculator */}
          <div className="trackora-modal-card p-4 rounded-3xl space-y-4">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <Calculator className="w-4 h-4 text-[var(--m3-primary)]" aria-hidden="true" />
                <span className="font-semibold trackora-modal-title text-sm">
                  ROI Calculator
                </span>
              </div>
              <span className="text-xs trackora-tone-success font-bold px-2.5 py-1 rounded-full tabular-nums">
                {netROI}% ROI
              </span>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <div className="flex justify-between text-xs trackora-modal-muted mb-1.5">
                  <span>Managed Fleet Size</span>
                  <span className="font-semibold trackora-modal-title tabular-nums">
                    {fleetSize} Assets
                  </span>
                </div>
                <input
                  type="range"
                  min="25"
                  max="1000"
                  step="25"
                  value={fleetSize}
                  onChange={(e) => setFleetSize(Number(e.target.value))}
                  aria-label="Managed Fleet Size"
                  className="w-full accent-[#0B57D0]"
                />
              </div>

              <div>
                <div className="flex justify-between text-xs trackora-modal-muted mb-1.5">
                  <span>Avg Device Value</span>
                  <span className="font-semibold trackora-modal-title tabular-nums">
                    {formatCurrency(avgCostPerDevice)}
                  </span>
                </div>
                <input
                  type="range"
                  min="800"
                  max="4000"
                  step="100"
                  value={avgCostPerDevice}
                  onChange={(e) => setAvgCostPerDevice(Number(e.target.value))}
                  aria-label="Average Device Value"
                  className="w-full accent-[#0B57D0]"
                />
              </div>
            </div>

            <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5 pt-2 border-t border-[var(--m3-outline-variant)]">
              <div className="trackora-modal-card-alt p-3 rounded-2xl">
                <span className="text-[11px] trackora-modal-muted block">Hardware Saved</span>
                <span className="text-sm font-bold text-[var(--m3-tone-success-text)] tabular-nums">
                  {formatCurrency(estimatedHardwareLossPrevented)}/yr
                </span>
              </div>
              <div className="trackora-modal-card-alt p-3 rounded-2xl">
                <span className="text-[11px] trackora-modal-muted block">SaaS Reclaimed</span>
                <span className="text-sm font-bold text-[var(--m3-primary)] tabular-nums">
                  {formatCurrency(estimatedSaaSSaved)}/yr
                </span>
              </div>
              <div className="trackora-modal-card-alt p-3 rounded-2xl col-span-2 sm:col-span-1">
                <span className="text-[11px] trackora-modal-muted block">Net Annual Value</span>
                <span className="text-sm font-bold trackora-modal-title tabular-nums">
                  {formatCurrency(totalAnnualSavings)}/yr
                </span>
              </div>
            </div>
          </div>

          {/* Pricing Tier Selector */}
          <div className="space-y-3">
            <div className="flex items-center justify-between gap-2">
              <span className="font-semibold trackora-modal-title text-sm">Workspace Plan</span>
              <div className="flex items-center bg-[var(--m3-surface-container)] p-1 rounded-full border border-[var(--m3-outline-variant)]">
                <button
                  type="button"
                  onClick={() => setBillingCycle('monthly')}
                  className={`min-h-[48px] px-4 rounded-full text-xs font-medium transition-colors ${
                    billingCycle === 'monthly'
                      ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                      : 'trackora-modal-muted'
                  }`}
                >
                  Monthly
                </button>
                <button
                  type="button"
                  onClick={() => setBillingCycle('annual')}
                  className={`min-h-[48px] px-4 rounded-full text-xs font-medium transition-colors ${
                    billingCycle === 'annual'
                      ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                      : 'trackora-modal-muted'
                  }`}
                >
                  Annual (Save 20%)
                </button>
              </div>
            </div>

            <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
              {[
                {
                  id: 'starter' as PricingTier,
                  name: 'Starter',
                  price: 'Free',
                  unit: '',
                  desc: 'Small pilot teams & evaluation.',
                  features: ['Up to 25 hardware assets', '1 Technician login', 'Barcode lookup'],
                },
                {
                  id: 'pro' as PricingTier,
                  name: 'IT Pro',
                  price: billingCycle === 'annual' ? '$124' : '$149',
                  unit: '/mo',
                  desc: 'Mobile scanning & custody sign-offs.',
                  features: ['Up to 350 hardware assets', 'Camera barcode / QR scan', 'Digital signatures & labels'],
                },
                {
                  id: 'enterprise' as PricingTier,
                  name: 'Enterprise',
                  price: billingCycle === 'annual' ? '$415' : '$499',
                  unit: '/mo',
                  desc: 'Multi-site audits & lifecycle tracking.',
                  features: ['Unlimited hardware & licenses', 'Floor audit workflows', 'GAAP depreciation ledger'],
                },
              ].map((tier) => {
                const isActive = currentTier === tier.id;
                return (
                  <div
                    key={tier.id}
                    className={`rounded-3xl p-4 flex flex-col justify-between border ${
                      isActive
                        ? 'bg-[var(--m3-surface-container)] border-[var(--m3-primary)] ring-1 ring-[var(--m3-primary)]'
                        : 'trackora-modal-card'
                    }`}
                  >
                    <div>
                      <div className="flex items-center justify-between mb-1">
                        <span className="font-semibold trackora-modal-title text-sm">{tier.name}</span>
                        {isActive && (
                          <span className="text-[11px] trackora-tone-cobalt px-2 py-0.5 rounded-full font-semibold">
                            Active
                          </span>
                        )}
                      </div>
                      <div className="text-xl font-bold trackora-modal-title tabular-nums mb-1.5">
                        {tier.price}
                        {tier.unit && (
                          <span className="text-xs trackora-modal-muted font-normal"> {tier.unit}</span>
                        )}
                      </div>
                      <p className="text-xs trackora-modal-muted mb-3">{tier.desc}</p>
                      <ul className="space-y-1.5 text-xs trackora-modal-title">
                        {tier.features.map((feat) => (
                          <li key={feat} className="flex items-center gap-1.5">
                            <Check className="w-3.5 h-3.5 text-[var(--m3-primary)] shrink-0" aria-hidden="true" />
                            <span>{feat}</span>
                          </li>
                        ))}
                      </ul>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleActivatePlan(tier.id)}
                      className={`mt-4 w-full min-h-[48px] rounded-full text-xs font-semibold ${
                        isActive ? 'trackora-btn-tonal' : 'trackora-btn-primary'
                      }`}
                    >
                      {isActive ? 'Current Plan' : `Select ${tier.name}`}
                    </button>
                  </div>
                );
              })}
            </div>
          </div>
        </div>

        {/* Footer */}
        <div className="p-4 trackora-modal-bar border-t pb-safe flex items-center justify-end shrink-0">
          <button
            type="button"
            onClick={onClose}
            className="min-h-[48px] px-6 rounded-full trackora-btn-surface text-xs font-semibold"
          >
            {t('close')}
          </button>
        </div>
      </div>
    </div>
  );
};
