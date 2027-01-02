import React,{useEffect,useRef,useState} from 'react';
import {createPortal} from 'react-dom';
import { Alert,Button,Drawer,Select,Tag } from 'antd';
import {api,photoIntakeApi,type MobileSupplier,type CostcoOnboardingJobView,type PhotoQueueRow} from '../api';
import {getStoredUser,subscribeToAuthChanges} from '../authStorage';
import {useI18n} from '../i18n';
import CostcoNumberOnboardingModal from './CostcoNumberOnboardingModal';
import ProductPhotoQueue from './ProductPhotoQueue';
import ProductPhotoIntakeModal from './ProductPhotoIntakeModal';
import ProductPhotoQueueSummary from './ProductPhotoQueueSummary';

type Props={numberEntryTarget?:HTMLElement|null;suppliers:MobileSupplier[];photoOpen:boolean;photoQueueTarget?:HTMLElement|null;onPhotoClose:()=>void;onOpenProduct:(id:string)=>void;onConfirmed?:()=>void};
const identity=()=>{const user=getStoredUser();return user?.roles.includes('AGENT')?String(user.id):'';};
/** Both inputs queue the same durable pipeline. Polling reads owned task state, never invents progress. */
export default function CostcoOnboardingPanel({numberEntryTarget,suppliers,photoOpen,photoQueueTarget,onPhotoClose,onOpenProduct,onConfirmed}:Props){
 const{t,locale}=useI18n();const[subject,setSubject]=useState(identity);const[supplier,setSupplier]=useState('');
 const [drawerOpen,setDrawerOpen]=useState(false);
 const [saved,setSaved]=useState<string>();
 // The API provides no creation time. Keep a per-account display order across polling and reordering.
 const ordinals=useRef(new Map<string,number>());
 function remember(rows:CostcoOnboardingJobView[]){
  for(const row of rows)if(!row.photo&&!ordinals.current.has(row.id))ordinals.current.set(row.id,ordinals.current.size+1);
 }
 const[numberOpen,setNumberOpen]=useState(false);const[jobs,setJobs]=useState<CostcoOnboardingJobView[]>([]);const[error,setError]=useState(false);
 const[workerEnabled,setWorkerEnabled]=useState(false);const[statusLoaded,setStatusLoaded]=useState(false);
 const[reopened,setReopened]=useState<CostcoOnboardingJobView>();
 const[photoRows,setPhotoRows]=useState<PhotoQueueRow[]>();
 const[photoReadFailed,setPhotoReadFailed]=useState(false);
 const photoRead=useRef(0);
 const subjectRef=useRef(subject);
 const epoch=useRef(0);
 useEffect(()=>subscribeToAuthChanges(()=>{const next=identity();if(next===subjectRef.current)return;subjectRef.current=next;epoch.current++;ordinals.current.clear();setSaved(undefined);setDrawerOpen(false);setError(false);setSubject(next);setSupplier('');setJobs([]);setPhotoRows(undefined);setPhotoReadFailed(false);setReopened(undefined);setNumberOpen(false);setWorkerEnabled(false);setStatusLoaded(false);onPhotoClose();}),[onPhotoClose]);
 const refresh=async()=>{const generation=epoch.current;if(!subject)return;try{const result=await api.costcoOnboarding.list();if(generation===epoch.current){remember(result);setJobs(result);setError(false);}}catch{if(generation===epoch.current)setError(true);}};
 useEffect(()=>{epoch.current++;if(!subject)return;let closed=false;const generation=epoch.current;
  const read=async()=>{try{const[result,status]=await Promise.all([api.costcoOnboarding.list(),api.costcoOnboarding.status()]);if(!closed&&generation===epoch.current){remember(result);setJobs(result);setWorkerEnabled(status.workerEnabled);if(!status.workerEnabled)setNumberOpen(false);setStatusLoaded(true);setError(false);}}catch{if(!closed&&generation===epoch.current)setError(true);}};
  void read();const timer=setInterval(()=>{void read();},5000);return()=>{closed=true;epoch.current++;clearInterval(timer);};
 },[subject]);
 const refreshPhotos=async()=>{
  const generation=epoch.current,sequence=++photoRead.current;
  try{const rows=await photoIntakeApi.queue();if(generation===epoch.current&&sequence===photoRead.current){setPhotoRows(rows);setPhotoReadFailed(false);}}
  catch{if(generation===epoch.current&&sequence===photoRead.current)setPhotoReadFailed(true);}
 };
 useEffect(()=>{
  if(!subject)return;
  let stopped=false;let timer:ReturnType<typeof setTimeout>;
  const read=async()=>{await refreshPhotos();if(!stopped)timer=setTimeout(()=>void read(),5000);};
  void read();return()=>{stopped=true;photoRead.current++;clearTimeout(timer);};
 },[subject]);
 const queued=(job:CostcoOnboardingJobView)=>{if(job.photo){void refreshPhotos();return;}remember([job]);setSaved(job.id);setNumberOpen(false);setJobs(previous=>[job,...previous.filter(x=>x.id!==job.id)]);};
 if(!subject)return null;
 const records=jobs.filter(job=>!job.photo);
 const attention=records.filter(job=>job.state==='NEEDS_INPUT'||job.state==='FAILED').length;
 const entry=<Button className="item-entry" aria-haspopup="dialog" aria-expanded={drawerOpen}
   onClick={()=>setDrawerOpen(true)}>
   {t('onboarding.entry')}{error?<span aria-label={t('onboarding.read_failed')}>!</span>:attention>0&&<span className="item-count">{attention}</span>}
 </Button>;
 const selected=suppliers.some(s=>s.id===supplier);
 const labels={title:t('onboarding.number_title'),itemNumber:t('onboarding.item'),submit:t('onboarding.start'),close:t('onboarding.close'),invalid:t('onboarding.one_item_required'),failed:t('onboarding.retry_attempt'),queued:t('onboarding.queued'),pending:t('onboarding.accepting'),newTask:t('onboarding.new_task')};
 return <>
  {numberEntryTarget?createPortal(entry,numberEntryTarget):numberEntryTarget===undefined&&entry}
  {photoQueueTarget&&createPortal(<ProductPhotoQueueSummary key={subject} rows={photoRows} failed={photoReadFailed} onRefresh={()=>void refreshPhotos()} onOpen={setReopened}/>,photoQueueTarget)}
  <Drawer rootClassName="task-panel" title={t('onboarding.entry_title')} width="min(100vw,480px)" open={drawerOpen}
    onClose={()=>{setDrawerOpen(false);setNumberOpen(false);}} keyboard={!numberOpen} maskClosable={!numberOpen}>
   <div className="task-supplier">
   <Select aria-label={t('onboarding.supplier')} placeholder={t('onboarding.supplier')} value={selected?supplier:undefined} disabled={numberOpen}
    onChange={value=>{setSupplier(value);}} options={suppliers.map(s=>({value:s.id,label:s.name[locale]||s.name['ja-JP']||'—'}))}/>
   <Button type="primary" disabled={!selected||!workerEnabled||numberOpen} onClick={()=>{setSaved(undefined);setNumberOpen(true);}}>{t('onboarding.number_title')}</Button>
   </div>
   {!selected&&workerEnabled&&<p>{t('onboarding.select_first')}</p>}
   {statusLoaded&&!workerEnabled&&<Alert type="info" message={t('onboarding.worker_disabled')}/>}
  <CostcoNumberOnboardingModal key={saved} open={numberOpen&&selected&&workerEnabled} subject={subject} supplierId={supplier} market="JP" labels={labels}
   enqueue={api.costcoOnboarding.number} onQueued={queued} onClose={()=>setNumberOpen(false)}/>
   {saved&&<p role="status">{t('onboarding.queued')}</p>}
   <div className="task-history-heading">
    <h3>{t('onboarding.history')} · {records.length}</h3>
    <Button onClick={()=>void refresh()}>{t('onboarding.refresh')}</Button>
   </div>
   {error&&<Alert type="warning" message={t('onboarding.read_failed')}/>}
   {!error&&statusLoaded&&!records.length&&<p>{t('onboarding.empty')}</p>}
   {records.map(job=>{
    const item=job.itemNumber||job.candidate?.itemNumber;
    const known=['onboarding.pending_quota','onboarding.daily_quota','onboarding.evidence_quota','onboarding.scope_changed','onboarding.supplier_not_found','onboarding.idempotency_conflict'];
    const reason=job.failureCode==='onboarding.new_master_needs_price_policy'?'onboarding.master_pending':
      job.failureCode&&known.includes(job.failureCode)?job.failureCode:job.state==='NEEDS_INPUT'?'onboarding.needs_input':undefined;
    const heading=<>
     <span className="task-item"><strong>{item||t('rec.not_stated')}</strong>
      <small>{t('onboarding.record',{n:ordinals.current.get(job.id)!})}</small></span>
     <Tag color={job.state==='NEEDS_INPUT'?'gold':job.state==='FAILED'?'red':undefined}>{t('onboarding.state.'+job.state)}</Tag>
    </>;
    return <article key={job.id} className="task-record">
     {reason||job.candidate?<details>
      <summary>{heading}</summary>
      {reason&&<p>{t(reason)}</p>}
      {job.candidate&&<><dl>
    <dt>{t('onboarding.name')}</dt><dd>{job.candidate.translatedNames?.[locale]||job.candidate.name}</dd>
    {job.candidate.brand&&<><dt>{t('onboarding.brand')}</dt><dd>{job.candidate.brand}</dd></>}
    {job.candidate.model&&<><dt>{t('onboarding.model')}</dt><dd>{job.candidate.model}</dd></>}
    {job.candidate.specification&&<><dt>{t('onboarding.specification')}</dt><dd>{job.candidate.specification}</dd></>}
    {job.candidate.packaging&&<><dt>{t('onboarding.packaging')}</dt><dd>{job.candidate.packaging}</dd></>}
   </dl>{job.candidate.referencePrices?.map((quote,index)=><p key={index}>{t('onboarding.reference_facts')} · {t('onboarding.reference_kind.'+quote.kind)} {quote.currency} {String(quote.amount)} {quote.quantityBasis}{' '}
    {quote.channel&&<span>{t('onboarding.channel')}: {quote.channel} </span>}{quote.taxStatus&&<span>{t('onboarding.tax')}: {quote.taxStatus} </span>}{quote.validFrom} {quote.validUntil}{' '}
    {quote.timeZone&&<span>{t('onboarding.timezone')}: {quote.timeZone} </span>}{quote.conditions}{' '}
    {quote.sourceUrl.startsWith('https://')&&<a href={quote.sourceUrl} target="_blank" rel="noopener noreferrer">{t('onboarding.source')}</a>}</p>)}</>}
     </details>:<div className="task-state">{heading}</div>}
     {job.state==='COMPLETED'&&job.productId&&<Button onClick={()=>{setDrawerOpen(false);onOpenProduct(job.productId!);}}>{t('onboarding.open_product')}</Button>}
    </article>;
   })}
  </Drawer>
  {!photoQueueTarget&&photoReadFailed&&<Alert type="warning" message={t('onboarding.read_failed')}/>}
  {!photoQueueTarget&&!photoOpen&&!reopened&&<ProductPhotoQueue jobs={photoRows??[]} onReview={setReopened} onChanged={refreshPhotos}/>}
  {(photoOpen||reopened)&&<ProductPhotoIntakeModal key={subject} open job={reopened} queue={photoRows??[]} onReview={setReopened} onQueueChanged={refreshPhotos} onClose={()=>{setReopened(undefined);onPhotoClose();}} onQueued={queued} onSaved={onOpenProduct} onConfirmed={()=>{void refreshPhotos();onConfirmed?.();}}/>}

 </>;
}
