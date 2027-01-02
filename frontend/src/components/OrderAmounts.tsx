import { productSummary } from '../displayLabels';
import './order-amounts.css';
import type { Order } from '../api';
import { useI18n } from '../i18n';

type Group = {
  status: 'new' | 'active' | 'cancel' | 'unknown';
  currency: string;
  rows: { id: number; order: Order; cents: number; known: number; pending: number }[];
};

// This read model describes entered lines only. It never feeds settlement.
export function groupOrderAmounts(orders: Order[]) {
  const groups = new Map<string, Group>();
  for (const order of orders) {
    const status = order.status === 'NEW' ? 'new' : order.status === 'CANCELLED' ? 'cancel'
      : ['CONFIRMED', 'PURCHASED', 'DELIVERED', 'SETTLED'].includes(order.status) ? 'active' : 'unknown';
    const currency = order.currency || '';
    const key = status + ':' + currency;
    const group: Group = groups.get(key) ?? { status, currency, rows: [] };
    const row = { id: order.id, order, cents: 0, known: 0, pending: 0 };
    for (const line of order.lines ?? []) {
      const cents = Math.round(line.unitPrice * line.quantity * 100);
      if (!currency || (line.currency && currency !== line.currency) ||
          !Number.isFinite(line.unitPrice) || line.unitPrice <= 0 ||
          !Number.isFinite(line.quantity) || line.quantity <= 0 || !Number.isSafeInteger(cents)) {
        row.pending++;
      } else {
        row.known++;
        row.cents += cents;
      }
    }
    group.rows.push(row);
    groups.set(key, group);
  }
  return Array.from(groups.values());
}

export default function OrderAmounts({ orders, expanded }: { orders: Order[]; expanded?: boolean }) {
  const { t, locale } = useI18n();
  const format = (cents: number) => (cents / 100).toLocaleString(locale);
  if (!orders.length) return <p className="work-empty">{t('adminA.empty')}</p>;
  return <div className="admin-read amount-book">
    {groupOrderAmounts(orders).map(({ status, currency, rows }) => {
      const pending = rows.reduce((sum, row) => sum + row.pending, 0);
      const total = rows.some(row => row.known) ? format(rows.reduce((sum, row) => sum + row.cents, 0)) : '—';
      return <details open={expanded} className="amount-group" data-status={status} key={status + ':' + currency}>
        <summary>
          <span className="amount-status">
            <strong>{t('adminA.' + status)}</strong>
            <span>{t('amount.orders', {count: rows.length})}</span>
            {!!pending && <span className="amount-pending">{t('adminA.pending')} {pending}</span>}
          </span>
          <span className="amount-total">
            <span>{t('adminA.known')} · {currency || t('adminA.currency')}</span>
            <b>{total}</b>
          </span>
        </summary>
        <div className="amount-columns" aria-hidden="true">
          <span>{t('procurement.customer_name')}</span><span>{t('orders.lines.item_name')}</span>
          <span>{t('orders.lines.total')}</span>
        </div>
        <ol>
          {rows.map(({ order, id, known, pending, cents }, i) => {
            const lines = order.lines ?? [];
            const first = lines.find(line => productSummary(line, line.names?.[locale]));
            return <li key={id} className="amount-row">
              <span className="amount-person">
                <span className="amount-index">{String(i+1).padStart(2,'0')}</span>
                {order.merchantCustomerAlias?.trim() || t('amount.noName')}
              </span>
              <span className="amount-product">
                {productSummary(first, first?.names?.[locale]) || t('purchase.unnamed')}
                {lines.length > 1 && <small> · {t('amount.lines', {count: lines.length})}</small>}
              </span>
              <span className="amount-value">
                {known ? format(cents) : <span aria-label={t('adminA.unknown')}>—</span>}
                {!!pending && <small className="amount-pending">{t('adminA.pending')} {pending}</small>}
              </span>
            </li>;
          })}
        </ol>
      </details>;
    })}
  </div>;
}
