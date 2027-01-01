import {Button,Drawer,Input} from 'antd';
import {useEffect,useRef,useState} from 'react';
import type {MerchantProfile} from '../api';
import {localizedContent,useI18n} from '../i18n';
import {MerchantProductRow} from './MerchantProductPicker';
import {lookupProducts,type ProductChoice} from './merchantProductLookup';
import {RequestError,type Unit} from './requestApi';
import {requestLabels} from './requestLabels';
import {assign,move,receive,saveStock,type Admission,type Command,type Entry,type Key,type Receipt} from './stockApi';
import {profileName,StockFilter,StockList,stockTitle} from './StockList';
import {stockLabels} from './stockLabels';

type Props={owner:string;profiles:MerchantProfile[];requests:Unit[];onBack:(changed:boolean)=>void;
  onLock:(locked:boolean)=>void};
type Mode='list'|'purchase'|'existing'|'assign';

export function StockWorkspace({owner,profiles,requests,onBack,onLock}:Props) {
  const {locale,t}=useI18n();
  const l=stockLabels(locale),r=requestLabels(locale);
  const first=requests[0];
  const [mode,setMode]=useState<Mode>(first?'purchase':'list');
  const [profile,setProfile]=useState('');
  const [entry,setEntry]=useState<Entry>();
  const [target,setTarget]=useState('');
  const [reason,setReason]=useState('');
  const [product,setProduct]=useState<ProductChoice>();
  const [time,setTime]=useState('');
  const [quantity,setQuantity]=useState(String(requests.length||1));
  const [weighted,setWeighted]=useState(false);
  const [cost,setCost]=useState('');
  const [packs,setPacks]=useState<Record<number,{grams?:string;cost?:string}>>({});
  const [chosen,setChosen]=useState<Key[]>([]);
  const [pending,setPending]=useState<Command>();
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const [saved,setSaved]=useState<{receipt:Receipt;op:Command}>();
  const [reload,setReload]=useState(0);
  const [conflict,setConflict]=useState(false);
  const [changed,setChanged]=useState(false);
  const sending=useRef(false);
  const locked=!!pending || busy;
  const name=(id?:string|null)=>profileName(profiles,id,l('shared'));
  useEffect(()=>{
    if(!first)return;
    const c=new AbortController();
    lookupProducts({},'',0,c.signal,first.productId).then(({items})=>{
      if(!c.signal.aborted)setProduct(items.find(p=>p.id===first.productId));
    }).catch(()=>{if(!c.signal.aborted)setError(r('failed'));});
    return ()=>c.abort();
  },[first,reload]);
  const spec=localizedContent(product?.specification??{},locale);
  const count=mode==='existing'?chosen.length:Number(quantity);
  const n=Number.isInteger(count)&&count>0&&count<=500?count:0;
  const pieces=Array.from({length:n},(_,i)=>weighted?
    {originalCost:packs[i]?.cost||null,grams:packs[i]?.grams||''}:{originalCost:cost||null,grams:undefined});
  const same=requests.every(u=>u.productId===first.productId && u.saleUnit===first.saleUnit);
  const valid=mode==='assign'?entry && (entry.profileId||'')!==target && reason.trim():
    same && n && (mode==='existing' || (product?.unit && product.currency && spec &&
      (!first || first.saleUnit===product.unit) && time && Date.parse(time)<=Date.now() &&
      pieces.every(p=>(p.originalCost===null || /^\d{1,8}(\.\d{1,8})?$/.test(p.originalCost)) &&
        (!weighted || (Number(p.grams)>0 && /^\d{1,10}(\.\d{1,4})?$/.test(p.grams!))))));
  function back() {
    if(locked)return;
    if(mode==='list' || (saved && first))return onBack(changed);
    if(!saved && !window.confirm(t('operation.leave')))return;
    if(first)return onBack(changed);
    setConflict(false);setSaved(undefined);setError('');setMode('list');setEntry(undefined);setReason('');
    setProduct(undefined);setTime('');setQuantity('1');setCost('');setPacks({});setWeighted(false);
  }
  async function submit() {
    if(sending.current || !valid)return;
    const op=pending??(mode==='assign'?assign(entry!.stock.unit,target||null,reason.trim()):
      receive(requests,mode==='existing'?chosen:{product:product!,spec,purchasedAt:time,pieces,weighted}));
    sending.current=true;setPending(op);onLock(true);setBusy(true);setError('');
    try {
      const receipt=await saveStock(owner,op,!!pending);
      setSaved({receipt,op});setPending(undefined);onLock(false);setChanged(true);
      if(mode==='assign')setProfile(target);
    } catch(e) {
      if(e instanceof RequestError && (e.kind==='invalid'||e.kind==='conflict'||(e.kind==='forbidden'&&!pending))) {
        setPending(undefined);onLock(false);
        setConflict(e.kind==='conflict');
        setError(e.kind==='forbidden'?t('operation.forbidden'):e.kind==='conflict'?r('conflict'):l('check'));
      } else setError(t('operation.pending'));
    } finally {sending.current=false;setBusy(false);}
  }
  const title=mode==='list'?l('list'):mode==='assign'?l('assign'):first?l('transfer'):l('new');
  const hint=mode==='assign'?l('assign')+' · '+r('reason'):!same?l('same'):mode==='existing'?r('select'):l('check');
  return <Drawer open rootClassName="rq-panel" width="min(100vw, 620px)" title={title} closable={false}
    maskClosable={false} keyboard={!locked} onClose={back} extra={<Button disabled={locked} onClick={back}>{l('back')}</Button>}>
    <div className="rq-stack stock-form">
      {saved?<div className="rq-stack rq-receipt" role="status">
        <strong>{r('receipt')} · {l('unit')} × {saved.receipt.units.length}</strong>
        {saved.receipt.requests?.state==='PENDING' && <b>{l('restored')}</b>}
        <small>{r('op')} {saved.op.id}</small>
        {saved.receipt.units.map((u,i)=><div key={u.stockUnitId}>
          <b>#{i+1} · {name(mode==='assign'?target:saved.op.matches[i]?.profileId)}</b>
          <small>{u.stockUnitId}</small>
        </div>)}
        <Button onClick={back}>{l('back')}</Button>
      </div>:mode==='list'?<>
        <Button type="primary" onClick={()=>setMode('purchase')}>{l('new')}</Button>
        <StockFilter profiles={profiles} value={profile} onChange={setProfile}/>
        <StockList owner={owner} profiles={profiles} profile={profile} control={e=>
          <Button onClick={()=>{setReason('');setEntry(e);setTarget(e.profileId||'');setMode('assign');}}>{l('assign')}</Button>}/>
      </>:<>
        {mode==='assign' && entry?<div className="rq-stack stock-summary">
          <b>{stockTitle(entry)}</b>
          <small>{entry.stock.unit.stockUnitId}</small>
          <div>{name(entry.profileId)} → {name(target)}</div>
          <StockFilter disabled={locked} profiles={profiles} value={target} onChange={setTarget}/>
          {entry.profileId && <small>{l('warning')}</small>}
          <Input aria-label={r('reason')} placeholder={r('reason')} value={reason} disabled={locked} maxLength={500}
            onChange={e=>setReason(e.target.value)}/>
        </div>:<>
          {first && <>
            <div className="rq-tools">{(['purchase','existing'] as const).map(m=>
              <Button key={m} disabled={locked} aria-pressed={mode===m} onClick={()=>{setMode(m);if(!conflict)setError('');}}>
                {m==='purchase'?l('buy'):l('existing')}</Button>)}</div>
            <div className="stock-summary">
              <strong>{l('order')} · {Math.min(n,requests.length)} / {requests.length}</strong>
              <ol>{requests.map((u,i)=><li key={u.requestUnitId}>{name(u.profileId)} · {u.evidence} · {i<n?l('planned')+' #'+(i+1):l('remaining')}</li>)}</ol>
              {n>requests.length && <b>{l('shared')} +{n-requests.length}</b>}
            </div>
          </>}
          {mode==='existing'?<StockList key={reload} owner={owner} profiles={profiles} profile="" match={first} control={e=>{
            const key=e.stock.unit;
            const i=chosen.findIndex(u=>u.stockUnitId===key.stockUnitId);
            return <Button aria-pressed={i>=0} disabled={locked || (i<0 && chosen.length>=requests.length)}
              onClick={()=>setChosen(i<0?[...chosen,key]:chosen.filter((_,j)=>i!==j))}>{i<0?r('select'):'#'+(i+1)}</Button>;
          }}/>:<div className="rq-stack stock-summary">
            {!first && <MerchantProductRow rowKey={owner} disabled={locked}
              current={{id:product?.id,name:product?localizedContent(product.name,locale):''}}
              onChoose={p=>{setProduct(p);setCost('');setPacks({});}}/>}
            {product?<strong>{[localizedContent(product.name,locale),product.number||product.id,spec,product.unit,product.currency].filter(Boolean).join(' · ')}</strong>:
              first && <Button onClick={()=>setReload(x=>x+1)}>{first.productId} · {t('tripNav.retry')}</Button>}
            <label>{l('purchased')}<Input type="datetime-local" value={time} disabled={locked} onChange={e=>setTime(e.target.value)}/></label>
            <div className="rq-tools">{[false,true].map(w=><Button key={String(w)} disabled={locked}
              aria-pressed={weighted===w} onClick={()=>setWeighted(w)}>{l(w?'weight':'piece')}</Button>)}</div>
            <label>{t('orders.form.quantity.label')} (1–500)<Input type="number" min={1} max={500}
              value={quantity} disabled={locked} onChange={e=>setQuantity(e.target.value)}/></label>
            {!weighted?<label>{l('cost')}<Input inputMode="decimal" value={cost} disabled={locked} onChange={e=>setCost(e.target.value)}/></label>:
              pieces.map((_,i)=><div key={i} className="rq-tools">
                <label>#{i+1} · g<Input inputMode="decimal" disabled={locked} value={packs[i]?.grams||''}
                  onChange={e=>setPacks({...packs,[i]:{...packs[i],grams:e.target.value}})}/></label>
                <label>{l('cost')}<Input inputMode="decimal" disabled={locked} value={packs[i]?.cost||''}
                  onChange={e=>setPacks({...packs,[i]:{...packs[i],cost:e.target.value}})}/></label>
              </div>)}
          </div>}
        </>}
        {pending && <small>{r('op')} {pending.id}</small>}
        {error && <div role="alert">{error}</div>}
        {conflict && <Button onClick={()=>{
          if(first && window.confirm(t('operation.leave')))onBack(true);
          else if(first)return;
          else if(mode==='assign'){setMode('list');setConflict(false);setError('');}
          else {setConflict(false);setError('');setProduct(undefined);setCost('');setPacks({});}
        }}>{r('refresh')}</Button>}
        {!valid && <small>{hint}</small>}
        <Button type="primary" loading={busy} disabled={!valid || busy || conflict} onClick={submit}>{pending?r('check'):r('confirm')+' · '+title}</Button>
      </>}
    </div>
  </Drawer>;
}

// The order host must supply server admission, current versions and its own pending-operation guard.
export function StockOrderControl({admission,entries,locked,onConfirm}:{
  admission?:Admission;entries:Entry[];locked:boolean;onConfirm:(op:Command)=>void
}) {
  const {locale}=useI18n();
  const [reason,setReason]=useState('');
  if(!admission || !entries.length || entries.length>500)return null;
  const {action,target,profileId}=admission;
  if(entries.some(({stock:s,profileId:p})=>(p && p!==profileId) || (action==='ADD'?
    s.state!==(p?'RESERVED':'AVAILABLE'):!target || s.state!=='ALLOCATED' || s.orderId!==target.orderId ||
    s.lineId!==target.lineId || (action==='RETURN_PUBLIC' && p))))return null;
  const label=requestLabels(locale)('reason');
  return <div className="rq-stack">
    <label>{label}<Input disabled={locked} maxLength={500} value={reason} onChange={e=>setReason(e.target.value)}/></label>
    <Button disabled={locked || !reason.trim()} onClick={()=>onConfirm(move(admission,entries.map(e=>e.stock.unit),reason.trim()))}>
      {stockLabels(locale)(action)} × {entries.length}</Button>
  </div>;
}
