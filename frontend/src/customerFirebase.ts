import {getApp, getApps, initializeApp, type FirebaseOptions} from 'firebase/app';
import {
  browserPopupRedirectResolver, getAuth, GoogleAuthProvider, inMemoryPersistence, initializeAuth, OAuthProvider,
  signInWithPopup, signOut, type Auth,
} from 'firebase/auth';

export type CustomerProvider = 'google.com' | 'apple.com';

export function prepareCustomerFirebase(options: FirebaseOptions) {
  const name = 'bobuy-customer-' + options.projectId;
  const existing = getApps().some(app => app.name === name);
  const app = existing ? getApp(name) : initializeApp(options, name);
  const auth: Auth = existing ? getAuth(app) : initializeAuth(app, {persistence: inMemoryPersistence});
  return async (providerId: CustomerProvider) => {
    const provider = providerId === 'google.com' ? new GoogleAuthProvider() : new OAuthProvider('apple.com');
    if (provider instanceof OAuthProvider) provider.addScope('email');
    if (provider instanceof GoogleAuthProvider) provider.setCustomParameters({prompt: 'select_account'});
    const result = await signInWithPopup(auth, provider, browserPopupRedirectResolver);
    try {
      return await result.user.getIdToken();
    } finally {
      await signOut(auth);
    }
  };
}
