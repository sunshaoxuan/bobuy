import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Form, InputNumber, Modal, Select, Spin, Tag, message } from 'antd';
import { useSearchParams } from 'react-router-dom';
import { merchantWorkflows, tripCustomers, type MerchantProfile,
  type OrderLine, type TripChoice, type TripEntry, type TripView } from '../api';
import { localizedContent, useI18n } from '../i18n';
import { usePollingTask } from '../hooks/usePollingTask';
import ProcurementDashboard from '../components/ProcurementDashboard';
import { ProfileEditor } from './MerchantCustomers';
import { tripGroups, type Person } from './tripGroups';
import { useTripList } from '../components/useTripList';
import './mobile-trip.css';

const tabs = ['trips','clients','people','items','manage'] as const;
type Tab = typeof tabs[number];
const transitions:Record<string,string[]> = {
  NEW:['CONFIRMED','CANCELLED'], CONFIRMED:['PURCHASED','CANCELLED'],
  PURCHASED:['DELIVERED'], DELIVERED:['SETTLED']
};

export default function MobileTrip() {
  const { t } = useI18n();
  const [params,setParams] = useSearchParams();
  const { trips, deleted, loading, failed, filter, dialogs, actions } = useTripList();
  const id = Number(params.get('trip'));
  const trip = deleted ? undefined : trips.find(row => row.id===id);
  const tab = trip ? tabs.find(key => key===params.get('view')) ?? 'people' : 'trips';
  const select = (trip:number, view:Tab) => setParams({trip:String(trip),view});
  useEffect(() => {
    if (deleted || loading || failed || trip) return;
    const first = trips.find(row => row.status==='IN_PROGRESS') ?? trips.find(row => row.status==='PUBLISHED') ?? trips[0];
    if (first) setParams({trip:String(first.id),view:'trips'},{replace:true});
    else if (params.has('trip')) setParams({view:'trips'},{replace:true});
  },[trips,trip,deleted,loading,failed,params,setParams]);
  return <section className="mobile-trip">
    {dialogs}
    <nav aria-label={t('nav.procurement')}>
      {tabs.map(key => <Button key={key} disabled={!trip && key!=='trips'} aria-pressed={tab===key}
        onClick={() => { if (trip) select(id,key); window.scrollTo(0,0); }}>{t('tripNav.'+key)}</Button>)}
    </nav>
    {tab==='trips' || !trip ? <>
      <div className="trip-list-tools"><h2>{t('procurement.trip_selector')}</h2>{filter}</div>
      {loading && <Spin/>}
      {!loading && !failed && !trips.length && (deleted ? <p>{t('table.empty')}</p> :
        <Button href="/admin/trips">{t('trips.form.create')}</Button>)}
      {trips.map(row => {
        const text = `#${row.id} · ${row.deliveryArea} · ${row.deliveryDate} · ${t('enum.trip_status.'+row.status)}`;
        return <article className="trip-row" key={row.id}>
          {deleted ? <strong>{text}</strong> : <Button onClick={() => select(row.id,'people')}>{text}</Button>}
          <div className="trip-row-actions">{actions(row)}</div>
        </article>;
      })}
    </> : <>
      <h2>#{id} · {trip.deliveryArea} · {trip.deliveryDate}</h2>
      {tab==='manage' ? <div className="trip-dashboard"><ProcurementDashboard key={id} fixedTrip={trip}/></div> :
        <Workspace key={id} id={id} tab={tab} switchTo={key => select(id,key)}/>}
    </>}
  </section>;
}

type Edit = {person:Person; entry?:TripEntry; line?:OrderLine; status?:string; remove?:boolean};
type Snapshot = {view:TripView; profiles:MerchantProfile[]};

