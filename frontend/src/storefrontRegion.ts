export type DeviceRegion = {areaCode: string; observedAt: string};
const maxAge = 10 * 60 * 1000;
const listeners = new Set<() => void>();
let context: DeviceRegion | null = null;
let revision = 0;
let expiry: ReturnType<typeof setTimeout> | undefined;

function valid(value: DeviceRegion | null): value is DeviceRegion {
    if (!value || !/^[A-Z]{2}(?:-[0-9]{2}|-[0-9]{5})?$/.test(value.areaCode)) return false;
    const age = Date.now() - Date.parse(value.observedAt);
    return age >= -30_000 && age < maxAge;
}

export function setDeviceRegion(value: DeviceRegion | null) {
    clearTimeout(expiry);
    const next = valid(value) ? value : null;
    const changed = next?.areaCode !== context?.areaCode || next === null && context !== null;
    context = next;
    if (next) expiry = setTimeout(() => setDeviceRegion(null), maxAge - (Date.now() - Date.parse(next.observedAt)));
    if (changed) {
        revision++;
        listeners.forEach(listener => listener());
    }
}

export function subscribeDeviceRegion(listener: () => void) {
    listeners.add(listener);
    return () => { listeners.delete(listener); };
}

export function deviceRegionRevision() { return revision; }

export function applyRegionHeaders(url: string, headers: Headers) {
    const path = url.split('?', 1)[0];
    const scoped = path === '/api/cart' || path === '/api/checkout'
        || ['/api/cart/', '/api/storefront/', '/api/product-reviews/', '/api/customer/orders/']
            .some(prefix => path.startsWith(prefix));
    if (scoped && valid(context)) {
        headers.set('X-Bobuy-Region', context.areaCode);
        headers.set('X-Bobuy-Region-Observed-At', context.observedAt);
    }
    return headers;
}

// WKWebView calls this on its first-party document. No persistence or coordinate fields.
declare global {
    interface Window { bobuySetDeviceRegion?: typeof setDeviceRegion }
}
if (typeof window !== 'undefined') window.bobuySetDeviceRegion = setDeviceRegion;
