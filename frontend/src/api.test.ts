import { translate } from './i18n';
import { api } from './api';
import { message } from 'antd';
import { act } from '@testing-library/react';
import { clearAuthSession, getStoredAccessToken, storeAuthSession } from './authStorage';

afterEach(async () => {
  await act(async () => {
    message.destroy();
  });
});

describe('api authentication headers and refresh recovery', () => {
  beforeEach(() => {
    localStorage.clear();
    document.cookie = 'bobbuy_csrf_token=csrf-123; path=/';
    vi.restoreAllMocks();
    clearAuthSession();
    document.cookie = 'bobbuy_csrf_token=csrf-123; path=/';
  });

  it('adds Bearer token when an authenticated session exists', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      statusText: 'OK',
      json: async () => ({ data: [] })
    });
    vi.stubGlobal('fetch', fetchMock);
    storeAuthSession({
      accessToken: 'token-123',
      refreshToken: 'refresh-123',
      accessTokenExpiresAt: '2026-05-01T00:00:00Z',
      refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
      user: {
        id: 1000,
        username: 'agent',
        name: 'Aiko Tan',
        roles: ['AGENT']
      }
    });

    await api.trips();

    const headers = fetchMock.mock.calls[0][1]?.headers as Headers;
    expect(headers.get('Authorization')).toBe('Bearer token-123');
    expect(headers.get('X-BOBBUY-ROLE')).toBeNull();
  });

  it('refreshes once on 401 and retries the original request', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: false,
        status: 401,
        statusText: 'Unauthorized',
        json: async () => ({ message: 'expired' })
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        statusText: 'OK',
        json: async () => ({
          status: 'success',
          data: {
            accessToken: 'token-456',
            accessTokenExpiresAt: '2026-05-01T00:00:00Z',
            refreshToken: 'refresh-456',
            refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
            user: {
              id: 1000,
              username: 'agent',
              name: 'Aiko Tan',
              roles: ['AGENT']
            }
          }
        })
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        statusText: 'OK',
        json: async () => ({ data: [] })
      });
    vi.stubGlobal('fetch', fetchMock);
    storeAuthSession({
      accessToken: 'token-123',
      refreshToken: 'refresh-123',
      accessTokenExpiresAt: '2026-04-30T00:00:00Z',
      refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
      user: {
        id: 1000,
        username: 'agent',
        name: 'Aiko Tan',
        roles: ['AGENT']
      }
    });

    await api.trips();

    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(fetchMock.mock.calls[1][0]).toBe('/api/auth/refresh');
    expect(fetchMock.mock.calls[2][0]).toBe('/api/trips');
    expect(fetchMock.mock.calls[1][1]).toMatchObject({
      method: 'POST',
      credentials: 'same-origin'
    });
    const refreshHeaders = fetchMock.mock.calls[1][1]?.headers as Headers;
    expect(refreshHeaders.get('X-BOBBUY-CSRF-TOKEN')).toBe('csrf-123');
    expect(getStoredAccessToken()).toBe('token-456');
    expect(localStorage.getItem('bobbuy_refresh_token')).toBeNull();
  });

  it('coalesces concurrent 401 responses into one refresh request', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: false,
        status: 401,
        statusText: 'Unauthorized',
        json: async () => ({ message: 'expired' })
      })
      .mockResolvedValueOnce({
        ok: false,
        status: 401,
        statusText: 'Unauthorized',
        json: async () => ({ message: 'expired' })
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        statusText: 'OK',
        json: async () => ({
          status: 'success',
          data: {
            accessToken: 'token-789',
            accessTokenExpiresAt: '2026-05-01T00:00:00Z',
            refreshToken: 'refresh-789',
            refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
            user: {
              id: 1000,
              username: 'agent',
              name: 'Aiko Tan',
              roles: ['AGENT']
            }
          }
        })
      })
      .mockResolvedValue({
        ok: true,
        status: 200,
        statusText: 'OK',
        json: async () => ({ data: [] })
      });
    vi.stubGlobal('fetch', fetchMock);
    storeAuthSession({
      accessToken: 'token-123',
      refreshToken: 'refresh-123',
      accessTokenExpiresAt: '2026-04-30T00:00:00Z',
      refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
      user: {
        id: 1000,
        username: 'agent',
        name: 'Aiko Tan',
        roles: ['AGENT']
      }
    });

    await Promise.all([api.trips(), api.orders()]);

    const refreshCalls = fetchMock.mock.calls.filter(([url]) => url === '/api/auth/refresh');
    expect(refreshCalls).toHaveLength(1);
  });

  it('clears the session when refresh fails', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: false,
        status: 401,
        statusText: 'Unauthorized',
        json: async () => ({ message: 'expired' })
      })
      .mockResolvedValueOnce({
        ok: false,
        status: 401,
        statusText: 'Unauthorized',
        json: async () => ({ message: 'refresh expired' })
      });
    vi.stubGlobal('fetch', fetchMock);
    storeAuthSession({
      accessToken: 'token-123',
      refreshToken: 'refresh-123',
      accessTokenExpiresAt: '2026-04-30T00:00:00Z',
      refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
      user: {
        id: 1000,
        username: 'agent',
        name: 'Aiko Tan',
        roles: ['AGENT']
      }
    });

    await expect(api.trips()).rejects.toThrow('expired');
    expect(getStoredAccessToken()).toBeNull();
    expect(localStorage.getItem('bobbuy_refresh_token')).toBeNull();
  });

  it('sends logout with cookie credentials and csrf header without refresh token payload', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      statusText: 'OK',
      json: async () => ({ status: 'success', data: { revoked: true } })
    });
    vi.stubGlobal('fetch', fetchMock);

    await api.auth.logout();

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/auth/logout',
      expect.objectContaining({
        method: 'POST',
        credentials: 'same-origin',
        body: JSON.stringify({})
      })
    );
    const headers = fetchMock.mock.calls[0][1]?.headers as Headers;
    expect(headers.get('X-BOBBUY-CSRF-TOKEN')).toBe('csrf-123');
  });
});

