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
    void StatusBar.setBackgroundColor({ color: isLight ? '#FFFFFF' : '#131720' }).catch(() => {});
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

export function registerAndroidBackHandler(onBack: () => boolean): () => void {
  if (!Capacitor.isNativePlatform()) {
    return () => {};
  }

  let removed = false;
  const listenerPromise = CapApp.addListener('backButton', ({ canGoBack }) => {
    const handled = onBack();
    if (!handled) {
      if (canGoBack) {
        window.history.back();
      } else {
        CapApp.exitApp();
      }
    }
  });

  return () => {
    if (removed) return;
    removed = true;
    listenerPromise.then((handle) => handle.remove()).catch(() => {});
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
