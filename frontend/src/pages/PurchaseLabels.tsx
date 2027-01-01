import { useEffect, useRef, useState, type RefObject } from 'react';
import { Button } from 'antd';
import { authenticatedFormPost, authenticatedPost, authorizedFetch } from '../api';
import { useI18n } from '../i18n';
import { purchaseText } from '../locales/mobilePurchases';
import type { PurchaseRow } from './MobilePurchases';

export type Suggestion = {id:string;grams:string;cost:string};
type Task = {operation:string;result:{state:string;productId:string;current?:{priceToken:string;amount:number}};
  facts?:{basis:string;netGrams?:number;packageTotal?:number;specification:string;itemNumber:string}};
type Photo = {id:string;url:string;file:File;capture:Blob;state:'upload'|'waiting'|'review'|'ready'|'used';task?:Task};
type Props = {camera:RefObject<HTMLInputElement>;row:PurchaseRow;load:()=>Promise<void>;disabled:boolean;
  targets:{id:string;name:string}[];usePhoto:(key:string,s:Suggestion)=>void};

export function LabelQueue({camera,row,load,disabled,targets,usePhoto}:Props) {
  const {locale} = useI18n();
  const l = purchaseText(locale);
  const [photos,setPhotos] = useState<Photo[]>([]);
  const urls = useRef(new Set<string>());
  const weighted = row.summary.item.mode==='PER_100G';
  useEffect(()=>()=>{urls.current.forEach(url=>URL.revokeObjectURL(url));urls.current.clear()},[]);
  function update(p:Photo,patch:Partial<Photo>) {
    setPhotos(list=>list.map(x=>x.id===p.id?{...x,...patch}:x));
  }
  async function send(p:Photo) {
    const path = '/api/product-photo-intake/labels/'+p.id;
    const form = new FormData();
    form.set('capture',p.capture);
    form.set('file',p.file);
    update(p,{state:'upload'});
    // The synchronous POST includes recognition. Only show that phase once the server has the photo.
    const status = async ():Promise<Task>=>{
      const response = await authorizedFetch(path,{cache:'no-store'});
      if (!response.ok) throw Error();
      return (await response.json()).data;
    };
    const timer = window.setTimeout(async ()=>{
      try {
        if ((await status()).result.state==='RECOGNIZING')
          setPhotos(list=>list.map(x=>x.id===p.id && x.state==='upload'?{...x,state:'waiting'}:x));
      } catch { /* The upload may still be in progress. */ }
    },1500);
    try {
      let task = p.task ? await authenticatedPost<Task>(path+'/retry') : await authenticatedFormPost<Task>(path,form);
      while (task.result.state==='RECOGNIZING' && urls.current.has(p.url)) {
        update(p,{state:'waiting'});
        await new Promise(resolve=>window.setTimeout(resolve,3000));
        task = await status();
      }
      if (!urls.current.has(p.url)) return;
      if (task.operation!==p.id) throw Error();
      const ready = task.result.state==='READY' && task.result.productId===row.summary.item.productId &&
        task.facts?.itemNumber===row.number && task.facts?.specification===row.summary.item.spec &&
        task.facts.basis===(weighted?'PER_100G':'EACH') && task.result.current;
      update(p,{task,state:ready?'ready':'review'});
      if (ready) await load();
    } catch { update(p,{state:'review'}); }
    finally { window.clearTimeout(timer); }
  }
  function capture(file:File) {
    const {item,households} = row.summary;
    const sources = households.filter(h=>h.balance.requested>h.balance.allocated+h.balance.shortage);
    if (!sources.length || disabled) return;
    const url = URL.createObjectURL(file);
    urls.current.add(url);
    const capture = new Blob([JSON.stringify({
      supplierId:row.supplier,market:'JP',observedAt:new Date().toISOString(),expectedItem:row.number,
      productId:item.productId,productVersion:row.version,expectedUnit:item.unit,
      // The photo belongs to the product group. It cannot imply allocation to the first household.
      lineId:JSON.stringify(sources.map(({target:t})=>[t.orderId,t.lineId,t.orderRevision,t.revision])),
      lineRevision:Math.max(...sources.map(h=>h.target.revision))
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
      const verified = p.state==='ready' && current && current.priceToken===row.quote?.priceToken;
      const issue = !result ? 'uploadFailed' : ['ITEM','PRODUCT_OR_VERSION'].includes(result.state) ?
        'identity' : ['CONDITIONS','DATES','UNIT','PACKAGE','REGULAR','OFFER','PROMOTION'].includes(result.state) ?
          'conditions' : 'review';
      function accept(key:string) {
        if (!verified || disabled) return;
        usePhoto(key,{id:p.id,cost:String(pack || current?.amount),grams:String(facts?.netGrams ?? '')});
        update(p,{state:'used'});
      }
      return <div key={p.id} className="trip-actions d1-photo">
        <a href={p.url} target="_blank" rel="noreferrer"><img src={p.url} alt={l('photo')}/></a>
        <span role="status">{l(p.state==='review'?issue:p.state==='ready' && !verified?'review':p.state)}
          {verified && (pack ? ' · '+facts?.netGrams+' g · ¥'+pack : ' · ¥'+current?.amount)}</span>
        {p.state==='review' && <Button disabled={disabled} onClick={()=>void send(p)}>{l('retry')}</Button>}
        {verified && !weighted && <Button disabled={disabled} onClick={()=>accept('')}>{l('use')}</Button>}
        {verified && !!pack && <select value="" disabled={disabled} aria-label={l('select')} onChange={e=>accept(e.target.value)}>
          <option disabled value="">{l('select')}</option>
          {targets.map((t,i)=><option key={t.id} value={t.id}>{i+1}. {t.name}</option>)}
        </select>}
      </div>;
    })}
  </>;
}
