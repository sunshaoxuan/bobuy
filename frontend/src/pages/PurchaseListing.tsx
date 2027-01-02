import { useEffect, useRef, useState } from 'react';
import { Button, Checkbox, Input } from 'antd';
import { authenticatedFormPost, authorizedFetch } from '../api';
import { useI18n } from '../i18n';
import { purchaseText } from '../locales/mobilePurchases';
import { prepareProductPhotoUpload } from '../productPhotoUpload';

type Texts = Record<string,string>;
type Details = {names:Texts;specifications:Texts;descriptions:Texts;storageCondition:string;categoryNodeId:string};
type Quote = {priceToken:string;amount:number;currency:string;unit:string;validUntil?:string};
export type Task = {
  operation:string;
  result:{state:string;productId:string;productVersion:number;current?:Quote;promotion?:Quote};
  facts?:{basis:string;netGrams?:number;packageTotal?:number;specification:string;itemNumber:string;
    packaging:string;unit:string;listing?:Partial<Details>;from?:string;through?:string};
  listing?:{productId:string;createdHere:boolean;imageState:string;
    candidate?:{sourcePage:string;imageUrl:string;matchBasis:string}};
};
export const labelPath = (id:string)=>'/api/product-photo-intake/labels/'+id;
export async function readLabel(id:string):Promise<Task> {
  const res = await authorizedFetch(labelPath(id),{cache:'no-store'});
  if (!res.ok) throw Error();
  const {data} = await res.json();
  if (data?.operation!==id) throw Error();
  return data;
}

const groups = ['names','specifications','descriptions'] as const;
const languages = {'ja-JP':'日本語','zh-CN':'简体中文','zh-TW':'繁體中文','en-US':'English'};
const storage = ['AMBIENT','FRESH','CHILLED','FROZEN'];

