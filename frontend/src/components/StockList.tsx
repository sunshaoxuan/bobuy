import {Button,Drawer,Select} from 'antd';
import {useEffect,useState,type ReactNode} from 'react';
import {useI18n} from '../i18n';
import {currentOwner} from '../merchantOperation';
import type {MerchantProfile} from '../api';
import {labels} from './merchantProductLookup';
import {requestLabels} from './requestLabels';
import {stockLabels} from './stockLabels';
import {listStock,stockRead,type Counts,type Entry} from './stockApi';
import './requestList.css';
import type {Origin} from './stockOrderApi';
import './stock.css';

export function profileName(profiles:MerchantProfile[],id:string|null|undefined,shared:string) {
  const p=profiles.find(v=>v.id===id);
  return p?p.alias+' · '+p.profileNumber:id||shared;
}
export function stockTitle({stock:s}:Entry) {
  return [s.item.productId,s.item.spec,s.item.unit,'#'+s.ordinal,
    s.piece.grams && s.piece.grams+' g',s.piece.originalCost!=null && s.item.currency+' '+s.piece.originalCost].filter(Boolean).join(' · ');
}
export function StockHistory({owner,id,profiles}:{owner:string;id:string;profiles:MerchantProfile[]}) {
  const {locale,t}=useI18n();
  const l=stockLabels(locale),r=requestLabels(locale);
  const name=(p?:string|null)=>profileName(profiles,p,l('shared'));
  const [origin,setData]=useState<Origin>();
  const data=origin?.trace;
  const [failed,setFailed]=useState(false);
  function load(){
    setFailed(false);
    stockRead<Origin>(owner,'/'+encodeURIComponent(id)+'/origin').then(setData).catch(()=>setFailed(true));
  }
  return <details onToggle={e=>{if(e.currentTarget.open && !data) load();}}>
    <summary>{l('trace')}</summary>
    {failed?<Button onClick={load}>{t('tripNav.retry')}</Button>:!data?t('browse.loading'):<>
      <div>{l('unit')} · {id}</div>
      <div>{stockTitle(data.entry)} · {data.entry.stock.purchasedAt}</div>
      {origin.ticket && <div className="rq-event">
        <b>{l('ticket')} · v{origin.ticket.revision}</b>
        <div>{origin.ticket.receiptId} / {origin.ticket.lineId}</div>
        {l('net')} {origin.ticket.currency} {origin.ticket.net} · {l('discount')} {origin.ticket.discount}
      </div>}
      {origin.events.map(e=><div className="rq-event" key={e.result.operationId}>
        <b>{l(e.result.action)}</b> · #{e.orderId}/{e.lineId}
        <div>{e.reason} · {e.recordedAt}</div>{r('op')} {e.result.operationId}
      </div>)}
      <div>{l('batch')} · {data.entry.stock.batchId}</div>
      <div>{l('line')} · {data.entry.stock.purchaseLineId}</div>
      {data.requests.map(u=><div className="rq-event" key={u.requestUnitId}>
        <b>{name(u.profileId)} · {r(u.state)}</b>
        <div>{u.messageId!=null?r('message')+' #'+u.messageId:u.source?r('order')+' '+u.source.orderId+'/'+u.source.lineId:r('manual')} · {u.evidence}</div>
        <div>{u.requestedAt?r('time')+' '+u.requestedAt.replace('T',' '):r('unknown')}</div>
        <div>{r('recorded')} {u.recordedAt}</div>{u.requestUnitId}
      </div>)}
      {data.events.map(e=><div className="rq-event" key={e.operationId}>
        <b>{e.action==='ASSIGN'?l('assign'):e.action==='FULFILL'?r('FULFILL'):
          e.action==='ADD'||e.action==='RETURN_PUBLIC'||e.action==='KEEP_FOR_CUSTOMER'?l(e.action):l('trace')}</b>
        <div>{name(e.previousProfileId)} → {name(e.profileId)}</div>
        {e.reason!=='STOCK_RECEIVE' && e.reason}
        <div>{r('actor')} #{e.actorId} · {e.at}</div>{r('op')} {e.operationId}
      </div>)}
      {data.allocations.map(a=><div className="rq-event" key={a.assignedAt}>
        {r('order')} #{a.orderId}/{a.lineId} · {r('actor')} #{a.actorId}
        <div>{a.assignedAt} {a.releasedAt && ' → '+a.releasedAt}</div>
      </div>)}
    </>}
  </details>;
}

type Props={owner:string;profiles:MerchantProfile[];profile:string;tripId?:number;
  control?:(entry:Entry)=>ReactNode;match?:{productId:string;saleUnit:string}};
