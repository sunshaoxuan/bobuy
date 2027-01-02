import { RightOutlined } from '@ant-design/icons';
import type { OrderLine } from '../api';
import { stockLabels } from '../components/stockLabels';
import { useI18n } from '../i18n';
import type { Person } from './tripGroups';

const labels = {
  'zh-CN': ['核价', '核对数量', '待确认', '核对商品'],
  'zh-TW': ['核價', '核對數量', '待確認', '核對商品'],
  'ja-JP': ['価格確認', '数量確認', '確認待ち', '商品確認'],
  'en-US': ['Check price', 'Check quantity', 'Unconfirmed', 'Check item']
};

export default function TripPersonSummary({person, counts, describe}: {
  person: Person;
  counts?: {reserved: number; shared: number};
  describe: (line: OrderLine) => string;
}) {
  const {t,locale} = useI18n();
  const stock = stockLabels(locale);
  const [price,quantity,confirm,item] = labels[locale];
  const active = person.orders.filter(({order}) => order.status !== 'CANCELLED');
  const lines = active.flatMap(({order}) =>
    order.lines.map(line => {
      const name = describe(line);
      const reason = !name ? item : !Number.isFinite(line.quantity) || line.quantity <= 0 ? quantity :
        !Number.isFinite(line.unitPrice) || line.unitPrice <= 0 || !order.currency ||
          (line.currency && line.currency !== order.currency) ? price : order.status === 'NEW' ? confirm : '';
      return {line,name,reason};
    }));
  const first = lines.find(row => row.reason && row.reason !== confirm) ?? lines.find(row => row.reason) ?? lines[0];
  const checks = new Set(lines.map(row => row.reason).filter(Boolean));
  if (active.some(({order}) => !order.lines.length)) checks.add(item);
  return <>
    <span className="trip-person-info">
      <span>
        <strong>{person.name}</strong>
        {counts && <span>{stock('reserved')} {counts.reserved} · {stock('shared')} {counts.shared}</span>}
      </span>
      <span>
        <span>{first ? <>
          {first.name || t('purchase.unnamed')} <b>× {first.line.quantity} {first.line.saleUnit || t('tripNav.units')}</b>
          {lines.length > 1 && ' +' + (lines.length - 1)}
        </> : t(active.length ? 'purchase.unnamed' : person.orders.length ? 'enum.order_status.CANCELLED' : 'adminA.empty')}</span>
        {!!checks.size && <span className="trip-person-review">{[...checks].join(' · ')}</span>}
      </span>
    </span>
    <RightOutlined aria-hidden="true" />
  </>;
}
