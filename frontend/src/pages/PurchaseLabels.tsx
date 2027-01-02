import { useEffect, useRef, useState, type RefObject } from 'react';
import { Button } from 'antd';
import { api, authenticatedFormPost, authenticatedPost, type MobileSupplier } from '../api';
import { localizedContent, useI18n } from '../i18n';
import { purchaseText } from '../locales/mobilePurchases';
import type { PurchaseRow } from './MobilePurchases';

import { ListingFields, ListingImages, labelPath, readLabel, type Task } from './PurchaseListing';
import { prepareProductPhotoUpload } from '../productPhotoUpload';

export type Suggestion = {id:string;grams:string;cost:string};
type Photo = {id:string;url:string;file:File;capture:Blob;state:'upload'|'waiting'|'review'|'ready'|'used';task?:Task};
type Link = (product:string,token:string)=>void;
type Props = {link?:Link;camera:RefObject<HTMLInputElement>;row?:PurchaseRow;supplier?:string;path?:string;load:()=>Promise<void>;disabled:boolean;
  targets?:{id:string;name:string}[];usePhoto?:(key:string,s:Suggestion)=>void};

export function NewLabels({path,load,disabled,link}:{link?:Link;path:string;load:()=>Promise<void>;disabled:boolean}) {
  const {locale,t} = useI18n();
  const l = purchaseText(locale);
  const camera = useRef<HTMLInputElement>(null);
  const [suppliers,setSuppliers] = useState<MobileSupplier[]>();
  const [supplier,setSupplier] = useState('');
  const [failed,setFailed] = useState(false);
  const [open,setOpen] = useState(false);
  async function start() {
    setOpen(true);setFailed(false);
    if (suppliers) return;
    try {
      const options = await api.suppliers();
      if (!Array.isArray(options)) throw Error();
      setSuppliers(options);
      if (options.length===1) setSupplier(options[0].id);
    } catch { setFailed(true); }
  }
  return <div className="d1-new">
    <Button aria-expanded={open} disabled={disabled} onClick={()=>open?setOpen(false):void start()}>{l('newLabel')}</Button>
    <div hidden={!open}>
      <p>{l('boundary')}</p>
      {failed ? <p role="alert">{t('photo.suppliers_failed')} <Button onClick={start}>{l('retry')}</Button></p> :
        !suppliers ? t('browse.loading') : suppliers.length===0 ? t('photo.no_suppliers') :
        <div className="trip-actions">
          <label>{t('onboarding.supplier')}<select disabled={disabled} value={supplier} onChange={e=>setSupplier(e.target.value)}>
            <option value="" disabled>{t('onboarding.supplier')}</option>
            {suppliers.map(s=><option key={s.id} value={s.id}>{localizedContent(s.name,locale)}</option>)}
          </select></label>
          <Button type="primary" disabled={disabled || !supplier} onClick={()=>camera.current?.click()}>{l('capture')}</Button>
        </div>}
      <LabelQueue camera={camera} link={link} supplier={supplier} path={path} load={load} disabled={disabled}/>
    </div>
  </div>;
}