export function ListingFields({task,path,disabled,complete}:{
  task:Task;path:string;disabled:boolean;complete:(task:Task)=>void
}) {
  const {locale,t} = useI18n();
  const l = purchaseText(locale);
  const facts = task.facts!;
  const known = facts.listing;
  const [values,setValues] = useState<Details>(()=>({
    names:known?.names ?? {},descriptions:known?.descriptions ?? {},
    specifications:{...known?.specifications,'ja-JP':facts.specification},
    storageCondition:storage.includes(known?.storageCondition ?? '') ? known!.storageCondition! : '',
    categoryNodeId:known?.categoryNodeId || ''
  }));
  const [choices,setChoices] = useState<Texts>();
  const [attempt,setAttempt] = useState(0);
  const [failed,setFailed] = useState(false);
  const [busy,setBusy] = useState(false);
  const [error,setError] = useState(false);
  useEffect(()=>{
    const controller = new AbortController();
    setFailed(false);
    authorizedFetch(path+'/listing-categories',{signal:controller.signal}).then(async res=>{
      if (!res.ok) throw Error();
      const {data} = await res.json();
      if (!data || !Object.keys(data).length) throw Error();
      if (!controller.signal.aborted) setChoices(data);
    }).catch(()=>{if (!controller.signal.aborted) setFailed(true)});
    return ()=>controller.abort();
  },[path,attempt]);
  if (![facts.itemNumber,facts.specification,facts.unit,facts.packaging].every(x=>x?.trim()))
    return <p role="alert">{l('retake')}</p>;
  const missing = groups.flatMap(group=>Object.entries(languages)
    .filter(([lang])=>!(group==='specifications' && lang==='ja-JP') && !known?.[group]?.[lang]?.trim())
    .map(([lang,name])=>({group,lang,name})));
  const valid = !!choices?.[values.categoryNodeId] && values.storageCondition &&
    missing.every(({group,lang})=>values[group][lang]?.trim());
  async function submit() {
    if (!valid || disabled || busy) return;
    setBusy(true); setError(false);
    try {
      const {itemNumber,packaging,unit} = facts;
      const res = await authorizedFetch(labelPath(task.operation)+'/listing',
        {method:'POST',body:JSON.stringify({...values,itemNumber,packaging,unit})},{withJsonContentType:true});
      if (!res.ok) throw Error();
      const {data} = await res.json();
      if (data?.operation!==task.operation || data.result.state==='NEEDS_LISTING') throw Error();
      complete(data);
    } catch {
      // Recover a committed binding before offering another edit after a lost response.
      try {
        const latest = await readLabel(task.operation);
        if (latest.listing || latest.result.state==='READY') { complete(latest); return; }
      } catch { /* Keep all edits. */ }
      setError(true);
    } finally {setBusy(false)}
  }
  return <section className="d1-fields">
    <strong>{l('missingFields')}</strong>
    <div>{facts.itemNumber} · {facts.specification} · {facts.packaging} · {facts.unit}</div>
    {missing.map(({group,lang,name})=><label key={group+lang}>
      {group==='specifications'?l('spec'):t(group==='names'?'stock.item.name':'stock.item.description')} · {name}
      <Input value={values[group][lang] ?? ''} disabled={busy || disabled} onChange={e=>
        setValues({...values,[group]:{...values[group],[lang]:e.target.value}})}/>
    </label>)}
    {!storage.includes(known?.storageCondition ?? '') && <label>{t('stock.item.storage_condition')}
      <select value={values.storageCondition} disabled={busy || disabled}
        onChange={e=>setValues({...values,storageCondition:e.target.value})}>
        <option value="" disabled>{t('stock.item.storage_condition')}</option>
        {storage.map(s=><option key={s} value={s}>{t('stock.storage.'+s.toLowerCase())}</option>)}
      </select></label>}
    {choices && !choices[known?.categoryNodeId ?? ''] && <label>{t('stock.item.category')}
      <select value={choices[values.categoryNodeId]?values.categoryNodeId:''} disabled={busy || disabled}
        onChange={e=>setValues({...values,categoryNodeId:e.target.value})}>
        <option value="" disabled>{t('stock.item.category')}</option>
        {Object.entries(choices).map(([id,name])=><option key={id} value={id}>{name}</option>)}
      </select></label>}
    {failed && <div role="alert">{l('failed')} <Button onClick={()=>setAttempt(n=>n+1)}>{l('retry')}</Button></div>}
    {error && <div role="alert">{l('review')}</div>}
    {!valid && !failed && <div>{choices?l('complete'):t('browse.loading')}</div>}
    <Button type="primary" loading={busy} disabled={disabled || !valid} onClick={submit}>{l('create')}</Button>
  </section>;
}

function https(value?:string) {
  try {
    const url = new URL(value ?? '');
    if (url.protocol==='https:' && !url.username && !url.password) return url.href;
  } catch { /* No link for incomplete evidence. */ }
}

