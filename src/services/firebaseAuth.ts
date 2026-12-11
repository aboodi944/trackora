import { initializeApp, getApps, getApp } from 'firebase/app';
import {
  getAuth,
  signInWithPopup,
  signInWithCredential,
  GoogleAuthProvider,
  onAuthStateChanged,
  User,
  signOut,
} from 'firebase/auth';
import { getFirestore, doc, getDocFromServer } from 'firebase/firestore';
import { registerPlugin } from '@capacitor/core';
import firebaseConfig from '../../firebase-applet-config.json';
import { isNativeAndroid } from '../utils/nativeAndroid';

// Reuse existing Firebase app instance if already initialized
const app = getApps().length > 0 ? getApp() : initializeApp(firebaseConfig);
export const auth = getAuth(app);
export const db = getFirestore(app, firebaseConfig.firestoreDatabaseId);

interface NativeGoogleAuthPlugin {
  signIn(options: {
    serverClientId: string;
  }): Promise<{
    idToken: string;
    email?: string;
    displayName?: string;
    photoUrl?: string;
  }>;
  cancelSignIn(): Promise<{ canceled: boolean }>;
  signOut(): Promise<{ cleared: boolean }>;
}

const NativeGoogleAuth = registerPlugin<NativeGoogleAuthPlugin>('GoogleAuth');

const driveProvider = new GoogleAuthProvider();
const DRIVE_SCOPES = [
  'https://www.googleapis.com/auth/drive.file',
  'https://www.googleapis.com/auth/drive.appdata',
  'https://www.googleapis.com/auth/drive.metadata.readonly',
  'https://www.googleapis.com/auth/drive',
];
DRIVE_SCOPES.forEach((scope) => driveProvider.addScope(scope));

const basicGoogleProvider = new GoogleAuthProvider();
basicGoogleProvider.addScope('email');
basicGoogleProvider.addScope('profile');
basicGoogleProvider.setCustomParameters({ prompt: 'select_account' });

// In-memory token caching per Google Workspace integration security policy
let cachedAccessToken: string | null = null;
let isSigningIn = false;
let pendingSignInPromise: Promise<{ user: User; accessToken: string | null }> | null = null;

export interface FormattedAuthError {
  message: string;
  code: string;
  isCanceled: boolean;
}

export function normalizeAuthError(err: unknown): FormattedAuthError {
  const errObj = (err && typeof err === 'object' ? err : {}) as { code?: string; message?: string };
  const code = typeof errObj.code === 'string' ? errObj.code : '';
  const rawMsg = err instanceof Error ? err.message : typeof errObj.message === 'string' ? errObj.message : String(err || '');
  const lower = rawMsg.toLowerCase();

  if (
    code === 'CANCELED' ||
    code === 'auth/popup-closed-by-user' ||
    code === 'auth/cancelled-popup-request' ||
    lower.includes('canceled') ||
    lower.includes('cancelled')
  ) {
    return {
      code: code || 'CANCELED',
      message: 'Google sign-in was canceled. Tap Sign in to choose an account.',
      isCanceled: true,
    };
  }

  if (code === 'auth/network-request-failed' || lower.includes('network')) {
    return {
      code: code || 'NETWORK_ERROR',
      message: 'Network unavailable during Google sign-in. Check your connection and retry.',
      isCanceled: false,
    };
  }

  if (code === 'auth/popup-blocked') {
    return {
      code,
      message: 'Sign-in window was blocked. Allow popups or tap Retry.',
      isCanceled: false,
    };
  }

  return {
    code: code || 'AUTH_ERROR',
    message: rawMsg.trim() || 'Google Sign-In failed. Please try again.',
    isCanceled: false,
  };
}

export async function testFirestoreConnection(): Promise<boolean> {
  try {
    await getDocFromServer(doc(db, 'test', 'connection'));
    return true;
  } catch (error) {
    if (error instanceof Error && error.message.includes('the client is offline')) {
      console.error('Please check your Firebase configuration.');
      return false;
    }
    return true;
  }
}

