import { useLayoutEffect, useRef } from 'react';
import { Capacitor } from '@capacitor/core';
import { StatusBar, Style } from '@capacitor/status-bar';
import { SplashScreen } from '@capacitor/splash-screen';
import { App as CapApp } from '@capacitor/app';
import { Haptics, NotificationType, ImpactStyle } from '@capacitor/haptics';

export function isNativeAndroid(): boolean {
  try {
    return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
  } catch {
    return false;
  }
}

export function isStandaloneMobileApp(): boolean {
  if (typeof window === 'undefined') return false;
  try {
    if (Capacitor.isNativePlatform()) return true;
    return (
      window.matchMedia('(display-mode: standalone)').matches ||
      (window.navigator as unknown as { standalone?: boolean }).standalone === true
    );
  } catch {
    return false;
  }
}

export async function initNativeAndroidShell(): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;

  const appearance = window.matchMedia('(prefers-color-scheme: light)');
  const updateStatusBar = () => {
    const isLight = appearance.matches;
    void StatusBar.setStyle({ style: isLight ? Style.Light : Style.Dark }).catch(() => {});
    void StatusBar.setBackgroundColor({ color: isLight ? '#F8FAFD' : '#111318' }).catch(() => {});
  };
  appearance.addEventListener('change', updateStatusBar);
  updateStatusBar();

  try {
    await SplashScreen.hide();
  } catch {
    // Ignore splash screen errors
  }
}

export async function triggerNativeHaptic(type: 'success' | 'warning' | 'error' | 'tap'): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;
  try {
    if (type === 'tap') {
      await Haptics.impact({ style: ImpactStyle.Light });
    } else if (type === 'success') {
      await Haptics.notification({ type: NotificationType.Success });
    } else if (type === 'warning') {
      await Haptics.notification({ type: NotificationType.Warning });
    } else {
      await Haptics.notification({ type: NotificationType.Error });
    }
  } catch {
    // Ignore haptic failures
  }
}

// One Capacitor subscription for the lifetime of the shell. The highest visible
// layer wins, independent of React's effect mounting order or UI language.
const layers = new Map<symbol, {priority: number; close: () => void}>();
export function useBackLayer(active: boolean, priority: number, close: () => void) {
  const latest = useRef(close);
  useLayoutEffect(() => { latest.current = close; });
  useLayoutEffect(() => {
    if (!active) return;
    const key = Symbol();
    layers.set(key, { priority, close: () => latest.current() });
    return () => { layers.delete(key); };
  }, [active, priority]);
}

export function confirmDiscard(rtl: boolean) {
  return window.confirm(rtl ? 'تجاهل التغييرات غير المحفوظة؟' : 'Discard unsaved changes?');
}

export function registerAndroidBackHandler(): () => void {
  if (!isNativeAndroid()) return () => {};
  let removed = false;
  const subscription = CapApp.addListener('backButton', () => {
    if (removed) return;
    let top: {priority: number; close: () => void} | undefined;
    for (const layer of layers.values()) {
      if (!top || layer.priority >= top.priority) top = layer;
    }
    if (top) top.close();
    else void CapApp.minimizeApp().catch(() => CapApp.exitApp());
  });
  return () => {
    removed = true;
    void subscription.then(handle => handle.remove()).catch(() => {});
  };
}

export function registerAppResumeHandler(onResume: () => void): () => void {
  const handleVisibility = () => {
    if (typeof document !== 'undefined' && document.visibilityState === 'visible') {
      onResume();
    }
  };
  const handleOnline = () => {
    onResume();
  };

  if (typeof window !== 'undefined') {
    window.addEventListener('online', handleOnline);
  }
  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', handleVisibility);
  }

  let removed = false;
  const capPromise = Capacitor.isNativePlatform()
    ? CapApp.addListener('appStateChange', ({ isActive }) => {
        if (isActive) onResume();
      })
    : null;

  return () => {
    removed = true;
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', handleOnline);
    }
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', handleVisibility);
    }
    if (capPromise) {
      capPromise.then((handle) => {
        if (removed) handle.remove().catch(() => {});
      }).catch(() => {});
    }
  };
}
