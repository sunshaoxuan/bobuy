import {buyTabs} from '../components/buyTabLabels';
import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { RightOutlined } from '@ant-design/icons';
import type {Target} from '../components/stockOrderApi';
import { productSummary } from '../displayLabels';
import { Alert, Button, Form, Grid, InputNumber, Modal, Spin, Tag, message } from 'antd';
import MobileWorkNav, { editableTrip, requestedStep, workTarget } from './MobileWorkNav';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { merchantWorkflows, tripCustomers, type MerchantProfile,
  type OrderLine, type TripEntry, type TripView } from '../api';
import { localizedContent, useI18n } from '../i18n';
import { usePollingTask } from '../hooks/usePollingTask';
import ProcurementDashboard from '../components/ProcurementDashboard';
import MobileReceipts from './MobileReceipts';
import TripClientPicker from './TripClientPicker';
import TripPersonSummary from './TripPersonSummary';
import { tripGroups, type Person } from './tripGroups';
import { useTripList } from '../components/useTripList';
import {MerchantProductField,MerchantProductRow} from '../components/MerchantProductPicker';
import {useMemberStock} from '../components/StockList';
import {StockOrderDrawer,type StockSession} from '../components/StockOrderDrawer';
import {stockLabels} from '../components/stockLabels';
import {useStockAccess} from '../components/useStockAccess';
import {subscribeToAuthChanges} from '../authStorage';
import {currentOwner} from '../merchantOperation';
import './mobile-trip.css';
import {multiLabels} from '../components/multiDraftLabels';
import MultiDraftEditor from '../components/MultiDraftEditor';
import MobilePurchases from './MobilePurchases';

const tabs = ['trips','clients','people','items','manage'] as const;
type Tab = typeof tabs[number];
const transitions:Record<string,string[]> = {
  NEW:['CONFIRMED','CANCELLED'], CONFIRMED:['PURCHASED','CANCELLED'],
  PURCHASED:['DELIVERED'], DELIVERED:['SETTLED']
};

export default function MobileTrip() {
  const owner=useSyncExternalStore(subscribeToAuthChanges,currentOwner);
  return <TripHome key={owner} owner={owner}/>;
}

function TripHome({owner}:{owner:string|null}) {
  const { t } = useI18n();
  const [params,setParams] = useSearchParams();
  const navigate = useNavigate();
  const { trips, deleted, loading, failed, filter, dialogs, actions } = useTripList();
  const raw = params.get('trip');
  const id = Number(raw);
  const trip = deleted || String(id) !== raw || !Number.isSafeInteger(id) || id <= 0
    ? undefined : trips.find(row => row.id === id);
  const tab = trip ? tabs.find(key => key === params.get('view')) ?? 'people' : 'trips';
  const select = (trip: number, view: Tab) => {
    const next = new URLSearchParams(params);
    next.set('trip', String(trip));
    next.set('view', view);
    setParams(next);
  };
  const step = requestedStep(params);
  if (trip && tab !== 'trips' && !editableTrip(trip)) {
    return <Navigate replace to={workTarget(params, tab === 'items' ? 'buy' : 'work', trip)} />;
  }
  return <section className="mobile-trip">
    {dialogs}
    {!loading && !failed && !deleted && raw !== null && !trip &&
      <Alert type="error" message={t('tripDetail.denied')} />}
    {tab==='trips' || !trip ? <>
      <div className="trip-list-tools"><h2>{t('procurement.trip_selector')}</h2>{filter}</div>
      {loading && <Spin/>}
      {!loading && !failed && !trips.length && (deleted ? <p>{t('table.empty')}</p> :
        <Button href="/admin/trips">{t('trips.form.create')}</Button>)}
      {trips.map(row => {
        const details = <span className="trip-choice-details">
          <strong>{row.deliveryArea}</strong>
          <span className="trip-choice-meta">
            <time dateTime={row.deliveryDate}>{row.deliveryDate}</time>
            <span>{t('enum.trip_status.'+row.status)}</span>
          </span>
        </span>;
        return <article className="trip-row" key={row.id}>
          {deleted ? details : <Button className="trip-choice" onClick={() => navigate(workTarget(params, step, row))}>
            {details}<RightOutlined aria-hidden="true"/>
          </Button>}
          <div className="trip-row-actions">{actions(row)}</div>
        </article>;
      })}
    </> : <>
      {tab!=='clients' && tab!=='manage' && <h2>{trip.deliveryArea} · {trip.deliveryDate}</h2>}
      {tab==='manage' ? <div className="trip-dashboard"><ProcurementDashboard key={id} fixedTrip={trip} summaryTrips={trips}/></div> :
        <Workspace owner={owner} key={id} id={id} tab={tab} switchTo={key => select(id,key)}/>}
    </>}
    {trip ? <MobileWorkNav trip={trip}
      active={tab === 'items' ? 'buy' : tab === 'manage' || tab === 'trips' ? 'work' : 'entry'} /> :
      !deleted && trips.length > 0 && <MobileWorkNav active={step} />}
  </section>;
}

