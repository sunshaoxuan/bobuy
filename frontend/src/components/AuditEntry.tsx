import type { FinancialAuditLog } from '../api';
import { useI18n } from '../i18n';
import './audit-entry.css';

const actions = new Set([
  'PRICE', 'MANUAL_RECONCILE', 'EXPENSE_CREATE', 'PROFIT_SHARE_RATIO_UPDATE',
  'SETTLEMENT_REMINDER_TRIGGERED', 'SETTLEMENT_FREEZE', 'CUSTOMER_RECEIPT_CONFIRMED',
  'CUSTOMER_BILLING_CONFIRMED', 'PROCUREMENT_RECEIPT_UPLOAD', 'PROCUREMENT_RECEIPT_RECONCILED',
  'PROCUREMENT_RECEIPT_RERECOGNIZED', 'CUSTOMER_OFFLINE_PAYMENT'
]);
const figures = new Set([
  'quantity', 'unitPrice', 'amount', 'purchasedQuantity', 'totalAmount', 'cost', 'totalProfit',
  'fromPurchased', 'toPurchased', 'transferred', 'purchaserRatioPercent', 'promoterRatioPercent'
]);

// Never render arbitrary object keys, unrecognized enum values, or serialized payloads.
function AuditValues({raw, phase}: {raw?: string | null; phase: 'before' | 'after'}) {
  const {t, locale} = useI18n();
  function display(key: string, value: unknown) {
    if (figures.has(key) && typeof value === 'number' && Number.isFinite(value)) {
      return value.toLocaleString(locale, {maximumFractionDigits: 8}) + (key.endsWith('Percent') ? '%' : '');
    }
    if (['checked', 'settlementReminderTriggered'].includes(key) && typeof value === 'boolean') {
      return t(value ? 'auditEntry.yes' : 'auditEntry.no');
    }
    if (typeof value !== 'string') return;
    if (['receiptConfirmedAt','billingConfirmedAt'].includes(key) && /^\d{4}-\d\d-\d\dT/.test(value)
      && Number.isFinite(Date.parse(value))) return new Date(value).toLocaleString(locale);
    if (key === 'paymentMethod' && ['ALIPAY','WECHAT','CASH'].includes(value)) {
      return t('enum.payment_method.' + value);
    }
    if (!['status','oldStatus','newStatus','processingStatus'].includes(key)) return;
    if (['NONE','READY_FOR_REVIEW','RECONCILED','PENDING_MANUAL_REVIEW'].includes(value)) return t('auditEntry.' + value);
    if (['NEW','CONFIRMED','PURCHASED','DELIVERED','SETTLED','CANCELLED'].includes(value)) return t('enum.order_status.' + value);
    if (['PUBLISHED','IN_PROGRESS','COMPLETED'].includes(value)) return t('enum.trip_status.' + value);
  }

  let data: unknown;
  try { data = JSON.parse(raw || '{}'); } catch { data = null; }
  const values = data && typeof data === 'object' && !Array.isArray(data)
    ? Object.entries(data).flatMap(([key,value]) => {
        const text = display(key,value);
        return text ? [<div key={key}><dt>{t('auditEntry.'+key)}</dt><dd>{text}</dd></div>] : [];
      }) : [];
  return <div className="audit-phase">
    <h4>{t('auditEntry.'+phase)}</h4>
    {values.length ? <dl>{values}</dl> : <span>{t('auditEntry.unavailable')}</span>}
  </div>;
}

export default function AuditEntry({log}: {log: FinancialAuditLog}) {
  const {t, locale} = useI18n();
  const operator = log.operatorName?.trim();
  const technical = /^(?:\d+|[a-f\d]{8}-[a-f\d-]{27}|(?:draft|multi|web)-.+|(?:operator|user|agent|admin|merchant|customer|id|v(?:ersion)?)[_:# -]*\d+)$/i;
  const name = operator === 'SYSTEM' ? t('auditEntry.system') : operator;
  return <article className="audit-entry">
    <header>
      <strong>{t('auditEntry.' + (actions.has(log.actionType) ? log.actionType : 'other'))}</strong>
      <time dateTime={log.createdAt}>{new Date(log.createdAt).toLocaleString(locale)}</time>
    </header>
    <div className="audit-comparison">
      <AuditValues raw={log.originalValue} phase="before"/>
      <AuditValues raw={log.modifiedValue} phase="after"/>
    </div>
    {name && !technical.test(name) && !/^[A-Z]+(?:_[A-Z0-9]+)+$/.test(name) &&
      <footer>{t('audit.by',{name})}</footer>}
  </article>;
}
