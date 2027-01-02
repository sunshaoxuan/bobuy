import {useProductSummaries} from './useProductSummaries';
import {Button,Drawer,Input} from 'antd';
import {useEffect,useMemo,useRef,useState} from 'react';
import {useBlocker} from 'react-router-dom';
import type {MerchantProfile} from '../api';
import {productSummary} from '../displayLabels';
import type {DisplayScope} from './useStockAccess';
import {localizedContent,useI18n} from '../i18n';
import {RequestError} from './requestApi';
import {requestLabels} from './requestLabels';
import {stockLabels} from './stockLabels';
import {profileName,StockHistory,StockList,stockTitle} from './StockList';
import {entryOperation,previewStock,saveOrderStock,unitOperation,withdrawOperation,
  type LineScope,type OrderOperation,type Preview,type Target} from './stockOrderApi';
import type {Key} from './stockApi';

type Item=LineScope['units'][number];
type Action=Item['actions'][number]|'withdraw';
export type StockSession={tripId:number;profileId:string;scope?:DisplayScope;shared?:boolean};
export function StockOrderDrawer({session,owner,profiles,close,refresh,authorized,targetLabel}:{
  targetLabel:(target:Target)=>string;
  authorized:boolean;
  session:StockSession;owner:string;profiles:MerchantProfile[];close:()=>void;refresh:()=>void
}) {
  const {locale,t}=useI18n();
  const l=stockLabels(locale),r=requestLabels(locale);
  const {tripId,profileId,scope}=session;
  const name=(id:string)=>profileName(profiles,id,l('shared'));
  const [shared,setShared]=useState(!!session.shared);
  const [selected,setSelected]=useState<Key[]>([]);
  const [preview,setPreview]=useState<Preview>();
  const rows=useMemo(()=>scope?scope.units.map(u=>u.entry):preview?.rows??[],[scope,preview]);
  const products=useProductSummaries(rows);
  const line=scope?.orderLine;
  const titleFor=(u:Item)=>stockTitle(u.entry,products.get(u.entry.stock.item.productId) ||
    productSummary(line,localizedContent(line?.names??{},locale)) || t('purchase.unnamed'));
  const [item,setItem]=useState<Item>();
  const [action,setAction]=useState<Action>();
  const [destination,setDestination]=useState<Target>();
  const [reason,setReason]=useState('');
  const [qty,setQty]=useState('1');
  const [time,setTime]=useState('');
  const [busy,setBusy]=useState(false);
  const [pending,setPending]=useState<OrderOperation>();
  const [saved,setSaved]=useState<{id:string;orders:number[]}>();
  const [error,setError]=useState('');
  const [stale,setStale]=useState(false);
  const running=useRef(false);
  const allowed=useRef(authorized);
  useEffect(()=>{allowed.current=authorized;return ()=>{allowed.current=false;};},[authorized]);
  const locked=busy||!!pending;
  const dirty=!saved && (locked||!!action||!!selected.length);
  const blocker=useBlocker(dirty);
  useEffect(()=>{
    if(blocker.state!=='blocked')return;
    if(locked||!window.confirm(t('operation.leave')))blocker.reset();
    else blocker.proceed();
  },[blocker,locked,t]);
  useEffect(()=>{
    if(!dirty)return;
    function warn(e:BeforeUnloadEvent){e.preventDefault();e.returnValue='';}
    window.addEventListener('beforeunload',warn);
    return ()=>window.removeEventListener('beforeunload',warn);
  },[dirty]);
  function leave(){
    if(!locked && (!dirty||window.confirm(t('operation.leave')))){
      close();
      if(stale)refresh();
    }
  }
  function choose(a?:Action,u?:Item){
    setItem(u);setAction(a);setDestination(undefined);setReason('');setError('');
  }
  async function review(){
    if(running.current||!authorized)return;
    running.current=true;setBusy(true);setError('');
    try {setPreview(await previewStock(owner,{tripId,profileId,units:selected}));}
    catch(e){setError(e instanceof RequestError && e.kind==='forbidden'?t('operation.forbidden'):
      e instanceof RequestError && e.kind==='conflict'?r('conflict'):r('failed'));}
    finally {running.current=false;setBusy(false);}
  }
  async function submit(){
    if(running.current||stale||(!authorized&&!pending))return;
    running.current=true;setBusy(true);setError('');
    try {
      const op=pending??(preview?entryOperation(preview):action==='withdraw'?
        withdrawOperation(scope!,Number(qty),reason,time):unitOperation(scope!,item!.entry,action!,reason,destination));
      setPending(op);
      const orders=await saveOrderStock(owner,op,!!pending,()=>allowed.current);
      setSaved({id:op.id,orders});setPending(undefined);refresh();
    } catch(e) {
      if(e instanceof RequestError && (e.kind==='conflict'||e.kind==='invalid'||(e.kind==='forbidden'&&!pending))){
        setPending(undefined);
        if(e.kind==='conflict'){setPreview(undefined);setStale(!!scope);}
        setError(e.kind==='forbidden'?t('operation.forbidden'):r(e.kind));
      } else setError(t('operation.pending'));
    } finally {running.current=false;setBusy(false);}
  }
  const limit=Math.min(500,scope?.withdrawable??0);
  const valid=preview || (action && reason.trim() && (action!=='TRANSFER'||destination) &&
    (action!=='withdraw'||(Number.isInteger(+qty)&&+qty>=1&&+qty<=limit)));
  const recipient=scope?.destinations.find(d=>d.target===destination);
  const cancels=action==='PUBLIC'||action==='TRANSFER'||action==='RETURN_STORE';
  const keepsQuantity=action==='RETURN_PUBLIC'||action==='CORRECTION';
  const title=name(profileId)+' · '+(scope?targetLabel(scope.target)||r('order'):l('list'));
  return <Drawer rootClassName="rq-panel" placement="bottom" height="90dvh" open title={title}
    closable={false} keyboard={!locked} maskClosable={!dirty} onClose={leave}
    extra={<Button disabled={locked} onClick={leave}>{l('back')}</Button>}
    footer={!saved && (action||selected.length>0)?<div className="rq-stack">
      {error && <div role="alert">{error}</div>}
      {!scope && !preview?<div className="rq-tools">
        <Button disabled={locked} onClick={()=>{setSelected([]);setError('');}}>{r('clear')}</Button>
        <Button disabled={locked||!authorized} type="primary" onClick={review}>{l('preview')} · {selected.length}</Button>
      </div>:<>
        {!valid && <small>{action==='TRANSFER'&&!destination?l('recipient'):!reason.trim()?r('reason'):t('orders.form.quantity.label')+' 1–'+limit}</small>}
        <div className="rq-tools">
          {!locked && !stale && <Button onClick={()=>{choose();setPreview(undefined);}}>{t('common.cancel')}</Button>}
          <Button type="primary" danger={cancels} loading={busy} disabled={!valid||busy||stale||(!authorized&&!pending)} onClick={submit}>
            {pending?r('check'):r('confirm')+' · '+l(action??'ADD')}</Button>
        </div>
      </>}
    </div>:null}>
    <div className="rq-stack stock-form">
      {!authorized && !saved && <div role="alert">{t('operation.forbidden')}</div>}
      {saved?<div className="rq-receipt" role="status"><strong>{r('receipt')} · {l(action??'ADD')}{saved.orders.length>0 && ' · '+r('order')+' × '+saved.orders.length}</strong></div>
      :preview?<>
        <strong>{l('match')} × {preview.matchedCount} · {l('added')} × {preview.addedCount}</strong>
        {preview.createOrder && <b>{l('create')}</b>}
        {preview.rows.map((row,i)=><article key={row.unit.stockUnitId}>
          <b>{i+1} · {products.get(row.productId)||t('purchase.unnamed')} · {row.spec} · {row.saleUnit} {row.grams!=null && row.grams+' g'}</b>
          <div>{row.target?[l('match'),targetLabel(row.target)].filter(Boolean).join(' · '):
            l('added')+' · JPY '+row.price+(row.grams!=null?' / 100 g':'')}</div>
        </article>)}
      </>:!scope?<>
        <div className="rq-tools">{[false,true].map(s=><Button key={String(s)} aria-pressed={s===shared}
          disabled={locked} onClick={()=>setShared(s)}>{l(s?'shared':'reserved')}</Button>)}</div>
        <StockList owner={owner} profiles={profiles} tripId={tripId} profile={shared?'':profileId} control={e=>{
          const key=e.stock.unit;
          const checked=selected.some(u=>u.stockUnitId===key.stockUnitId);
          return <Button disabled={locked || (!checked && selected.length>=99)} aria-pressed={checked} onClick={()=>{
            setError('');setSelected(checked?selected.filter(u=>u.stockUnitId!==key.stockUnitId):[...selected,key]);
          }}>{r(checked?'selected':'select')}</Button>;
        }}/>
      </>:action?<div className="rq-stack stock-summary">
        <strong>{l(action)}</strong>
        {item && scope && <>
          <b>{titleFor(item)}</b>
          {cancels && <strong>{l('cancelOne')}</strong>}
          <div className="stock-impact">
            <div><span>{l('original')}</span><b>{line?line.quantity+' → '+(keepsQuantity?line.quantity:line.quantity-1):
              keepsQuantity?l('sameQty'):'−1'}</b></div>
            <div><span>{l('pending')}</span><b>{action==='RETURN_PUBLIC'?'+1':l('sameQty')}</b></div>
            <div><span>{l('to')}</span><b>{action==='TRANSFER'?recipient?name(recipient.profileId):l('recipient'):
              action==='KEEP_FOR_CUSTOMER'?name(profileId)+' · '+l('reserved'):
              action==='RETURN_STORE'?l('returned'):action==='CORRECTION'?l('sameQty'):l('shared')}</b></div>
          </div>
          {!keepsQuantity && scope.lastUnit && <strong role="alert">{l('last')}</strong>}
          {action==='TRANSFER' && recipient && <small>{l('covered')}</small>}
        </>}
        {action==='withdraw' && <>
          <label>{t('orders.form.quantity.label')} (1–{limit})<Input type="number" min={1} max={limit} disabled={locked}
            value={qty} onChange={e=>setQty(e.target.value)}/></label>
          <label>{r('time')} · {r('optional')}<Input type="datetime-local" value={time} disabled={locked}
            onChange={e=>setTime(e.target.value)}/></label>
        </>}
        {action==='TRANSFER' && scope.destinations.filter(d=>d.profileId!==profileId).map((d,i)=>
          <Button key={d.target.orderId+'/'+d.target.lineId} disabled={locked} aria-pressed={destination===d.target}
            onClick={()=>setDestination(d.target)}>{name(d.profileId)} · {targetLabel(d.target)||r('order')+' '+(i+1)}</Button>)}
        {action==='CORRECTION' && l('note')}
        {action==='RETURN_STORE' && l('returnNote')}
        <label>{action==='withdraw'?r('evidence'):r('reason')}<Input.TextArea maxLength={500} disabled={locked}
          value={reason} onChange={e=>setReason(e.target.value)}/></label>
      </div>:<>
        {limit>0 && <Button disabled={!authorized} onClick={()=>choose('withdraw')}>{l('withdraw')} · {limit}</Button>}
        {scope.units.map(u=><article key={u.entry.stock.unit.stockUnitId}>
          <strong>{titleFor(u)}</strong>
          <StockHistory owner={owner} id={u.entry.stock.unit.stockUnitId} profiles={profiles}/>
          <UnitChoice unit={u} authorized={authorized} onChoose={choose}
            canTransfer={scope.destinations.some(d=>d.profileId!==profileId)}/>
        </article>)}
      </>}
    </div>
  </Drawer>;
}

