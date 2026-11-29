import {getStoredLocale, translate} from './i18n';

const ACCOUNT_PATH = /\/api\/auth\/(?:register-account|register|forgot-password|reset-password|capabilities)\/?$/;

function requestPath(requestUrl: string) {
  try { return new URL(requestUrl, 'http://localhost').pathname; }
  catch { return requestUrl.split('?')[0] ?? ''; }
}

/** Account gates must not surface maintenance copy, status codes, or internal error codes. */
export function accountGateMessage(requestUrl: string, status: number): string | undefined {
  const path = requestPath(requestUrl);
  if (!ACCOUNT_PATH.test(path) || ![502, 503, 504].includes(status)) return undefined;
  const locale = getStoredLocale();
  if (status !== 503 || path.endsWith('/capabilities')) return translate(locale, 'account.connect_retry');
  if (path.endsWith('/forgot-password') || path.endsWith('/reset-password')) return translate(locale, 'account.password_reset_closed');
  return translate(locale, 'account.registration_closed');
}
