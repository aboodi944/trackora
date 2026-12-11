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
    filterByAuthorizedAccounts?: boolean;
  }): Promise<{
    idToken: string;
    email?: string;
    displayName?: string;
    photoUrl?: string;
  }>;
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

export async function signInWithGoogleSync(): Promise<{ user: User; accessToken: string | null }> {
  if (pendingSignInPromise) {
    return pendingSignInPromise;
  }

  pendingSignInPromise = (async () => {
    try {
      isSigningIn = true;
      if (isNativeAndroid()) {
        const serverClientId = (firebaseConfig.oAuthClientId || '').trim();
        if (!serverClientId || !serverClientId.endsWith('.apps.googleusercontent.com')) {
          throw new Error('Missing or invalid OAuth Web Client ID in Firebase configuration.');
        }
        const nativeResult = await NativeGoogleAuth.signIn({
          serverClientId,
          filterByAuthorizedAccounts: false,
        });
        if (!nativeResult?.idToken) {
          throw new Error('Google Credential Manager returned an empty ID token.');
        }
        const credential = GoogleAuthProvider.credential(nativeResult.idToken);
        const userCred = await signInWithCredential(auth, credential);
        return { user: userCred.user, accessToken: null };
      }

      const result = await signInWithPopup(auth, basicGoogleProvider);
      const credential = GoogleAuthProvider.credentialFromResult(result);
      if (credential?.accessToken) {
        cachedAccessToken = credential.accessToken;
      }
      return { user: result.user, accessToken: credential?.accessToken || null };
    } finally {
      isSigningIn = false;
      pendingSignInPromise = null;
    }
  })();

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