export function ListingImages({task,disabled,load}:{task:Task;disabled:boolean;load:()=>Promise<void>}) {
  const {locale,t} = useI18n();
  const l = purchaseText(locale);
  const [binding,setBinding] = useState(task.listing!);
  const [photo,setPhoto] = useState<File>();
  const [preview,setPreview] = useState<string>();
  const upload = useRef<File>();
  const [confirmed,setConfirmed] = useState(false);
  const [busy,setBusy] = useState(false);
  const [error,setError] = useState(false);
  const [failed,setFailed] = useState(false);
  const camera = useRef<HTMLInputElement>(null);
  const searching = ['PENDING','LOOKING'].includes(binding.imageState);
  useEffect(()=>{
    if (!photo) return;
    let active = true;
    let url:string|undefined;
    async function renderPreview(file:File) {
      // Only browser-encoded pixels can be opened. Keep upload bytes out of both URL attributes.
      const prepared = await prepareProductPhotoUpload(file);
      const bitmap = await createImageBitmap(prepared);
      try {
        if (!active) return;
        const canvas = document.createElement('canvas');
        canvas.width = bitmap.width;
        canvas.height = bitmap.height;
        const context = canvas.getContext('2d');
        if (!context) throw Error();
        context.drawImage(bitmap,0,0);
        canvas.toBlob(blob=>{
          if (!active) return;
          if (blob?.type!=='image/png') { setError(true);return; }
          url = URL.createObjectURL(blob);
          upload.current = prepared;
          setPreview(url);
        },'image/png');
      } finally { bitmap.close(); }
    }
    void renderPreview(photo).catch(()=>{if (active) setError(true)});
    return ()=>{active=false;upload.current=undefined;if (url) URL.revokeObjectURL(url)};
  },[photo]);
  useEffect(()=>{
    if (!searching || busy || failed) return;
    let live = true;
    let timer:number;
    const deadline = Date.now()+300000;
    const check = async ()=>{
      try {
        const result = await readLabel(task.operation);
        if (!live) return;
        if (Date.now()>deadline || !result.listing || result.listing.productId!==binding.productId) throw Error();
        setBinding(result.listing);
        if (['PENDING','LOOKING'].includes(result.listing.imageState)) timer=window.setTimeout(check,5000);
      } catch {if (live) setFailed(true)}
    };
    timer=window.setTimeout(check,2000);
    return ()=>{live=false;window.clearTimeout(timer)};
  },[task.operation,binding.productId,searching,busy,failed]);
  if (binding.imageState==='EXISTING') return null;
  if (binding.imageState==='FRONT') return <span role="status">{l('frontDone')}</span>;
  async function save() {
    if (!confirmed || !upload.current || !preview || busy || disabled) return;
    setBusy(true); setError(false);
    try {
      const form = new FormData();
      form.set('file',upload.current);
      form.set('productVersion',String(task.result.productVersion));
      form.set('confirmedSafeFront','true');
      const result = await authenticatedFormPost<Task>(labelPath(task.operation)+'/front',form);
      if (result.operation!==task.operation || result.listing?.productId!==binding.productId ||
          result.listing.imageState!=='FRONT') throw Error();
      setBinding(result.listing); setPhoto(undefined); await load();
    } catch {
      setConfirmed(false);
      try {
        const latest = await readLabel(task.operation);
        if (latest.listing?.productId===binding.productId && latest.listing.imageState==='FRONT') {
          setBinding(latest.listing);setPhoto(undefined);await load();return;
        }
      } catch { /* Never resubmit the image without confirmation. */ }
      setError(true);
    }
    finally {setBusy(false)}
  }
  const candidate = binding.imageState==='CANDIDATE' ? binding.candidate : undefined;
  const image = https(candidate?.imageUrl), source = https(candidate?.sourcePage);
  return <section className="d1-fields">
    {failed ? <div>{l('failed')} <Button onClick={()=>setFailed(false)}>{l('retry')}</Button></div> :
      searching ? <span role="status">{l('searching')}</span> :
      image && source ? <div className="trip-actions">
        <a href={image} target="_blank" rel="noreferrer">{l('candidate')}</a>
        <a href={source} target="_blank" rel="noreferrer">{l('source')}</a>
        <div>{candidate?.matchBasis}</div>
      </div> : <span>{l('noImage')}</span>}
    <input type="file" ref={camera} hidden capture="environment" accept="image/jpeg,image/png" onChange={e=>{
      const file=e.target.files?.[0];e.target.value='';
      if (file) {setPreview(undefined);setPhoto(file);setConfirmed(false);setError(false)}
    }}/>
    <Button disabled={disabled || busy} onClick={()=>camera.current?.click()}>{l('front')}</Button>
    {photo && !preview && <span role={error?'alert':'status'}>{error?l('frontFail'):t('browse.loading')}</span>}
    {photo && preview && <>
      <a href={preview} target="_blank" rel="noreferrer"><img src={preview} alt=""/><span>{l('photo')}</span></a>
      <Checkbox checked={confirmed} disabled={disabled || busy} onChange={e=>setConfirmed(e.target.checked)}>{l('safe')}</Checkbox>
      {error && <div role="alert">{l('frontFail')}</div>}
      <Button type="primary" loading={busy} disabled={disabled || !confirmed} onClick={save}>{l('frontSave')}</Button>
    </>}
  </section>;
}
