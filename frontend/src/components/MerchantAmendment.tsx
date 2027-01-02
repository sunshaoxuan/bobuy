import {Alert,Button,Drawer,Input,message,Spin} from 'antd';
import {useEffect,useRef,useState,useSyncExternalStore} from 'react';
import {subscribeToAuthChanges} from '../authStorage';
import {StockOrderDrawer} from './StockOrderDrawer';
import {stockLabels} from './stockLabels';
import {loadAmendmentStock,targetLine} from './amendmentStock';
import {productSummary} from '../displayLabels';
import type {Order} from '../api';
import {localizedContent,useI18n} from '../i18n';
import {currentOwner} from '../merchantOperation';
import {MerchantProductRow} from './MerchantProductPicker';
import {type Addition,type Operation,type Row,type Snapshot,available,deliver,Failure,floor,forget,pending,plan,read} from './amendmentApi';
import {labels} from './amendmentLabels';
import './merchantAmendment.css';

type Props={order:Order;label:string;refresh:()=>Promise<void>};
type Notice='lost'|'conflict'|'failed'|'blocked'|'unknown'|'missing'|'forbidden'|'invalid'|'protected'|'basis';
function Quantity({name,value,minimum,onChange}:{name:string;value:number;minimum:number;onChange:(n:number)=>void}) {
  return <div className="am-quantity">
    <Button aria-label={name+' −'} disabled={value<=minimum} onClick={()=>onChange(value-1)}>−</Button>
    <Input aria-label={name} inputMode="numeric" maxLength={2} value={Number.isNaN(value)?'':value}
      onChange={e=>{if(/^\d{0,2}$/.test(e.target.value))onChange(e.target.value?Number(e.target.value):NaN);}}/>
    <Button aria-label={name+' +'} disabled={value>=99} onClick={()=>onChange(Number.isNaN(value)?minimum:value+1)}>+</Button>
  </div>;
}

export default function MerchantAmendment({order,label,refresh}:Props) {
  const owner=useSyncExternalStore(subscribeToAuthChanges,currentOwner);
  return owner?<Session key={owner+'/'+order.id+'/'+order.orderRevision} owner={owner} label={label} order={order} refresh={refresh}/>:null;
}