export function LabelQueue({link,camera,row,supplier,path:boardPath,load,disabled,targets,usePhoto}:Props) {
  const {locale} = useI18n();
  const l = purchaseText(locale);
  const [photos,setPhotos] = useState<Photo[]>([]);
  const urls = useRef(new Set<string>());
  const weighted = row?.summary.item.mode==='PER_100G';
  useEffect(()=>()=>{urls.current.forEach(url=>URL.revokeObjectURL(url));urls.current.clear()},[]);
  function update(p:Photo,patch:Partial<Photo>) {
    setPhotos(list=>list.map(x=>x.id===p.id?{...x,...patch}:x));
  }
  function receive(p:Photo,task:Task) {
    if (!urls.current.has(p.url) || task.operation!==p.id) return;
    const ready = task.result.state==='READY' && task.result.current?.priceToken &&
      task.result.current.currency==='JPY' && task.result.current.unit===task.facts?.unit &&
      task.result.current.amount>0 && task.result.productId &&
      (!task.listing || task.listing.productId===task.result.productId) &&
      (!row || (task.result.productId===row.summary.item.productId && task.facts?.itemNumber===row.number &&
        task.facts?.specification===row.summary.item.spec && task.facts.basis===(weighted?'PER_100G':'EACH')));
    update(p,{task,state:ready?'ready':'review'});
    if (ready) void load();
  }
  async function send(p:Photo) {
    const path = labelPath(p.id);
    update(p,{state:'upload'});
    // Only report recognition after the server has stored the upload.
    const timer = window.setTimeout(async ()=>{
      try {
        if ((await readLabel(p.id)).result.state==='RECOGNIZING')
          setPhotos(list=>list.map(x=>x.id===p.id && x.state==='upload'?{...x,state:'waiting'}:x));
      } catch { /* The upload may still be in progress. */ }
    },1500);
    try {
      let task:Task;
      if (p.task) task = await authenticatedPost<Task>(path+'/retry');
      else {
        const form = new FormData();
        form.set('capture',p.capture);
        form.set('file',await prepareProductPhotoUpload(p.file));
        task = await authenticatedFormPost<Task>(path,form);
      }
      while (task.result.state==='RECOGNIZING' && urls.current.has(p.url)) {
        update(p,{state:'waiting'});
        await new Promise(resolve=>window.setTimeout(resolve,3000));
        task = await readLabel(p.id);
      }
      if (!urls.current.has(p.url)) return;
      if (task.operation!==p.id) throw Error();
      receive(p,task);
    } catch { update(p,{state:'review'}); }
    finally { window.clearTimeout(timer); }
  }
  function capture(file:File) {
    if (disabled || !(row?.supplier || supplier)) return;
    const sources = row?.summary.households.filter(h=>h.balance.requested>h.balance.allocated+h.balance.shortage);
    if (row && !sources?.length) return;
    const url = URL.createObjectURL(file);
    urls.current.add(url);
    const capture = new Blob([JSON.stringify({
      supplierId:row?.supplier ?? supplier,market:'JP',observedAt:new Date().toISOString(),
      ...(row && sources ? {
        expectedItem:row.number,productId:row.summary.item.productId,productVersion:row.version,
        expectedUnit:row.summary.item.unit,
        lineId:JSON.stringify(sources.map(({target:t})=>[t.orderId,t.lineId,t.orderRevision,t.revision])),
        lineRevision:Math.max(...sources.map(h=>h.target.revision))
      } : {})
    })],{type:'application/json'});
    const p:Photo = {id:crypto.randomUUID(),url,file,capture,state:'upload'};
    setPhotos(list=>[...list,p]);
    void send(p);
  }
  return <>
    <input ref={camera} hidden type="file" accept="image/jpeg,image/png" capture="environment" multiple
      onChange={e=>{Array.from(e.target.files ?? []).forEach(capture);e.target.value=''}}/>
    {photos.map(p=>{
      const {facts,result} = p.task ?? {};
      const current = result?.current;
      const pack = weighted && facts?.netGrams && facts.packageTotal;
      const verified = p.state==='ready' && current && (!row || current.priceToken===row.quote?.priceToken && current.amount===row.quote?.amount && current.unit===row.summary.item.unit) &&
        (!current.validUntil || Date.parse(current.validUntil)>Date.now());
      const supplement = !row && boardPath && facts && result?.state==='NEEDS_LISTING' && !p.task?.listing;
      const linked = !!p.task?.listing && result?.state!=='READY';
      const issue = !result ? 'uploadFailed' : ['ITEM','PRODUCT_OR_VERSION'].includes(result.state) ?
        'identity' : ['OVERLAP','REGULAR_CONFLICT','PRICE_CONFLICT'].includes(result.state) ? 'conflicting' :
          result.state==='LATE' ? 'stale' : ['CONDITIONS','DATES','UNIT','PACKAGE','REGULAR','OFFER','PROMOTION'].includes(result.state) ?
          'conditions' : 'review';
      function accept(key:string) {
        if (!verified || disabled || !usePhoto || !targets?.length) return;
        if (current?.validUntil && Date.parse(current.validUntil)<=Date.now()) {void load();return;}
        usePhoto(key,{id:p.id,cost:String(pack || current?.amount),grams:String(facts?.netGrams ?? '')});
        update(p,{state:'used'});
      }
      return <div key={p.id} className="trip-actions d1-photo">
        <a href={p.url} target="_blank" rel="noreferrer"><img src={p.url} alt={l('photo')}/></a>
        <span role="status">
          {!row && facts && <b>{facts.itemNumber} · {facts.specification} </b>}
          {p.task?.listing?.createdHere && <span>{l('listed')} · </span>}
          {!supplement && l(p.state==='review'?issue:p.state==='ready' && !verified?'review':p.state)}
          {verified && (pack ? ' · '+facts?.netGrams+' g · ¥'+pack : ' · ¥'+current?.amount+' / '+current?.unit)}
          {verified && result?.promotion && <span className="d1-promotion">{l('promo')} ¥{result.promotion.amount} · {facts?.from} ~ {facts?.through}</span>}
          {linked && <span>{' · '+l('pricePending')}</span>}
        </span>
        {verified && link && result && current && <Button disabled={disabled}
          onClick={()=>link(result.productId,current.priceToken)}>{l('linkPhoto')}</Button>}
        {supplement && p.task && <ListingFields task={p.task} path={boardPath} disabled={disabled}
          complete={next=>receive(p,next)}/>}
        {!supplement && p.state==='review' && <Button disabled={disabled} onClick={()=>void send(p)}>{l(linked?'priceRetry':'retry')}</Button>}
        {!!targets?.length && verified && !weighted && <Button disabled={disabled} onClick={()=>accept('')}>{l('use')}</Button>}
        {!!targets?.length && verified && !!pack && <select value="" disabled={disabled} aria-label={l('select')} onChange={e=>accept(e.target.value)}>
          <option disabled value="">{l('select')}</option>
          {targets?.map((t,i)=><option key={t.id} value={t.id}>{i+1}. {t.name}</option>)}
        </select>}
        {p.task?.listing && result?.state==='READY' && p.state!=='review' &&
          <ListingImages task={p.task} disabled={disabled} load={load}/>}
      </div>;
    })}
  </>;
}
