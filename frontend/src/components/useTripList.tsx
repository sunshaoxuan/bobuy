import { Alert, Button, Modal } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { api, type Trip } from '../api';
import { useI18n } from '../i18n';
import TripCancellationPanel from './TripCancellationPanel';
import './trip-list.css';

export function useTripList(listDeleted = false, onFilter?: (deleted: boolean) => void) {
  const { t } = useI18n();
  const [trips, setTrips] = useState<Trip[]>([]);
  const [deleted, setDeleted] = useState(listDeleted);
  const [loading, setLoading] = useState(true);
  const [failed, setFailed] = useState(false);
  const [cancelling, setCancelling] = useState<Trip>();
  const [target, setTarget] = useState<Trip>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const generation = useRef(0);

  async function refresh(showDeleted = deleted) {
    const request = ++generation.current;
    setDeleted(showDeleted);
    setLoading(true);
    setFailed(false);
    setTrips([]);
    try {
      const rows = await (showDeleted ? api.deletedTrips() : api.trips());
      if (request === generation.current) setTrips(rows);
    } catch {
      if (request === generation.current) setFailed(true);
    } finally {
      if (request === generation.current) setLoading(false);
    }
  }
  useEffect(() => { void refresh(listDeleted); }, [listDeleted]);

  async function confirm() {
    if (!target || busy) return;
    setBusy(true);
    setError('');
    try {
      if (deleted) await api.restoreTrip(target.id);
      else await api.deleteTrip(target.id);
      setTarget(undefined);
      await refresh();
    } catch (reason) {
      setError((reason as Error).message);
    } finally {
      setBusy(false);
    }
  }

  const label = t(deleted ? 'tripNav.restore' : 'tripNav.delete');
  const actions = (trip: Trip) => {
    const active = ['PUBLISHED', 'IN_PROGRESS'].includes(trip.status);
    const ended = ['CANCELLED', 'COMPLETED', 'SETTLED'].includes(trip.status);
    return <>
      {!deleted && (active || trip.status === 'CANCELLED') &&
        <Button danger={active} onClick={() => setCancelling(trip)}>
          {t(active ? 'workflow.cancel_trip' : 'workflow.cancellation_record')}
        </Button>}
      {ended && <Button className="trip-visibility" danger={!deleted}
        onClick={() => { setError(''); setTarget(trip); }}>{label}</Button>}
    </>;
  };
  const filter = <Button className="trip-trash-filter" aria-pressed={deleted} disabled={loading}
    onClick={() => onFilter ? onFilter(!deleted) : void refresh(!deleted)}>{t('tripNav.deleted')}</Button>;
  const dialogs = <>
    {failed && <Alert type="error" message={t('errors.request_failed')}
      action={<Button onClick={() => void refresh()}>{t('tripNav.retry')}</Button>}/>}
    {cancelling && <TripCancellationPanel key={cancelling.id} trip={cancelling} trips={trips}
      onDismiss={() => setCancelling(undefined)} onChanged={() => void refresh()}/>}
    {target && <Modal open title={label} wrapClassName="trip-confirm" closable={false}
      onCancel={() => { if (!busy) setTarget(undefined); }} onOk={confirm}
      confirmLoading={busy} cancelButtonProps={{disabled:busy, className:'trip-visibility-dismiss'}}
      afterOpenChange={open => { if (open) document.querySelector<HTMLButtonElement>('.trip-confirm .trip-visibility-dismiss')?.focus(); }} okButtonProps={{danger:!deleted}}
      cancelText={t('trips.form.cancel')} okText={label}>
      <strong>{target.deliveryDate} · {target.deliveryArea}</strong>
      <p>{t(deleted ? 'tripNav.restoreHint' : 'tripNav.deleteHint')}</p>
      {error && <Alert type="error" message={error}/>}
    </Modal>}
  </>;
  return { trips, deleted, loading, failed, refresh, actions, filter, dialogs };
}
