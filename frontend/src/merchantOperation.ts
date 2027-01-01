import {getStoredUser, getTestInjectedRole, getTestInjectedUser} from './authStorage';
import {getStoredLocale, translate} from './i18n';

export type OperationState = 'unsaved' | 'saving' | 'saved' | 'pending' | 'forbidden' | 'conflict';
export type OperationNotice = {state: OperationState; time: number; owner: string};
export const operationEvent = 'merchant-operation';
export const maintenanceEvent = 'merchant-maintenance';

export function currentOwner() {
    const user = getStoredUser();
    // The AGENT id is both merchant and operator under the current server contract.
    if (user?.roles.includes('AGENT')) return String(user.id);
    return getTestInjectedRole() === 'AGENT' ? getTestInjectedUser() : null;
}

export function announce(state: OperationState, owner: string) {
    window.dispatchEvent(new CustomEvent<OperationNotice>(operationEvent, {
        detail: {state, owner, time: Date.now()}
    }));
}

type Transport = {
    request: (path: string, init: RequestInit) => Promise<Response>;
    refresh: () => Promise<unknown>;
};

class Rejected extends Error {
    constructor(readonly state: OperationState) {
        super(translate(getStoredLocale(), 'operation.' + state));
    }
}

// Retain only unresolved identifiers while the editor is open, never customer input.
const unresolved = new Map<string, string>();

export async function saveOperation<T>(
    operationId: string, type: string, path: string, input: object,
    transport: Transport, matches: (result: T) => boolean
): Promise<T> {
    const owner = currentOwner();
    const key = type + '/' + operationId;
    if (!owner || (unresolved.has(key) && unresolved.get(key) !== owner)) throw new Rejected('forbidden');
    unresolved.set(key, owner);
    let refreshed = false;
    const body = JSON.stringify(input);
    const verify = () => {
        if (currentOwner() !== owner) throw new Rejected('forbidden');
    };
    async function request(lookup: boolean): Promise<T> {
        verify();
        const controller = new AbortController();
        const timer = window.setTimeout(() => controller.abort(), 12000);
        try {
            const url = lookup ? '/api/merchant/operations/' + type + '/' + encodeURIComponent(operationId) : path;
            const response = await transport.request(url, {
                signal: controller.signal, cache: 'no-store',
                ...(lookup ? {} : {method: 'POST', body, headers: {'X-Operation-Id': operationId}})
            });
            verify();
            if (response.status === 403) throw new Rejected('forbidden');
            if (response.status === 409) throw new Rejected('conflict');
            if (response.status === 401) {
                if (refreshed) throw new Rejected('pending');
                refreshed = true;
                await transport.refresh();
                verify();
                if (lookup) return request(true);
                throw new Error();
            }
            if (!response.ok) {
                if (!lookup && response.status < 500 && response.status !== 408) throw new Rejected('unsaved');
                throw new Error();
            }
            const payload = await response.json();
            verify();
            if (payload?.status !== 'success' || !payload.data || !matches(payload.data)) throw new Error();
            return payload.data;
        } finally {
            window.clearTimeout(timer);
        }
    }

    try {
        if (navigator.onLine === false) throw new Rejected('unsaved');
        announce('saving', owner);
        let result: T;
        try {
            result = await request(false);
        } catch (error) {
            if (error instanceof Rejected) throw error;
            // Never replay a write automatically, even when the receipt is not visible yet.
            announce('pending', owner);
            result = await request(true);
        }
        verify();
        unresolved.delete(key);
        announce('saved', owner);
        return result;
    } catch (error) {
        const rejection = error instanceof Rejected ? error : new Rejected('pending');
        announce(rejection.state, owner);
        throw rejection;
    }
}
