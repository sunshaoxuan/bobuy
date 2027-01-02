import {customerCaption,localTime} from '../components/merchantDisplay';
import { Alert, Button, Drawer, Spin } from 'antd';
import { useEffect, useRef, useState, type ComponentProps } from 'react';
import { useOrderPayments } from './OrderPayments';
import type { Entry } from './SettlementEntry';
import { useUserRole } from '../context/UserRoleContext';
import { useI18n } from '../i18n';
import { FeeAdjustment } from '../fees/FeeAdjustment';
import { copy as feeCopy } from '../fees/copy';
import { loadCandidates, loadSummary, profileNames, ReadFailure, type Bill, type Summary, type Settlement } from '../procurementSummary/api';
import { labels, type Label } from '../procurementSummary/labels';
import Panel from '../procurementSummary/Panel';
import { MobileSettlement } from './MobileSettlement';
import { copy } from './labels';

type Account = {profileId:string; name:string; bills:Bill[]; lines:Summary['lines']};

function useMerchant() {
  const {loading,isAuthenticated,isMerchant,user} = useUserRole();
  return import.meta.env.VITE_PROCUREMENT_SUMMARY === 'true' && !loading && isAuthenticated && isMerchant
    ? user?.id : undefined;
}

function Sheet({session,close,context}: {session:Settlement;close:()=>void;context:string}) {
  return <Drawer open width="min(100vw, 620px)" closable={false} onClose={close}
    rootClassName="es-sheet" styles={{body:{padding:0}}} title={context}
    extra={<Button onClick={close}>{feeCopy(session.locale)('close')}</Button>}>
    <MobileSettlement {...session} FeeAdjustment={FeeAdjustment}/>
  </Drawer>;
}

// The dashboard owns its filter and refresh callback. Keep it mounted behind the sheet.
export default function SettlementPanel(props:ComponentProps<typeof Panel>) {
  const merchant = useMerchant();
  if (!merchant || props.trip.agentId !== merchant) return null;
  return <Dashboard key={merchant+'/'+props.trip.id} {...props}/>;
}

function Dashboard(props:ComponentProps<typeof Panel>) {
  const {locale} = useI18n();
  const [session,open] = useState<Settlement>();
  return <>
    <Panel {...props} onSettlement={props.onSettlement ?? open}/>
    {session && session.merchantId === props.trip.agentId && <Sheet session={session} close={()=>open(undefined)}
      context={labels(locale)('trip')+' · '+localTime(props.trip.deliveryDate,locale)+' · '+props.trip.deliveryArea}/>}
  </>;
}

export function SettlementEntry(entry:Entry) {
  const merchant = useMerchant();
  if (!merchant) return null;
  if ('order' in entry && (!entry.trip || entry.trip.agentId!==merchant || entry.order.tripId!==entry.trip.id
    || !entry.order.merchantCustomerAlias || entry.order.held || entry.order.status==='CANCELLED')) return null;
  const key = 'order' in entry ? [merchant,entry.trip?.id,entry.order.id] : [merchant,entry.profile.id];
  return <Launcher key={key.join('/')} merchant={merchant} entry={entry}/>;
}

async function account(entry:Entry, merchantId:number, signal:AbortSignal, tripSummary?:Summary):Promise<Account> {
  let profileId:string, name:string;
  if ('order' in entry) {
    const tripId = entry.trip!.id;
    // OrderHeader hides the profile id. Resolve the exact order in the authorized trip, never by alias.
    const scope = tripSummary ?? await loadSummary({merchantId,tripIds:[tripId],profileId:null},signal);
    const ids = new Set(scope.lines.filter(l=>l.orderId===entry.order.id).map(l=>l.profileId));
    const [id] = ids;
    if (!id || ids.size!==1) throw new ReadFailure(true);
    profileId = id;
    const label = (await profileNames(signal)).get(id);
    if (!label) throw new ReadFailure(true);
    name = label;
  } else {
    profileId = entry.profile.id;
    name = customerCaption(entry.profile);
  }
  const data = await loadSummary({merchantId,profileId,tripIds:[]},signal);
  if ('order' in entry && !data.lines.some(l=>l.orderId===entry.order.id && l.tripId===entry.trip?.id))
    throw new ReadFailure(true);
  return {profileId,name,bills:data.statements.bills,lines:data.lines};
}

