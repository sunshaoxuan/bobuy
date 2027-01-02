import { Alert, Button, Select, Spin } from 'antd';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { useUserRole } from '../context/UserRoleContext';
import { useI18n } from '../i18n';
import type { Trip } from '../api';
import { loadCandidates, loadSummary, profileNames, ReadFailure,
  type Bill, type OpenSettlement, type Scope, type Summary } from './api';
import { labels, type Label } from './labels';
import './panel.css';

type Props = { trip:Trip; trips?:Trip[]; onSettlement?:OpenSettlement };

export default function Panel(props:Props) {
  const { user,isMerchant,isAuthenticated,loading } = useUserRole();
  if (loading || !isAuthenticated || !isMerchant || !user || user.id !== props.trip.agentId) return null;
  return <Filters key={user.id+'/'+props.trip.id} {...props} merchant={user.id}/>;
}

function Filters({trip,trips,merchant,onSettlement}:Props & {merchant:number}) {
  const { locale,t } = useI18n();
  const text = labels(locale);
  const [profile,setProfile] = useState<string|null>(null);
  const [extra,setExtra] = useState<number[]>([]);
  const [history,setHistory] = useState(false);
  const [names,setNames] = useState<Map<string,string>>();
  const [namesFailed,setNamesFailed] = useState(false);
  const [reload,setReload] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setNamesFailed(false);
    profileNames(controller.signal).then(value => {
      if (!controller.signal.aborted) setNames(value);
    }).catch(() => { if (!controller.signal.aborted) setNamesFailed(true); });
    return () => controller.abort();
  },[reload]);
  const scope = {merchantId:merchant,profileId:profile,tripIds:history && profile ? [] : [trip.id,...extra]};
  const other = trips?.filter(r => r.agentId === merchant && r.id !== trip.id);
  return <section className="e2-panel" aria-label={text('title')}>
    <header><h2>{text('title')}</h2><span>{history ? text('history') : [trip,...(other ?? []).filter(r=>extra.includes(r.id))].map(r=>[r.deliveryArea,r.deliveryDate].filter(Boolean).join(' · ')).join(' / ')}</span></header>
    <div className="e2-tools">
      {namesFailed ? <Button onClick={()=>setReload(n=>n+1)}>{text('profiles')} · {t('tripNav.retry')}</Button> :
        <Select showSearch optionFilterProp="label" popupClassName="customer-options" virtual={false} aria-label={text('all')} loading={!names}
          value={profile ?? ''} onChange={v=>{setProfile(v || null);setHistory(false);}}
          options={[{value:'',label:text('all')},...Array.from(names ?? [],([value,label])=>({value,label}))]}/>}
      {!!other?.length && !history && <Select mode="multiple" aria-label={text('trips')} placeholder={text('trips')}
        value={extra} onChange={setExtra} options={other.map(r=>({value:r.id,label:[r.deliveryArea,r.deliveryDate].filter(Boolean).join(' · ')}))}/>}
      {profile && <Button aria-pressed={history} onClick={()=>setHistory(v=>!v)}>{text('history')}</Button>}
    </div>
    <Snapshot key={JSON.stringify(scope)} scope={scope} names={names} onSettlement={onSettlement}/>
  </section>;
}

type View = {scope:Scope; names?:Map<string,string>; onSettlement?:OpenSettlement};
function Snapshot(props:View) {
  const {locale,t} = useI18n();
  const text = labels(locale);
  const [version,setVersion] = useState(0);
  const [state,setState] = useState<{data:Summary; signal:AbortSignal}|'failed'|'denied'>();
  // The scope-keyed Snapshot outlives each request and its AbortSignal.
  const activeScope = useRef(false);
  useEffect(()=>{
    activeScope.current = true;
    return ()=>{ activeScope.current = false; };
  },[]);
  const refresh = () => {
    if (!activeScope.current) return;
    setState(undefined);
    setVersion(v=>v+1);
  };
  const {merchantId,profileId,tripIds} = props.scope;
  const trips = tripIds.join(',');
  useEffect(()=>{
    const controller = new AbortController();
    const signal = controller.signal;
    const timeout = window.setTimeout(()=>{controller.abort();setState('failed');},15000);
    loadSummary({merchantId,profileId,tripIds:trips ? trips.split(',').map(Number) : []},signal)
      .then(data=>{if (!signal.aborted) setState({data,signal});})
      .catch(error=>{if (!signal.aborted) setState(error instanceof ReadFailure && error.denied ? 'denied' : 'failed');})
      .finally(()=>window.clearTimeout(timeout));
    return ()=>{window.clearTimeout(timeout);controller.abort();};
  },[version,merchantId,profileId,trips]);
  if (!state) return <div role="status"><Spin/> {t('browse.loading')}</div>;
  if (typeof state === 'string') return <Alert type="warning" message={text(state)}
    action={state==='failed' && <Button onClick={refresh}>{t('tripNav.retry')}</Button>}/>;
  return <Report {...props} {...state} refresh={refresh}/>;
}

