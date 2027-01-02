import {Button, Drawer, Input} from 'antd';
import {useEffect, useRef, useState} from 'react';
import {authorizedFetch, refreshAuthSession, type Order} from '../api';
import {useI18n} from '../i18n';
import {currentOwner, saveOperation} from '../merchantOperation';
import {priceLabels} from './priceDeskLabels';
import {productSummary} from '../displayLabels';
import './priceDesk.css';

const path = '/api/merchant/share-prices';
type Target = {orderId:number;lineId:number;allocationId:string;revision:number;evidenceVersion:number};
type Price = {source:'ALLOCATED'|'ORDER_SNAPSHOT'|'MANUAL'|'MERCHANT';amount:number};
type Detail = {state:'PENDING'|'ESTIMATED'|'CONFIRMED'|'BILLED';finalPrice?:Price;defaultPrice?:Price;difference?:number};
type Row = {lineId:number;spec:string;mode:string;unit:string;gift:boolean;target?:Target;grams?:number;
  review:boolean;refresh:boolean;detail?:Detail};
type View = {currency:string;rows:Row[]};
type Audit = {revision:number;actor:number;at:string;reason:string;evidence:{detail:Detail;override?:{packageTotal:boolean;rate:{unitPrice:number}}}};
type Action = 'MANUAL'|'CONFIRM'|'REFRESH';

async function read<T>(owner:string|null, suffix:string):Promise<T> {
  if (!owner || owner!==currentOwner()) throw Error();
  const response=await authorizedFetch(path+'/'+suffix,{cache:'no-store',signal:AbortSignal.timeout(12000)});
  if (!response.ok) throw Error();
  const payload=await response.json();
  if (payload.status!=='success'||currentOwner()!==owner) throw Error();
  return payload.data;
}

export default function PriceDesk({order,label}:{order:Order;label:string}) {
  const {locale}=useI18n();
  const l=priceLabels(locale);
  const [owner]=useState(currentOwner);
  const [enabled,setEnabled]=useState(false);
  const [open,setOpen]=useState(false);
  useEffect(()=>{
    let active=true;
    read<boolean>(owner,order.id+'/enabled').then(ok=>{if(active)setEnabled(ok===true);}).catch(()=>{});
    return ()=>{active=false;};
  },[order.id,owner]);
  if (!enabled || owner!==currentOwner()) return null;
  return <>
    <Button className="price-launch" onClick={()=>setOpen(true)}>{l('open')}</Button>
    {open && <Desk label={label} order={order} owner={owner} close={()=>setOpen(false)}/>}
  </>;
}

function Desk({order,label,owner,close}:{order:Order;label:string;owner:string|null;close:()=>void}) {
  const {locale,t}=useI18n();
  const l=priceLabels(locale);
  const [view,setView]=useState<View>();
  const [reload,setReload]=useState(0);
  const [error,setError]=useState(false);
  const [notice,setNotice]=useState('');
  const [busy,setBusy]=useState(false);
  const [selected,select]=useState('');
  useEffect(()=>{
    let active=true;
    setView(undefined);
    setError(false);
    read<View>(owner,String(order.id)).then(data=>{if(active)setView(data);})
      .catch(()=>{if(active)setError(true);});
    return ()=>{active=false;};
  },[reload,order.id,owner]);
  const refresh=()=>setReload(n=>n+1);
  const money=(amount:number)=>amount.toLocaleString(locale,{style:'currency',currency:view!.currency,maximumFractionDigits:8});
  return <Drawer open width={520} rootClassName="price-desk" closable={false} maskClosable={!busy} keyboard={!busy}
    onClose={close} title={<>{l('open')}<small className="price-order">{label}</small></>}
    extra={<Button disabled={busy} onClick={close}>{l('closed')}</Button>}>
    <div role="status">{notice}</div>
    {error ? <p role="alert">{l('failed')} <Button onClick={refresh}>{l('retry')}</Button></p>
      : !view ? <p role="status">{l('loading')}</p> : !view.rows.length ? l('none') :
      view.rows.map((row,index)=>{
        const line=order.lines?.find(i=>i.id===row.lineId);
        const id=row.target?.allocationId ?? String(index);
        const detail=row.detail;
        const price=detail?.finalPrice;
        return <section key={id}>
          <div className="price-item">
            <small>{String(index+1).padStart(2,'0')}</small>
            <strong>{productSummary(line,line?.names?.[locale]) || t('purchase.unnamed')}</strong>
            {row.spec && <span>{row.spec}</span>}
          </div>
          <div className="price-pair">
            <span>{row.grams!=null ? row.grams+' g' : row.unit}</span>
            {row.gift ? <b>{l('gift')}</b> : price && detail && detail.state!=='PENDING'
              ? <b>{money(price.amount)} · {l(price.source)} · {l(detail.state)}</b> : <b>{l('pending')}</b>}
          </div>
          {!row.gift && (!row.target ? <p>{l('unallocated')}</p> :
            <><Button block aria-expanded={selected===id} disabled={busy}
              onClick={()=>{select(selected===id?'':id);setNotice('');}}>
              {selected===id ? l('collapse') : l('record')}</Button>
              {selected===id && <Editor key={id+reload} row={row} owner={owner} busy={busy} setBusy={setBusy}
                money={money} refresh={refresh} saved={()=>{setNotice(l('saved'));refresh();}}/>}</>)}
        </section>;
      })}
  </Drawer>;
}