describe('customer SSO session and link', () => {
  const customer = {
    id: 1,
    username: 'customer_1',
    name: 'Customer',
    roles: ['CUSTOMER'] as ['CUSTOMER'],
  };

  beforeEach(() => {
    localStorage.clear();
    document.cookie = 'bobbuy_csrf_token=csrf-123; path=/';
    vi.restoreAllMocks();
    clearAuthSession();
    document.cookie = 'bobbuy_csrf_token=csrf-123; path=/';
    storeAuthSession({
      accessToken: 'token-123',
      accessTokenExpiresAt: '2026-04-30T00:00:00Z',
      refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
      user: customer,
    });
  });

  it('refreshes once when linking and the Bobuy access token is rejected', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({
        ok: false,
        status: 401,
        statusText: 'Unauthorized',
        json: async () => ({message: 'expired'}),
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        statusText: 'OK',
        json: async () => ({
          status: 'success',
          data: {
            accessToken: 'token-456',
            accessTokenExpiresAt: '2026-05-01T00:00:00Z',
            refreshTokenExpiresAt: '2026-05-08T00:00:00Z',
            user: customer,
          },
        }),
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        statusText: 'OK',
        json: async () => ({status: 'success', data: true}),
      });
    vi.stubGlobal('fetch', fetchMock);

    await expect(api.auth.linkCustomerSso({
      provider: 'apple.com', idToken: 'firebase', password: 'secret',
    })).resolves.toBe(true);

    expect(fetchMock.mock.calls.map(call => call[0])).toEqual([
      '/api/auth/customer-sso/link',
      '/api/auth/refresh',
      '/api/auth/customer-sso/link',
    ]);
    const first = fetchMock.mock.calls[0][1].headers as Headers;
    const retried = fetchMock.mock.calls[2][1].headers as Headers;
    expect(first.get('Authorization')).toBe('Bearer token-123');
    expect(retried.get('Authorization')).toBe('Bearer token-456');
    expect(retried.get('X-BOBBUY-CSRF-TOKEN')).toBe('csrf-123');
    expect(fetchMock.mock.calls[2][1].body).toBe(JSON.stringify({
      provider: 'apple.com', idToken: 'firebase', password: 'secret',
    }));
  });

  it('does not refresh when the anonymous SSO session exchange is unauthorized', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: false,
      status: 401,
      statusText: 'Unauthorized',
      json: async () => ({message: 'invalid'}),
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(api.auth.customerSsoSession({provider: 'google.com', idToken: 'firebase'})).rejects.toThrow('invalid');

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/auth/customer-sso/session');
    expect((fetchMock.mock.calls[0][1].headers as Headers).get('Authorization')).toBeNull();
    expect(getStoredAccessToken()).toBe('token-123');
  });
});

describe('AI settings error presentation', () => {
  it('leaves discovery, save, and restore errors to the page inline alert', async () => {
    const fetchMock = vi.fn().mockImplementation(async () => new Response(JSON.stringify({ message: 'fixture failure' }), {
      status: 400,
      headers: { 'Content-Type': 'application/json' }
    }));
    vi.stubGlobal('fetch', fetchMock);
    const toast = vi.spyOn(message, 'error');

    await expect(api.discoverAiModels('https://models.example.test/v1', '')).rejects.toThrow('fixture failure');
    await expect(api.saveAiSettings({ revision: 3, endpoint: 'https://models.example.test/v1', model: 'text', apiKey: '' })).rejects.toThrow('fixture failure');
    await expect(api.restoreAiSettings(3)).rejects.toThrow('fixture failure');

    expect(toast).not.toHaveBeenCalled();
  });
});

it('keeps generated references out of order error notifications', async () => {
  localStorage.setItem('bobbuy_locale','en-US');
  const notify = vi.spyOn(message,'error');
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(Response.json({message:'Missing draft-119a502a-7029-408c-8d7f-af68468f54a0-split-92'},{status:400})));
  try {
    const expected = translate('en-US','errors.request_failed');
    await expect(api.orders(27)).rejects.toThrow(expected);
    expect(notify).toHaveBeenCalledWith(expected);
  } finally {
    notify.mockRestore();
    vi.unstubAllGlobals();
    localStorage.removeItem('bobbuy_locale');
  }
});
