import React, { useState, useEffect } from 'react';
import { Smartphone, Monitor, Wifi, BatteryCharging } from 'lucide-react';
import { useLanguage } from '../i18n/LanguageContext';
import { isStandaloneMobileApp } from '../utils/nativeAndroid';

interface AndroidFrameProps {
  children: React.ReactNode;
}

export const AndroidFrame: React.FC<AndroidFrameProps> = ({ children }) => {
  const { t } = useLanguage();
  const [isMobileMode, setIsMobileMode] = useState<boolean>(true);
  const [isNativeShell, setIsNativeShell] = useState<boolean>(() => isStandaloneMobileApp());
  const [currentTime, setCurrentTime] = useState<string>('09:41');

  useEffect(() => {
    setIsNativeShell(isStandaloneMobileApp());
    const updateTime = () => {
      const d = new Date();
      const hours = d.getHours().toString().padStart(2, '0');
      const minutes = d.getMinutes().toString().padStart(2, '0');
      setCurrentTime(`${hours}:${minutes}`);
    };
    updateTime();
    const interval = setInterval(updateTime, 30000);
    return () => clearInterval(interval);
  }, []);

  if (isNativeShell) {
    return (
      <div className="h-[100dvh] w-full bg-[var(--m3-surface)] text-[var(--m3-on-surface)] flex flex-col overflow-hidden font-sans pt-safe">
        {children}
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-[var(--m3-surface-dim)] text-[var(--m3-on-surface)] flex flex-col font-sans">
      {/* Compact Desktop Preview Switcher (Web Preview only) */}
      <div className="hidden md:flex bg-[var(--m3-surface-container-low)] border-b border-[var(--m3-outline-variant)] px-4 py-2 items-center justify-between gap-3 text-xs z-40">
        <div className="flex items-center gap-2">
          <span className="w-2.5 h-2.5 rounded-full bg-[#0B57D0]" aria-hidden="true" />
          <span className="font-semibold text-sm text-[var(--m3-on-surface)]">
            {t('appName')}
          </span>
        </div>

        <div className="flex items-center bg-[var(--m3-surface-container)] p-1 rounded-full border border-[var(--m3-outline-variant)]">
          <button
            type="button"
            onClick={() => setIsMobileMode(true)}
            className={`flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium transition-colors ${
              isMobileMode
                ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                : 'text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)]'
            }`}
          >
            <Smartphone className="w-3.5 h-3.5" aria-hidden="true" />
            <span>{t('androidView')}</span>
          </button>
          <button
            type="button"
            onClick={() => setIsMobileMode(false)}
            className={`flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium transition-colors ${
              !isMobileMode
                ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                : 'text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)]'
            }`}
          >
            <Monitor className="w-3.5 h-3.5" aria-hidden="true" />
            <span>{t('desktopConsole')}</span>
          </button>
        </div>
      </div>

      {/* Main Viewport */}
      <div className="flex-1 flex items-center justify-center md:p-6 overflow-hidden">
        {isMobileMode ? (
          <div className="w-full max-w-[412px] h-[100dvh] md:h-[852px] bg-[var(--m3-surface)] md:rounded-[40px] md:border-[8px] md:border-slate-800/80 md:shadow-2xl flex flex-col relative overflow-hidden">
            {/* Android Preview Status Bar */}
            <div className="hidden md:flex h-9 px-6 items-center justify-between text-xs font-medium text-[var(--m3-on-surface-variant)] select-none bg-[var(--m3-surface)] shrink-0">
              <span className="tabular-nums">{currentTime}</span>
              <div className="flex items-center gap-2">
                <Wifi className="w-3.5 h-3.5" aria-hidden="true" />
                <span className="tabular-nums text-[11px]">98%</span>
                <BatteryCharging className="w-4 h-4 text-[var(--m3-tone-success-text)]" aria-hidden="true" />
              </div>
            </div>

            <div className="flex-1 min-h-0 flex flex-col overflow-hidden relative bg-[var(--m3-surface)]">
              {children}
            </div>
          </div>
        ) : (
          <div className="w-full max-w-6xl h-[100dvh] md:h-[90vh] bg-[var(--m3-surface)] md:rounded-3xl md:border md:border-[var(--m3-outline-variant)] md:shadow-xl flex flex-col overflow-hidden">
            <div className="flex-1 min-h-0 flex flex-col overflow-hidden relative">
              {children}
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
