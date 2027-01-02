import {letter} from './customerLabels';
import { productSummary } from '../displayLabels';
import {Button,Input,Select} from 'antd';
import {useEffect,useRef,useState} from 'react';
import {tripCustomers,type MerchantProfile,type Order,type ChatMessage} from '../api';
import {localizedContent,useI18n} from '../i18n';
import {checkOwner,DraftError} from './multiDraftApi';
import {chatPage,confirmation,confirmPreview,matches,preview,PreviewError,
  type Preview,type Confirmation,type Receipt} from './previewApi';
import {previewLabels} from './previewLabels';
import {multiLabels} from './multiDraftLabels';
import './merchantPreview.css';

export type Mode='paste'|'chat';
type Props={owner:string|null;profile:MerchantProfile;customerName?:string;tripId:number|null;tripName:string;mode:Mode;
  back:(original?:string)=>void;open:(id:string)=>Promise<void>;amended:(trip:number)=>void};

function Messages({owner,account,path,selected,select,disabled}:{disabled:boolean;owner:string|null;account:number;path:string;
  selected:ChatMessage[];select:(items:ChatMessage[])=>void}){
  const {locale,t}=useI18n();
  const l=previewLabels[locale];
  const [items,setItems]=useState<ChatMessage[]>([]);
  // Private history is indexed by literal participants, including legacy CUST-prefixed senders.
  const [pages,setPages]=useState<{path:string;cursor?:number}[]>(()=>path.startsWith('private')?
    [{path},{path:path.replace('&userB=', '&userB=CUST-')}]:[{path}]);
  const [busy,setBusy]=useState(true);
  const [failed,setFailed]=useState(false);
  const generation=useRef(0);
  async function load(){
    const ticket=++generation.current;
    setBusy(true);setFailed(false);
    try{
      const results=await Promise.all(pages.map(page=>chatPage(owner,page.path,page.cursor)));
      if(ticket!==generation.current)return;
      const rows=results.flatMap(page=>page.messages).filter(m=>m.id && m.type==='TEXT' && m.content.trim() &&
        [String(account),'CUST-'+account].includes(m.senderId) &&
        (!path.startsWith('private')||(!m.orderId&&!m.tripId)));
      setItems(previous=>[...new Map([...previous,...rows].map(m=>[m.id,m])).values()].sort((a,b)=>b.id!-a.id!));
      setPages(results.flatMap((page,i)=>page.hasMore && page.nextCursor?
        [{path:pages[i].path,cursor:page.nextCursor}]:[]));
    }catch{if(ticket===generation.current)setFailed(true);}
    finally{if(ticket===generation.current)setBusy(false);}
  }
  useEffect(()=>{void load();return ()=>{generation.current++;};},[]);
  return <div className="md-stack">
    {items.map(m=>{
      const active=selected.some(s=>s.id===m.id);
      return <Button key={m.id} className="pv-message" aria-pressed={active} type={active?'primary':'default'}
        disabled={disabled||(!active && selected.length>=20)} onClick={()=>select(active?selected.filter(s=>s.id!==m.id):[...selected,m])}>
        <span>{m.createdAt && <small>{new Date(m.createdAt).toLocaleString(locale)}</small>}{m.content}</span>
      </Button>;
    })}
    {busy?t('browse.loading'):failed?<div role="alert">{l.failed} <Button onClick={load}>{t('tripNav.retry')}</Button></div>:
      pages.length?<Button onClick={load}>{l.more}</Button>:!items.length?l.empty:null}
  </div>;
}