function Editor({row,owner,busy,setBusy,money,refresh,saved}:{row:Row;owner:string|null;busy:boolean;
  setBusy:(v:boolean)=>void;money:(v:number)=>string;refresh:()=>void;saved:()=>void}) {
  const {locale,t}=useI18n();
  const l=priceLabels(locale);
  const target=row.target!;
  const d=row.detail!;
  const frozen=d.state==='BILLED'||d.state==='CONFIRMED';
  const weighted=row.mode==='PER_100G';
  const [pack,setPack]=useState(false);
  const [rate,setRate]=useState('');
  const [reason,setReason]=useState('');
  const [history,setHistory]=useState<Audit[]>();
  const operators=[...new Set(history?.map(entry=>entry.actor))];
  const [error,setError]=useState('');
  const last=useRef({body:'',id:''});
  const valid=/^(?:0|[1-9]\d{0,15})(?:\.\d{1,8})?$/.test(rate)&&Number(rate)>0;
  async function showHistory() {
    setError('');
    try {setHistory(await read<Audit[]>(owner,[target.orderId,target.lineId,target.allocationId].join('/')));}
    catch {setError(l('failed'));}
  }
  async function write(action:Action) {
    if (busy||currentOwner()!==owner) return;
    const body={target,action,reason:reason.trim(),rate:action==='MANUAL'?rate:null,packageTotal:action==='MANUAL'&&pack};
    const encoded=JSON.stringify(body);
    if (last.current.body!==encoded) last.current={body:encoded,id:crypto.randomUUID()};
    setBusy(true);
    setError('');
    try {
      await saveOperation<Target>(last.current.id,'price-revision',path,body,{
        request:(url,init)=>authorizedFetch(url,init,{retryOnUnauthorized:false,withJsonContentType:!!init.body,includeCsrfToken:true}),
        refresh:refreshAuthSession
      },r=>r.orderId===target.orderId&&r.lineId===target.lineId&&r.allocationId===target.allocationId&&r.revision===target.revision+1);
      saved();
    } catch(e) {
      setError((e as {state?:string}).state==='conflict'?l('conflict'):e instanceof Error?e.message:t('operation.pending'));
    } finally {setBusy(false);}
  }
  function basis(detail:Detail) {
    return <div>{l('base')} · {detail.defaultPrice ? money(detail.defaultPrice.amount)+' · '+l(detail.defaultPrice.source):l('pending')}
      {detail.difference!=null && detail.difference!==0 && <div>{l('delta')} · {money(detail.difference)}</div>}</div>;
  }
  const reasonField=<label>{l('reason')}<Input value={reason} maxLength={500} disabled={busy}
    onChange={e=>setReason(e.target.value)}/></label>;
  return <div className="price-editor">
    {basis(d)}
    {row.review ? <strong>{l('review')}</strong> : d.state==='CONFIRMED' && row.refresh ? <>
      <strong>{l('keepPrice')} · {money(d.finalPrice!.amount)}</strong>
      {reasonField}
      {!reason.trim() && <small>{l('why')}</small>}
      <Button type="primary" loading={busy} disabled={busy||!reason.trim()} onClick={()=>write('REFRESH')}>
        {l('evidenceOnly')}
      </Button>
    </> : frozen ? <strong>{l('locked')}</strong> :
      <>
        {weighted && <div className="price-pair">{[false,true].map(v=><Button key={String(v)} disabled={busy}
          aria-pressed={pack===v} onClick={()=>{if(pack!==v){setPack(v);setRate('');}}}>{l(v?'pack':'weight')}</Button>)}</div>}
        <label>{l(pack?'pack':weighted?'weight':'rate')}
          <Input inputMode="decimal" value={rate} disabled={busy} onChange={e=>setRate(e.target.value)}/></label>
        {reasonField}
        {!reason.trim()&&<small>{l('why')}</small>}
        {!valid&&<small>{l('missing')}</small>}
        <Button type={rate?'primary':'default'} loading={busy} disabled={!valid||!reason.trim()} onClick={()=>write('MANUAL')}>{l('save')}</Button>
        {!rate && d.finalPrice && <>
          {row.refresh && <small>{l('update')}</small>}
          <Button type="primary" disabled={!reason.trim()||busy} onClick={()=>write(row.refresh?'REFRESH':'CONFIRM')}>
            {l(row.refresh?'refresh':'confirm')} · {money(d.finalPrice.amount)}</Button></>}
      </>}
    {error && <div role="alert">{error} <Button onClick={refresh}>{l('retry')}</Button></div>}
    <Button disabled={busy} aria-expanded={!!history} onClick={()=>history?setHistory(undefined):showHistory()}>{l('history')}</Button>
    {history?.length===0 && l('empty')}
    {history?.map(h=><div key={h.revision} className="price-audit">
      <strong>{new Date(h.at).toLocaleString(locale)}</strong>
      <small>{l('operator')} {operators.indexOf(h.actor)+1}</small>
      <div>{h.reason} · {h.evidence.detail.state==='PENDING' ? l('pending') : l(h.evidence.detail.state)}</div>
      {h.evidence.override && <div>{l(h.evidence.override.packageTotal?'pack':weighted?'weight':'rate')} · {money(h.evidence.override.rate.unitPrice)}</div>}
      {h.evidence.detail.finalPrice && <div>{money(h.evidence.detail.finalPrice.amount)} · {l(h.evidence.detail.finalPrice.source)}</div>}
      {basis(h.evidence.detail)}
    </div>)}
  </div>;
}
