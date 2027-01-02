import { homeStatus } from '../homeStatus';
import { productSummary } from '../displayLabels';
import { Card, Table, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useState } from 'react';
import { api, Metrics, Order, Trip } from '../api';
import StatCard from '../components/StatCard';
import { useI18n } from '../i18n';

export default function Dashboard() {
  const { t, locale } = useI18n();
  const [metrics, setMetrics] = useState<Metrics | null>(null);
  const [trips, setTrips] = useState<Trip[]>([]);
  const [orders, setOrders] = useState<Order[]>([]);

  const tripColumns: ColumnsType<Trip> = [
    { title: t('dashboard.trips.delivery_area'), dataIndex: 'deliveryArea' },
    { title: t('dashboard.trips.delivery_date'), dataIndex: 'deliveryDate' },
    {
      title: t('dashboard.trips.status'),
      dataIndex: 'status',
      render: (status: Trip['status']) => <Tag color="blue">{t(homeStatus('trip', status))}</Tag>
    }
  ];

  const orderColumns: ColumnsType<Order> = [
    {
      title: t('dashboard.orders.item_name'),
      render: (_, record) => productSummary(record.lines?.[0]) || '-'
    },
    {
      title: t('dashboard.orders.quantity'), align: 'right',
      render: (_, record) => record.lines?.[0]?.quantity ?? t('common.unknown')
    },
    {
      title: t('dashboard.orders.amount'), align: 'right',
      dataIndex: 'totalAmount',
      render: (val, row) => Number.isFinite(val)
        ? [row.currency, val.toLocaleString(locale,{minimumFractionDigits:2,maximumFractionDigits:2})].filter(Boolean).join(' ')
        : t('common.unknown')
    },
    {
      title: t('dashboard.orders.status'),
      dataIndex: 'status',
      render: (status: Order['status']) => <Tag color="gold">{t(homeStatus('order', status))}</Tag>
    }
  ];

  useEffect(() => {
    api.metrics().then(setMetrics);
    api.trips().then(setTrips);
    api.orders().then(setOrders);
  }, []);

  return (
    <div className="page-card">
      <h1 className="section-title" data-testid="dashboard-title">{t('dashboard.title')}</h1>
      <div className="dashboard-grid">
        <StatCard
          label={t('dashboard.stats.active_users')}
          value={metrics ? String(metrics.users) : '--'}
          helper={t('dashboard.stats.active_users.helper')}
        />
        <StatCard
          label={t('dashboard.stats.active_trips')}
          value={metrics ? String(metrics.trips) : '--'}
          helper={t('dashboard.stats.active_trips.helper')}
        />
        <StatCard
          label={t('dashboard.stats.pending_orders')}
          value={metrics ? String(metrics.orders) : '--'}
          helper={t('dashboard.stats.pending_orders.helper')}
        />
        <StatCard
          label={t('dashboard.stats.gmv')}
          value={metrics ? `¥ ${metrics.gmV.toLocaleString(locale,{minimumFractionDigits:2,maximumFractionDigits:2})}` : '--'}
          helper={t('dashboard.stats.gmv.helper')}
        />
      </div>

      <div className="dashboard-lists">
        <section>
          <Card bordered={false} title={t('dashboard.trips.title')}>
            <Table<Trip>
              size="small"
              pagination={false}
              dataSource={trips}
              rowKey="id"
              columns={tripColumns}
              tableLayout="fixed"
            />
          </Card>
        </section>
        <section>
          <Card bordered={false} title={t('dashboard.orders.title')}>
            <Table<Order>
              size="small"
              pagination={false}
              dataSource={orders}
              rowKey="id"
              columns={orderColumns}
              tableLayout="fixed"
            />
          </Card>
        </section>
      </div>

      <Card className="dashboard-distribution" bordered={false}>
        <div className="section-title">{t('dashboard.status_distribution.title')}</div>
        {metrics?.orderStatusCounts && Object.keys(metrics.orderStatusCounts).length
          ? <dl>{Object.entries(metrics.orderStatusCounts).map(([status,count]) =>
              <div key={status}><dt>{t(homeStatus('order', status))}</dt><dd>{count}</dd></div>)}</dl>
          : <p className="work-empty">{metrics ? t('table.empty') : t('browse.loading')}</p>}
      </Card>
    </div>
  );
}