void testFirestoreConnection();

export function subscribeAuthState(callback: (user: User | null) => void): () => void {
  return onAuthStateChanged(auth, callback);
}

export async function cancelGoogleSignIn(): Promise<void> {
  pendingSignInPromise = null;
  isSigningIn = false;
  if (isNativeAndroid()) {
    try {
      await NativeGoogleAuth.cancelSignIn();
    } catch {
      // Ignore native cancel errors
    }
  }
}

export function signInWithGoogleSync(): Promise<{ user: User; accessToken: string | null }> {
  if (pendingSignInPromise) {
    return pendingSignInPromise;
  }

  if (isNativeAndroid()) {
    const serverClientId = (firebaseConfig.oAuthClientId || '').trim();
    if (!serverClientId || !serverClientId.endsWith('.apps.googleusercontent.com')) {
      return Promise.reject(
        new Error('Missing or invalid OAuth Web Client ID in Firebase configuration.')
      );
    }

    pendingSignInPromise = (async () => {
      try {
        isSigningIn = true;
        const nativeResult = await NativeGoogleAuth.signIn({
          serverClientId,
        });
        if (!nativeResult?.idToken) {
          throw new Error('Google Credential Manager returned an empty ID token.');
        }
        const credential = GoogleAuthProvider.credential(nativeResult.idToken);
        const userCred = await signInWithCredential(auth, credential);
        return { user: userCred.user, accessToken: null };
      } finally {
        isSigningIn = false;
        pendingSignInPromise = null;
      }
    })();

    return pendingSignInPromise;
  }

  // Keep web signInWithPopup strictly synchronous inside the user click gesture
  isSigningIn = true;
  const popupPromise = signInWithPopup(auth, basicGoogleProvider);
  pendingSignInPromise = popupPromise
    .then((result) => {
      const credential = GoogleAuthProvider.credentialFromResult(result);
      if (credential?.accessToken) {
        cachedAccessToken = credential.accessToken;
      }
      return { user: result.user, accessToken: credential?.accessToken || null };
    })
    .finally(() => {
      isSigningIn = false;
      pendingSignInPromise = null;
    });

  return pendingSignInPromise;
}

export const initAuth = (
  onAuthSuccess?: (user: User, token: string) => void,
  onAuthFailure?: () => void
) => {
  return onAuthStateChanged(auth, async (user: User | null) => {
    if (user) {
      if (cachedAccessToken) {
        if (onAuthSuccess) onAuthSuccess(user, cachedAccessToken);
      } else if (!isSigningIn) {
        cachedAccessToken = null;
        if (onAuthFailure) onAuthFailure();
      }
    } else {
      cachedAccessToken = null;
      if (onAuthFailure) onAuthFailure();
    }
  });
};

export const googleSignIn = async (): Promise<{ user: User; accessToken: string } | null> => {
  try {
    isSigningIn = true;
    const result = await signInWithPopup(auth, driveProvider);
    const credential = GoogleAuthProvider.credentialFromResult(result);
    if (!credential?.accessToken) {
      throw new Error('Failed to obtain Google Workspace access token from Firebase credential');
    }

    cachedAccessToken = credential.accessToken;
    return { user: result.user, accessToken: cachedAccessToken };
  } catch (error: unknown) {
    console.error('Google Sign-in error:', error);
    throw error;
  } finally {
    isSigningIn = false;
  }
};

export const getAccessToken = async (): Promise<string | null> => {
  return cachedAccessToken;
};

export const logoutGoogle = async () => {
  cachedAccessToken = null;
  if (isNativeAndroid()) {
    try {
      await NativeGoogleAuth.signOut();
    } catch {
      // Ignore Credential Manager clear errors on sign-out
    }
  }
  await signOut(auth);
};
