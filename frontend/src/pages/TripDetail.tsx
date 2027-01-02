import MobileWorkNav, { editableTrip } from './MobileWorkNav';
import { Component, useEffect, useState, type ReactNode } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { LeftOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { authorizedFetch, type CustomerBalanceLedgerEntry, type Order, type PickingChecklist,
  type ProcurementDeficitItemResponse, type Trip } from '../api';
import { localizedContent, useI18n } from '../i18n';
import { OrderProductIdentity, type OrderIdentity } from '../components/OrderProductIdentity';
import OrderAmounts from '../components/OrderAmounts';
import { SelfDeliveryOverview } from '../selfDelivery/SelfDeliveryOverview';
import './adminEntry.css';
import '../components/trip-list.css';

const sections = ['orders', 'deficit', 'picking', 'delivery', 'ledger'] as const;
type Section = typeof sections[number];

// Keep the request lifetime tied to the URL, including retries and browser history.
function ReadRows<T>({ path, tripId, requireId, children }: {
  path: string; tripId?: number; requireId?: boolean; children: (rows: T[]) => ReactNode;
}) {
  const { t } = useI18n();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<T[] | 'loading' | 'failed' | 'denied'>('loading');
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    async function read() {
      const response = await authorizedFetch(path, { signal, cache: 'no-store' });
      if ([401, 403].includes(response.status)) return 'denied' as const;
      if (!response.ok) throw new Error();
      const { data } = await response.json();
      if (!Array.isArray(data) || data.some(row => !row || typeof row !== 'object' ||
        (tripId !== undefined && (requireId || 'tripId' in row)
          && row.tripId !== tripId))) throw new Error();
      return data as T[];
    }
    read().then(rows => { if (!signal.aborted) setState(rows); })
      .catch(() => { if (!signal.aborted) setState('failed'); });
    return () => controller.abort();
  }, [path, tripId, requireId, attempt]);
  if (state === 'loading') return <p role="status">{t('browse.loading')}</p>;
  if (state === 'denied') return <p role="alert">{t('tripDetail.denied')}</p>;
  if (state === 'failed') return <div role="alert">{t('adminA.failed')}{' '}
    <Button onClick={() => { setState('loading'); setAttempt(n => n + 1); }}>{t('tripNav.retry')}</Button>
  </div>;
  return <>{children(state)}</>;
}

function TripProduct({ item, snapshots }: {
  item: { skuId: string; itemName: string; names?: Record<string, string> };
  snapshots?: OrderIdentity[];
}) {
  const { t, locale } = useI18n();
  return <div className="trip-product">
    {snapshots?.length ? snapshots.map((line, index) => <div key={index}>
      <OrderProductIdentity line={line} includeSpecification={Boolean(
        line.spec || line.specifications?.[locale] || line.specifications?.['ja-JP']
      )} />
    </div>) : <strong>{localizedContent(item.names ?? {}, locale) || item.itemName}</strong>}
    {item.skuId && <div>{t('orders.lines.sku_id')} · {item.skuId}</div>}
  </div>;
}

function TripSection({ id, section }: { id: number; section: Section }) {
  const { t, locale } = useI18n();
  const path = `/api/procurement/${id}/${section}`;
  const number = (value?: number) => value != null && Number.isFinite(value)
    ? value.toLocaleString(locale) : t('adminA.unknown');
  switch (section) {
    case 'delivery': return <SelfDeliveryOverview tripId={id} locale={locale} />;
    case 'orders': return <ReadRows<Order> requireId path={`/api/orders?tripId=${id}`} tripId={id}>
      {rows => <><h2>{t('adminA.summary')}</h2><OrderAmounts orders={rows} /></>}
    </ReadRows>;
    case 'deficit': return <ReadRows<ProcurementDeficitItemResponse> path={path} tripId={id}>
      {rows => rows.length ? rows.map((row, i) => <article key={i}>
        <TripProduct item={row} snapshots={row.snapshots} />
        <span>{t('procurement.deficit_quantity')} {number(row.deficitQuantity)}</span>
      </article>) : t('tripDetail.empty')}
    </ReadRows>;
    case 'picking': return <ReadRows<PickingChecklist> path={path} tripId={id}>
      {rows => {
        if (!rows.length) return t('procurement.no_picking_data');
        const pending = rows.flatMap(row => row.items.filter(item => !item.checked).map(item => ({ row, item })));
        return pending.length ? pending.map(({ row, item }, i) => <article key={i}>
          <div><strong>#{row.businessId}</strong>
            <TripProduct item={item} snapshots={item.snapshot ? [item.snapshot] : undefined} />
          </div>
          <span>{t('procurement.picking_quantity')} {number(item.pickedQuantity)} / {number(item.orderedQuantity)}</span>
        </article>) : t('picking.empty');
      }}
    </ReadRows>;
    case 'ledger': return <ReadRows<CustomerBalanceLedgerEntry> requireId path={path} tripId={id}>
      {rows => rows.length ? rows.map(row => <article key={row.businessId}>
        <strong>#{row.businessId} {row.customerName}</strong>
        <span>{t('procurement.amount_due_this_trip')} {number(row.amountDueThisTrip)}</span>
        <span>{t('procurement.amount_received_this_trip')} {number(row.amountReceivedThisTrip)}</span>
        <span>{t('procurement.amount_pending_this_trip')} {number(row.amountPendingThisTrip)}</span>
      </article>) : t('procurement.no_ledger_data')}
    </ReadRows>;
  }
}

