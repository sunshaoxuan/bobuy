import { orderLabel, productSummary } from '../displayLabels';
import PriceDesk from "../components/PriceDesk";
import {OrderProductIdentity,OrderSpecification} from '../components/OrderProductIdentity';
import { Button, Card, Collapse, Select, Space, Table, Tag, Typography, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useState } from 'react';
import { api, merchantWorkflows, Order, OrderLine, Trip } from '../api';
import { useI18n } from '../i18n';
import MerchantDraftPanel from '../components/MerchantDraftPanel';
import MerchantAmendment from '../components/MerchantAmendment';
import OrderReassignmentForm from '../components/OrderReassignmentForm';

const { Text } = Typography;

const statusOptions = ['NEW', 'CONFIRMED', 'PURCHASED', 'DELIVERED', 'SETTLED', 'CANCELLED'] as const;

export default function Orders() {
  const { t } = useI18n();
  const [trips, setTrips] = useState<Trip[]>([]);
  const [orders, setOrders] = useState<Order[]>([]);
  const [selectedTripId, setSelectedTripId] = useState<number | null>(null);
  const [bulkUpdating, setBulkUpdating] = useState<string | null>(null);

  const refreshOrders = async (tripId?: number | null) => {
    const refreshed = tripId === -1 ? await api.unassignedOrders() : await api.orders(typeof tripId === 'number' ? tripId : undefined);
    setOrders(refreshed);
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
      render: (_value,record) => <OrderSpecification line={record}/>
    },
    {
      title: t('orders.lines.quantity'), align: 'right',
      onCell: () => ({ className: 'line-figure', 'data-label': t('orders.lines.quantity') }),
      dataIndex: 'quantity'
    },
    {
      title: t('orders.lines.unit_price'), align: 'right',
      onCell: () => ({ className: 'line-figure', 'data-label': t('orders.lines.unit_price') }),
      dataIndex: 'unitPrice',
      render: (value) => (typeof value === 'number' ? value.toFixed(2) : '0.00')
    },
    {
      title: t('orders.lines.total'), align: 'right',
      onCell: () => ({ className: 'line-figure', 'data-label': t('orders.lines.total') }),
      render: (_value, record) => {
        const total = (record.unitPrice ?? 0) * (record.quantity ?? 0);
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

  const selectedTrip = trips.find((trip) => trip.id === selectedTripId);
  const settlementFrozen = Boolean(selectedTrip?.settlementFrozen);
  const bulkDisabled = typeof selectedTripId !== 'number' || selectedTripId < 0 || orders.length === 0 || settlementFrozen;
  const today = new Date().toISOString().slice(0, 10);
  const destinations = trips.filter((trip) => trip.id !== selectedTripId && trip.status === 'PUBLISHED' && trip.deliveryDate >= today)
    .map((trip) => ({id: trip.id, label: `${trip.deliveryArea} · ${trip.deliveryDate}`}));

  const orderPanels = orders.map((order,i) => ({
    key: order.businessId,
    label: (
      <div style={{ display: 'flex', justifyContent: 'space-between', width: '100%', alignItems: 'center', flexWrap: 'wrap', rowGap: 8, columnGap: 12 }}>
        <div>
          <Text strong style={{overflowWrap:'anywhere'}}>{orderLabel(order,i,t('support.order'))}</Text>
        </div>
        <div style={{ display: 'flex', gap: 12, alignItems: 'center', flexWrap: 'wrap' }}>
          <Text>
            {t('orders.header.total')}: {order.totalAmount?.toFixed(2)}
          </Text>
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
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12, flexWrap: 'wrap', rowGap: 8, columnGap: 12 }}>
            <Text type="secondary">{t('orders.header.payment_status')}</Text>
            <Tag color="blue">{t(`enum.payment_status.${order.paymentStatus ?? 'UNPAID'}`)}</Tag>
          </div>
        {order.status !== "CANCELLED" && <PriceDesk key={order.id} order={order} label={orderLabel(order,i,t('support.order'))}/>}
        {order.status !== 'SETTLED' && order.status !== 'CANCELLED' && <OrderReassignmentForm
          order={{id: order.id, businessId: order.businessId, bound: order.bound === true, lines: (order.lines ?? []).filter(line => line.id != null).map(line => ({id: line.id as number, itemName: productSummary(line), quantity: line.quantity, unitPrice: line.unitPrice}))}}
          trips={destinations} busy={bulkUpdating !== null}
          onSubmit={async (input) => {
            await merchantWorkflows.reassignOrder(order.id, input);
            message.success(t('orders.reassign_done'));
            await refreshOrders(selectedTripId);
            await refreshTrips();
          }}/>}
        {selectedTripId===order.tripId && <MerchantAmendment label={orderLabel(order,i,t('support.order'))} order={order} refresh={()=>refreshOrders(selectedTripId)}/>}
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
  }));

  return (
    <div className="page-card">
      <h1 className="section-title" data-testid="orders-title">{t('orders.title')}</h1>
      <Text className="helper-text">{t('orders.helper')}</Text>

      <Card style={{ marginTop: 16, marginBottom: 24 }} bordered={false} title={t('orders.trip.title')}>
        <div className="order-context">
          <div className="order-trip-choice">
            <Text type="secondary">{t('orders.trip.select.label')}</Text>
            <div>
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
            </div>
          </div>
          {selectedTrip ? (
            <div className="order-trip-facts">
              <div>
                <Text type="secondary">{t('orders.trip.delivery_area')}</Text>
                <div>{selectedTrip.deliveryArea}</div>
              </div>
              <div>
                <Text type="secondary">{t('orders.trip.delivery_date')}</Text>
                <div>{selectedTrip.deliveryDate}</div>
              </div>
              <div>
                <Text type="secondary">{t('orders.trip.status')}</Text>
                <div><Tag color="blue">{t(`enum.trip_status.${selectedTrip.status}`)}</Tag></div>
              </div>
              <div>
                <Text type="secondary">{t('orders.trip.freeze_status')}</Text>
                <div>
                  {settlementFrozen ? <Tag color="red">{selectedTrip.status==='CANCELLED'?t('enum.trip_status.CANCELLED'):selectedTrip.settlementFreezeStage}</Tag> : <Tag color="green">{t('orders.trip.freeze_active')}</Tag>}
                </div>
              </div>
              <div>
                <Text type="secondary">{t('orders.trip.actions.title')}</Text>
                <div>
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
                </div>
              </div>
            </div>
          ) : (
            <p className="work-empty">{t('table.empty')}</p>
          )}
        </div>
      </Card>

      <MerchantDraftPanel trips={trips} selectedTripId={selectedTripId} onSubmitted={id=>{setSelectedTripId(id);void refreshOrders(id);}}/>

      <Card bordered={false} title={t('orders.list.title')}>
        {orders.length === 0 ? (
          <p className="work-empty">{t('table.empty')}</p>
        ) : (
          <Collapse items={orderPanels} defaultActiveKey={orders[0]?.businessId} />
        )}
      </Card>
    </div>
  );
}
