import {afterEach, expect, it, vi} from 'vitest';
import {applyRegionHeaders,deviceRegionRevision,setDeviceRegion,subscribeDeviceRegion} from './storefrontRegion';

afterEach(() => { setDeviceRegion(null); vi.useRealTimers(); });

it('changes the browse cache scope and request header when the device area changes', () => {
    const report = vi.fn();
    const unsubscribe = subscribeDeviceRegion(report);
    const before = deviceRegionRevision();
    const observedAt = new Date().toISOString();
    setDeviceRegion({areaCode:'JP-13101',observedAt});
    const request = '/api/storefront/product-browse/synthetic-costco';
    expect(applyRegionHeaders(request,new Headers()).get('X-Bobuy-Region')).toBe('JP-13101');
    expect(applyRegionHeaders('/api/product-reviews/synthetic-costco/mine',new Headers()).get('X-Bobuy-Region')).toBe('JP-13101');
    setDeviceRegion({areaCode:'TW',observedAt});
    expect(applyRegionHeaders(request,new Headers()).get('X-Bobuy-Region')).toBe('TW');
    expect(applyRegionHeaders('https://example.test/api/storefront/products',new Headers()).has('X-Bobuy-Region')).toBe(false);
    expect(deviceRegionRevision()).toBe(before+2);
    expect(report).toHaveBeenCalledTimes(2);
    unsubscribe();
});

it('clears expired and denied location and refreshes the visible storefront', () => {
    vi.useFakeTimers();
    const before = deviceRegionRevision();
    setDeviceRegion({areaCode:'JP',observedAt:new Date().toISOString()});
    vi.advanceTimersByTime(600_000);
    expect(applyRegionHeaders('/api/checkout',new Headers()).has('X-Bobuy-Region')).toBe(false);
    expect(deviceRegionRevision()).toBe(before+2);
    setDeviceRegion({areaCode:'JP',observedAt:new Date().toISOString()});
    setDeviceRegion(null);
    expect(applyRegionHeaders('/api/storefront/products',new Headers()).has('X-Bobuy-Region')).toBe(false);
});
