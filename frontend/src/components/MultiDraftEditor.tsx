import {customerLabels,letter} from './customerLabels';
import {Alert,Button,Drawer,Input,Modal,Select} from 'antd';
import {useEffect,useRef,useState} from 'react';
import {useBlocker} from 'react-router-dom';
import {saveEarlier,type EarlierDraft,type EarlierSave} from './earlierDraftApi';
import OrderItemSummary from './OrderItemSummary';
import EarlierOrder from './EarlierOrder';
import OrderCustomer from './OrderCustomer';
import {merchantWorkflows,type Order,type MerchantCustomer,type MerchantProfile,type Trip} from '../api';
import type {ProductChoice} from './merchantProductLookup';
import {useI18n} from '../i18n';
import {currentOwner,type OperationState} from '../merchantOperation';
import {DraftError,listDrafts,mutation,persist,readDraft,type Input as DraftInput,type Mutation,type Summary} from './multiDraftApi';
import {multiLabels} from './multiDraftLabels';
import DraftSubmission,{OrderReceipt} from './DraftSubmission';
import {submissionLabels} from './submissionLabels';
import type {SubmissionResult} from './multiDraftApi';
import MultiDraftLines from './MultiDraftLines';
import {pricingIssue} from './draftPricing';
import './multiDraft.css';
import MerchantPreview,{type Mode} from './MerchantPreview';
import {previewLabels} from './previewLabels';

type Props={
  profiles:MerchantProfile[];trips:Trip[];profileId?:string;tripId?:number|null;
  orders?:Order[];accounts?:MerchantCustomer[];
  onProfile?:(p:MerchantProfile)=>void;
  scoped?:{name:string;account?:{accountId:number;name:string};writable:boolean;submitted:()=>void};
  browse:boolean;amended:(trip:number)=>void;close:()=>void;
};
type Filter='DRAFT'|'VOIDED';

