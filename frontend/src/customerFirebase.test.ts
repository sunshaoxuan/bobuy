import {prepareCustomerFirebase} from './customerFirebase';

const mocks = vi.hoisted(() => ({
  signInWithPopup: vi.fn(),
  signOut: vi.fn(),
  linkWithCredential: vi.fn(),
  reauthenticateWithCredential: vi.fn(),
  initializeApp: vi.fn(() => ({name: 'app'})),
  getApps: vi.fn(() => []),
  getApp: vi.fn(),
  initializeAuth: vi.fn(() => ({name: 'auth'})),
  getAuth: vi.fn(),
  googleCredentialFromError: vi.fn(),
  appleCredentialFromError: vi.fn(),
}));

vi.mock('firebase/app', () => ({
  initializeApp: mocks.initializeApp,
  getApps: mocks.getApps,
  getApp: mocks.getApp,
}));

vi.mock('firebase/auth', () => {
  class GoogleAuthProvider {
    static credentialFromError = mocks.googleCredentialFromError;
    setCustomParameters() {}
  }
  class OAuthProvider {
    readonly providerId: string;
    constructor(providerId: string) { this.providerId = providerId; }
    static credentialFromError = mocks.appleCredentialFromError;
    addScope() {}
  }
  return {
    GoogleAuthProvider,
    OAuthProvider,
    browserPopupRedirectResolver: {},
    getAuth: mocks.getAuth,
    initializeAuth: mocks.initializeAuth,
    inMemoryPersistence: {},
    signInWithPopup: mocks.signInWithPopup,
    signOut: mocks.signOut,
    linkWithCredential: mocks.linkWithCredential,
    reauthenticateWithCredential: mocks.reauthenticateWithCredential,
  };
});

const options = {apiKey: 'synthetic', authDomain: 'firebase.example.test', projectId: 'fixture', appId: 'synthetic'};
const collision = Object.assign(new Error('same email'), {code: 'auth/account-exists-with-different-credential'});

beforeEach(() => {
  vi.clearAllMocks();
  mocks.getApps.mockReturnValue([]);
  mocks.signOut.mockResolvedValue(undefined);
});

it('returns the popup ID token and signs out without linking on a normal sign-in', async () => {
  const user = {getIdToken: vi.fn().mockResolvedValue('google-token')};
  mocks.signInWithPopup.mockResolvedValue({user});
  const getToken = prepareCustomerFirebase(options);
  await expect(getToken('google.com')).resolves.toBe('google-token');
  expect(mocks.linkWithCredential).not.toHaveBeenCalled();
  expect(mocks.signOut).toHaveBeenCalledOnce();
});

it('does not link providers when a sign-in collides on the same email', async () => {
  mocks.signInWithPopup.mockRejectedValue(collision);
  const getToken = prepareCustomerFirebase(options);
  await expect(getToken('apple.com', 'sign-in')).rejects.toBe(collision);
  expect(mocks.linkWithCredential).not.toHaveBeenCalled();
  expect(mocks.signInWithPopup).toHaveBeenCalledOnce();
});

it('links the pending provider onto the existing Firebase account and returns that provider token', async () => {
  const pending = {providerId: 'apple.com', signInMethod: 'apple.com'};
  const owner = {getIdToken: vi.fn()};
  const rebound = {getIdToken: vi.fn().mockResolvedValue('apple-token')};
  mocks.signInWithPopup.mockRejectedValueOnce(collision).mockResolvedValueOnce({user: owner});
  mocks.appleCredentialFromError.mockReturnValue(pending);
  mocks.linkWithCredential.mockResolvedValue({});
  mocks.reauthenticateWithCredential.mockResolvedValue({user: rebound});
  const getToken = prepareCustomerFirebase(options);

  await expect(getToken('apple.com', 'link')).resolves.toBe('apple-token');

  expect(mocks.signInWithPopup).toHaveBeenCalledTimes(2);
  expect(mocks.signInWithPopup.mock.calls[1][1].constructor.name).toBe('GoogleAuthProvider');
  expect(mocks.linkWithCredential).toHaveBeenCalledWith(owner, pending);
  expect(mocks.reauthenticateWithCredential).toHaveBeenCalledWith(owner, pending);
  expect(owner.getIdToken).not.toHaveBeenCalled();
  expect(mocks.signOut).toHaveBeenCalledOnce();
});

it('reauthenticates when the pending provider is already linked to that Firebase user', async () => {
  const pending = {providerId: 'google.com'};
  const owner = {getIdToken: vi.fn()};
  const rebound = {getIdToken: vi.fn().mockResolvedValue('google-token')};
  mocks.signInWithPopup.mockRejectedValueOnce(collision).mockResolvedValueOnce({user: owner});
  mocks.googleCredentialFromError.mockReturnValue(pending);
  mocks.linkWithCredential.mockRejectedValue(Object.assign(new Error('already'), {code: 'auth/provider-already-linked'}));
  mocks.reauthenticateWithCredential.mockResolvedValue({user: rebound});
  const getToken = prepareCustomerFirebase(options);

  await expect(getToken('google.com', 'link')).resolves.toBe('google-token');
  expect(mocks.signInWithPopup.mock.calls[1][1].constructor.name).toBe('OAuthProvider');
  expect(mocks.reauthenticateWithCredential).toHaveBeenCalledWith(owner, pending);
  expect(mocks.signOut).toHaveBeenCalledOnce();
});

it('signs out and stops when the pending credential belongs to a different Firebase user', async () => {
  const pending = {providerId: 'apple.com'};
  const used = Object.assign(new Error('used'), {code: 'auth/credential-already-in-use'});
  mocks.signInWithPopup.mockRejectedValueOnce(collision).mockResolvedValueOnce({user: {}});
  mocks.appleCredentialFromError.mockReturnValue(pending);
  mocks.linkWithCredential.mockRejectedValue(used);
  const getToken = prepareCustomerFirebase(options);

  await expect(getToken('apple.com', 'link')).rejects.toBe(used);
  expect(mocks.reauthenticateWithCredential).not.toHaveBeenCalled();
  expect(mocks.signOut).toHaveBeenCalledOnce();
});