function Session({owner,order,label,refresh}:Props & {owner:string}) {
  const {locale,t}=useI18n();
  const l=labels[locale];
  const [enabled,setEnabled]=useState(false);
  const [open,setOpen]=useState(false);
  const [state,setState]=useState<Snapshot>();
  const [counts,setCounts]=useState<Record<number,number>>({});
  const [added,setAdded]=useState<Addition[]>([]);
  const [reason,setReason]=useState('');
  const [review,setReview]=useState(false);
  const [notice,setNotice]=useState<Notice>();
  const [busy,setBusy]=useState(false);
  const [op,setOp]=useState<Operation|undefined>(()=>pending(owner,order.id));
  const [stock,setStock]=useState<Awaited<ReturnType<typeof loadAmendmentStock>>>();
  const [checking,setChecking]=useState<number>();
  const [denied,setDenied]=useState<number>();
  const [stale,setStale]=useState(false);
  const lock=useRef(false);
  const live=useRef(true);
  const scroll=useRef<HTMLDivElement>(null);
  useEffect(()=>{
    live.current=true;
    let active=true;
    available(owner,order.id).then(ok=>{if(active)setEnabled(ok);}).catch(()=>{if(active)setEnabled(false);});
    return ()=>{active=false;live.current=false;};
  },[order.id,owner]);
  useEffect(()=>{scroll.current?.scrollTo(0,0);},[review,notice]);
  if(!enabled&&!op&&!open)return null;
  const changes=state?plan(state,counts,added,locale):undefined;
  const issue=changes?.error?l[changes.error]:!reason.trim()?l.required:'';
  const blocked=notice&& !['invalid','basis','protected'].includes(notice);
  const close=()=>{if(!lock.current&&!stock)setOpen(false);};
  async function manage(snapshot:Snapshot,row:Row) {
    if(lock.current||stock||stale)return;
    lock.current=true;setChecking(row.lineId);setDenied(undefined);
    try {
      const result=await loadAmendmentStock(owner,snapshot,row);
      if(!live.current)return;
      if(result)setStock(result);
      else setDenied(row.lineId);
    } catch {setDenied(row.lineId);}
    finally {lock.current=false;setChecking(undefined);}
  }
  async function load(reload=false) {
    if(lock.current)return;
    if(reload && state && (reason||added.length||Object.keys(counts).length) && !window.confirm(t('operation.leave')))return;
    setOpen(true);
    const reconcile=op&&!op.body&&notice==='lost'&&reload;
    if(op&&!reconcile){setNotice('unknown');return;}
    if(!reload&&state)return;
    lock.current=true;setBusy(true);setNotice(undefined);
    try {
      if(reload&&!reconcile)await refresh();
      if(!live.current)return;
      const allowed=await available(owner,order.id);
      if(!allowed&&!reconcile){setEnabled(false);setNotice('blocked');return;}
      const latest=await read(owner,order);
      if(!live.current)return;
      if(op&&reconcile){
        // The original body was lost. Only retire this exact marker after an explicit,
        // validated read. A newer revision cannot tell us whether our request succeeded.
        const marker=pending(owner,order.id);
        if(marker?.id!==op.id||marker.revision!==op.revision||!Number.isSafeInteger(latest.revision)
          ||latest.revision<op.revision){setNotice('unknown');return;}
        forget(owner,order.id);setOp(undefined);
        if(!allowed){setEnabled(false);setNotice('blocked');return;}
      }
      setStale(false);setDenied(undefined);setState(latest);setCounts({});setAdded([]);setReview(false);
    } catch(e){
      if(reconcile){
        if(e instanceof Failure&&e.message==='conflict')await refresh().catch(()=>undefined);
        setNotice(e instanceof Failure&&e.message==='forbidden'?'forbidden':'lost');
      }else setNotice(e instanceof Failure&&e.message==='conflict'?'conflict':'failed');
    }
    finally {lock.current=false;setBusy(false);}
  }
  async function save(action:'send'|'check'|'retry') {
    if(lock.current)return;
    if(stale||stock)return;
    const operation=action==='send'&&state&&changes?.edits&&!issue&&review&&!op
      ? {id:crypto.randomUUID(),revision:state.revision,body:JSON.stringify({expected:state,edits:changes.edits,reason:reason.trim()})}
      : action!=='send'?op:undefined;
    if(!operation)return;
    lock.current=true;setBusy(true);
    try {
      await deliver(owner,order.id,operation,action);
      if(!live.current)return;
      setOpen(false);setOp(undefined);setState(undefined);setReason('');setReview(false);
      message.success(l.saved);
      try {await refresh();}catch{message.warning(l.refresh);}
    } catch(e) {
      const code=e instanceof Failure?e.message:'unknown';
      const pendingOp=pending(owner,order.id);
      setOp(pendingOp);
      if(code==='forbidden')setNotice('forbidden');
      else if(pendingOp&&code==='missing'&&!pendingOp.body)setNotice('lost');
      else if(pendingOp)setNotice(code==='missing'?'missing':'unknown');
      else if(code==='AMENDMENT_DISABLED'||code==='ORDER_LOCKED'){setEnabled(false);setNotice('blocked');}
      else if(code==='D4_DISPOSITION_REQUIRED'){setReview(false);setNotice('protected');}
      else if(code==='invalid'){setReview(false);setNotice('invalid');}
      else setNotice('conflict');
    } finally {lock.current=false;setBusy(false);}
  }
  const allow=(item:Addition['item'])=>!!item.unit?.trim()&&!!localizedContent(item.specification??{},locale).trim()
    &&item.currency==='JPY'&&!item.reason&&!!item.price&&item.price>0&&Number.isSafeInteger(item.price);
  const body=state&&<>
    {state.rows.map((row,index)=>{
      const id=row.lineId;
      const min=floor(row);
      const qty=counts[id]??row.quantity;
      const diff=qty-row.quantity;
      if(review&&!diff)return null;
      const line=order.lines.find(entry=>entry.id===id);
      const title=productSummary(line,localizedContent(line?.names??{},locale).trim())||l.identify;
      const description=[row.spec,line?.itemNumber!==title&&line?.itemNumber,index+1].filter(Boolean).join(' · ');
      return <section className="am-line" key={id}>
        {!review&&row.quantity>min?<MerchantProductRow rowKey={order.id+'/'+id} currency="JPY"
          current={{id:row.productId,name:title,description,unit:row.unit}} quantity={row.quantity-min}
          onChoose={item=>{
            if(!allow(item)){setNotice('basis');return;}
            setNotice(undefined);
            setCounts({...counts,[id]:min});
            setAdded([...added.filter(a=>a.key!==String(id)),{item,key:String(id),quantity:1}]);
          }}>
          <Button onClick={()=>{
            setCounts({...counts,[id]:diff?row.quantity:min});
            setAdded(added.filter(a=>a.key!==String(id)));
          }}>{diff?l.undo:l.remove}</Button>
        </MerchantProductRow>:
        <div className="am-bar"><b>{title}</b><small>{description}</small></div>}
        <div className="am-bar"><div className="am-stats">{l.allocated} {row.allocated} · {l.short} {row.shortage} · {l.pending} {Math.max(0,(qty||0)-min)} {row.unit}</div>
          {!review&&row.allocated>0&&<Button loading={checking===id} disabled={busy||stale||checking!=null}
            onClick={()=>void manage(state,row)}>{stockLabels(locale)('actions')}</Button>}
        </div>
        {denied===id&&<small role="alert">{l.stockDenied}</small>}
        <div className="am-bar">
          <strong>{row.quantity} → {Number.isNaN(qty)?'?':qty} {row.unit} {diff?('('+(diff>0?'+':'')+diff+')'):''}</strong>
          {!review&&<Quantity name={title+' '+description+' '+l.total} value={qty} minimum={min} onChange={n=>setCounts({...counts,[id]:n})}/>}
        </div>
      </section>;
    })}
    {added.map(({key,item,quantity},index)=>{
      const title=productSummary({skuId:item.id,itemNumber:item.number},localizedContent(item.name,locale).trim())||l.identify;
      const description=[localizedContent(item.specification??{},locale),item.number!==title&&item.number,state.rows.length+index+1].filter(Boolean).join(' · ');
      return <section className="am-line am-new" key={key}>
        <div className="am-bar"><b>{title}</b><small>{description}</small></div>
        <div className="am-bar"><strong>+{quantity||0} {item.unit} × JPY {item.price}</strong>
          {!review&&<Quantity name={title+' '+description+' '+l.total} value={quantity} minimum={1}
            onChange={n=>setAdded(added.map(a=>a.key===key?{...a,quantity:n}:a))}/>}</div>
        {!review&&<Button onClick={()=>{
          setAdded(added.filter(a=>a.key!==key));
          const original=state.rows.find(r=>String(r.lineId)===key);
          if(original)setCounts({...counts,[original.lineId]:original.quantity});
        }}>{l.remove}</Button>}
      </section>;
    })}
    {!review&&<MerchantProductRow rowKey={'new/'+added.length} currency="JPY" current={{name:''}} onChoose={item=>{
      if(!allow(item)){setNotice('basis');return;}
      setNotice(undefined);setAdded([...added,{item,key:crypto.randomUUID(),quantity:1}]);
    }}><b>{l.add}</b></MerchantProductRow>}
    {added.some(a=>state.rows.some(r=>String(r.lineId)===a.key))&&<small>{l.swap}</small>}
    <label>{l.reason}{review?<p>{reason}</p>:<Input.TextArea maxLength={500} autoSize={{minRows:2,maxRows:4}}
      value={reason} onChange={e=>setReason(e.target.value)}/>}</label>
  </>;
  return <>
    <Button className="am-entry" onClick={()=>void load()}>{op?l.check:l.title}</Button>
    <Drawer open={open} rootClassName="am-editor" width="min(100vw, 540px)" closable={false}
      title={review?l.review:l.title} onClose={close} extra={<Button onClick={close} disabled={busy}>{l.close}</Button>}
      footer={<div className="am-stack">
        {stale?<Alert type="warning" showIcon message={l.conflict}/>:notice&&<Alert type="warning" showIcon message={l[notice]}/>}
        {op?<div className="am-bar">
          <Button loading={busy} onClick={()=>void save('check')}>{l.check}</Button>
          {notice==='lost'&&!op.body&&<Button disabled={busy} onClick={()=>void load(true)}>{l.reload}</Button>}
          {notice==='missing'&&op.body&&<Button onClick={()=>void save('retry')} disabled={busy}>{l.retry}</Button>}
        </div>:blocked||stale?<Button loading={busy} onClick={()=>void load(true)}>{l.reload}</Button>:state&&<>
          {issue&&<small>{issue}</small>}
          <div className="am-actions">
            {review&&<Button disabled={busy} onClick={()=>setReview(false)}>{l.back}</Button>}
            <Button type="primary" disabled={!!issue||checking!=null} loading={busy} onClick={()=>{
              if(review)void save('send');else{setNotice(undefined);setReview(true);}
            }}>{review?l.save:l.review}</Button>
          </div>
        </>}
      </div>}>
      <div className="am-scroll" ref={scroll}>
        <div className="am-stack">
          <header><strong>{label}</strong></header>
          {busy&&!state?<Spin/>:body}
        </div>
      </div>
      {stock&&<StockOrderDrawer session={stock.session} profiles={stock.profiles} owner={owner}
        authorized={!stale&&currentOwner()===owner} close={()=>setStock(undefined)} refresh={()=>setStale(true)}
        targetLabel={target=>{
          const line=targetLine(stock.view,target);
          return [productSummary(line,localizedContent(line?.names??{},locale).trim())||l.identify,
            line?.spec||state?.rows.find(r=>target.orderId===state.orderId&&r.lineId===target.lineId)?.spec,
            line?.itemNumber].filter(Boolean).join(' · ');
        }}/>}
    </Drawer>
  </>;
}
