import {customerLabels} from '../components/customerLabels';
import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Input, Modal } from 'antd';
import { CheckOutlined, EditOutlined, PlusOutlined, SearchOutlined } from '@ant-design/icons';
import { tripCustomers, type MerchantProfile, type TripView } from '../api';
import { useI18n } from '../i18n';
import { ProfileEditor } from './MerchantCustomers';

type Snapshot = { view: TripView; profiles: MerchantProfile[] };
type Props = Snapshot & {
  offline: boolean;
  refresh: () => Promise<Snapshot | undefined>;
  onJoined: () => void;
};

function openForClients({trip}: TripView) {
  return !trip.settlementFrozen && ['PUBLISHED', 'IN_PROGRESS'].includes(trip.status);
}

export default function TripClientPicker({view, profiles, offline, refresh, onJoined}: Props) {
  const {t} = useI18n();
  const [editing, setEditing] = useState<MerchantProfile | null>();
  const [savingProfile, setSavingProfile] = useState(false);
  const [query, setQuery] = useState('');
  const [selection, setSelection] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const running = useRef(false);
  const mounted = useRef(false);
  const active = openForClients(view);
  const members = new Set(view.members);
  const selected = new Set(selection.filter(id => !members.has(id)));
  const term = query.trim().toLowerCase();
  const names=customerLabels(profiles,t('purchase.customer'));
  const matches = profiles.filter(p => [names.get(p.id)!,String(p.profileNumber)].some(value => value.toLowerCase().includes(term)));

  const visible = failed
    ? [...matches.filter(p => selected.has(p.id)), ...matches.filter(p => !selected.has(p.id))]
    : matches;
  const action = busy ? t('tripNav.joining') : !selected.size ? t('tripNav.join')
    : t(failed ? 'tripNav.retryBatch' : 'tripNav.batch', {count: selected.size});

  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  useEffect(() => {
    const available = new Set(profiles.map(p => p.id));
    setSelection(ids => ids.filter(id => available.has(id) && !view.members.includes(id)));
  }, [profiles, view]);

  async function submit() {
    if (running.current || offline || !active || !selected.size) return;
    running.current = true;
    setBusy(true);
    try {
      // Reconcile uncertain writes (e.g. lost responses) before every retry.
      const latest = await refresh();
      if (!latest || !mounted.current || !openForClients(latest.view)) return;
      const queue = latest.profiles.filter(p => selected.has(p.id) && !latest.view.members.includes(p.id));
      const pending = new Set(queue.map(p => p.id));
      const api = tripCustomers(view.trip.id);
      async function worker() {
        while (mounted.current && navigator.onLine) {
          const profile = queue.shift();
          if (!profile) break;
          try {
            await api.join(profile.id);
            pending.delete(profile.id);
          } catch {
            // Keep this ID until a fresh membership read confirms the write.
          }
        }
      }
      await Promise.all([worker(), worker(), worker()]);
      if (!mounted.current) return;
      const result = await refresh();
      if (!mounted.current) return;
      result?.view.members.forEach(id => pending.delete(id));
      setSelection([...pending]);
      setFailed(pending.size > 0);
      if (pending.size) {
        setQuery('');
        window.scrollTo(0, 0);
      } else if (result) onJoined();
    } finally {
      running.current = false;
      setBusy(false);
    }
  }

  return <div className="trip-picker">
    <div className="picker-title">
      <h2>{t('tripNav.clients')} <small>{profiles.length}</small></h2>
      <Button type="text" icon={<PlusOutlined/>} disabled={busy || offline}
        onClick={() => setEditing(null)}>{t('customers.new')}</Button>
    </div>
    <div className="picker-trip">
      <strong>{view.trip.deliveryArea}</strong>
      <span>{view.trip.deliveryDate}</span>
      <span>{t('enum.trip_status.' + view.trip.status)}</span>
    </div>
    <div className="picker-tools">
      <Input type="search" prefix={<SearchOutlined/>} aria-label={t('tripNav.search')}
        placeholder={t('tripNav.search')} value={query} onChange={e => setQuery(e.target.value)}/>
      {active && <Button type="primary" disabled={!selected.size || offline || busy}
        onClick={submit} aria-busy={busy}>{action}</Button>}
    </div>
    {failed && !busy && selected.size > 0 && <Alert type="warning" message={t('tripNav.partial')}/>}
    <div className="picker-list">
      {!visible.length && <p>{t('table.empty')}</p>}
      {visible.map(profile => {
        const {id} = profile;
        const name=names.get(id)!;
        const joined = members.has(id);
        const checked = selected.has(id);
        return <div key={id} className="picker-row" data-selected={checked} data-joined={joined}>
          <label>
            <input type="checkbox" checked={checked || joined} disabled={joined || busy || !active}
              onChange={() => {
                setFailed(false);
                setSelection(ids => checked ? ids.filter(key => key !== id) : [...ids, id]);
              }}/>
            <span className="picker-check" aria-hidden="true">{(joined || checked) && <CheckOutlined/>}</span>
            <span className="picker-name"><strong>{name}</strong></span>
            {joined && <span className="picker-member">{t('tripNav.joined')}</span>}
          </label>
          <Button type="text" icon={<EditOutlined/>} disabled={busy || offline}
            aria-label={t('customers.edit') + ' · ' + name}
            onClick={() => setEditing(profile)}/>
        </div>;
      })}
    </div>
    {editing !== undefined && <Modal open centered footer={null} closable={false}
      maskClosable={!savingProfile} keyboard={!savingProfile}
      aria-label={t(editing ? 'customers.edit' : 'customers.new')} className="picker-modal merchant-customers"
      onCancel={() => setEditing(undefined)}>
      <ProfileEditor profile={editing} displayName={editing?names.get(editing.id):undefined} checkRevision onSavingChange={setSavingProfile} onCancel={() => setEditing(undefined)}
        onSaved={profile => {
          if (!mounted.current) return;
          setEditing(undefined);
          if (!editing) {
            setQuery(profile.alias);
            window.scrollTo(0, 0);
          }
          void refresh();
        }}/>
    </Modal>}
  </div>;
}
