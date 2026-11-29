import {accountGateMessage} from './accountAvailability';
import {parseAccountCapabilities, loadAccountCapabilities, resetAccountCapabilitiesForTests} from './accountCapabilities';

beforeEach(() => { localStorage.clear(); resetAccountCapabilitiesForTests(); });

it('reads only the three public booleans and fails closed on anything else', () => {
  expect(parseAccountCapabilities({status:'success', data:{registrationOpen:true, passwordResetAvailable:false, emailVerificationRequired:true, host:'mail.example', sender:'postmaster@example.test'}})).toEqual({
    registrationOpen: true, passwordResetAvailable: false, emailVerificationRequired: true,
  });
  expect(parseAccountCapabilities({registrationOpen:'true'})).toEqual({
    registrationOpen: false, passwordResetAvailable: false, emailVerificationRequired: false,
  });
});

it('maps account-gate failures away from maintenance copy', () => {
  localStorage.setItem('bobbuy_locale', 'zh-CN');
  expect(accountGateMessage('/api/auth/register', 503)).toBe('新用户注册暂未开放，已有账号可直接登录');
  expect(accountGateMessage('https://bobuy.cc/api/auth/register-account', 503)).toBe('新用户注册暂未开放，已有账号可直接登录');
  expect(accountGateMessage('/api/auth/forgot-password', 503)).toBe('密码找回暂未开放，已有账号可直接登录');
  expect(accountGateMessage('/api/auth/capabilities', 503)).toBe('暂时无法连接，请重试');
  expect(accountGateMessage('/api/auth/register', 502)).toBe('暂时无法连接，请重试');
  expect(accountGateMessage('/api/storefront/products', 503)).toBeUndefined();
  expect(accountGateMessage('/api/auth/register', 400)).toBeUndefined();
  for (const message of [accountGateMessage('/api/auth/register', 503), accountGateMessage('/api/auth/capabilities', 504)]) {
    expect(message).not.toMatch(/RELEASE_MAINTENANCE|ACCOUNT_UNAVAILABLE|503|502|504/);
  }
});

it('caches a successful capabilities read for under 30 seconds and does not cache a failure', async () => {
  const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(JSON.stringify({data:{registrationOpen:false, passwordResetAvailable:true, emailVerificationRequired:false}}), {status:200}));
  const first = await loadAccountCapabilities();
  const second = await loadAccountCapabilities();
  expect(first).toEqual(second);
  expect(fetch).toHaveBeenCalledTimes(1);
  fetch.mockResolvedValueOnce(new Response('nope', {status:503}));
  resetAccountCapabilitiesForTests();
  expect(await loadAccountCapabilities()).toEqual({status:'unavailable'});
  expect(fetch).toHaveBeenCalledTimes(2);
});