export function StockList(props:Props) {
  return <Pages key={JSON.stringify([props.owner,props.profile,props.tripId])} {...props}/>;
}
function Pages({owner,profiles,profile,tripId,control,match}:Props) {
  const {locale,t}=useI18n();
  const [rows,setRows]=useState<Entry[]>([]);
  const [offset,setOffset]=useState(0);
  const [more,setMore]=useState(false);
  const [failed,setFailed]=useState(false);
  const [loading,setLoading]=useState(true);
  const [attempt,retry]=useState(0);
  useEffect(()=>{
    let active=true;
    setLoading(true);setFailed(false);
    listStock(owner,profile,offset,tripId).then(page=>{
      if(!active)return;
      setMore(page.length===100);
      setRows(old=>[...old,...page.filter(e=>!old.some(o=>o.stock.unit.stockUnitId===e.stock.unit.stockUnitId))]);
    }).catch(()=>{if(active)setFailed(true);}).finally(()=>{if(active)setLoading(false);});
    return ()=>{active=false;};
  },[offset,attempt]);
  const visible=rows.filter(({stock:s})=>!match || (s.item.productId===match.productId && s.item.unit===match.saleUnit));
  return <>
    {visible.map(e=><article key={e.stock.unit.stockUnitId}>
      <div className="rq-head"><strong>{stockTitle(e)}</strong>{control?.(e)}</div>
      <small>{profileName(profiles,e.profileId,stockLabels(locale)('shared'))} · {e.stock.purchasedAt.replace('T',' ')}</small>
      <StockHistory owner={owner} profiles={profiles} id={e.stock.unit.stockUnitId}/>
    </article>)}
    {!visible.length && !loading && !failed && !more && t('table.empty')}
    {loading?t('browse.loading'):failed?<Button onClick={()=>retry(n=>n+1)}>{t('tripNav.retry')}</Button>:
      more && <Button onClick={()=>setOffset(offset+100)}>{labels[locale].more}</Button>}
  </>;
}

export function StockFilter({profiles,value,onChange,disabled}:{disabled?:boolean;profiles:MerchantProfile[];value:string;onChange:(id:string)=>void}) {
  const {locale}=useI18n();
  const l=stockLabels(locale);
  return <Select disabled={disabled} aria-label={l('reserved')} showSearch optionFilterProp="label" value={value} onChange={onChange}
    options={[{label:l('shared'),value:''},...profiles.map(p=>({value:p.id,label:p.alias+' · '+p.profileNumber}))]}/>;
}

// One counts request per trip snapshot, never per customer.
export function useMemberStock(tripId:number, members:string[],profiles:MerchantProfile[],enabled:boolean,openEntry?:(id:string,shared:boolean)=>boolean) {
  const {locale,t}=useI18n();
  const l=stockLabels(locale);
  const owner=currentOwner();
  const [counts,setCounts]=useState<Counts>();
  const [failed,setFailed]=useState(false);
  const [attempt,retry]=useState(0);
  const [target,setTarget]=useState<{id:string;shared:boolean}>();
  useEffect(()=>{
    let active=true;
    setFailed(false);
    if(!enabled || !owner || !members.length){setCounts(undefined);setTarget(undefined);return;}
    stockRead<Counts>(owner,'/counts?tripId='+tripId).then(data=>{
      if(active)setCounts(data);
    }).catch(()=>{if(active){setCounts(undefined);setFailed(true);}});
    return ()=>{active=false;};
  },[owner,tripId,members,enabled,attempt]);
  const current=target && members.includes(target.id)?target:undefined;
  return {
    panel:enabled && <>
      {failed && <Button onClick={()=>retry(n=>n+1)}>{l('list')} · {t('tripNav.retry')}</Button>}
      {current && owner && <Drawer rootClassName="rq-panel" placement="bottom" height="84dvh" open
        title={profileName(profiles,current.id,'')+' · '+l('list')} closable={false} onClose={()=>setTarget(undefined)}
        extra={<Button onClick={()=>setTarget(undefined)}>{labels[locale].close}</Button>}>
        <div className="rq-stack"><div className="rq-tools">
          {[false,true].map(shared=><Button key={String(shared)} aria-pressed={shared===current.shared}
            onClick={()=>setTarget({...current,shared})}>{l(shared?'shared':'reserved')}</Button>)}
        </div>
        <StockList owner={owner} profiles={profiles} tripId={tripId} profile={current.shared?'':current.id}/>
        </div>
      </Drawer>}
    </>,
    buttons:(id:string)=>enabled && members.includes(id) && counts && counts.reserved[id]!=null &&
      <div className="stock-counts">{[false,true].map(shared=>{
        const count=shared?counts.shared:counts.reserved[id];
        return <Button key={String(shared)} disabled={!count} onClick={()=>{if(!openEntry?.(id,shared))setTarget({id,shared});}}>
          {l(shared?'shared':'reserved')} · {count}</Button>;
      })}</div>
  };
}
