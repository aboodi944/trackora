import React from 'react';
import { Home, Laptop, ClipboardCheck, LayoutGrid } from 'lucide-react';
import { useLanguage } from '../i18n/LanguageContext';
import { triggerNativeHaptic } from '../utils/nativeAndroid';

export type TabType = 'home' | 'assets' | 'audits' | 'more';

interface NavProps {
  currentTab: TabType;
  onSelectTab: (tab: TabType) => void;
}

const getNavItems = (t: (key: string) => string): {
  id: TabType;
  label: string;
  Icon: React.ComponentType<{ size?: number; strokeWidth?: number; 'aria-hidden'?: boolean }>;
}[] => [
  { id: 'home', label: t('navHome'), Icon: Home },
  { id: 'assets', label: t('navAssets'), Icon: Laptop },
  { id: 'audits', label: t('navAudits'), Icon: ClipboardCheck },
  { id: 'more', label: t('navMore'), Icon: LayoutGrid },
];

export const BottomNav: React.FC<NavProps> = ({ currentTab, onSelectTab }) => {
  const { t, isRtl } = useLanguage();
  const items = getNavItems(t);

  const handleSelect = (tab: TabType) => {
    void triggerNativeHaptic('tap');
    onSelectTab(tab);
  };

  return (
    <nav
      className="trackora-nav"
      aria-label={t('primaryNavigation')}
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      {items.map(({ id, label, Icon }) => {
        const active = currentTab === id;
        return (
          <button
            key={id}
            type="button"
            className="trackora-nav-item"
            aria-current={active ? 'page' : undefined}
            aria-label={label}
            onClick={() => handleSelect(id)}
          >
            <span className="trackora-nav-icon">
              <Icon size={20} strokeWidth={active ? 2.4 : 1.9} aria-hidden={true} />
            </span>
            <span className="trackora-nav-label">{label}</span>
          </button>
        );
      })}
    </nav>
  );
};

export const SideNavRail: React.FC<NavProps> = ({ currentTab, onSelectTab }) => {
  const { t, isRtl } = useLanguage();
  const items = getNavItems(t);

  const handleSelect = (tab: TabType) => {
    void triggerNativeHaptic('tap');
    onSelectTab(tab);
  };

  return (
    <aside
      className="trackora-rail"
      aria-label={t('primaryNavigation')}
      dir={isRtl ? 'rtl' : 'ltr'}
    >
      {items.map(({ id, label, Icon }) => {
        const active = currentTab === id;
        return (
          <button
            key={id}
            type="button"
            className="trackora-rail-item"
            aria-current={active ? 'page' : undefined}
            aria-label={label}
            onClick={() => handleSelect(id)}
          >
            <Icon size={20} strokeWidth={active ? 2.4 : 1.9} aria-hidden={true} />
            <span className="text-xs lg:text-sm leading-tight truncate">{label}</span>
          </button>
        );
      })}
    </aside>
  );
};
