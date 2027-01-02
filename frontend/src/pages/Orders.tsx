import { tripFreezeNotice } from '../components/tripFreezeNotice';
import './Orders.css';
import { productSummary } from '../displayLabels';
import PriceDesk from "../components/PriceDesk";
import { OrderPayments, OrderPaymentStatus, useOrderPayments } from '../statements/OrderPayments';
import SettlementEntry from '../statements/SettlementEntry';
import {OrderProductIdentity,OrderSpecification} from '../components/OrderProductIdentity';
import { Button, Card, Collapse, Select, Space, Table, Tag, Typography, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useRef, useState, type ComponentProps } from 'react';
import { api, merchantWorkflows, Order, OrderLine, Trip } from '../api';
import { useI18n } from '../i18n';
import {currentOwner} from '../merchantOperation';
import {PricingCounts} from '../components/PricingCounts';
import {pricingLabels,draftOrdersChanged,type TripPricing} from '../components/draftPricing';
import {tripPricing} from '../components/multiDraftApi';
import MerchantDraftPanel from '../components/MerchantDraftPanel';
import MerchantAmendment from '../components/MerchantAmendment';
import OrderReassignmentForm from '../components/OrderReassignmentForm';

const { Text } = Typography;

const snapshotLabels = {
  'zh-CN': {total:'下单时总额', unit:'下单时单价', subtotal:'下单时小计', note:'下单金额仅供参考，最终应收以账单为准。'},
  'zh-TW': {total:'下單時總額', unit:'下單時單價', subtotal:'下單時小計', note:'下單金額僅供參考，最終應收以帳單為準。'},
  'en-US': {total:'Total at order time', unit:'Unit price at order time', subtotal:'Subtotal at order time', note:'For reference only. See the bill for the final amount due.'},
  'ja-JP': {total:'注文時の合計', unit:'注文時の単価', subtotal:'注文時の小計', note:'注文時の金額は参考値です。確定金額は請求書でご確認ください。'}
};

const statusOptions = ['NEW', 'CONFIRMED', 'PURCHASED', 'DELIVERED', 'SETTLED', 'CANCELLED'] as const;

function TripAdjustment(props:ComponentProps<typeof OrderReassignmentForm>) {
  const {t}=useI18n();
  const {data}=useOrderPayments() ?? {};
  const [expanded,setExpanded]=useState(false);
  const id=props.order.id;
  // The legacy move endpoint excludes submitted versioned drafts, even before collection.
  if (data?.lines.some(line=>line.orderId===id && line.shortage!=null) ||
      data?.statements.bills.some(bill=>bill.shares.some(share=>share.orderId===id))) return null;
  return <div style={{marginBlock:'8px 12px'}}>
    <Button aria-expanded={expanded} disabled={props.busy} onClick={()=>setExpanded(!expanded)}
      style={{minHeight:44,height:'auto',borderRadius:8,whiteSpace:'normal'}}>
      {t(expanded?'common.cancel':'orders.reassign')}
    </Button>
    {expanded && <div style={{marginTop:8}}>
      <OrderReassignmentForm {...props} onSubmit={async input=>{
        await props.onSubmit(input);
        setExpanded(false);
      }}/>
    </div>}
  </div>;
}

