import {getApp, getApps, initializeApp, type FirebaseOptions} from 'firebase/app';
import {
  browserPopupRedirectResolver, getAuth, GoogleAuthProvider, inMemoryPersistence, initializeAuth,
  linkWithCredential, OAuthProvider, reauthenticateWithCredential, signInWithPopup, signOut,
  type Auth, type AuthCredential, type User,
} from 'firebase/auth';

export type CustomerProvider = 'google.com' | 'apple.com';
export type CustomerFirebaseIntent = 'sign-in' | 'link';

function providerFor(providerId: CustomerProvider) {
  const provider = providerId === 'google.com' ? new GoogleAuthProvider() : new OAuthProvider('apple.com');
  if (provider instanceof OAuthProvider) provider.addScope('email');
  if (provider instanceof GoogleAuthProvider) provider.setCustomParameters({prompt: 'select_account'});
  return provider;
}

function errorCode(error: unknown) {
  return typeof error === 'object' && error !== null && 'code' in error ? String(error.code) : '';
}

function pendingCredential(providerId: CustomerProvider, error: unknown): AuthCredential | null {
  return providerId === 'google.com'
    ? GoogleAuthProvider.credentialFromError(error as never)
    : OAuthProvider.credentialFromError(error as never);
}

async function idToken(user: User, auth: Auth) {
  try {
    return await user.getIdToken();
  } finally {
    await signOut(auth);
  }
}

// Firebase "one account per email" rejects a second provider before /link. Attach the pending
// credential to the provider that already owns the email, then reauthenticate with it so the ID
// token's sign_in_provider is the provider Bobuy is binding. Linking alone keeps the previous one.
async function linkAcrossSameEmail(auth: Auth, target: CustomerProvider, error: unknown) {
  const pending = pendingCredential(target, error);
  if (!pending) throw error;
  const owner: CustomerProvider = target === 'google.com' ? 'apple.com' : 'google.com';
  const existing = await signInWithPopup(auth, providerFor(owner), browserPopupRedirectResolver);
  try {
    try {
      await linkWithCredential(existing.user, pending);
    } catch (linkError) {
      if (errorCode(linkError) !== 'auth/provider-already-linked') throw linkError;
    }
    const rebound = await reauthenticateWithCredential(existing.user, pending);
    return await rebound.user.getIdToken();
  } finally {
    await signOut(auth);
  }
}

export function prepareCustomerFirebase(options: FirebaseOptions) {
  const name = 'bobuy-customer-' + options.projectId;
  const existing = getApps().some(app => app.name === name);
  const app = existing ? getApp(name) : initializeApp(options, name);
  const auth: Auth = existing ? getAuth(app) : initializeAuth(app, {persistence: inMemoryPersistence});
  return async (providerId: CustomerProvider, intent: CustomerFirebaseIntent = 'sign-in') => {
    try {
      const result = await signInWithPopup(auth, providerFor(providerId), browserPopupRedirectResolver);
      return await idToken(result.user, auth);
    } catch (error) {
      if (intent === 'link' && errorCode(error) === 'auth/account-exists-with-different-credential') {
        return linkAcrossSameEmail(auth, providerId, error);
      }
      throw error;
    }
  };
}
