import { homeStatus } from '../homeStatus';
import { Button, DatePicker, Form, Input, Space, Table, Tag, Tooltip, message } from 'antd';
import { CloseOutlined, EditOutlined, SaveOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import dayjs, { type Dayjs } from 'dayjs';
import MobileWorkNav, { workTarget } from './MobileWorkNav';
import { Link, useSearchParams } from 'react-router-dom';
import { useState } from 'react';
import { api, Trip } from '../api';
import { useI18n } from '../i18n';
import { useTripList } from '../components/useTripList';
import { RequestListButton } from '../components/RequestList';

type TripForm = { deliveryArea: string; deliveryDate: Dayjs; executionDate: Dayjs };

export default function Trips() {
  const { t } = useI18n();
  const [params, setParams] = useSearchParams();
  const page = Number(params.get('page'));
  const size = Number(params.get('size'));
  const setDeleted = (show: boolean) => {
    const next = new URLSearchParams(params);
    next.delete('page');
    if (show) next.set('deleted', '1');
    else next.delete('deleted');
    setParams(next);
  };
  const { trips, loading, refresh, filter, actions, dialogs, deleted } = useTripList(params.get('deleted') === '1', setDeleted);
  const [submitting, setSubmitting] = useState(false);
  const [editingId, setEditingId] = useState<number | null>(null);
  const [form] = Form.useForm<TripForm>();

  const cancelEdit = () => { setEditingId(null); form.resetFields(); };
  const handleSubmit = async (values: TripForm) => {
    if (submitting) return;
    setSubmitting(true);
    try {
      const payload = { deliveryArea: values.deliveryArea.trim(), deliveryDate: values.deliveryDate.format('YYYY-MM-DD'), executionDate: values.executionDate.format('YYYY-MM-DD') };
      if (editingId !== null) await api.updateTrip(editingId, payload);
      else await api.createTrip(payload);
      message.success(t(editingId !== null ? 'trips.form.updated' : 'trips.form.success'));
      cancelEdit();
      if (deleted) setDeleted(false);
      else await refresh(false);
    } catch { /* The API layer reports request failures. */ }
    finally { setSubmitting(false); }
  };

  const columns: ColumnsType<Trip> = [
    { title: t('trips.table.delivery_area'), dataIndex: 'deliveryArea', render: (area: string, trip) => deleted ? <span className="trip-deleted-area">{area}</span> :
      <div className="trip-links">
        <Link to={{ pathname: `/admin/trips/${trip.id}`, search: params.toString() }}>{area}</Link>
        {!trip.settlementFrozen && ['PUBLISHED', 'IN_PROGRESS'].includes(trip.status) &&
          <Link className="trip-mobile-open" to={workTarget(params, 'buy', trip)}>{t('nav.procurement')}</Link>}
      </div> },
    { title: t('trips.table.delivery_date'), dataIndex: 'deliveryDate', width: 150, onCell: () => ({ 'data-label': t('trips.table.delivery_date'), className: 'trip-date' }) },
    { title: t('trips.table.execution_date'), dataIndex: 'executionDate', width: 150, onCell: () => ({ 'data-label': t('trips.table.execution_date'), className: 'trip-date' }) },
    { title: t('trips.table.status'), dataIndex: 'status', width: 150,
      render: (status: string) => <Tag color={status === 'SETTLED' ? 'green' : 'blue'}>{t(homeStatus('trip', status))}</Tag> },
    { title: t('trips.table.actions'), width: 180,
      render: (_: unknown, trip) => <div className="trip-row-actions">{!deleted && <Tooltip title={t('trips.form.edit')}><Button icon={<EditOutlined />} aria-label={t('trips.form.edit')}
        disabled={submitting || trip.settlementFrozen} onClick={() => {
          setEditingId(trip.id);
          form.setFieldsValue({ deliveryArea: trip.deliveryArea, deliveryDate: dayjs(trip.deliveryDate), executionDate: dayjs(trip.executionDate) });
          form.getFieldInstance('deliveryArea')?.focus();
          document.querySelector('.trip-editor')?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
        }} /></Tooltip>}
        {actions(trip)}
      </div> }
  ];

  return <div className="page-card">
    {dialogs}
    <h1 className="section-title" data-testid="trips-title">{t('trips.title')}</h1>
    <section className="trip-editor">
      <h2 className="trip-editor-heading">{t(editingId !== null ? 'trips.form.edit' : 'trips.form.create')}</h2>
      <Form className="trip-form-grid" form={form} layout="vertical" onFinish={handleSubmit} disabled={submitting}
        onValuesChange={(changed, values) => {
          if (editingId === null && changed.deliveryDate && !form.isFieldTouched('executionDate')) {
            form.setFieldValue('executionDate', values.deliveryDate);
          }
        }}>
        <Form.Item className="trip-area-field" label={t('trips.form.delivery_area.label')} name="deliveryArea"
          rules={[{ required: true, whitespace: true, message: t('trips.form.delivery_area.required') }, { max: 255 }]}>
          <Input.TextArea autoSize={{ minRows: 2, maxRows: 12 }} maxLength={255} placeholder={t('trips.form.delivery_area.placeholder')} />
        </Form.Item>
        <Form.Item label={t('trips.form.delivery_date.label')} name="deliveryDate"
          rules={[{ required: true, message: t('trips.form.delivery_date.required') }]}>
          <DatePicker style={{ width: '100%' }} placeholder={t('trips.form.delivery_date.placeholder')} />
        </Form.Item>
        <Form.Item label={t('trips.form.execution_date.label')} name="executionDate"
          rules={[{ required: true, message: t('trips.form.execution_date.required') }]}>
          <DatePicker style={{ width: '100%' }} placeholder={t('trips.form.execution_date.placeholder')} />
        </Form.Item>
        <div className="trip-form-actions"><Space wrap>
          {editingId !== null && <Button icon={<CloseOutlined />} onClick={cancelEdit}>{t('trips.form.cancel')}</Button>}
          <Button type="primary" icon={<SaveOutlined />} htmlType="submit" loading={submitting} data-testid="trips-submit">
            {t(editingId !== null ? 'trips.form.save' : 'trips.form.submit')}
          </Button>
        </Space></div>
      </Form>
    </section>
    <section className="trip-list-section">
      <div className="trip-list-heading"><h2>{t('trips.list.title')}</h2><span>{t('admin.trip_count', { count: trips.length })}</span>{filter}<RequestListButton /></div>
      <Table<Trip> className="regional-trips-table" loading={loading} dataSource={trips} rowKey="id" columns={columns}
        pagination={{ hideOnSinglePage: true, current: Number.isSafeInteger(page) && page > 0 ? page : 1,
          pageSize: [10, 20, 50, 100].includes(size) ? size : 10,
          onChange: (current, pageSize) => {
            const next = new URLSearchParams(params);
            next.set('page', String(current));
            next.set('size', String(pageSize));
            setParams(next);
          } }}
        locale={{ emptyText: t('table.empty') }} scroll={{ x: 710 }} />
    </section>
    {!deleted && trips.length > 0 && <MobileWorkNav active="work" />}
  </div>;
}
