import { useEffect, useState } from 'react';
import { Button } from 'antd';
import { authorizedFetch } from '../api';
import type { Locale } from '../i18n';
import { currentOwner } from '../merchantOperation';
import { DeliveryList } from './DeliveryList';
import './overview.css';

type Address = {
  contactName: string | null;
  postalCode: string | null;
  countryRegion: string | null;
  city: string | null;
  addressLine: string | null;
  snapshotAreaCode: string | null;
};

type Row = {
  businessId: string;
  address: Address | null;
  check: 'MISSING_ADDRESS' | 'CHECK_AREA' | 'MATCHED';
  mode: 'PICKUP' | 'HELD' | 'UNKNOWN' | 'DELIVERY';
  deliveryStatus: 'PENDING_DELIVERY' | 'READY_FOR_DELIVERY' | 'DELIVERING' | 'DELIVERED' | null;
  candidates: string[];
  deliveryIds: string[];
};

type Overview = { tripId: string; orders: Row[]; deliveryIds: string[] };
type Props = { tripId: string | number; locale: Locale };

const labels = {
  'zh-CN': {
    noContact: '未填写联系人', title: '自送核对', orders: '订单', review: '地址待核', visits: '已核实配送次数', candidate: '候选区域',
    MISSING_ADDRESS: '待补地址', CHECK_AREA: '待核区域', MATCHED: '区域相符',
    PICKUP: '自取', HELD: '留货', UNKNOWN: '配送次数待核', DELIVERY: '实际配送次数',
    PENDING_DELIVERY: '待配送', READY_FOR_DELIVERY: '备妥', DELIVERING: '配送中', DELIVERED: '已送达',
    loading: '正在加载', empty: '本行程暂无订单', denied: '无权查看此行程', error: '加载失败', retry: '重试'
  },
  'zh-TW': {
    noContact: '未填寫聯絡人', title: '自送核對', orders: '訂單', review: '地址待核', visits: '已核實配送次數', candidate: '候選區域',
    MISSING_ADDRESS: '待補地址', CHECK_AREA: '待核區域', MATCHED: '區域相符',
    PICKUP: '自取', HELD: '留貨', UNKNOWN: '配送次數待核', DELIVERY: '實際配送次數',
    PENDING_DELIVERY: '待配送', READY_FOR_DELIVERY: '備妥', DELIVERING: '配送中', DELIVERED: '已送達',
    loading: '正在載入', empty: '本行程暫無訂單', denied: '無權查看此行程', error: '載入失敗', retry: '重試'
  },
  'ja-JP': {
    noContact: '連絡先未登録', title: '自社配送の確認', orders: '注文', review: '住所の確認が必要', visits: '確認済みの配送回数', candidate: '地域の候補',
    MISSING_ADDRESS: '住所が不完全', CHECK_AREA: '地域の確認が必要', MATCHED: '地域が一致',
    PICKUP: '店頭受取', HELD: '取り置き', UNKNOWN: '配送回数は未確認', DELIVERY: '配送回数',
    PENDING_DELIVERY: '配送待ち', READY_FOR_DELIVERY: '準備完了', DELIVERING: '配送中', DELIVERED: '配達済み',
    loading: '読み込み中', empty: '今回の注文はありません', denied: '閲覧権限がありません', error: '読み込みに失敗しました', retry: '再試行'
  },
  'en-US': {
    noContact: 'No contact provided', title: 'Merchant delivery', orders: 'Orders', review: 'Addresses to check', visits: 'Verified deliveries', candidate: 'Possible areas',
    MISSING_ADDRESS: 'Address incomplete', CHECK_AREA: 'Check area', MATCHED: 'Area matches',
    PICKUP: 'Pickup', HELD: 'On hold', UNKNOWN: 'Delivery count unverified', DELIVERY: 'Deliveries',
    PENDING_DELIVERY: 'Pending', READY_FOR_DELIVERY: 'Ready', DELIVERING: 'In transit', DELIVERED: 'Delivered',
    loading: 'Loading', empty: 'No orders for this trip', denied: 'You cannot view this trip', error: 'Could not load orders', retry: 'Retry'
  }
};

export function SelfDeliveryOverview(props: Props) {
  const owner = currentOwner();
  const fallback = <TripOverview key={props.tripId} {...props} />;
  return owner ? <DeliveryList key={owner + '/' + props.tripId} owner={owner} trip={Number(props.tripId)}
    locale={props.locale} fallback={fallback} /> : fallback;
}

function TripOverview({ tripId, locale }: Props) {
  const t = labels[locale];
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<Overview | 'loading' | 'denied' | 'error'>('loading');
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    async function load() {
      const response = await authorizedFetch('/api/merchant/trips/' + encodeURIComponent(tripId) + '/self-delivery',
        { signal, cache: 'no-store' });
      if (response.status === 403 || response.status === 401) return 'denied' as const;
      if (!response.ok) throw new Error();
      const { data } = await response.json() as { data: Overview };
      if (data.tripId !== String(tripId)) throw new Error();
      return data;
    }
    load().then(data => { if (!signal.aborted) setResult(data); })
      .catch(() => { if (!signal.aborted) setResult('error'); });
    return () => controller.abort();
  }, [tripId, attempt]);

  const needsAddress = (row: Row) => row.mode !== 'PICKUP' && row.mode !== 'HELD';
  return <section className="self-delivery" lang={locale}>
    <h2>{t.title}</h2>
    {typeof result === 'string' ? <div role="status">{t[result]} {result === 'error' &&
      <Button onClick={() => { setResult('loading'); setAttempt(n => n + 1); }}>{t.retry}</Button>}</div>
      : result.orders.length === 0 ? <p>{t.empty}</p> : <>
        <div className="self-delivery-summary">
          <span>{t.orders} <b>{result.orders.length}</b></span>
          <span>{t.review} <b>{result.orders.filter(r => needsAddress(r) && r.check !== 'MATCHED').length}</b></span>
          <span>{t.visits} <b>{result.deliveryIds.length}</b></span>
        </div>
        {result.orders.map((row,i) => {
          const a = row.address;
          return <article key={row.businessId}>
            <div><strong>{String(i+1).padStart(2,'0')} · {a?.contactName?.trim() || t.noContact}</strong>
              <div>{needsAddress(row) && row.deliveryStatus && t[row.deliveryStatus]} {t[row.mode]} {row.mode === 'DELIVERY' && row.deliveryIds.length}</div>
            </div>
            {needsAddress(row) && <div>
              <strong className={row.check === 'MATCHED' ? '' : 'self-delivery-review'}>{t[row.check]} {a?.snapshotAreaCode}</strong>
              {a && <div>{[a.postalCode, a.countryRegion, a.city, a.addressLine].filter(Boolean).join(' ')}</div>}
              {row.check !== 'MATCHED' && row.candidates.length > 0 && <div>{t.candidate} {row.candidates.join(', ')}</div>}
            </div>}
          </article>;
        })}
      </>}
  </section>;
}
