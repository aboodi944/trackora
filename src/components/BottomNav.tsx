import { LayoutDashboard, Laptop, ScanBarcode, ClipboardCheck, KeyRound, Sparkles } from 'lucide-react';
import { useLanguage } from '../i18n/LanguageContext';

export type TabType = 'dashboard' | 'assets' | 'audit' | 'licenses' | 'pricing';

interface BottomNavProps {
  currentTab: TabType;
  onSelectTab: (tab: TabType) => void;
  onOpenScanner: () => void;
}

const items = [
  { id: 'dashboard', label: 'tabOverview', Icon: LayoutDashboard },
  { id: 'assets', label: 'tabHardware', Icon: Laptop },
  { id: 'scan', label: 'scanBarcode', Icon: ScanBarcode },
  { id: 'audit', label: 'tabAudit', Icon: ClipboardCheck },
  { id: 'licenses', label: 'tabLicenses', Icon: KeyRound },
  { id: 'pricing', label: 'tabPlans', Icon: Sparkles },
] as const;

export function BottomNav({ currentTab, onSelectTab, onOpenScanner }: BottomNavProps) {
  const { t } = useLanguage();

  return (
    <nav className="trackora-nav" aria-label="Trackora">
      {items.map(({ id, label, Icon }) => (
        <button
          type="button"
          key={id}
          className="trackora-nav-item"
          aria-label={t(label)}
          aria-current={currentTab === id ? 'page' : undefined}
          onClick={id === 'scan' ? onOpenScanner : () => onSelectTab(id)}
        >
          <span className="trackora-nav-icon"><Icon size={20} aria-hidden="true" /></span>
          <span className="trackora-nav-label">{t(label)}</span>
        </button>
      ))}
    </nav>
  );
}
