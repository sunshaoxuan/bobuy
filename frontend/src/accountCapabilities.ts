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
let inflightForces = false;
let published: AccountCapabilityState = {status: 'loading'};
let revision = 0;
let refreshTimer: ReturnType<typeof setTimeout> | undefined;
const listeners = new Set<(state: AccountCapabilityState) => void>();

function publish(state: AccountCapabilityState) {
  revision += 1;
  published = state;
  for (const listener of listeners) listener(state);
}

function clearRefreshTimer() {
  if (!refreshTimer) return;
  clearTimeout(refreshTimer);
  refreshTimer = undefined;
}

function scheduleRefresh() {
  clearRefreshTimer();
  if ((injected && injected.status !== 'loading') || listeners.size === 0) return;
  const remaining = cache ? Math.max(0, TTL_MS - (Date.now() - cache.at)) : TTL_MS;
  refreshTimer = setTimeout(() => { void revalidate(); }, remaining);
}

async function revalidate() {
  const next = await loadAccountCapabilities(true);
  publish(next);
  scheduleRefresh();
}

export function injectAccountCapabilitiesForTests(state?: AccountCapabilityState) {
  injected = state;
  cache = undefined;
  inflight = undefined;
  inflightForces = false;
  clearRefreshTimer();
  if (state && state.status !== 'loading') publish(state);
}

export function resetAccountCapabilitiesForTests() {
  injected = undefined;
  cache = undefined;
  inflight = undefined;
  inflightForces = false;
  published = {status: 'loading'};
  revision = 0;
  clearRefreshTimer();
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
  if (inflight && (inflightForces || !force)) return inflight;
  const request = (async () => {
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
    }
  })();
  inflight = request;
  inflightForces = force;
  try {
    return await request;
  } finally {
    if (inflight === request) {
      inflight = undefined;
      inflightForces = false;
    }
  }
}

export function useAccountCapabilities() {
  const [state, setState] = useState<AccountCapabilityState>(() => (
    injected && injected.status !== 'loading' ? injected : published
  ));
  useEffect(() => {
    if (injected && injected.status !== 'loading') {
      setState(injected);
      return undefined;
    }
    listeners.add(setState);
    if (published.status === 'loading' && listeners.size === 1) {
      void loadAccountCapabilities(false).then(next => {
        publish(next);
        scheduleRefresh();
      });
    } else {
      setState(published);
      if (!refreshTimer) scheduleRefresh();
    }
    return () => {
      listeners.delete(setState);
      if (listeners.size === 0) clearRefreshTimer();
    };
  }, []);
  useEffect(() => {
    if (!import.meta.env.DEV) return undefined;
    const apply = () => { if (injected && injected.status !== 'loading') setState(injected); };
    window.addEventListener('bobuy-account-capabilities', apply);
    return () => window.removeEventListener('bobuy-account-capabilities', apply);
  }, []);
  return {
    ...state,
    revision,
    retry() {
      if (injected && injected.status !== 'loading') return;
      cache = undefined;
      void revalidate();
    },
  };
}

if (import.meta.env.DEV) {
  window.__bobuyInjectAccountCapabilities = (state: AccountCapabilityState) => {
    injectAccountCapabilitiesForTests(state);
    window.dispatchEvent(new Event('bobuy-account-capabilities'));
  };
}

declare global {
  interface Window {
    __bobuyInjectAccountCapabilities?: (state: AccountCapabilityState) => void;
  }
}