export default function MultiDraftEditor({profiles,trips,profileId,tripId,browse,amended,close,orders,accounts=[],onProfile,scoped}:Props) {
  const {locale,t}=useI18n();
  const l=multiLabels[locale];
  const [owner]=useState(currentOwner);
  const [input,setInput]=useState<DraftInput>({
    profileId:profileId??'',tripId:tripId??null,content:{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}
  });
  const fixedAccount=scoped?.account;
  const [account,setAccount]=useState<number|undefined>(fixedAccount?.accountId);
  const [earlier,setEarlier]=useState<EarlierDraft>();
  const [completed,setCompleted]=useState(false);
  const usesOrderDraft=!!earlier||!!account;
  const [intent,setIntent]=useState<'review'|'later'>();
  const [mode,setMode]=useState<Mode>();
  const person=profiles.find(p=>p.id===input.profileId);
  const trip=trips.find(t=>t.id===input.tripId);
  const [catalog,setCatalog]=useState<Record<string,ProductChoice>>({});
  const [reviewing,review]=useState(false);
  const [result,setResult]=useState<SubmissionResult>();
  const [base,setBase]=useState<Summary>();
  const [filter,setFilter]=useState<Filter|undefined>(browse?'DRAFT':undefined);
  const [attempt,retry]=useState(0);
  const [history,setHistory]=useState<EarlierDraft[]>([]);
  const [records,setRecords]=useState<Summary[]>([]);
  const [reason,setReason]=useState<string>();
  const [voidReason,setVoidReason]=useState<string|null>();
  const [dirty,setDirty]=useState(false);
  const [status,setStatus]=useState<OperationState>();
  const [busy,setBusy]=useState(false);
  const [failed,setFailed]=useState(false);
  const [discard,setDiscard]=useState(false);
  const [pending,setPending]=useState<Mutation|EarlierSave>();
  const flight=useRef(false);
  const generation=useRef(0);
  const readonly=!!base && base.state!=='DRAFT';
  const stopped=status==='forbidden'||status==='conflict';
  const disabled=reviewing||busy||readonly||!!pending||stopped;
  const warning=!!mode||reviewing||dirty||!!pending||reason!==undefined;
  const blocker=useBlocker(warning||busy);
  const lines=input.content.lines;
  const invalid=lines.some(row=>!Number.isInteger(row.quantity)||row.quantity<1||row.quantity>99||
    (!usesOrderDraft&&!row.unit.trim()) || (row.pricing==='MANUAL' && row.unitPrice!=null && row.unitPrice<=0));
  const ready=!usesOrderDraft || (!input.content.fragments.length && lines.every(row=>
    row.match==='MATCHED' && row.productId && row.unit.trim() && row.priceMode!=='PER_100G' &&
    row.pricing==='MANUAL' && Number.isInteger(row.unitPrice) && Number(row.unitPrice)>0 && Number(row.unitPrice)<=1_000_000_000));
  const required=usesOrderDraft ? (!input.tripId?t('orders.trip.select.label'):'') : (!input.profileId?l.profile:'');
  const missing=required || (invalid?l.invalid:'') || (!usesOrderDraft && pricingIssue(lines,input.content.currency,locale));
  const names=customerLabels(profiles,t('purchase.customer'),accounts);
  const customer=(p:MerchantProfile)=>scoped?.name??names.get(p.id)??l.profile;
  const tripName=(trip:Trip)=>trip.deliveryArea+' · '+trip.deliveryDate;
  function context(row:Summary) {
    const person=profiles.find(p=>p.id===row.profileId);
    const trip=trips.find(r=>r.id===row.tripId);
    return <span>{person?customer(person):l.profile} · {trip?tripName(trip):row.tripId ? t('workflow.trip_unavailable') : l.noTrip}
      <small>{new Date(row.updatedAt).toLocaleString(locale)}</small>
    </span>;
  }
  const available=(trip:Trip)=>trip.status==='PUBLISHED' && !trip.settlementFrozen && trip.deliveryDate>=new Date().toLocaleDateString('sv-SE');
  const tripOptions=trips.filter(trip=>available(trip)||trip.id===input.tripId)
    .map(trip=>({value:trip.id,label:tripName(trip),disabled:!available(trip)}));
  const locked=scoped ? !scoped.writable : earlier ? !earlier.bookable||!!trip?.settlementFrozen :
    input.tripId!=null && (!trip||!available(trip));

  const populated=!!(input.content.lines.length||input.content.fragments.length);
  const accountName=(id?:number)=>{
    if(fixedAccount && fixedAccount.accountId===id)return fixedAccount.name;
    return names.get('account:'+id)??t('purchase.customer');
  };
  const heading=(d:EarlierDraft)=>{
    const p=profiles.find(p=>p.id===d.profileId);
    const tr=trips.find(tr=>tr.id===d.tripId);
    return [p?customer(p):accountName(d.accountId),tr&&tripName(tr)].filter(Boolean).join(' · ');
  };

  useEffect(()=>{
    if (!warning && !busy) return;
    function warn(event:BeforeUnloadEvent){event.preventDefault();event.returnValue=true;}
    window.addEventListener('beforeunload',warn);
    return ()=>window.removeEventListener('beforeunload',warn);
  },[warning,busy]);
  const fixed=!!scoped;
  const inScope=(r:Summary)=>!fixed||(r.profileId===profileId&&r.tripId===tripId);
  useEffect(()=>{
    if (!filter) return;
    const ticket=++generation.current;
    setRecords([]);setHistory([]);setFailed(false);setBusy(true);
    const load=()=>{
      if(ticket!==generation.current)return;
      if(fixedAccount){
        merchantWorkflows.drafts().then(rows=>{
          if(ticket!==generation.current)return;
          if(owner!==currentOwner()){setFailed(true);return;}
          const matches=rows.filter(d=>!d.orderId && d.profileId==null && d.tripId===tripId &&
            d.accountId===fixedAccount.accountId && d.bookable);
          setHistory(matches);
        }).catch(()=>{if(ticket===generation.current)setFailed(true);})
          .finally(()=>{if(ticket===generation.current)setBusy(false);});
        return;
      }
      const older=!fixed && filter==='DRAFT'?merchantWorkflows.drafts():Promise.resolve([]);
      Promise.allSettled([listDrafts(owner,filter),older]).then(([current,previous])=>{
        if(ticket!==generation.current)return;
        if(owner!==currentOwner()){setFailed(true);return;}
        if(previous.status==='fulfilled')setHistory(previous.value.filter(d=>!d.orderId));
        else setFailed(true);
        if(current.status==='rejected'){setFailed(true);return;}
        const matches=current.value.filter(r=>inScope(r)&&r.state===filter&&r.orderId==null);
        setRecords(matches);
      }).catch(()=>{if(ticket===generation.current)setFailed(true);})
        .finally(()=>{if(ticket===generation.current)setBusy(false);});
    };
    // Let cleanup invalidate a closed or remounted person drawer before starting a request.
    if(fixed)queueMicrotask(load);
    else load();
    return ()=>{generation.current++;};
  },[filter,owner,attempt,fixed,profileId,tripId,fixedAccount]);

  function edit(next:DraftInput) {
    setInput(next);setDirty(true);setStatus(undefined);
  }
  async function changeScope(next:DraftInput) {
    if (!populated || (!input.tripId && next.tripId && next.profileId===input.profileId)) {
      setInput(next);setDirty(populated);setStatus(undefined);
      return true;
    }
    // A populated draft belongs to its original customer and trip.
    if (!await save()) return;
    setBase(undefined);setEarlier(undefined);setStatus(undefined);setCatalog({});
    setInput({...next,content:{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}});
    return true;
  }
  async function open(id:string) {
    const ticket=++generation.current;
    setBusy(true);setFailed(false);
    try {
      const draft=await readDraft(owner,id);
      if (ticket!==generation.current) return;
      if (!inScope(draft)||draft.draftId!==id || draft.state==='SUBMITTED' || draft.orderId!=null) {
        setFailed(true);return;
      }
      setAccount(undefined);setEarlier(undefined);setMode(undefined);setBase(draft);setVoidReason(draft.voidReason);setFilter(undefined);
      setInput({profileId:draft.profileId,tripId:draft.tripId,content:draft.content});
      setDirty(false);setPending(undefined);setStatus('saved');setReason(undefined);
    } catch {if(ticket===generation.current)setFailed(true);}
    finally {if(ticket===generation.current)setBusy(false);}
  }

  async function save(voidText?:string,after?:typeof intent) {
    if (flight.current || stopped || (locked && (!pending || fixed)) || (!pending && missing)) return false;
    const op:Mutation|EarlierSave=pending??(usesOrderDraft?{
      action:'saveItems',tripEntry:!!fixedAccount,id:earlier?.id??crypto.randomUUID(),create:!earlier,
      tripId:input.tripId!,accountId:account,profileId:earlier?.profileId,
      revision:earlier?.revision??0,content:input.content
    }:mutation(input,base,voidText));
    flight.current=true;setBusy(true);setStatus('saving');setFailed(false);
    try {
      if(op.action==='saveItems'){
        const saved=await saveEarlier(owner,op,setEarlier);
        setEarlier(saved);
      }else{
        const receipt=await persist(owner,op,!!pending);
        setBase({...receipt,profileId:input.profileId,tripId:input.tripId,updatedAt:new Date().toISOString(),orderId:null});
      }
      setPending(undefined);setDirty(false);setStatus('saved');
      setIntent(undefined);
      if(after==='review')review(true);
      if(after==='later')close();
      if (op.action==='void') {setVoidReason(reason);setReason(undefined);}
      return true;
    } catch (error) {
      const state=error instanceof DraftError?error.state:(error as {state?:OperationState})?.state??'pending';
      setStatus(state);
      setPending(state==='pending'?op:undefined);
      setIntent(state==='pending'?after:undefined);
      return false;
    } finally {flight.current=false;setBusy(false);}
  }
  async function leave(next:()=>void) {
    if (mode || reviewing || busy || pending || reason!==undefined || stopped) return;
    if (!dirty || await save()) next();
  }
  useEffect(()=>{
    if (blocker.state!=='blocked') return;
    if (mode || reviewing || busy || pending || stopped || reason!==undefined || (dirty && (missing || locked))) {
      blocker.reset();return;
    }
    if (!dirty) blocker.proceed();
    else void save().then(saved=>saved?blocker.proceed():blocker.reset());
  },[blocker.state]);

  const title=mode?previewLabels[locale][mode]:result||completed?submissionLabels[locale].receipt:filter?l.list:readonly?l.voided:l.start;
  const notice=readonly?'':usesOrderDraft&&status==='saved'&&!dirty?l.saved:status==='conflict'?l.conflict:status?t('operation.'+status,{
    time:base?new Date(base.updatedAt).toLocaleTimeString(locale):''
  }):dirty?l.dirty:'';
  const footer=!mode && !result && !completed && !filter && <div className="md-stack">
    {notice && <span role="status">{notice}</span>}
    {!readonly && !pending && !stopped && (locked||missing||input.tripId==null) && <span>{locked?t('workflow.trip_unavailable'):missing||t('orders.trip.select.label')}</span>}
    {reason!==undefined && <Input maxLength={500} disabled={disabled} aria-label={l.reason} placeholder={l.reason}
      value={reason} onChange={e=>setReason(e.target.value)}/>}
    <div className="md-bar">
      {pending?<Button type="primary" disabled={fixed&&locked} loading={busy} onClick={()=>void save(undefined,intent)}>{l.check}</Button>
        :stopped?null:reason!==undefined?<><Button disabled={busy} onClick={()=>setReason(undefined)}>{t('common.cancel')}</Button>
          <Button danger disabled={!reason.trim()} loading={busy} onClick={()=>void save(reason.trim())}>{l.confirm}</Button></>
        :<>
          {!readonly && <>
            {usesOrderDraft && !ready && <span>{l.limited}</span>}
            {usesOrderDraft && earlier && !dirty && ready && populated ? <EarlierOrder key={earlier.id}
              owner={owner} draft={earlier} content={input.content}
              catalog={catalog} disabled={busy||locked} reviewing={reviewing} review={review}
              complete={()=>{
                setDirty(false);review(false);setCompleted(true);amended(input.tripId!);
              }}/> : base && !dirty && (!locked||reviewing) && input.tripId!=null && input.content.lines.length>0 ?
              <DraftSubmission paused={locked} key={base.draftId} catalog={catalog} loading={busy} owner={owner} base={base} content={input.content}
                reviewing={reviewing} review={review} reload={()=>void open(base.draftId)}
                complete={receipt=>{review(false);setResult(receipt);scoped?.submitted();}}/> :
              <Button type="primary" disabled={!ready||!!missing||locked||input.tripId==null||!input.content.lines.length} loading={busy}
                onClick={()=>void save(undefined,'review')}>{submissionLabels[locale].review}</Button>}
            <Button disabled={busy||reviewing||!!missing||locked||!populated}
              onClick={()=>dirty?void save(undefined,'later'):close()}>{l.later}</Button>
          </>}
          {(base||earlier) && <Button disabled={busy||reviewing} onClick={()=>void leave(()=>setFilter('DRAFT'))}>{l.list}</Button>}
          {base && !readonly && !dirty && !locked && <Button danger disabled={busy||reviewing} onClick={()=>setReason('')}>{l.void}</Button>}
        </>}
      {(dirty||stopped||pending) && !busy && <Button type="text" onClick={()=>setDiscard(true)}>
        {status==='conflict' && base?l.reload:l.discard}</Button>}
    </div>
  </div>;

  return <Drawer rootClassName="multi-draft" width="min(100%, 720px)" title={title} open closable={false}
    maskClosable={false} onClose={()=>void leave(close)} footer={footer}
    extra={!mode && <Button disabled={busy||reviewing||!!pending||(!stopped&&reason!==undefined)} onClick={()=>stopped?setDiscard(true):void leave(close)}>{l.close}</Button>}>
    {failed && <Alert type="error" message={l.failed} action={filter?<Button onClick={()=>retry(n=>n+1)}>{t('tripNav.retry')}</Button>:undefined}/>}
    {completed?<div role="status" className="md-stack md-receipt"><strong>{submissionLabels[locale].receipt}</strong>
      <OrderItemSummary content={input.content} catalog={catalog}/></div>
    :mode && person?<MerchantPreview owner={owner} profile={person} customerName={customer(person)} mode={mode} tripId={input.tripId}
      tripName={trip?tripName(trip):l.noTrip} back={original=>{
        setMode(undefined);setFailed(false);
        if(original)edit({...input,content:{...input.content,source:'PASTE',
          fragments:[{fragmentId:crypto.randomUUID(),text:original}]}});
      }}
      open={open} amended={id=>{setDirty(false);amended(id);}}/>:result?<OrderReceipt catalog={catalog} order={orders?.find(o=>o.id===result.orderId)} result={result} content={input.content}/>:filter?<div className="md-stack">
      {fixed && (person||fixedAccount) && trip && <div className="md-summary">{person?customer(person):accountName(account)} · {tripName(trip)}</div>}
      {fixed && filter==='DRAFT' && !busy && !failed && !locked &&
        <Button type="primary" onClick={()=>{
          setEarlier(undefined);setAccount(fixedAccount?.accountId);
          setInput({profileId:profileId??'',tripId:tripId!,content:{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}});
          setBase(undefined);setStatus(undefined);setCatalog({});setFilter(undefined);
        }}>{l.start}</Button>}
      {!fixedAccount && <div className="md-bar">{(['DRAFT','VOIDED'] as const).map(state=><Button key={state}
        aria-pressed={state===filter} type={state===filter?'primary':'default'} onClick={()=>setFilter(state)}>
        {state==='DRAFT'?l.draft:l.voided}</Button>)}</div>}
      {busy?t('browse.loading'):!records.length&&!failed&&(filter!=='DRAFT'||!history.length)?l.empty:null}
      {records.map(row=><Button className="md-record" key={row.draftId} onClick={()=>void open(row.draftId)}>
        {context(row)}
      </Button>)}
      {(!fixed||fixedAccount) && filter==='DRAFT' && history.length>0 && <>
        {history.map((d,i)=><Button className="md-record" key={d.id} disabled={busy||!d.bookable}
          onClick={()=>{
            setCatalog({});setEarlier(d);setAccount(d.accountId);setBase(undefined);setFilter(undefined);
            setDirty(false);setStatus(undefined);setFailed(false);
            setInput({profileId:d.profileId??'',tripId:d.tripId,content:d.content??{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}});
          }}><span>{heading(d)}{history.length>1?' · '+letter(i):''}
            <small>{d.content?.lines.length ? l.lines+' · '+d.content.lines.length : l.history} {!d.bookable && t('workflow.trip_unavailable')}</small></span></Button>)}
      </>}
    </div>:<div className="md-stack">
      {earlier?<div className="md-summary">{heading(earlier)}</div>:base?<div className="md-summary">{context(base)}{voidReason && <div>{voidReason}</div>}</div>
      :fixed && (person||fixedAccount) && trip?<div className="md-summary">{person?customer(person):accountName(account)} · {tripName(trip)}</div>
      :<div className="md-context">
        <OrderCustomer owner={owner} profiles={profiles} accounts={accounts} onProfile={onProfile}
          disabled={disabled} profileId={input.profileId} accountId={account}
          choose={(id,nextAccount)=>void changeScope({...input,profileId:id}).then(ok=>{if(ok)setAccount(nextAccount);})}/>
        <Select aria-label={t('orders.trip.select.label')} disabled={disabled} value={input.tripId==null?-1:tripOptions.some(o=>o.value===input.tripId)?input.tripId:undefined}
          onChange={id=>void changeScope({...input,tripId:id===-1?null:id})}
          options={[{value:-1,label:l.noTrip},...tripOptions]}/>
      </div>}
      <MultiDraftLines pieceOnly={usesOrderDraft} onCatalog={setCatalog} key={JSON.stringify([input.profileId,account,input.tripId])} content={input.content} tripId={input.tripId}
        readonly={readonly} disabled={disabled||locked||reason!==undefined||(!person&&!usesOrderDraft)} onChange={content=>edit({...input,content})}/>
      {!usesOrderDraft && !base && !input.content.lines.length && !input.content.fragments.length && <div className="md-bar pv-modes">
        {(['paste','chat'] as const).map(key=><Button type="text" key={key} disabled={!person||disabled||locked}
          onClick={()=>setMode(key)}>{previewLabels[locale][key]}</Button>)}
      </div>}
    </div>}
    <Modal open={discard} title={t('operation.leave')} onCancel={()=>setDiscard(false)} cancelText={t('common.cancel')}
      okText={status==='conflict'&&base?l.reload:l.discard} onOk={()=>{
        setDiscard(false);
        if (status==='conflict'&&base) void open(base.draftId);
        else close();
      }}/>
  </Drawer>;
}
