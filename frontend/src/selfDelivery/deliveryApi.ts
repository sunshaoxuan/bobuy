import { authorizedFetch, refreshAuthSession, type TripView } from '../api';
import { currentOwner } from '../merchantOperation';

export type Address = {
  contactName: string; phone?: string; countryRegion: string; city: string;
  addressLine: string; postalCode?: string; areaCode?: string;
};
type Token = {
  tripId: number; profileId: string; allocationId: string;
  target: { orderId: number; lineId: number; orderRevision: number; revision: number };
  unit: { stockUnitId: string; revision: number }; reviewRevision: number;
};
export type Outcome = 'FAILED' | 'DELIVERED' | 'PICKUP';
export type Parcel = {
  attempt: number; outcome?: Outcome; failure?: string;
  portion: { token: Token; deliverable: boolean; state: string; grams?: number };
};
export type Stop = {
  profileId: string; orderId: number; address?: Address; missing: boolean; window?: string;
  supplementId?: string; remaining: number; payment: string; packages: Parcel[];
};
export type Route = { tripId: number; revision: number; remainingStops: number; stops: Stop[] };
export type EventRow = {
  operationId: string; actorId: number; profileId: string; tripId: number; orderId: number; allocationId: string;
  outcome: Outcome; occurredAt: string; address?: Address; reason?: string;
};
export type Command = {
  kind: 'addresses' | 'sort' | 'attempts'; id: string; body: object; orderId?: number;
};
export class Denied extends Error {}
export class Conflict extends Error {}
export class Unavailable extends Error {}
export class Unsaved extends Error {}
const base = '/api/merchant/delivery/';

export function client(owner: string, trip: number, lifetime: AbortSignal) {
  function verify() {
    if (lifetime.aborted || currentOwner() !== owner) throw new Denied();
  }

  async function request<T>(path: string, body?: object): Promise<T> {
    verify();
    const controller = new AbortController();
    const abort = () => controller.abort();
    lifetime.addEventListener('abort', abort);
    const timer = setTimeout(abort, 15000);
    try {
      const send = () => authorizedFetch(path, {
        cache: 'no-store', signal: controller.signal,
        ...(body ? { method: 'POST', body: JSON.stringify(body) } : {})
      }, { retryOnUnauthorized: false, withJsonContentType: !!body, includeCsrfToken: !!body });
      let response = await send();
      verify();
      if (response.status === 401) {
        const refreshed = await refreshAuthSession();
        verify();
        if (!refreshed) throw new Denied();
        // A write may have committed. The caller reconciles its operation ID.
        if (body || controller.signal.aborted) throw new Error();
        response = await send();
        verify();
      }
      if (response.status === 401 || response.status === 403) throw new Denied();
      if (response.status === 409) throw new Conflict();
      if (response.status === 404) throw new Unavailable();
      if (response.status === 400) throw new Unsaved();
      if (!response.ok) throw new Error();
      const result = await response.json();
      verify();
      if (result?.status !== 'success' || !result.data) throw new Error();
      return result.data;
    } finally {
      clearTimeout(timer);
      lifetime.removeEventListener('abort', abort);
    }
  }

  async function route() {
    const data = await request<Route>(base + 'trips/' + trip);
    const ids = new Set<string>();
    if (data.tripId !== trip || !Number.isSafeInteger(data.revision) || !Array.isArray(data.stops)
      || new Set(data.stops.map(s => s.orderId)).size !== data.stops.length) throw new Error();
    for (const s of data.stops) {
      if (!s.profileId || !Number.isSafeInteger(s.orderId) || !s.packages.length) throw new Error();
      for (const p of s.packages) {
        const t = p.portion.token;
        if (t.tripId !== trip || t.target.orderId !== s.orderId || t.profileId !== s.profileId ||
          !t.allocationId || ids.has(t.allocationId) || !Number.isSafeInteger(t.target.lineId) ||
          !Number.isSafeInteger(p.attempt)) throw new Error();
        ids.add(t.allocationId);
      }
    }
    return data;
  }

  async function load() {
    const data = await route();
    const view = await request<TripView>('/api/merchant/trips/' + trip + '/customers');
    if (view.trip.id !== trip || String(view.trip.agentId) !== owner) throw new Denied();
    const orders = new Map(view.entries.map(e => [e.order.id, e]));
    for (const stop of data.stops) {
      const entry = orders.get(stop.orderId);
      if (!entry || entry.profileId !== stop.profileId || entry.order.tripId !== trip ||
        stop.packages.some(p => p.portion.token.target.orderRevision !== entry.order.orderRevision)) throw new Error();
    }
    return { ...data, orders, readonly: view.trip.settlementFrozen ||
      !['PUBLISHED','IN_PROGRESS'].includes(view.trip.status) };
  }

  async function history(profile: string) {
    const rows = await request<EventRow[]>(base + 'profiles/' + encodeURIComponent(profile));
    if (!Array.isArray(rows) || rows.some(r => r.profileId !== profile)) throw new Denied();
    return rows;
  }

  async function submit(cmd: Command, lookup = false) {
    if (lookup && cmd.kind === 'addresses') {
      const data = await route();
      if (!data.stops.some(s => s.orderId === cmd.orderId && s.supplementId === cmd.id)) throw new Error();
      return;
    }
    const path = lookup ? 'results/' + cmd.id + (cmd.kind === 'sort' ? '?sort=true' : '') : cmd.kind + '/' + cmd.id;
    const result = await request<{ tripId: number; operationId: string }>(base + path, lookup ? undefined : cmd.body);
    if (result.tripId !== trip || result.operationId !== cmd.id) throw new Error();
  }
  return { load, history, submit };
}
export type Board = Awaited<ReturnType<ReturnType<typeof client>['load']>>;
