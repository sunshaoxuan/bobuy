import type { Locale } from '../i18n';

const messages = {
  'zh-CN': {pending:'待结算，行程已锁定', locked:'行程已锁定', unknown:'状态待核实'},
  'zh-TW': {pending:'待結算，行程已鎖定', locked:'行程已鎖定', unknown:'狀態待核實'},
  'en-US': {pending:'Awaiting settlement. Trip locked.', locked:'Trip locked', unknown:'Status unconfirmed'},
  'ja-JP': {pending:'精算待ちのため行程は変更できません', locked:'行程は変更できません', unknown:'状態を確認してください'}
};

// The trip status is already displayed alongside the lock. Never echo service text.
export function tripFreezeNotice(locale: Locale, stage: string | undefined, frozen: boolean, hasReason = false) {
  const text = messages[locale];
  if (!frozen) return hasReason || (stage && stage !== 'ACTIVE') ? text.unknown : null;
  return stage === 'DELIVERY_PENDING_SETTLEMENT' ? text.pending : text.locked;
}

export function ledgerStatusLabel(locale: Locale, status: string, t: (key:string) => string) {
  return ['BILLING_CONFIRMED','RECEIPT_CONFIRMED','DEPOSIT_PAID','PENDING_CONFIRMATION'].includes(status)
    ? t(`billing.status.${status}`) : messages[locale].unknown;
}
