import {Alert,Button,Input,Space} from 'antd';
import {useEffect,useState} from 'react';
import {liveCartApi,type LiveCart} from '../api';
import {localizedContent,useI18n} from '../i18n';

export default function LiveCarts() {
 const {locale,t}=useI18n();
 const [carts,setCarts]=useState<LiveCart[]>([]);
 const [selected,setSelected]=useState<number>();
 const [text,setText]=useState('');
 const [orderId,setOrderId]=useState('');
 const [error,setError]=useState('');
 const [notice,setNotice]=useState('');
 const [busy,setBusy]=useState(false);
 useEffect(()=>{let current=true;void liveCartApi.merchantChanges(0).then(result=>{if (current) setCarts(result.changes);}).catch(()=>{if (current) setError(t('purchase.refresh'));});return ()=>{current=false;};},[t]);
 const cart=carts.find(item=>item.id===selected)??carts[0];
 async function submit(recognize:boolean,target:'cart'|'order') {
  if (!text.trim()) return;
  setBusy(true);setError('');
  try {
   const operationId=crypto.randomUUID();
   const result=target==='order'
    ? await liveCartApi.merchantAddForTarget({operationId,expectedVersion:cart?.version??0,text:text.trim(),recognize,orderId:Number(orderId)})
    : cart? await liveCartApi.merchantAdd(cart.id,{operationId,expectedVersion:cart.version,text:text.trim(),recognize}):null;
   if (!result) return;
   setCarts(current=>current.some(item=>item.id===result.cart.id)?current.map(item=>item.id===result.cart.id?result.cart:item):[result.cart,...current]);
   setSelected(result.cart.id);setText('');
   const names=result.alreadyPresent.map(item=>localizedContent(item.name,locale)||item.requestedName).filter(Boolean);
   setNotice(names.length?t('purchase.already',{names:names.join('、')}):t('purchase.added'));
  } catch (reason) { setError((reason as Error).message); }
  finally { setBusy(false); }
 }
 async function act(work:Promise<LiveCart>) {
  try { const next=await work; setCarts(current=>current.map(item=>item.id===next.id?next:item)); }
  catch (reason) { setError((reason as Error).message); }
 }
 return <section className="merchant-text-request"><h1>{t('nav.live_carts')}</h1>
  {error&&<Alert type="error" message={error}/>}
  {notice&&<Alert type="info" message={notice}/>}
  <div className="request-cart-picker" role="listbox" aria-label={t('purchase.customer')}>
   {carts.length===0&&<p>{t('purchase.empty')}</p>}
   {carts.map(item=><button type="button" key={item.id} aria-pressed={cart?.id===item.id} onClick={()=>setSelected(item.id)}>{item.customerName||t('purchase.customer')}</button>)}
  </div>
  <label className="request-order">{t('purchase.order')}<Input value={orderId} inputMode="numeric" aria-label={t('purchase.order')} onChange={event=>setOrderId(event.target.value.replace(/\D/g,''))}/></label>
  <Input.TextArea value={text} aria-label={t('purchase.original')} placeholder={t('purchase.example')} autoSize={{minRows:3,maxRows:8}} onChange={event=>setText(event.target.value)}/>
  <Space wrap>
   <Button type="primary" loading={busy} disabled={!text.trim()||!cart} onClick={()=>void submit(true,'cart')}>{t('purchase.recognize')}</Button>
   <Button loading={busy} disabled={!text.trim()||!orderId} onClick={()=>void submit(true,'order')}>{t('purchase.order_add')}</Button>
  </Space>
  {cart?.openLines.filter(line=>line.originalRequest).map(line=><article className="request-line" key={line.id}>
   <TagText line={line}/>
   <strong>{line.productId?localizedContent(line.productName,locale)||t('purchase.unnamed'):line.requestedName}</strong>
   <p>{line.originalRequest}</p>
   {!line.productId&&<Space wrap>
    <Button onClick={()=>void act(liveCartApi.merchantTemporary(cart.id,line.id,cart.version))}>{t('purchase.mark_temporary')}</Button>
    <Button onClick={()=>void act(liveCartApi.merchantDismiss(cart.id,line.id,cart.version))}>{t('purchase.mark_none')}</Button>
    {line.candidates?.map(candidate=><Button key={candidate.productId} onClick={()=>void act(liveCartApi.merchantLink(cart.id,line.id,candidate.productId,cart.version))}>{localizedContent(candidate.name,locale)||t('purchase.unnamed')}</Button>)}
   </Space>}
  </article>)}
 </section>;
}

function TagText({line}:{line:LiveCart['openLines'][number]}) {
 const {t}=useI18n();
 const label=line.productId?'purchase.matched':line.temporary?'purchase.temporary':line.dismissed?'purchase.dismissed':line.candidates?.length?'purchase.choose_match':'purchase.unmatched';
 return <span className="request-state">{t(label)}</span>;
}
