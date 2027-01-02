import {RequestOrders,type OrderChoice} from './RequestOrders';
import {clientLabels} from './clientLabels';
import './client-work.css';
import { productSummary } from '../displayLabels';
import {Alert,Button,Input,Space} from 'antd';
import {useEffect,useState} from 'react';
import './adminEntry.css';
import {MerchantProductRow} from '../components/MerchantProductPicker';
import {api,authorizedFetch,liveCartApi,type LiveCart,type Order} from '../api';
import {localizedContent,useI18n} from '../i18n';

export default function LiveCarts() {
 const {locale,t}=useI18n();
 const [carts,setCarts]=useState<LiveCart[]>([]);
 const [selected,setSelected]=useState<number>();
 const [text,setText]=useState('');
 const [choice,setChoice]=useState<OrderChoice>();
 const l=clientLabels[locale];
 const [error,setError]=useState('');
 const [notice,setNotice]=useState('');
 const [busy,setBusy]=useState(false);
 const [preview,setPreview]=useState<string[]>();
 const [targetOrder,setTargetOrder]=useState<Order>();
 const [load,setLoad]=useState<'pending'|'failed'|'ready'>('pending');
 const [reload,setReload]=useState(0);
 useEffect(()=>{
  let current=true;
  setLoad('pending');
  void liveCartApi.merchantChanges(0).then(result=>{
   if (current) { setCarts(prev=>[...prev,...result.changes.filter(item=>!prev.some(existing=>existing.id===item.id))]); setLoad('ready'); }
  }).catch(()=>{if (current) setLoad('failed');});
  return ()=>{current=false;};
 },[reload]);
 const cart=carts.find(item=>item.id===selected);
 function cartName(item:LiveCart) {
  const name=item.customerName?.trim()||t('purchase.customer');
  return carts.some(c=>c!==item&&c.customerName===item.customerName)?name+' · '+(carts.indexOf(item)+1):name;
 }
 function resetFeedback(){setError('');setNotice('');}
 async function checkOrder(){
  if(!choice||busy)return;
  const expected=choice.order;
  setBusy(true);resetFeedback();setTargetOrder(undefined);
  try {
   const response=await authorizedFetch('/api/orders/'+expected.id,{cache:'no-store'});
   if(!response.ok)throw new Error();
   const {data}=await response.json();
   if(data?.id!==expected.id||data.customerId!==expected.customerId||data.tripId!==expected.tripId||data.orderRevision!==expected.orderRevision||data.merchantCustomerAlias!==expected.merchantCustomerAlias)throw new Error();
   setTargetOrder(data);
  } catch {setError(t('adminA.unknown'));}
  finally {setBusy(false);}
 }
 async function recognize(){
  if(!text.trim()||busy)return;
  setBusy(true);resetFeedback();setPreview(undefined);
  try {
   const result=await api.parseOrderText(text.trim());
   setPreview(result.items.map(item=> (productSummary({skuId:item.id,itemName:item.matchedName})||item.originalName||l.check)+' × '+item.quantity));
  } catch {setError(t('order_desk.parse_failed'));}
  finally {setBusy(false);}
 }
 async function submit(recognize:boolean,target:'cart'|'order') {
  if (busy||!text.trim()||(target==='order'?!targetOrder||targetOrder.id!==choice?.order.id:!cart)) return;
  setBusy(true);resetFeedback();
  try {
   const operationId=crypto.randomUUID();
   const result=target==='order'
    ? await liveCartApi.merchantAddForTarget({operationId,text:text.trim(),recognize,orderId:targetOrder!.id})
    : cart? await liveCartApi.merchantAdd(cart.id,{operationId,expectedVersion:cart.version,text:text.trim(),recognize}):null;
   if (!result || (target==='cart' ? result.cart.id!==cart?.id : result.cart.customerId!==targetOrder?.customerId)) throw new Error();
   setPreview(undefined);setTargetOrder(undefined);setChoice(undefined);
   setCarts(current=>current.some(item=>item.id===result.cart.id)?current.map(item=>item.id===result.cart.id?result.cart:item):[result.cart,...current]);
   setSelected(result.cart.id);setText('');
   const names=result.alreadyPresent.map(item=>localizedContent(item.name,locale)||item.requestedName).filter(Boolean);
   setNotice(names.length?t('purchase.already',{names:names.join('、')}):t('purchase.added'));
  } catch { setError(t('adminA.unknown')); }
  finally { setBusy(false); }
 }
 async function act(work:Promise<LiveCart>) {
  setBusy(true);resetFeedback();
  try { const next=await work; setCarts(current=>current.map(item=>item.id===next.id?next:item)); }
  catch { setError(t('adminA.unknown')); }
  finally {setBusy(false);}
 }
 return <section className="merchant-text-request"><h1>{t('nav.live_carts')}</h1>
  {error&&<Alert type="error" message={error}/>}
  {notice&&<Alert type="info" message={notice}/>}
  <div className="request-layout">
  <section className="request-compose">
  <label>{t('purchase.original')}
   <Input.TextArea disabled={busy} value={text} aria-label={t('purchase.original')} placeholder={t('purchase.example')} autoSize={{minRows:3,maxRows:8}} onChange={event=>{setText(event.target.value);setPreview(undefined);resetFeedback();}}/>
  </label>
  {!text.trim()&&<span>{t('purchase.err.CART_REQUEST_TEXT_INVALID')}</span>}
  <Button type="primary" disabled={busy||!text.trim()} onClick={recognize}>{t('adminA.preview')}</Button>
  {preview&&<div className="request-verified" role="status"><strong>{l.result}</strong>{preview.length?preview.map((line,i)=><div key={i}>{line}</div>):t('order_desk.no_item_detected')}</div>}
  </section>
  <div className="request-targets"><section>
  {load==='pending'&&<span>{t('browse.loading')}</span>}
  {load==='failed'&&<Alert type="error" message={t('purchase.refresh')} action={<Button disabled={busy} onClick={()=>setReload(n=>n+1)}>{t('tripNav.retry')}</Button>}/>}
  {load==='ready'&&!carts.length&&<p>{t('purchase.empty')}</p>}
  {!!carts.length&&<>
   <strong>{cart?t('purchase.customer')+' · '+cartName(cart):t('adminA.pick')}</strong>
   <div className="request-cart-picker" role="group" aria-label={t('purchase.customer')}>
    {carts.map(item=><button type="button" disabled={busy} key={item.id} aria-pressed={cart?.id===item.id} onClick={()=>{setSelected(item.id);setChoice(undefined);setTargetOrder(undefined);resetFeedback();}}><strong>{cartName(item)}</strong><span>{item.openLines[0]?.requestedName||productSummary({skuId:item.openLines[0]?.productId??undefined},localizedContent(item.openLines[0]?.productName??{},locale))}</span></button>)}
   </div>
   <Button disabled={busy||!text.trim()||!cart} onClick={()=>void submit(true,'cart')}>{t('adminA.cart')}</Button>
  </>}
  </section><section>
  <RequestOrders busy={busy} selected={choice} choose={next=>{
    setChoice(next);setTargetOrder(undefined);setSelected(undefined);resetFeedback();
  }}/>
  {choice&&!targetOrder&&<Button disabled={busy} onClick={checkOrder}>{t('adminA.lookup')}</Button>}
  {targetOrder&&choice&&<>
   <div className="request-verified" role="status"><strong>{t('purchase.customer')} · {choice.customer}</strong>
    <div>{choice.date}</div><div>{choice.items}</div>
    {choice.placed&&<div>{l.placed} · {choice.placed}</div>}</div>
   {!text.trim()&&<span>{t('purchase.err.CART_REQUEST_TEXT_INVALID')}</span>}
   <Button type="primary" disabled={busy||!text.trim()} onClick={()=>void submit(true,'order')}>{t('purchase.order_add')}</Button>
  </>}
  </section></div></div>
  {cart?.openLines.filter(line=>line.originalRequest).map(line=><article className="request-line" key={line.id}>
   <TagText line={line}/>
   <MerchantProductRow rowKey={[cart.id,cart.version,line.id].join(':')} currency={line.currency}
    current={{id:line.productId,name:line.productId?productSummary({skuId:line.productId,itemNumber:line.itemNumber},localizedContent(line.productName,locale))||l.check:line.requestedName||line.originalRequest||'',
      description:[line.itemNumber,localizedContent(line.productSpecification??{},locale)].filter(Boolean).join(' · '),
      unit:line.productId ? null : line.requestedUnit}} candidates={line.candidates} disabled={busy} quantity={line.quantity}
    onChoose={async product=>{
     setBusy(true);resetFeedback();
     try {
      const next=await liveCartApi.merchantLink(cart.id,line.id,product.id,cart.version);
      if(next.id!==cart.id || !next.openLines.some(row=>row.id===line.id && row.productId===product.id)) throw new Error();
      setCarts(previous=>previous.map(item=>item.id===next.id?next:item));
     } finally {setBusy(false);}
    }}>
    <b>× {line.quantity} {!line.productId && line.requestedUnit}</b>
   </MerchantProductRow>
   <p>{line.originalRequest}</p>
   {!line.productId&&<Space wrap>
    <Button disabled={busy} onClick={()=>void act(liveCartApi.merchantTemporary(cart.id,line.id,cart.version))}>{t('purchase.mark_temporary')}</Button>
    <Button disabled={busy} onClick={()=>void act(liveCartApi.merchantDismiss(cart.id,line.id,cart.version))}>{t('purchase.mark_none')}</Button>
   </Space>}
  </article>)}
 </section>;
}

function TagText({line}:{line:LiveCart['openLines'][number]}) {
 const {t}=useI18n();
 const label=line.productId?'purchase.matched':line.temporary?'purchase.temporary':line.dismissed?'purchase.dismissed':line.candidates?.length?'purchase.choose_match':'purchase.unmatched';
 return <span className="request-state">{t(label)}</span>;
}