function UnitChoice({unit,authorized,canTransfer,onChoose}:{
  unit:Item;authorized:boolean;canTransfer:boolean;onChoose:(action:Action,unit:Item)=>void
}) {
  const {locale}=useI18n();
  const l=stockLabels(locale);
  const [wanted,setWanted]=useState<boolean>();
  const actions=unit.actions.filter(a=>(a!=='RETURN_PUBLIC'||!unit.entry.profileId) &&
    (a!=='TRANSFER'||canTransfer));
  if(actions.includes('CORRECTION'))return <Button disabled={!authorized}
    onClick={()=>onChoose('CORRECTION',unit)}>{l('CORRECTION')}</Button>;
  const keep=actions.filter(a=>a==='RETURN_PUBLIC'||a==='KEEP_FOR_CUSTOMER');
  const cancel=actions.filter(a=>a==='PUBLIC'||a==='TRANSFER'||a==='RETURN_STORE');
  if(!actions.length)return null;
  return <div className="rq-stack stock-choice" role="group" aria-label={l('question')}>
    <b>{l('question')}</b>
    <div className="rq-tools">
      {[true,false].map(value=>(value?keep:cancel).length>0 &&
        <Button key={String(value)} disabled={!authorized} aria-pressed={wanted===value}
          onClick={()=>setWanted(value)}>{l(value?'wants':'declines')}</Button>)}
    </div>
    {wanted!==undefined && (wanted?keep:cancel).map(a=>
      <Button key={a} disabled={!authorized} onClick={()=>onChoose(a,unit)}>
        {l(a==='RETURN_PUBLIC'?'replace':a==='KEEP_FOR_CUSTOMER'?'later':a)}
      </Button>)}
  </div>;
}