// Contain malformed nested data within the selected panel, including F1.
class PanelBoundary extends Component<{ children: ReactNode; fallback: ReactNode }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  render() {
    return this.state.failed ? this.props.fallback : this.props.children;
  }
}

export function VisibleTrip({ tripId, children }: {
  tripId: string; children: (trip: Trip, trips: Trip[]) => ReactNode;
}) {
  const { t } = useI18n();
  const denied = <p role="alert">{t('tripDetail.denied')}</p>;
  if (!/^[1-9]\d*$/.test(tripId) || !Number.isSafeInteger(Number(tripId))) return denied;
  return <ReadRows<Trip> key={tripId} path="/api/trips">{trips => {
    const trip = trips.find(row => row.id === Number(tripId));
    return trip ? children(trip, trips) : denied;
  }}</ReadRows>;
}

export default function TripDetail() {
  const { tripId = '' } = useParams();
  const [params] = useSearchParams();
  const { t } = useI18n();
  const section = sections.find(key => key === params.get('section')) ?? 'orders';
  const list = new URLSearchParams(params);
  for (const key of ['section', 'trip', 'view', 'nextStep']) list.delete(key);
  const target = (id: number, key: Section) => {
    const search = new URLSearchParams(list);
    search.set('section', key);
    return { pathname: `/admin/trips/${id}`, search: search.toString() };
  };
  return <div className="page-card trip-detail admin-read">
    <Link to={{ pathname: '/admin/trips', search: list.toString() }}><LeftOutlined />{t('trips.list.title')}</Link>
    <VisibleTrip tripId={tripId}>{(trip, trips) => {
        return <>
          <header>
            <div>
              <h1>#{trip.id} · {trip.deliveryArea}</h1>
              {t('trips.table.delivery_date')} {trip.deliveryDate} · {t('enum.trip_status.' + trip.status)}{section !== 'delivery' && ' · ' + t('tripDetail.readonly')}
            </div>
            {trips.length > 1 && <details key={section}>
              <summary>{t('tripDetail.switch')}</summary>
              {trips.filter(row => row !== trip).map(row =>
                <Link key={row.id} to={target(row.id, section)}>#{row.id} · {row.deliveryArea} · {row.deliveryDate}</Link>)}
            </details>}
          </header>
          <nav aria-label={t('nav.trips')}>
            {sections.map(key => <Link key={key} to={target(trip.id, key)}
              aria-current={section === key ? 'page' : undefined}>
              {t(key === 'orders' ? 'nav.orders' : 'tripDetail.' + key)}
            </Link>)}
            {editableTrip(trip) && <Link className="work-manage"
              to={{ pathname: '/admin/procurement', search: new URLSearchParams([...list.entries(), ['trip', String(trip.id)], ['view', 'manage']]).toString() }}>
              {t('tripNav.manage')}
            </Link>}
          </nav>
          <section key={section} className="trip-results">
            <PanelBoundary fallback={<p role="alert">{t('adminA.failed')}</p>}>
              <TripSection section={section} id={trip.id} />
            </PanelBoundary>
          </section>
          <MobileWorkNav trip={trip} active={section === 'delivery' ? 'ship' : editableTrip(trip) ? 'work'
            : section === 'deficit' ? 'buy' : section === 'picking' ? 'pick' : section === 'orders' ? 'entry' : 'work'} />
        </>;
      }}</VisibleTrip>
  </div>;
}
