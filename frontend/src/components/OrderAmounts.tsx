import { orderLabel } from '../displayLabels';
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

export default function OrderAmounts({ orders }: { orders: Order[] }) {
  const { t, locale } = useI18n();
  const amount = (cents: number, known: number, pending: number) =>
    (known ? t('adminA.known') + ' ' + (cents / 100).toLocaleString(locale) : t('adminA.unknown')) +
    (pending ? ' · ' + t('adminA.pending') + ' ' + pending : '');
  if (!orders.length) return <span>{t('adminA.empty')}</span>;
  return <div className="admin-read">
    {groupOrderAmounts(orders).map(({ status, currency, rows }) =>
      <details className="amount-group" key={status + ':' + currency}>
        <summary>
          <strong>{t('adminA.' + status)} ({rows.length}) · {currency || t('adminA.currency')}</strong>
          {' · '}{amount(rows.reduce((n,r)=>n+r.cents,0), rows.reduce((n,r)=>n+r.known,0), rows.reduce((n,r)=>n+r.pending,0))}
        </summary>
        {rows.map((row, i) => <div key={row.id} className="amount-row">{orderLabel(row.order, i, t('support.order'))} · {amount(row.cents,row.known,row.pending)}</div>)}
      </details>
    )}
  </div>;
}