type Edit = {person:Person; entry:TripEntry; line?:OrderLine; status?:string; remove?:boolean};
type Snapshot = {view:TripView; profiles:MerchantProfile[]};

function EmptyPurchases({view,canPlace,hasPeople,choose}: {
  view: TripView; canPlace: boolean; hasPeople: boolean; choose: () => void;
}) {
  const {t} = useI18n();
  const mobile = Grid.useBreakpoint().md === false;
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const noOrders = !view.entries.length;
  const incomplete = view.entries.some(({order}) => !order.held && order.status !== 'CANCELLED');
  const enter = canPlace && noOrders;
  return <article className="trip-purchase-empty">
    <h3 role="status">{t(incomplete ? 'adminA.unknown' : noOrders ? 'tripDetail.noOrders' : 'tripDetail.noPurchases')}</h3>
    {!mobile ? <Button onClick={() => navigate(workTarget(params,'work',view.trip))}>{t('tripDetail.overview')}</Button>
      : enter && !hasPeople ? <Button onClick={choose}>{t('tripNav.choose')}</Button>
      : <p>{t(enter ? 'tripDetail.entryHint' : 'tripDetail.workHint')}</p>}
  </article>;
}

function Workspace({id,tab,switchTo,owner}:{owner:string|null;id:number;tab:Tab;switchTo:(key:Tab)=>void}) {
  const {t,locale} = useI18n();
  const [snapshot,setSnapshot] = useState<Snapshot>();
  const [offline,setOffline] = useState(!navigator.onLine);
  const [edit,setEdit] = useState<Edit>();
  const [draft,setDraft] = useState<{profile?:MerchantProfile; account?:{accountId:number;name:string}; name:string; browse:boolean; trigger:HTMLElement}>();
  const request = useRef(0);
  const foreground = useRef(0);
  const refresh = useCallback(async (priority = false) => {
    // A background read must never invalidate a submission's membership check.
    if (!priority && foreground.current) return;
    const current = ++request.current;
    if (priority) foreground.current = current;
    try {
      const [view,profiles] = await Promise.all([
        tripCustomers(id).view(),merchantWorkflows.profiles()
      ]);
      if (current===request.current) {
        if (view.trip.id !== id || !Array.isArray(view.entries) || !Array.isArray(profiles) ||
          !Array.isArray(view.members) || view.entries.some(entry => entry.order.tripId !== id || !Array.isArray(entry.order.lines))) {
          throw new Error();
        }
        setSnapshot({view,profiles});
        setOffline(!navigator.onLine);
        return {view,profiles};
      }
    } catch {
      if (current===request.current) setOffline(true);
    } finally {
      if (foreground.current === current) foreground.current = 0;
    }
  },[id]);
  usePollingTask(async () => { await refresh(); },{enabled:true,intervalMs:15000});
  useEffect(() => {
    const lost = () => { request.current++; foreground.current = 0; setOffline(true); };
    const reconnect = () => { void refresh(); };
    window.addEventListener('offline',lost);
    window.addEventListener('online',reconnect);
    return () => {
      window.removeEventListener('offline',lost);
      window.removeEventListener('online',reconnect);
    };
  },[refresh]);
  const saved = async () => {
    await refresh();
    message.success(t('tripNav.saved'));
  };
  const warning = offline && <Alert type="warning" message={t(tab==='items' ? 'tripDetail.failed' : 'tripNav.offline')}
    action={<Button onClick={() => void refresh()}>{t('tripNav.retry')}</Button>}/>;
  const [session,setSession]=useState<StockSession & {owner:string}>();
  const [invalidated,setInvalidated]=useState<Snapshot>();
  const access=useStockAccess(owner,id,snapshot!==invalidated && tab==='people' && !offline?snapshot?.view:undefined);
  const authorized=!!session && !!access && (session.scope
    ? access.lines.some(line=>JSON.stringify(line)===JSON.stringify(session.scope))
    : access.entryProfiles.includes(session.profileId));
  const stock=useMemberStock(id,snapshot?.view.members??[],snapshot?.profiles??[],tab==='people' && !offline,(profileId,shared)=>{
    if(!access?.entryProfiles.includes(profileId))return false;
    setSession({tripId:id,owner:access.owner,profileId,shared});
    return true;
  });
  if (!snapshot) return warning || <Spin/>;
  const {view,profiles} = snapshot;
  const active = !view.trip.settlementFrozen && ['PUBLISHED','IN_PROGRESS'].includes(view.trip.status);
  const legacy = view.orderMode==='LEGACY' || view.orderMode===undefined;
  const writable = view.orderMode==='ACTIVE' && active && view.trip.id===id;
  const canPlace = (writable || (legacy && active && view.trip.id===id)) && view.bookable;
  const {people,categories} = tripGroups(view,profiles,t('purchase.customer'));
  const byProfile = new Map(profiles.map(profile=>[profile.id,profile]));
  function orderActions(person:Person) {
    if (!canPlace || !person.createAs) return null;
    const profile = 'profileId' in person.createAs ? byProfile.get(person.createAs.profileId) : undefined;
    const account = legacy && 'accountId' in person.createAs
      ? {accountId:person.createAs.accountId,name:person.name} : undefined;
    if (!profile && !account) return null;
    return <>
      <Button type="primary" disabled={offline}
        onClick={event=>setDraft({profile,account,name:person.name,browse:false,trigger:event.currentTarget})}>{t('orders.form.submit')}</Button>
      <Button disabled={offline}
        onClick={event=>setDraft({profile,account,name:person.name,browse:true,trigger:event.currentTarget})}>{multiLabels[locale].resume}</Button>
    </>;
  }
  const describe = (line:OrderLine) => [
    productSummary(line,localizedContent(line.names ?? {},locale)),
    line.itemName!==line.skuId && line.itemNumber,
    line.model,line.packaging,line.spec!==line.saleUnit && line.spec,
    localizedContent(line.specifications ?? {},locale)
  ].filter(Boolean).join(' · ');
  const targetLabel = ({orderId,lineId}:Target) => {
    for (const person of people.values()) {
      const i=person.orders.findIndex(e=>e.order.id===orderId);
      if (i<0) continue;
      const lines=person.orders[i].order.lines;
      const j=lines.findIndex(line=>line.id===lineId);
      if (j>=0) return [t('support.order')+' '+(i+1)+' / '+(j+1),describe(lines[j])].filter(Boolean).join(' · ');
    }
    return '';
  };
  const quantity = (n:number,unit?:string) => n+' '+(unit || t('tripNav.units'));
  return <div className="merchant-customers">
    {tab==='people' ? <div className="trip-people-tools">
      <Tag>{t('enum.trip_status.'+view.trip.status)}</Tag>
      {active && <Button type={people.size?'default':'primary'} onClick={() => switchTo('clients')}>{t('tripNav.choose')}</Button>}
    </div> : tab!=='clients' && <Tag>{t('enum.trip_status.'+view.trip.status)}</Tag>}
    {warning}
    {tab==='items' && active && <MobileReceipts trip={id} offline={offline}
      customers={new Map(Array.from(people.values()).flatMap(p => p.orders.map(e => [e.order.id,p.name] as const)))}/>}
    {tab==='clients' && <TripClientPicker view={view} profiles={profiles} offline={offline}
      refresh={() => refresh(true)} onJoined={() => { switchTo('people'); window.scrollTo(0,0); }}/>}
    {stock.panel}
    {session && session.owner===owner && <StockOrderDrawer targetLabel={targetLabel} authorized={authorized} session={session} owner={owner} profiles={profiles}
      close={()=>setSession(undefined)} refresh={()=>{setInvalidated(snapshot);void refresh(true);}}/>}
    {tab==='people' && Array.from(people.values(),person => <details className="trip-person" key={person.key}>
      <summary><TripPersonSummary person={person} counts={stock.countsFor(person.key)} describe={describe} /></summary>
      <div className="trip-person-content">
      <div className="trip-actions">
        {orderActions(person)}
        {stock.buttons(person.key)}
      </div>
      {person.orders.map((entry,i) => {
        const {order} = entry;
        const editable = legacy && active && entry.editable;
        const next = order.held || view.trip.status==='CANCELLED' ? [] :
          (transitions[order.status] ?? []).filter(status => legacy ? !view.trip.settlementFrozen || status==='SETTLED' : writable && status==='CONFIRMED');
        return <section key={order.id} className="trip-order">
          <strong>{t('support.order')} {i+1} · {t('enum.order_status.'+order.status)}</strong>
          {order.lines.map((line,index) => {
            const scope=access?.lines.find(s=>s.tripId===id && s.profileId===entry.profileId &&
              s.target.orderId===order.id && s.target.lineId===line.id && s.target.orderRevision===order.orderRevision);
            return <div key={line.id ?? index} className="trip-line">
            <MerchantProductRow rowKey={order.id+':'+(line.id??index)} tripId={id} currency={order.currency}
              current={{id:line.skuId,name:describe(line),unit:line.saleUnit || line.spec}} quantity={line.quantity}>
              <b>× {quantity(line.quantity,line.saleUnit || line.spec)}</b>
            </MerchantProductRow>
            {scope && owner && <Button disabled={offline}
              onClick={()=>setSession({tripId:id,profileId:scope.profileId,scope,owner})}>{stockLabels(locale)('actions')}</Button>}
            {editable && line.id!=null && <div className="trip-actions">
              <Button disabled={offline} onClick={() => setEdit({person,entry,line})}>{t('tripNav.change')}</Button>
              {order.lines.length>1 && <Button danger disabled={offline}
                onClick={() => setEdit({person,entry,line,remove:true})}>{t('customers.remove')}</Button>}
            </div>}
          </div>;})}
          <div className="trip-actions">
            {editable && <Button disabled={offline} onClick={() => setEdit({person,entry})}>{t('tripNav.add')}</Button>}
            {next.map(status => <Button key={status} disabled={offline} danger={status==='CANCELLED'}
              onClick={() => setEdit({person,entry,status})}>→ {t('enum.order_status.'+status)}</Button>)}
          </div>
        </section>;
      })}
      </div>
    </details>)}
    {tab==='items' && <MobilePurchases view={view} profiles={profiles} offline={offline || !active}>
    <Link className="pickup-entry" to={`/admin/procurement?trip=${id}&view=manage&section=deficit`}>{buyTabs[locale].deficit}<RightOutlined aria-hidden="true"/></Link>
    {Array.from(categories,([key,category]) => <article key={key}>
      <h3>{localizedContent(category.name,locale) || t('tripNav.other')}</h3>
      <p>{t('tripNav.subtotal')} · {Array.from(category.totals,([unit,n]) => quantity(n,unit)).join(' / ')}</p>
      {Array.from(category.items,([identity,item]) => <details key={identity}>
        <summary>{describe(item.line)} <b>× {quantity(item.total,item.unit)}</b></summary>
        {Array.from(item.customers,([person,n]) => <p className="trip-person-quantity" key={person.key}><span>{person.name}</span><b>{quantity(n,item.unit)}</b></p>)}
      </details>)}
    </article>)}
    {!categories.size && !offline && <EmptyPurchases view={view} canPlace={canPlace}
      hasPeople={people.size > 0} choose={() => switchTo('clients')} />}
    </MobilePurchases>}
    {draft && <MultiDraftEditor orders={view.entries.map(e=>e.order)} profiles={draft.profile?[draft.profile]:[]} trips={[view.trip]} profileId={draft.profile?.id}
      tripId={id} browse={draft.browse} scoped={{name:draft.name,account:draft.account,writable:canPlace && !offline &&
        (draft.profile?byProfile.has(draft.profile.id):legacy && view.entries.some(e=>!e.order.held &&
          e.order.tripId===id && e.order.customerId===draft.account?.accountId)),
        submitted:()=>void refresh(true)}} amended={()=>void refresh(true)}
      close={()=>{
        setDraft(undefined);
        draft.trigger.focus({preventScroll:true});
      }}/>}
    {edit && (legacy || (writable && edit.status==='CONFIRMED')) && (active || edit.status) && <OrderEditor edit={edit} id={id} description={edit.line && describe(edit.line)}
      close={() => setEdit(undefined)} saved={saved}/>}
  </div>;
}