function Workspace({id,tab,switchTo}:{id:number;tab:Tab;switchTo:(key:Tab)=>void}) {
  const {t,locale} = useI18n();
  const [snapshot,setSnapshot] = useState<Snapshot>();
  const [offline,setOffline] = useState(!navigator.onLine);
  const [editing,setEditing] = useState<MerchantProfile|null>();
  const [edit,setEdit] = useState<Edit>();
  const [joining,setJoining] = useState(false);
  const [error,setError] = useState(false);
  const request = useRef(0);
  const refresh = useCallback(async () => {
    const current = ++request.current;
    try {
      const [view,profiles] = await Promise.all([
        tripCustomers(id).view(),merchantWorkflows.profiles()
      ]);
      if (current===request.current) {
        setSnapshot({view,profiles});
        setOffline(false);
      }
    } catch {
      if (current===request.current) setOffline(true);
    }
  },[id]);
  usePollingTask(refresh,{enabled:true,intervalMs:15000});
  useEffect(() => {
    const lost = () => { request.current++; setOffline(true); };
    window.addEventListener('offline',lost);
    window.addEventListener('online',refresh);
    return () => {
      window.removeEventListener('offline',lost);
      window.removeEventListener('online',refresh);
    };
  },[refresh]);
  const saved = async () => {
    setError(false);
    await refresh();
    message.success(t('tripNav.saved'));
  };
  const join = async (profile:string) => {
    setJoining(true);
    try {
      await tripCustomers(id).join(profile);
      await saved();
      switchTo('people');
    } catch { setError(true); }
    finally { setJoining(false); }
  };
  const warning = offline && <Alert type="warning" message={t('tripNav.offline')}
    action={<Button onClick={refresh}>{t('tripNav.retry')}</Button>}/>;
  if (!snapshot) return warning || <Spin/>;
  const {view,profiles} = snapshot;
  const active = !view.trip.settlementFrozen && ['PUBLISHED','IN_PROGRESS'].includes(view.trip.status);
  const {people,categories} = tripGroups(view,profiles);
  const describe = (line:OrderLine) => [
    localizedContent(line.names ?? {},locale) || line.itemName, line.itemNumber || line.skuId,
    line.model,line.packaging,line.spec!==line.saleUnit && line.spec,
    localizedContent(line.specifications ?? {},locale)
  ].filter(Boolean).join(' · ');
  const quantity = (n:number,unit?:string) => n+' '+(unit || t('tripNav.units'));
  return <div className="merchant-customers">
    <Tag>{t('enum.trip_status.'+view.trip.status)}</Tag>
    {warning}
    {error && <Alert type="error" message={t('tripNav.failure')}/>}
    {tab==='clients' && (editing!==undefined ?
      <ProfileEditor profile={editing} checkRevision onCancel={() => setEditing(undefined)}
        onSaved={() => {setEditing(undefined); void saved();}}/> :
      <>
        <Button type="primary" onClick={() => setEditing(null)}>{t('customers.new')}</Button>
        {profiles.map(profile => <article key={profile.id}>
          <h3>{profile.alias} · {profile.profileNumber}</h3>
          <div className="trip-actions">
            <Button onClick={() => setEditing(profile)}>{t('customers.edit')}</Button>
            {view.members.includes(profile.id) ? <Tag>{t('tripNav.joined')}</Tag> :
              active && <Button type="primary" disabled={joining || offline}
                onClick={() => join(profile.id)}>{t('tripNav.join')}</Button>}
          </div>
        </article>)}
      </>)}
    {tab==='people' && Array.from(people.values(),person => <article key={person.key}>
      <div className="trip-actions">
        <h3>{person.name}</h3>
        {active && view.bookable && person.createAs &&
          <Button type="primary" disabled={offline} onClick={() => setEdit({person})}>{t('tripNav.create')}</Button>}
      </div>
      {person.orders.map(entry => {
        const {order} = entry;
        const editable = active && entry.editable;
        const next = order.held || view.trip.status==='CANCELLED' ? [] :
          (transitions[order.status] ?? []).filter(status => !view.trip.settlementFrozen || status==='SETTLED');
        return <section key={order.id} className="trip-order">
          <strong>#{order.id} · {t('enum.order_status.'+order.status)}</strong>
          {order.lines.map((line,index) => <div key={line.id ?? index} className="trip-line">
            {describe(line)} <b>× {quantity(line.quantity,line.saleUnit || line.spec)}</b>
            {editable && line.id!=null && <div className="trip-actions">
              <Button disabled={offline} onClick={() => setEdit({person,entry,line})}>{t('tripNav.change')}</Button>
              {order.lines.length>1 && <Button danger disabled={offline}
                onClick={() => setEdit({person,entry,line,remove:true})}>{t('customers.remove')}</Button>}
            </div>}
          </div>)}
          <div className="trip-actions">
            {editable && <Button disabled={offline} onClick={() => setEdit({person,entry})}>{t('tripNav.add')}</Button>}
            {next.map(status => <Button key={status} disabled={offline} danger={status==='CANCELLED'}
              onClick={() => setEdit({person,entry,status})}>→ {t('enum.order_status.'+status)}</Button>)}
          </div>
        </section>;
      })}
    </article>)}
    {tab==='items' && Array.from(categories,([key,category]) => <article key={key}>
      <h3>{localizedContent(category.name,locale) || t('tripNav.other')}</h3>
      <p>{t('tripNav.subtotal')} · {Array.from(category.totals,([unit,n]) => quantity(n,unit)).join(' / ')}</p>
      {Array.from(category.items,([identity,item]) => <details key={identity}>
        <summary>{describe(item.line)} <b>× {quantity(item.total,item.unit)}</b></summary>
        {Array.from(item.customers,([person,n]) => <p key={person.key}>{person.name} · {quantity(n,item.unit)}</p>)}
      </details>)}
    </article>)}
    {((tab==='people' && !people.size) || (tab==='items' && !categories.size)) &&
      <Button onClick={() => switchTo(people.size?'people':'clients')}>{t(people.size?'tripNav.people':'tripNav.clients')}</Button>}
    {edit && (active || edit.status) && <OrderEditor edit={edit} id={id} description={edit.line && describe(edit.line)}
      close={() => setEdit(undefined)} saved={saved}/>}
  </div>;
}

