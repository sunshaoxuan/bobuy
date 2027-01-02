import { homeStatus } from '../homeStatus';
import MobileWorkNav, { editableTrip, workTarget } from './MobileWorkNav';
import { orderLabel, productSummary } from '../displayLabels';
import { Component, useEffect, useState, type ReactNode } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { LeftOutlined } from '@ant-design/icons';
import { Button, Grid } from 'antd';
import { authorizedFetch, type CustomerBalanceLedgerEntry, type Order, type PickingChecklist,
  type ProcurementDeficitItemResponse, type Trip } from '../api';
import { localizedContent, useI18n } from '../i18n';
import { OrderProductIdentity, type OrderIdentity } from '../components/OrderProductIdentity';
import OrderAmounts from '../components/OrderAmounts';
import { SelfDeliveryOverview } from '../selfDelivery/SelfDeliveryOverview';
import './adminEntry.css';
import '../components/trip-list.css';
import './trip-detail.css';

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
  const { locale } = useI18n();
  return <div className="trip-product">
    {snapshots?.length ? snapshots.map((line, index) => <div key={index}>
      <OrderProductIdentity line={{skuId:item.skuId,...line}} includeSpecification={Boolean(
        line.spec || line.specifications?.[locale] || line.specifications?.['ja-JP']
      )} />
    </div>) : <strong>{productSummary(item, localizedContent(item.names ?? {},locale)) || '—'}</strong>}
  </div>;
}

function OrderOverview({ rows, trip }: { rows: Order[]; trip: Trip }) {
  const { t } = useI18n();
  const [params] = useSearchParams();
  const mobile = Grid.useBreakpoint().md === false;
  const [pendingOnly, setPendingOnly] = useState(false);
  const pending = rows.filter(row => row.status === 'NEW' && !row.held);
  const known = rows.every(row => ['NEW','CONFIRMED','PURCHASED','DELIVERED','SETTLED','CANCELLED'].includes(row.status));
  return <>
    {editableTrip(trip) && rows.length > 0 && <div className="trip-pending">
      <strong>{t('tripDetail.pending')} · {known ? pending.length : t('adminA.unknown')}</strong>
      {pending.length > 0 && (mobile
        ? <Link to={workTarget(params, 'entry', trip)}>{t('tripDetail.review')}</Link>
        : <Button onClick={() => setPendingOnly(!pendingOnly)}>
            {pendingOnly ? t('tripDetail.all') : t('tripDetail.only')}
          </Button>)}
    </div>}
    <h2>{t('adminA.summary')}</h2>
    {!mobile && pendingOnly
      ? <OrderAmounts key="pending" orders={pending} expanded />
      : <OrderAmounts orders={rows} />}
  </>;
}