function OrderEditor({id,edit,description,close,saved}:{
  id:number;edit:Edit;description?:string;close:()=>void;saved:()=>Promise<void>
}) {
  const {t} = useI18n();
  const {entry,person,line,remove,status} = edit;
  const [failed,setFailed] = useState(false);
  const [busy,setBusy] = useState(false);
  const [form] = Form.useForm();
  const adding = !line && !status;
  const count = Form.useWatch('quantity',form);
  const save = async (values:{productId:string;quantity:number;unitPrice:number}) => {
    setBusy(true);
    try {
      const api = tripCustomers(id);
      await api.change(entry,status ? {status} : line ?
        {lineId:line.id,quantity:remove?0:values.quantity} : {addition:values});
      await saved();
      close();
    } catch { setFailed(true); }
    finally { setBusy(false); }
  };
  const required = {required:true,message:t('customers.required')};
  const title = status ? t('enum.order_status.'+status) : remove ? t('customers.remove') :
    t(line?'tripNav.change':'tripNav.add');
  return <Modal open title={title} wrapClassName="trip-edit" footer={null} closable={false}
    onCancel={() => !busy && close()} maskClosable={false}>
    <p>{person.name} {productSummary(entry?.order.lines[0])}</p>
    {description && <p>{description}</p>}
    <Form form={form} disabled={busy} onFinish={save} layout="vertical" initialValues={{quantity:line?.quantity ?? 1}}>
      {adding && <>
        <Form.Item name="productId" label={t('tripNav.product')} rules={[required]}>
          <MerchantProductField tripId={id} currency={entry?.order.currency} quantity={count}
            onPick={product=>form.setFieldValue('unitPrice',product.price ?? undefined)}/>
        </Form.Item>
        <Form.Item name="unitPrice" label={t('tripNav.price')} rules={[required]}>
          <InputNumber min={0} controls={false}/>
        </Form.Item>
      </>}
      {!status && !remove && <Form.Item name="quantity" label={t('tripNav.quantity')} rules={[required]}>
        <InputNumber min={1} max={99} precision={0} controls={false}/>
      </Form.Item>}
      {failed && <Alert type="error" message={t('tripNav.failure')}/>}
      <div className="trip-actions">
        <Button onClick={close}>{t('customers.cancel')}</Button>
        <Button type="primary" loading={busy} htmlType="submit">{t('tripNav.save')}</Button>
      </div>
    </Form>
  </Modal>;
}