function Launcher({merchant,entry}:{merchant:number;entry:Entry}) {
  const {locale} = useI18n();
  const text = labels(locale);
  const [open,setOpen] = useState(false);
  const [run,setRun] = useState(0);
  const [data,setData] = useState<Account|'failed'|'denied'>();
  const [session,setSession] = useState<Settlement>();
  const [updated,setUpdated] = useState<Bill>();
  const batch = useOrderPayments();
  const latest = useRef(0);
  const controller = useRef<AbortController>();
  const context = 'order' in entry ? [entry.label ?? entry.order.merchantCustomerAlias,localTime(entry.trip!.deliveryDate,locale)].join(' · ') : text('history');
  function close() {
    controller.current?.abort();
    setOpen(false); setSession(undefined); setData(undefined);
  }
  function start(owner:Account, signal:AbortSignal, statementId?:string) {
    const {profileId,name} = owner;
    setSession({merchantId:merchant,profileId,name,locale,statementId,
      loadCandidates:id=>id===profileId && !signal.aborted ? loadCandidates(merchant,id,signal,owner.bills,owner.lines)
        : Promise.reject(new ReadFailure(true)),
      onRecorded:receipt=>{
        if (signal.aborted || receipt.profile!==profileId) return;
        if (batch && 'order' in entry) {
          batch.refresh();
          return;
        }
        const runId = ++latest.current;
        setUpdated(undefined);
        loadSummary({merchantId:merchant,tripIds:[],profileId},signal).then(summary=>{
          if (!signal.aborted && runId===latest.current) setUpdated(summary.statements.bills.find(b=>
            b.statementId===receipt.statementId && ('profile' in entry || b.shares.some(s=>s.orderId===entry.order.id))));
        }).catch(()=>{ /* Keep the receipt and detail visible when statistics are unavailable. */ });
      }});
  }
  useEffect(()=>{
    if (!open) return;
    const source = new AbortController();
    const {signal} = source;
    controller.current = source;
    setData(undefined);
    setUpdated(undefined);
    account(entry,merchant,signal,batch?.data).then(owner=>{
      if (signal.aborted) return;
      setData(owner);
      let pending = false;
      try { pending = !!localStorage.getItem('settlement.v1.'+merchant+'.'+owner.profileId); }
      catch { pending = true; }
      if (pending || !owner.bills.length) start(owner,signal);
    }).catch(e=>{if (!signal.aborted) setData(e instanceof ReadFailure && e.denied ? 'denied':'failed');});
    return ()=>source.abort();
  },[open,run]);
  const trigger = <Button className="es-open" onClick={()=>setOpen(true)}>{text('settle')}
    {updated && ' · '+text(updated.carriedForward?'carried':updated.state as Label)}</Button>;
  if (!open) return trigger;
  if (session) return <>{trigger}<Sheet session={session} context={context} close={close}/></>;
  return <>{trigger}<Drawer open width="min(100vw, 620px)" rootClassName="es-sheet" closable={false}
    title={context} onClose={close} extra={<Button onClick={close}>{feeCopy(locale)('close')}</Button>}>
    {!data ? <Spin/> : typeof data==='string' ? <Alert type="warning" message={text(data)}
      action={data==='failed' && <Button onClick={()=>setRun(n=>n+1)}>{copy(locale)('refresh')}</Button>}/> :
      <div className="e-settle es-list">
        <h2>{data.name}</h2>
        <Button type="primary" onClick={()=>start(data,controller.current!.signal)}>{text('settle')}</Button>
        <strong>{text('history')} · {text('bills')}</strong>
        {data.bills.map((b,index)=><Button key={b.statementId} className="es-bill"
          onClick={()=>start(data,controller.current!.signal,b.statementId)}>
          <span>{localTime(b.issuedAt,locale)} · {text(b.carriedForward?'carried':b.state as Label)}
            <small>{text('bills')} {index+1} · {text('order')} × {new Set(b.shares.map(s=>s.orderId)).size}
              {'order' in entry && b.shares.some(s=>s.orderId===entry.order.id) && ' · '+copy(locale)('thisOrder')}</small></span>
          <b>{text('outstanding')} {b.outstanding==null ? text('check') : '¥'+b.outstanding.toLocaleString(locale)}</b>
        </Button>)}
      </div>}
  </Drawer></>;
}