function TripSection({ trip, section }: { trip: Trip; section: Section }) {
  const id = trip.id;
  const { t, locale } = useI18n();
  const path = `/api/procurement/${id}/${section}`;
  const number = (value?: number) => value != null && Number.isFinite(value)
    ? value.toLocaleString(locale) : t('adminA.unknown');
  switch (section) {
    case 'delivery': return <SelfDeliveryOverview tripId={id} locale={locale} />;
    case 'orders': return <ReadRows<Order> requireId path={`/api/orders?tripId=${id}`} tripId={id}>
      {rows => <OrderOverview rows={rows} trip={trip} />}
    </ReadRows>;
    case 'deficit': return <ReadRows<ProcurementDeficitItemResponse> path={path} tripId={id}>
      {rows => rows.length ? rows.map((row, i) => <article key={i}>
        <TripProduct item={row} snapshots={row.snapshots} />
        <span className="trip-figure">{t('procurement.deficit_quantity')} <b>{number(row.deficitQuantity)}</b></span>
      </article>) : <p className="work-empty">{t('tripDetail.empty')}</p>}
    </ReadRows>;
    case 'picking': return <ReadRows<PickingChecklist> path={path} tripId={id}>
      {rows => {
        if (!rows.length) return <p className="work-empty">{t('procurement.no_picking_data')}</p>;
        const pending = rows.flatMap(row => row.items.filter(item => !item.checked).map(item => ({ row, item })));
        return pending.length ? pending.map(({ row, item }, i) => <article key={i}>
          <div><strong>{orderLabel(row,rows.indexOf(row),t('support.order'))}</strong>
            <TripProduct item={item} snapshots={item.snapshot ? [item.snapshot] : undefined} />
          </div>
          <span className="trip-figure">{t('procurement.picking_quantity')} <b>{number(item.pickedQuantity)} / {number(item.orderedQuantity)}</b></span>
        </article>) : <p className="work-empty">{t('picking.empty')}</p>;
      }}
    </ReadRows>;
    case 'ledger': return <ReadRows<CustomerBalanceLedgerEntry> requireId path={path} tripId={id}>
      {rows => rows.length ? rows.map((row,i) => <article key={row.businessId}>
        <strong>{row.customerName?.trim() || t('support.order')} <small>{t('home.entry', {count:i+1})}</small></strong>
        <span>{t('procurement.amount_due_this_trip')} <b>{number(row.amountDueThisTrip)}</b></span>
        <span>{t('procurement.amount_received_this_trip')} <b>{number(row.amountReceivedThisTrip)}</b></span>
        <span>{t('procurement.amount_pending_this_trip')} <b>{number(row.amountPendingThisTrip)}</b></span>
      </article>) : <p className="work-empty">{t('procurement.no_ledger_data')}</p>}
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
  const mobile = Grid.useBreakpoint().md === false;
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
        const editable = editableTrip(trip);
        const links = sections.filter(key => !mobile || key === 'ledger' ||
          (editable && (key === 'deficit' || key === 'picking'))).map(key =>
          <Link key={key} to={target(trip.id, key)} aria-current={section === key ? 'page' : undefined}>
            {t(key === 'orders' ? 'nav.orders' : 'tripDetail.' + key)}
          </Link>);
        const manage = new URLSearchParams(list);
        manage.set('trip', String(trip.id));
        manage.set('view', 'manage');
        return <>
          <header>
            <div>
              <div className="trip-view-name">{t('home.trip')}</div>
              <h1>{trip.deliveryArea} {trip.deliveryDate && <time dateTime={trip.deliveryDate}>{trip.deliveryDate}</time>}</h1>
              <div className="trip-state"><strong>{t(homeStatus('trip', trip.status))}</strong></div>
            </div>
            {trips.length > 1 && <details key={section}>
              <summary>{t('tripDetail.switch')}</summary>
              {trips.filter(row => row !== trip).map(row =>
                <Link key={row.id} to={target(row.id, section)}>{row.deliveryArea} · {row.deliveryDate}</Link>)}
            </details>}
            {mobile && <details className="work-details" key={'details-' + section}>
              <summary>{t('picking.details')}</summary>
              {links}
              {editable && <Link className="work-manage" to={{ pathname: '/admin/procurement', search: manage.toString() }}>
                {t('tripNav.manage')}
              </Link>}
            </details>}
          </header>
          {!mobile && <nav aria-label={t('nav.trips')}>{links}</nav>}
          <section key={section} className="trip-results" data-section={section}>
            {section !== 'delivery' && <div className="trip-read-label">{t('tripDetail.readonly')}</div>}
            {section !== 'orders' && section !== 'delivery' && <h2>{t(section === 'ledger' ? 'home.ledger' : 'tripDetail.' + section)}</h2>}
            <PanelBoundary fallback={<p role="alert">{t('adminA.failed')}</p>}>
              <TripSection section={section} trip={trip} />
            </PanelBoundary>
          </section>
          <MobileWorkNav trip={trip} active={section === 'delivery' ? 'ship' : editable ? 'work'
            : section === 'deficit' ? 'buy' : section === 'picking' ? 'pick' : section === 'orders' ? 'entry' : 'work'} />
        </>;
      }}</VisibleTrip>
  </div>;
}
