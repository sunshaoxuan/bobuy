import {useEffect, useState} from 'react';

export type AccountCapabilities = {
  registrationOpen: boolean;
  passwordResetAvailable: boolean;
  emailVerificationRequired: boolean;
};

export type AccountCapabilityState =
  | {status: 'loading'}
  | {status: 'ready'; capabilities: AccountCapabilities}
  | {status: 'unavailable'};

const TTL_MS = 15_000;

let injected: AccountCapabilityState | undefined;
let cache: {at: number; state: Extract<AccountCapabilityState, {status: 'ready'}>} | undefined;
let inflight: Promise<Exclude<AccountCapabilityState, {status: 'loading'}>> | undefined;

export function injectAccountCapabilitiesForTests(state?: AccountCapabilityState) {
  injected = state;
  cache = undefined;
  inflight = undefined;
}

export function resetAccountCapabilitiesForTests() {
  injectAccountCapabilitiesForTests(undefined);
}

export function parseAccountCapabilities(payload: unknown): AccountCapabilities {
  const record = payload && typeof payload === 'object' ? payload as Record<string, unknown> : {};
  const data = record.data && typeof record.data === 'object' ? record.data as Record<string, unknown> : record;
  return {
    registrationOpen: data.registrationOpen === true,
    passwordResetAvailable: data.passwordResetAvailable === true,
    emailVerificationRequired: data.emailVerificationRequired === true,
  };
}

export async function loadAccountCapabilities(force = false): Promise<Exclude<AccountCapabilityState, {status: 'loading'}>> {
  if (injected && injected.status !== 'loading') return injected;
  if (!force && cache && Date.now() - cache.at < TTL_MS) return cache.state;
  if (!force && inflight) return inflight;
  inflight = (async () => {
    try {
      const response = await fetch('/api/auth/capabilities', {
        credentials: 'same-origin',
        headers: {Accept: 'application/json'},
      });
      if (!response.ok) return {status: 'unavailable' as const};
      const state = {status: 'ready' as const, capabilities: parseAccountCapabilities(await response.json())};
      cache = {at: Date.now(), state};
      return state;
    } catch {
      return {status: 'unavailable' as const};
    } finally {
      inflight = undefined;
    }
  })();
  return inflight;
}

export function useAccountCapabilities() {
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<AccountCapabilityState>(() => injected ?? {status: 'loading'});
  useEffect(() => {
    if (injected && injected.status !== 'loading') {
      setState(injected);
      return;
    }
    let live = true;
    loadAccountCapabilities(attempt > 0).then(next => { if (live) setState(next); });
    return () => { live = false; };
  }, [attempt]);
  useEffect(() => {
    if (!import.meta.env.DEV) return undefined;
    const apply = () => { if (injected && injected.status !== 'loading') setState(injected); };
    window.addEventListener('bobuy-account-capabilities', apply);
    return () => window.removeEventListener('bobuy-account-capabilities', apply);
  }, []);
  return {
    ...state,
    retry() {
      if (injected && injected.status !== 'loading') return;
      cache = undefined;
      setAttempt(value => value + 1);
    },
  };
}

if (import.meta.env.DEV) {
  window.__bobuyInjectAccountCapabilities = (state: AccountCapabilityState) => {
    injected = state;
    cache = undefined;
    window.dispatchEvent(new Event('bobuy-account-capabilities'));
  };
}

declare global {
  interface Window {
    __bobuyInjectAccountCapabilities?: (state: AccountCapabilityState) => void;
  }
}
