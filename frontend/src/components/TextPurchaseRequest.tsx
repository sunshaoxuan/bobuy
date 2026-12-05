import {Alert,Button,Input,InputNumber,Space,Tag} from 'antd';
import {useEffect,useRef,useState} from 'react';
import {liveCartApi,type LiveCart,type LiveCartLine,type TextPurchaseResult} from '../api';
import {localizedContent,useI18n} from '../i18n';
import PurchaseProductPicker from './PurchaseProductPicker';
import PurchaseVoiceHost from './PurchaseVoiceHost';

export default function TextPurchaseRequest({merchantId,enabled,onQuantityChange,sharedCart,sharedReady,onCartChanged,onCartRefresh}:{merchantId?:number;enabled:boolean;onQuantityChange?:(quantity:number)=>void;sharedCart?:LiveCart;sharedReady?:boolean;onCartChanged?:(cart:LiveCart)=>void;onCartRefresh?:()=>Promise<void>}) {
 const {locale,t}=useI18n();
 const [localCart,setLocalCart]=useState<LiveCart>();
 const shared=sharedReady!==undefined;
 const cart=shared?sharedCart:localCart;
 const [loaded,setLoaded]=useState(false);
 const [text,setText]=useState('');
 const [expanded,setExpanded]=useState(false);
 const [busy,setBusy]=useState(false);
 const [error,setError]=useState('');
 const [notice,setNotice]=useState('');
 const [editing,setEditing]=useState<number>();
 const [undo,setUndo]=useState<{batchId:string;version:number}>();
 const generation=useRef(0);
 const retry=useRef<{key:string;id:string}>();
 useEffect(()=>{
  const current=++generation.current;
  setLocalCart(undefined);setLoaded(false);setEditing(undefined);setUndo(undefined);setError('');setNotice('');
  if (enabled&&merchantId&&!shared) {
   void liveCartApi.customer().then(all=>{if (current===generation.current){setLocalCart(all.find(item=>item.merchantId===merchantId));setLoaded(true);}}).catch(()=>{if (current===generation.current) setError(t('purchase.refresh'));});
  }
  return ()=>{generation.current++;};
 },[enabled,merchantId,t,shared]);
 const updateCart=(next:LiveCart)=>{if(onCartChanged)onCartChanged(next);else setLocalCart(next);};
 useEffect(()=>{onQuantityChange?.(cart?.openLines.filter(line=>line.originalRequest).reduce((sum,line)=>sum+line.quantity,0)??0);},[cart,onQuantityChange]);
 async function add(recognize:boolean) {
  if (!merchantId||!text.trim()) return;
  const key=JSON.stringify([merchantId,text.trim(),recognize]);
  if (!retry.current||retry.current.key!==key) retry.current={key,id:crypto.randomUUID()};
  const current=generation.current;
  setBusy(true);setError('');
  try {
   const result=await liveCartApi.addText({operationId:retry.current.id,merchantId,expectedVersion:cart?.version??0,text:text.trim(),recognize});
   if (current!==generation.current) return;
   updateCart(result.cart);setText('');retry.current=undefined;setNotice(presentText(result,locale,t));setExpanded(true);
   const added=result.cart.openLines.some(line=>line.requestBatchId===result.batchId);
   setUndo(!result.replayed&&added?{batchId:result.batchId,version:result.cart.version}:undefined);
  } catch (reason) { if (current===generation.current){setError((reason as Error).message);void onCartRefresh?.();} }
  finally { if (current===generation.current) setBusy(false); }
 }
 async function run(work:()=>Promise<LiveCart>) {
  const current=generation.current;
  try { const next=await work(); if (current===generation.current){updateCart(next);setEditing(undefined);} }
  catch (reason) { if (current===generation.current){setError((reason as Error).message);void onCartRefresh?.();} }
 }
 async function undoAddition() {
  if (!undo||!cart||cart.version!==undo.version) return;
  const current=generation.current;
  setBusy(true);setError('');
  try {
   const next=await liveCartApi.undo(undo.batchId,undo.version);
   if (current===generation.current){updateCart(next);setUndo(undefined);setNotice('');}
  } catch (reason) {
   if (current===generation.current){setUndo(undefined);setError((reason as Error).message);void onCartRefresh?.();}
  } finally { if (current===generation.current)setBusy(false); }
 }
 if (!enabled) return <Alert type="info" message={t('purchase.customer_only')}/>;
 if (!merchantId) return <Alert type="info" message={t('purchase.choose_merchant')}/>;
 const lines=cart?.openLines.filter(line=>line.originalRequest)??[];
 return <section className="text-purchase-request" aria-labelledby="text-request-title">
  <h2 id="text-request-title"><button className="text-request-toggle" type="button" aria-expanded={expanded} aria-controls="text-request-form" onClick={()=>setExpanded(value=>!value)}><span>{t(expanded?'purchase.close':'purchase.title')}</span><span aria-hidden="true">{expanded?'−':'+'}</span></button></h2>
  {error&&<Alert type="error" message={error}/>}
  {notice&&<Alert type="info" message={notice}/>}
  {undo&&cart?.version===undo.version&&<div className="text-request-undo"><Button disabled={busy} onClick={()=>void undoAddition()}>{t('purchase.undo')}</Button></div>}
  <div id="text-request-form" hidden={!expanded}>
   <p>{t('purchase.hint')}</p>
   {expanded&&!busy&&<PurchaseVoiceHost key={merchantId} onTranscript={value=>{setText(value);retry.current=undefined;}}/>}
   <Input.TextArea value={text} onChange={event=>{setText(event.target.value);retry.current=undefined;}} maxLength={12000} showCount autoSize={{minRows:3,maxRows:8}} placeholder={t('purchase.example')} aria-label={t('purchase.original')}/>
   <Space wrap>
    <Button type="primary" loading={busy} disabled={!(sharedReady??loaded)||!text.trim()} onClick={()=>void add(true)}>{t('purchase.recognize')}</Button>
    <Button loading={busy} disabled={!(sharedReady??loaded)||!text.trim()} onClick={()=>void add(false)}>{t('purchase.as_written')}</Button>
   </Space>
  </div>
  {lines.map(line=><article className="request-line" key={line.id}>
   <div className="request-line-details">
    <Tag>{t(line.productId?'purchase.matched':line.candidates?.length?'purchase.choose_match':line.temporary?'purchase.temporary':'purchase.unmatched')}</Tag>
    <strong>{line.productId?localizedContent(line.productName,locale)||t('purchase.unnamed'):line.requestedName}</strong>
    <p>{t('purchase.original')}: {line.originalRequest}</p>
    {line.originalSubmission&&line.originalSubmission!==line.originalRequest&&<details><summary>{t('purchase.full_submission')}</summary><p>{line.originalSubmission}</p></details>}
    {!line.quantityConfirmed&&<small>{t('purchase.quantity_uncertain')}</small>}
    {line.productId&&<p>{[line.itemNumber,localizedContent(line.productSpecification??{},locale)].filter(Boolean).join(' · ')}</p>}
   </div>
   <div className="request-line-controls">
    <InputNumber min={1} max={99} precision={0} value={line.quantity} aria-label={t('purchase.quantity')} onChange={value=>{if (cart&&value!==null&&value!==line.quantity) void run(()=>liveCartApi.change(cart.id,line.id,value,cart.version));}}/>
    <div className="request-actions">
     <Button onClick={()=>setEditing(line.id)}>{t(line.productId?'purchase.replace':'purchase.link')}</Button>
     {line.productId&&cart&&<Button onClick={()=>void run(()=>liveCartApi.unlink(cart.id,line.id,cart.version))}>{t('purchase.unlink')}</Button>}
     {line.candidates?.map(candidate=><Button key={candidate.productId} onClick={()=>cart&&void run(()=>liveCartApi.link(cart.id,line.id,candidate.productId,cart.version))}>{localizedContent(candidate.name,locale)||t('purchase.unnamed')}{candidate.itemNumber?` · ${candidate.itemNumber}`:''}</Button>)}
    </div>
   </div>
   {editing===line.id&&merchantId&&<PurchaseProductPicker merchantId={merchantId} onChoose={id=>cart&&void run(()=>liveCartApi.link(cart.id,line.id,id,cart.version))} onCancel={()=>setEditing(undefined)}/>}
  </article>)}
 </section>;
}

function presentText(result:TextPurchaseResult,locale:ReturnType<typeof useI18n>['locale'],t:ReturnType<typeof useI18n>['t']) {
 const names=result.alreadyPresent.map(item=>localizedContent(item.name,locale)||item.requestedName).filter(Boolean);
 return names.length?t('purchase.already',{names:names.join('、')}):t('purchase.added');
}

export type {LiveCartLine};