function OrderEditor({id,edit,description,close,saved}:{
  id:number;edit:Edit;description?:string;close:()=>void;saved:()=>Promise<void>
}) {
  const {t,locale} = useI18n();
  const {entry,person,line,remove,status} = edit;
  const [choices,setChoices] = useState<TripChoice[]>();
  const [failed,setFailed] = useState(false);
  const [busy,setBusy] = useState(false);
  const [requestId] = useState(() => crypto.randomUUID());
  const [form] = Form.useForm();
  const adding = !line && !status;
  const load = useCallback(() => {
    setFailed(false);
    tripCustomers(id).products().then(setChoices).catch(() => setFailed(true));
  },[id]);
  useEffect(() => { if (adding) load(); },[adding,load]);
  const save = async (values:{productId:string;quantity:number;unitPrice:number}) => {
    setBusy(true);
    try {
      const api = tripCustomers(id);
      if (entry) await api.change(entry,status ? {status} : line ?
        {lineId:line.id,quantity:remove?0:values.quantity} : {addition:values});
      else if (person.createAs) await api.create({requestId,...person.createAs,item:values});
      else throw new Error(t('tripNav.failure'));
      await saved();
      close();
    } catch { setFailed(true); }
    finally { setBusy(false); }
  };
  const required = {required:true,message:t('customers.required')};
  const title = status ? t('enum.order_status.'+status) : remove ? t('customers.remove') :
    t(line?'tripNav.change':entry?'tripNav.add':'tripNav.create');
  return <Modal open title={title} wrapClassName="trip-edit" footer={null} closable={false}
    onCancel={() => !busy && close()} maskClosable={false}>
    <p>{person.name} {entry && ' · #'+entry.order.id}</p>
    {description && <p>{description}</p>}
    <Form form={form} disabled={busy} onFinish={save} layout="vertical" initialValues={{quantity:line?.quantity ?? 1}}>
      {adding && <>
        <Form.Item name="productId" label={t('tripNav.product')} rules={[required]}>
          <Select showSearch optionFilterProp="label" loading={!choices && !failed}
            options={choices?.filter(p => !entry || p.currency===entry.order.currency).map(p => ({
              value:p.id,label:[localizedContent(p.name,locale),p.number || p.id,p.unit,p.currency].filter(Boolean).join(' · ')
            }))} onChange={value => form.setFieldValue('unitPrice',choices?.find(p => p.id===value)?.price)}/>
        </Form.Item>
        <Form.Item name="unitPrice" label={t('tripNav.price')} rules={[required]}>
          <InputNumber min={0} controls={false}/>
        </Form.Item>
      </>}
      {!status && !remove && <Form.Item name="quantity" label={t('tripNav.quantity')} rules={[required]}>
        <InputNumber min={1} max={99} precision={0} controls={false}/>
      </Form.Item>}
      {failed && <Alert type="error" message={t('tripNav.failure')} action={adding && !choices &&
        <Button onClick={load}>{t('tripNav.retry')}</Button>}/>}
      <div className="trip-actions">
        <Button onClick={close}>{t('customers.cancel')}</Button>
        <Button type="primary" loading={busy} htmlType="submit">{t('tripNav.save')}</Button>
      </div>
    </Form>
  </Modal>;
}