function Pair({title,children}:{title:ReactNode;children:ReactNode}) {
  return <div className="e2-pair"><span>{title}</span><strong>{children}</strong></div>;
}

function Report({scope,names,onSettlement,data,signal,refresh}:View & {data:Summary;signal:AbortSignal;refresh:()=>void}) {
  const {locale,t} = useI18n();
  const text = labels(locale);
  const [metric,setMetric] = useState<'goods'|'fees'|'received'|'outstanding'>();
  const s = data.statements;
  const money = (value:number|null,currency='JPY') => Number.isFinite(value) && /^[A-Z]{3}$/.test(currency)
    ? new Intl.NumberFormat(locale,{style:'currency',currency,maximumFractionDigits:8}).format(value!) : text('check');
  const stamp = (value:string) => new Date(value).toLocaleString(locale,{dateStyle:'short',timeStyle:'short'});
  const name = (id:string) => names?.get(id) ?? text('check');
  function settle(id:string,statementId?:string) {
    if (!onSettlement || signal.aborted || !names?.has(id)) return;
    onSettlement({merchantId:scope.merchantId,profileId:id,statementId,name:name(id),locale,
      loadCandidates:profile=>{
        if (profile!==id || signal.aborted) return Promise.reject(new ReadFailure(true));
        return loadCandidates(scope.merchantId,profile,signal,s.bills,data.lines);
      },
      onRecorded:receipt=>{if (receipt.profile===id) refresh();}});
  }
  const orderIds = [...new Set([
    ...data.lines.map(l=>l.orderId), ...s.bills.flatMap(b=>b.shares.map(r=>r.orderId)),
    ...data.pendingRequests.map(r=>r.orderId)
  ])];
  const order = (id:number) => text('order')+' '+(orderIds.indexOf(id)+1);
  const open = s.bills.filter(b=>s.unsettled.includes(b.statementId));
  const pending = data.lines.filter(l=>s.ordersWithoutStatement.includes(l.orderId) ||
    l.allocated.some(id=>s.unbilledAllocations.includes(id)));
  const paymentState = (bill:Bill) => bill.carriedForward ? text('carried') : text(bill.state as Label);
  const detail = (b:Bill) => <details key={b.statementId} className="e2-bill">
    <summary><span>{name(b.profileId)}<small>{stamp(b.issuedAt)} · {paymentState(b)}</small></span>
      <strong>{money(b.outstanding)}</strong></summary>
    <small>{text('bills')} {s.bills.indexOf(b)+1}</small>
    {b.shares.map(row=><Pair key={row.allocationId} title={order(row.orderId)}>
      {money(row.yen)}</Pair>)}
    {(['goods','fees','debtAdded','creditUsed','due','received','outstanding'] as const).map(k=>
      <Pair key={k} title={text(k)}>{money(b[k])}</Pair>)}
    {b.payments.map(p=><Pair key={p.ledgerId} title={<>{text('payment')} {b.payments.indexOf(p)+1}
      <small>{stamp(p.occurredAt)} {p.originalLedgerId && text('original')}</small></>}>
      {money(p.netYen)}</Pair>)}
    {onSettlement && names?.has(b.profileId) && s.unsettled.includes(b.statementId) &&
      <Button onClick={()=>settle(b.profileId,b.statementId)}>{text('settle')}</Button>}
  </details>;
  return <>
    <div className="e2-asof"><small>{text('asOf')} {stamp(data.asOf)}</small>
      <Button onClick={refresh}>{text('refresh')}</Button></div>
    <div className="e2-metrics">
      {(['outstanding','received','goods','fees'] as const).map(k=>
        <Button key={k} aria-expanded={metric===k} onClick={()=>setMetric(metric===k ? undefined : k)}>
          <span>{text(k)}</span><strong>{s.bills.length ? money(s[k]) : text('empty')}</strong>
        </Button>)}
    </div>
    {metric && <div className="e2-source"><strong>{text(metric)} · {text('source')}</strong>
      {!s.bills.length && <p>{text('empty')}</p>}
      {s.bills.map(b=><Pair key={b.statementId} title={<>{name(b.profileId)} · {stamp(b.issuedAt)}
        <small>{paymentState(b)}</small></>}>{money(b[metric])}</Pair>)}
    </div>}
    {scope.profileId && !scope.tripIds.length && <>
      <Pair title={text('credit')}>{money(s.credit)}</Pair><Pair title={text('debt')}>{money(s.debt)}</Pair>
    </>}
    <div className="e2-columns">
      <div>
        <h3>{text('unpaid')} · {s.outstanding === null ? text(s.bills.length ? 'check' : 'empty') : open.length}</h3>
        {open.map(detail)}
        {!!pending.length && <details><summary>{text('unbilled')} · {pending.length}</summary>
          {pending.map((l,i)=><Pair key={i} title={order(l.orderId)}>{l.profileId ? name(l.profileId) : text('check')}</Pair>)}
        </details>}
        {onSettlement && scope.profileId && names?.has(scope.profileId) &&
          <Button onClick={()=>settle(scope.profileId!)}>{text('settle')}</Button>}
        <details><summary>{text('bills')} · {s.bills.length}</summary>
          {s.bills.map(detail)}
        </details>
      </div>
      <div>
        <h3>{text('paid')}</h3>
        {!data.storePaid.length && <small>{text('empty')}</small>}
        {data.storePaid.map(g=><details key={g.currency}>
          <summary><span>{g.currency}{g.pending>0 && <small>{text('check')} · {g.pending}</small>}</span>
            <strong>{money(g.known,g.currency)}</strong></summary>
          {data.tickets.filter(r=>r.currency===g.currency).map(r=><Pair key={r.receiptId}
            title={<>{text('receipt')} {data.tickets.indexOf(r)+1}<small>{text('personal')} {money(r.personal,r.currency)}</small></>}>
            {money(r.paid,r.currency)}</Pair>)}
          {data.purchases.filter(p=>p.currency===g.currency && (scope.profileId || !p.receiptId)).map(p=>
            <Pair key={p.stockId} title={String(data.purchases.indexOf(p)+1)}>{money(p.paid,p.currency)}</Pair>)}
        </details>)}
        <details><summary>{text('items')}</summary>
          {Object.entries(data.quantities).map(([unit,counts])=><div key={unit}><strong>{unit}</strong>
            {(['ordered','bought','shortage','cancelled','allocated','reserved','picked','delivered'] as const).map(k=>
              <Pair key={k} title={text(k)}>{counts[k] ?? text('check')}</Pair>)}</div>)}
          <Pair title={text('pending')}>{data.pendingRequests.length}</Pair>
          {data.pendingRequests.map((p,i)=><Pair key={i} title={p.orderId ? order(p.orderId) : text('pending')}>{p.unit}</Pair>)}
        </details>
        <details><summary>{text('records')}</summary>
          <Pair title={text('draft')}>{data.drafts}</Pair>
          {data.recordings.map(g=><details key={g.state+g.currency}>
            <summary><span>{t('enum.order_status.'+g.state)} · {g.currency}
              {g.pendingLines>0 && <small>{text('check')} · {g.pendingLines}</small>}</span>
              <strong>{money(g.known,g.currency)}</strong></summary>
            {data.lines.filter(l=>l.currency===g.currency && l.state===g.state).map((l,i)=>
              <Pair key={i} title={order(l.orderId)+' · '+l.ordered+(l.unit ?? '')}>
                {l.gift ? text('gift') : money(l.recorded,l.currency)}</Pair>)}
          </details>)}
        </details>
      </div>
    </div>
  </>;
}