export default function Orders() {
  const { t,locale } = useI18n();
  const labels=pricingLabels[locale];
  const snapshot=snapshotLabels[locale];
  const [summary,setSummary]=useState<TripPricing>();
  const [failedTrip,setFailedTrip]=useState<number>();
  const generation=useRef(0);
  const [trips, setTrips] = useState<Trip[]>([]);
  const [orders, setOrders] = useState<Order[]>([]);
  const [selectedTripId, setSelectedTripId] = useState<number | null>(null);
  const [bulkUpdating, setBulkUpdating] = useState<string | null>(null);

  const refreshOrders = async (tripId?: number | null) => {
    const ticket=++generation.current;
    setFailedTrip(undefined);
    setSummary(undefined);
    if(tripId && tripId>0){
      void tripPricing(currentOwner(),tripId).then(data=>{
        if(ticket!==generation.current)return;
        if(data.tripId!==tripId || !Array.isArray(data.orders))throw new Error();
        setSummary(data);
      }).catch(()=>{if(ticket===generation.current)setFailedTrip(tripId);});
    }
    const refreshed = tripId === -1 ? await api.unassignedOrders() : await api.orders(typeof tripId === 'number' ? tripId : undefined);
    if(ticket===generation.current)setOrders(refreshed);
  };

  const refreshTrips = async () => {
    const refreshed = await api.trips();
    setTrips(refreshed);
    if (refreshed.length === 0) {
      setSelectedTripId(null);
      return;
    }
    if (!refreshed.some((trip) => trip.id === selectedTripId)) {
      setSelectedTripId(refreshed[0].id);
    }
  };

  const handleStatusChange = async (orderId: number, newStatus: string, currentStatus: string) => {
    if (newStatus === currentStatus) {
      return;
    }
    try {
      await api.updateOrderStatus(orderId, newStatus);
      message.success(t('orders.status.updated'));
      await refreshOrders(selectedTripId);
      await refreshTrips();
    } catch {
      // Errors are surfaced in the API layer.
    }
  };

  const handleBulkStatusUpdate = async (targetStatus: string) => {
    if (typeof selectedTripId !== 'number' || bulkUpdating) {
      return;
    }
    try {
      setBulkUpdating(targetStatus);
      await api.bulkUpdateTripOrderStatus(selectedTripId, targetStatus);
      message.success(t('orders.bulk_status.updated'));
      await refreshOrders(selectedTripId);
      await refreshTrips();
    } catch {
      // Errors are surfaced in the API layer.
    } finally {
      setBulkUpdating(null);
    }
  };

  const lineColumns: ColumnsType<OrderLine> = [
    {
      title: t('orders.lines.item_name'),
      dataIndex: 'itemName',
      render: (_value,record)=><OrderProductIdentity line={record}/>
    },
    {
      title: t('orders.lines.spec'),
      dataIndex: 'spec',
      render: (_value,record) => {
        const spec = record.specifications?.[locale] || record.specifications?.['ja-JP'] || record.spec;
        return spec?.trim() && !/^[-—]+$/.test(spec.trim()) ? <OrderSpecification line={record}/> : null;
      }
    },
    {
      title: t('orders.lines.quantity'), align: 'right',
      onCell: () => ({ className: 'line-figure', 'data-label': t('orders.lines.quantity') }),
      dataIndex: 'quantity'
    },
    {
      title: snapshot.unit, align: 'right',
      onCell: () => ({ className: 'line-figure', 'data-label': snapshot.unit }),
      dataIndex: 'unitPrice',
      render: (value) => (typeof value === 'number' ? value.toFixed(2) : labels.incomplete)
    },
    {
      title: snapshot.subtotal, align: 'right',
      onCell: () => ({ className: 'line-figure', 'data-label': snapshot.subtotal }),
      render: (_value, record) => {
        if(record.unitPrice==null || record.quantity==null)return labels.incomplete;
        const total = record.unitPrice * record.quantity;
        return total.toFixed(2);
      }
    }
  ];

  useEffect(() => {
    refreshTrips();
  }, []);

  useEffect(() => {
    if (selectedTripId === null && trips.length === 0) {
      return;
    }
    refreshOrders(selectedTripId);
  }, [selectedTripId, trips]);

  useEffect(()=>{
    function created(event:Event){
      if((event as CustomEvent).detail===selectedTripId)void refreshOrders(selectedTripId);
    }
    draftOrdersChanged.addEventListener('created',created);
    return ()=>draftOrdersChanged.removeEventListener('created',created);
  },[selectedTripId]);
  const pricing=summary?.tripId===selectedTripId?summary:undefined;
  const counts=new Map(pricing?.orders.map(item=>[item.orderId,item]));
  const selectedTrip = trips.find((trip) => trip.id === selectedTripId);
  const settlementFrozen = Boolean(selectedTrip?.settlementFrozen);
  const freezeNotice = tripFreezeNotice(locale, selectedTrip?.settlementFreezeStage, settlementFrozen,
    Boolean(selectedTrip?.settlementFreezeReason));
  const bulkDisabled = typeof selectedTripId !== 'number' || selectedTripId < 0 || orders.length === 0 || settlementFrozen;
  const today = new Date().toISOString().slice(0, 10);
  const destinations = trips.filter((trip) => trip.id !== selectedTripId && !trip.settlementFrozen && trip.status === 'PUBLISHED' && trip.deliveryDate >= today)
    .map((trip) => ({id: trip.id, label: `${trip.deliveryArea} · ${trip.deliveryDate}`}));

  const orderPanels = orders.map((order,i) => {
    const customer = order.merchantCustomerAlias?.trim() || (order as Order & {customerName?: string}).customerName?.trim();
    const lines = order.lines ?? [];
    const items = lines.map(line => {
      const name = productSummary(line, line.names?.[locale]);
      return `${name || t('orders.lines.item_name')} × ${line.quantity}`;
    });
    const number = `${t('support.order')} · ${i+1}`;
    const label = [customer, items[0], number].filter(Boolean).join(' · ');
    return {
      key: order.businessId,
      label: (
        <div className="order-overview">
          <div className="order-identity">
            <Text type="secondary">{number}</Text>
            {customer && <Text strong>{customer}</Text>}
            {items.slice(0,2).map((item,index) => <Text key={index} strong>{item}</Text>)}
            {items.length > 2 && <Text type="secondary">…</Text>}
          </div>
          <div style={{ display: 'flex', gap: 12, alignItems: 'center', flexWrap: 'wrap' }}>
            <Text>
              {snapshot.total}: {order.lines?.some(line=>line.unitPrice==null) ? labels.incomplete : order.totalAmount?.toFixed(2)??labels.incomplete}
            </Text>
            {counts.has(order.id) && <PricingCounts counts={counts.get(order.id)!}/>}
            <Tag color="gold">{t(`enum.order_status.${order.status}`)}</Tag>
            {order.held&&<Tag color="orange">{t('workflow.held')}</Tag>}
          </div>
        </div>
      ),
      children: (
        <div>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12, flexWrap: 'wrap', rowGap: 8, columnGap: 12 }}>
            <Text type="secondary">{t('orders.header.status')}</Text>
                <Select
                  value={order.status}
                  onChange={(newStatus) => handleStatusChange(order.id, newStatus, order.status)}
                  options={statusOptions.map((status) => ({ value: status, label: t(`enum.order_status.${status}`) }))}
                  disabled={order.status === 'SETTLED' || order.status === 'CANCELLED' || settlementFrozen || order.held}
                  style={{ width: 160 }}
                />
            </div>
          <OrderPaymentStatus order={order}/>
          <Typography.Paragraph type="secondary">{snapshot.note}</Typography.Paragraph>
          {order.status !== "CANCELLED" && <PriceDesk key={order.id} order={order} label={label}/>}
          <SettlementEntry order={order} trip={selectedTrip} label={label}/>
          {order.status !== 'SETTLED' && order.status !== 'CANCELLED' && !counts.has(order.id)
            && (!settlementFrozen || selectedTrip?.status==='CANCELLED')
            && (order.tripId!=null ? order.tripId===selectedTripId : selectedTripId===-1 && destinations.length>0)
            && <TripAdjustment key={"move:"+order.id}
            order={{id: order.id, businessId: order.businessId, bound: order.bound === true, lines: (order.lines ?? []).filter(line => line.id != null).map(line => ({id: line.id as number, itemName: productSummary(line), quantity: line.quantity, unitPrice: line.unitPrice}))}}
            trips={destinations} busy={bulkUpdating !== null}
            onSubmit={async (input) => {
              await merchantWorkflows.reassignOrder(order.id, input);
              message.success(t('orders.reassign_done'));
              await refreshOrders(selectedTripId);
              await refreshTrips();
            }}/>}
          {selectedTripId===order.tripId && <MerchantAmendment label={label} order={order} refresh={()=>refreshOrders(selectedTripId)}/>}
          <Table<OrderLine>
            dataSource={order.lines}
            rowKey={(record) => record.id ?? `${record.skuId}-${record.spec ?? 'default'}`}
            columns={lineColumns}
            pagination={false}
            locale={{ emptyText: t('table.empty') }}
            className="order-lines" tableLayout="fixed"
          />
        </div>
      )
    };
  });

  return (
    <div className="page-card orders-page">
      <header className="orders-heading">
        <h1 className="section-title" data-testid="orders-title">{t('nav.orders')}</h1>
        <MerchantDraftPanel orders={orders} trips={trips} selectedTripId={selectedTripId} onSubmitted={id=>{setSelectedTripId(id);void refreshOrders(id);}}/>
      </header>
      <div className="orders-scope">
        <Select
          aria-label={t('orders.trip.select.label')} value={selectedTripId ?? undefined}
          onChange={(value) => setSelectedTripId(value)}
          placeholder={t('orders.trip.select.placeholder')}
          options={[{value: -1, label: t('orders.no_trip')}, ...trips.map((trip) => ({
            value: trip.id,
            label: `${trip.deliveryArea} · ${trip.deliveryDate}`
          }))]}
          style={{ width: '100%' }}
        />
        {selectedTrip && <>
          <Tag color="blue">{t(`enum.trip_status.${selectedTrip.status}`)}</Tag>
          {freezeNotice
            ? <Tag color="red" style={{whiteSpace:'normal'}}>{freezeNotice}</Tag>
            : <Tag color="green">{t('orders.trip.freeze_active')}</Tag>}
          {pricing && pricing.orders.length>0 && <PricingCounts counts={pricing} trip/>}
          {failedTrip===selectedTripId && <div role="status">{labels.failed}</div>}
          {orders.length>0 && <details key={selectedTrip.id} className="orders-bulk">
            <summary>{t('orders.trip.actions.title')}</summary>
            <Space wrap>
              <Button
                onClick={() => handleBulkStatusUpdate('CONFIRMED')}
                disabled={bulkDisabled || bulkUpdating !== null}
                loading={bulkUpdating === 'CONFIRMED'}
              >
                {t('orders.trip.actions.confirm_all')}
              </Button>
              <Button
                onClick={() => handleBulkStatusUpdate('PURCHASED')}
                disabled={bulkDisabled || bulkUpdating !== null}
                loading={bulkUpdating === 'PURCHASED'}
              >
                {t('orders.trip.actions.mark_purchased')}
              </Button>
              <Button
                onClick={() => handleBulkStatusUpdate('DELIVERED')}
                disabled={bulkDisabled || bulkUpdating !== null}
                loading={bulkUpdating === 'DELIVERED'}
              >
                {t('orders.trip.actions.mark_delivered')}
              </Button>
            </Space>
          </details>}
        </>}
      </div>

      <Card className="orders-list" bordered={false} title={t('orders.list.title')}>
        {orders.length === 0 ? (
          <p className="work-empty">{t('table.empty')}</p>
        ) : (
          <OrderPayments trip={selectedTrip} orders={orders}>
            <Collapse items={orderPanels} />
          </OrderPayments>
        )}
      </Card>
    </div>
  );
}