function Differences({data,order}:{data:Preview;order?:Order}){
  const {locale}=useI18n();
  const l=previewLabels[locale];
  const products=data.fragments.flatMap(f=>f.candidates);
  return <>
    <div className="md-source"><b>{multiLabels[locale].original}</b>
      {data.originals.map(o=><div key={o.sourceKey}>{o.text}</div>)}</div>
    <span>{data.aiAvailable?l.ai:l.offline}</span>
    {data.fragments.map(f=><section className="md-line" key={f.fragmentId}>
      <b>{l.actions[['ADD','REMOVE','SET','CANCEL','SWAP'].indexOf(f.action)]||l.review} · {f.text}</b>
      {f.review && <strong>{l.review}</strong>}
      {f.review && f.candidates.map(p=><div key={p.id}>{[localizedContent(p.name,locale),p.number,
        localizedContent(p.specification??{},locale),p.unit].filter(Boolean).join(' · ')}</div>)}
      {f.changes.map(c=>{
        const product=products.find(p=>p.id===c.productId);
        const old=order?.lines.find(line=>line.skuId===c.productId);
        return <div key={c.productId}>
          <div>{[localizedContent(product?.name??{},locale)||productSummary(old)||'—',
            localizedContent(product?.specification??{},locale)||old?.spec].filter(Boolean).join(' · ')}</div>
          <strong>{c.before} → {c.after} {product?.unit||old?.saleUnit}</strong>
          <small>{l.delta} {c.deltaFromOriginal>0?'+':''}{c.deltaFromOriginal} · {l.bought} {c.purchased} · {l.remaining} {c.remaining}</small>
        </div>;
      })}
    </section>)}
  </>;
}

export default function MerchantPreview({owner,profile,customerName,tripId,tripName,mode,back,open,amended}:Props){
  const {locale,t}=useI18n();
  const l=previewLabels[locale];
  const m=multiLabels[locale];
  const [orders,setOrders]=useState<Order[]>([]);
  const [loadFailed,setLoadFailed]=useState(false);
  const [attempt,retry]=useState(0);
  const [orderId,setOrderId]=useState<number|null>(null);
  const [channel,setChannel]=useState<'private'|'trip'|'order'>(tripId?'trip':'private');
  const [selected,select]=useState<ChatMessage[]>([]);
  const [text,setText]=useState('');
  const [data,setData]=useState<Preview>();
  const [error,setError]=useState('');
  const [pending,setPending]=useState<Confirmation>();
  const [receipt,setReceipt]=useState<Receipt>();
  const [busy,setBusy]=useState(false);
  const flight=useRef(false);
  const registration=useRef<{body:string;id:string}>();
  const account=profile.accountId;
  const orderLabel=(o:Order,i:number)=>[productSummary(o.lines[0])||t('support.order'),orders.length>1?letter(i):''].filter(Boolean).join(' · ');
  const order=orders.find(o=>o.id===orderId);
  const target={profileId:profile.id,tripId,orderId};
  const path=channel==='private'?'private/cursor?userA='+owner+'&userB='+account:
    channel==='trip'?'trips/'+tripId+'/cursor':'orders/'+orderId+'/cursor';
  useEffect(()=>{
    if(!tripId)return;
    let active=true;
    setLoadFailed(false);
    tripCustomers(tripId).view().then(view=>{
      checkOwner(owner);
      if(active && view.trip.id===tripId)setOrders(view.entries.filter(e=>e.editable &&
        (e.profileId?e.profileId===profile.id:account!=null && e.order.customerId===account) &&
        (e.order.customerId==null||e.order.customerId===account)).map(e=>e.order));
    }).catch(()=>{if(active)setLoadFailed(true);});
    return ()=>{active=false;};
  },[attempt,owner,profile.id,account,tripId]);

  async function run(confirm=false){
    if(flight.current)return;
    flight.current=true;setBusy(true);setError('');
    try{
      if(receipt?.draftId){await open(receipt.draftId);return;}
      if(!confirm){
        const source={...target,...(mode==='paste'?{text}:{messageIds:selected.map(m=>m.id!).sort((a,b)=>a-b)})};
        const body=JSON.stringify(source);
        if(registration.current?.body!==body)registration.current={body,id:crypto.randomUUID()};
        setData(await preview(owner,source,registration.current.id));
        return;
      }
      const op=pending??confirmation(data!);
      setPending(op);
      const result=await confirmPreview(owner,op,!!pending);
      setPending(undefined);setReceipt(result);
      if(result.draftId)await open(result.draftId);
      else if(tripId)amended(tripId);
    }catch(e){
      const code=e instanceof PreviewError?e.code:e instanceof DraftError?'FORBIDDEN':'NETWORK';
      if(confirm && ['NETWORK','MISSING','AUTH'].includes(code)){setError('PENDING');return;}
      setPending(undefined);
      if(e instanceof PreviewError && code==='PREVIEW_CHANGED' && e.current && data &&
        matches(e.current,target) && e.current.pasteEventId===data.pasteEventId && e.current.source===data.source){
        setData(e.current);setError(code);
      }else setError(code==='PREVIEW_CHANGED'?'CONFLICT':code);
    }finally{flight.current=false;setBusy(false);}
  }

  const used=['SOURCE_USED','FRAGMENT_USED','OPERATION_CONFLICT'].includes(error);
  const denied=error==='FORBIDDEN';
  const blocked=used||denied||!!(data && error && !pending && error!=='PREVIEW_CHANGED');
  const message=error==='OPERATION_CONFLICT'?t('operation.conflict'):used?l.used:denied?t('operation.forbidden'):pending?l.pending:
    error==='PREVIEW_CHANGED'?l.changed:blocked?l.locked:l.failed;
  const raw=mode==='paste'?text:selected.map(m=>m.content).join('\n');
  const invalid=!raw.trim()||raw.length>4000||(!data && !!orderId && !order);
  const needsReview=!!orderId && data?.fragments.some(f=>f.review);
  return <div className="md-stack pv-entry">
    <strong>{customerName??profile.alias} · {tripName}</strong>
    {receipt?<div className="md-line" role="status">
      {receipt.draftId?<Button disabled={busy} onClick={()=>void run()}>{l.open}</Button>:
        <strong>{l.done}</strong>}
      <Button onClick={()=>back()}>{m.close}</Button>
    </div>:<>
      {data?<b>{order?orderLabel(order,orders.indexOf(order)):l.fresh}</b>:<>
        <Select aria-label={l.target} value={order?.id??0} disabled={busy||denied||used}
          options={[{value:0,label:l.fresh},...orders.map((o,i)=>({value:o.id,label:l.amend+' · '+orderLabel(o,i)}))]}
          onChange={id=>{setOrderId(id||null);select([]);setChannel(id?'order':tripId?'trip':'private');setError('');}}/>
        {loadFailed && <span>{m.failed} <Button onClick={()=>retry(n=>n+1)}>{t('tripNav.retry')}</Button></span>}
        {mode==='paste'?<Input.TextArea rows={5} aria-label={m.original} placeholder={m.original} disabled={busy||denied||used}
          value={text} onChange={e=>{setText(e.target.value);setError('');}}/>:
          !account?<span>{l.account}</span>:<>
            <div className="md-bar">{(['private','trip','order'] as const).filter(key=>key==='private'||(key==='trip'?tripId:orderId))
              .map(key=><Button key={key} disabled={busy||denied||used} aria-pressed={channel===key} type={channel===key?'primary':'default'}
                onClick={()=>{if(channel!==key){setChannel(key);select([]);setError('');}}}>{l[key]}</Button>)}</div>
            <div className="pv-chat">
              <Messages disabled={busy||denied||used} key={path} owner={owner} path={path} account={account} selected={selected} select={select}/>
            </div>
          </>}
        <small>{l.limit}</small>
      </>}
      {error && <div role="alert">{message}</div>}
      {data && <Differences data={data} order={order}/>}
      <div className="md-bar">
        {!pending && <Button disabled={busy} onClick={()=>back(mode==='paste' && !orderId && !denied && !used && (!data||!error) && text.trim() && text.length<=4000?text:undefined)}>{l.manual}</Button>}
        {data && !pending && !used && !denied && <Button disabled={busy} onClick={()=>{setData(undefined);setError('');}}>{l.edit}</Button>}
        {!blocked && !needsReview && <Button type="primary" disabled={!data && invalid} loading={busy}
          onClick={()=>void run(!!data)}>{pending?m.check:data?orderId?l.amend:l.draft:l.preview}</Button>}
      </div>
    </>}
  </div>;
}
