import {Alert,Button,Drawer,Input,Modal,Select} from 'antd';
import {useEffect,useRef,useState} from 'react';
import {useBlocker} from 'react-router-dom';
import type {MerchantProfile,Trip} from '../api';
import type {ProductChoice} from './merchantProductLookup';
import {useI18n} from '../i18n';
import {currentOwner,type OperationState} from '../merchantOperation';
import {DraftError,listDrafts,mutation,persist,readDraft,type Input as DraftInput,type Mutation,type Summary} from './multiDraftApi';
import {multiLabels} from './multiDraftLabels';
import DraftSubmission,{OrderReceipt,type Receipt} from './DraftSubmission';
import {submissionLabels} from './submissionLabels';
import {accountDrafts,saveAccountDraft,type TripAccount} from './tripAccountDraft';
import MultiDraftLines from './MultiDraftLines';
import {pricingIssue} from './draftPricing';
import './multiDraft.css';
import MerchantPreview,{type Mode} from './MerchantPreview';
import {previewLabels} from './previewLabels';

type Props={
  profiles:MerchantProfile[];trips:Trip[];profileId?:string;tripId?:number|null;
  scoped?:{account?:TripAccount;writable:boolean;submitted:()=>void};
  browse:boolean;amended:(trip:number)=>void;close:()=>void;
};
type Filter='DRAFT'|'VOIDED';

export default function MultiDraftEditor({profiles,trips,profileId,tripId,browse,amended,close,scoped}:Props) {
  const {locale,t}=useI18n();
  const l=multiLabels[locale];
  const account=scoped?.account;
  const [owner]=useState(currentOwner);
  const [input,setInput]=useState<DraftInput>({
    profileId:profileId??'',tripId:tripId??null,content:{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}
  });
  const [accountKey,setAccountKey]=useState(()=>crypto.randomUUID());
  const [autoReview,setAutoReview]=useState(false);
  const [mode,setMode]=useState<Mode>();
  const person=profiles.find(p=>p.id===input.profileId);
  const trip=trips.find(t=>t.id===input.tripId);
  const [catalog,setCatalog]=useState<Record<string,ProductChoice>>({});
  const [reviewing,review]=useState(false);
  const [result,setResult]=useState<Receipt>();
  const [base,setBase]=useState<Summary>();
  const [filter,setFilter]=useState<Filter|undefined>(browse?'DRAFT':undefined);
  const [attempt,retry]=useState(0);
  const [records,setRecords]=useState<Summary[]>([]);
  const [reason,setReason]=useState<string>();
  const [voidReason,setVoidReason]=useState<string|null>();
  const [dirty,setDirty]=useState(false);
  const [status,setStatus]=useState<OperationState>();
  const [busy,setBusy]=useState(false);
  const [failed,setFailed]=useState(false);
  const [discard,setDiscard]=useState(false);
  const [pending,setPending]=useState<Mutation>();
  const flight=useRef(false);
  const generation=useRef(0);
  const readonly=!!base && base.state!=='DRAFT';
  const stopped=status==='forbidden'||status==='conflict';
  const disabled=busy||readonly||!!pending||stopped;
  const warning=!!mode||reviewing||dirty||!!pending||reason!==undefined;
  const blocker=useBlocker(warning||busy);
  const invalid=input.content.lines.some(row=>!row.unit.trim() || !Number.isInteger(row.quantity) ||
    row.quantity<1 || row.quantity>99 || (row.pricing==='MANUAL' && !(Number(row.unitPrice)>0)));
  const missing=account?'':!input.profileId?l.profile:pricingIssue(input.content.lines,input.content.currency,locale)||(invalid?l.invalid:'');
  const customer=(p:MerchantProfile)=>p.alias+' · '+t('customers.profile_number',{id:p.profileNumber});
  const tripName=(trip:Trip)=>trip.deliveryArea+' · '+trip.deliveryDate;
  function context(row:Summary) {
    const person=profiles.find(p=>p.id===row.profileId);
    const trip=trips.find(r=>r.id===row.tripId);
    if(account)return <span>{account.name} · {trip && tripName(trip)} · v{row.revision}
      <small>{('content' in row && (row.content as DraftInput['content']).lines.map((r,i)=>
        <span key={r.draftLineId}>{i?' · ':''}{r.spec} × {r.quantity} {r.unit}</span>))}</small></span>;
    return <span>{person?customer(person):l.profile} · {trip?tripName(trip):row.tripId ? '—' : l.noTrip}
      <small>{new Date(row.updatedAt).toLocaleString(locale)} · v{row.revision}</small>
    </span>;
  }
  const available=(trip:Trip)=>trip.status==='PUBLISHED' && !trip.settlementFrozen && trip.deliveryDate>=new Date().toLocaleDateString('sv-SE');
  const tripOptions=trips.filter(trip=>available(trip)||trip.id===input.tripId)
    .map(trip=>({value:trip.id,label:tripName(trip),disabled:!available(trip)}));
  const locked=scoped ? !scoped.writable : input.tripId!=null && !trips.some(trip=>trip.id===input.tripId && available(trip));

  useEffect(()=>{
    if (!warning && !busy) return;
    function warn(event:BeforeUnloadEvent){event.preventDefault();event.returnValue=true;}
    window.addEventListener('beforeunload',warn);
    return ()=>window.removeEventListener('beforeunload',warn);
  },[warning,busy]);
  const fixed=!!scoped;
  function inScope(row:Summary) {
    return !fixed || (row.profileId===(profileId??'') && row.tripId===tripId);
  }
  const initialList=useRef(fixed);
  useEffect(()=>{
    if (!filter) return;
    const ticket=++generation.current;
    setRecords([]);setFailed(false);setBusy(true);
    (account?accountDrafts(owner,account):listDrafts(owner,filter)).then(rows=>{
      if (ticket!==generation.current) return;
      const matches=rows.filter(r=>inScope(r) && r.state===filter && r.orderId==null);
      setRecords(matches);
      if (initialList.current && filter==='DRAFT' && !matches.length) {setBusy(false);setFilter(undefined);}
      initialList.current=false;
    }).catch(()=>{if(ticket===generation.current)setFailed(true);})
      .finally(()=>{if(ticket===generation.current)setBusy(false);});
    return ()=>{generation.current++;};
  },[filter,owner,attempt,fixed,profileId,tripId,account]);

  function edit(next:DraftInput) {
    setAutoReview(false);setInput(next);setDirty(true);setStatus(undefined);
  }
  async function changeScope(next:DraftInput) {
    if (!input.profileId || (!input.content.lines.length && !input.content.fragments.length)) {
      edit(next);
      return;
    }
    // A populated draft belongs to its original customer and trip.
    if (!await save()) return;
    setBase(undefined);setStatus(undefined);
    setInput({...next,content:{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}});
  }
  async function open(id:string) {
    const ticket=++generation.current;
    setBusy(true);setFailed(false);
    try {
      const draft=account?(await accountDrafts(owner,account)).find(r=>r.draftId===id):await readDraft(owner,id);
      if (ticket!==generation.current) return;
      if (!draft || !inScope(draft) || draft.draftId!==id || draft.state==='SUBMITTED' || draft.orderId!=null) {
        setFailed(true);return;
      }
      setMode(undefined);setBase(draft);setVoidReason(draft.voidReason);setFilter(undefined);
      setInput({profileId:draft.profileId,tripId:draft.tripId,content:draft.content});
      setDirty(false);setPending(undefined);setStatus(account?undefined:'saved');setReason(undefined);
    } catch {if(ticket===generation.current)setFailed(true);}
    finally {if(ticket===generation.current)setBusy(false);}
  }

  async function save(voidText?:string) {
    if (flight.current || stopped || (locked && !pending) || (!pending && missing)) return false;
    const op=pending??mutation(input,base,voidText);
    flight.current=true;setBusy(true);setStatus('saving');setFailed(false);
    try {
      const receipt=account?await saveAccountDraft(owner,account,accountKey,base,input.content):await persist(owner,op,!!pending);
      setBase({...receipt,profileId:input.profileId,tripId:input.tripId,updatedAt:new Date().toISOString(),orderId:null});
      setPending(undefined);setDirty(false);setStatus('saved');
      if (op.action==='void') {setVoidReason(reason);setReason(undefined);}
      return true;
    } catch (error) {
      const state=error instanceof DraftError?error.state:'pending';
      setStatus(state);
      setPending(state==='pending'?op:undefined);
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

  const title=mode?previewLabels[locale][mode]:result?submissionLabels[locale].receipt:filter?(account?l.draft:l.list):readonly?l.voided:fixed?t('orders.form.submit'):l.draft;
  const notice=readonly?'':status==='conflict'?l.conflict:status?t('operation.'+status,{
    time:base?new Date(base.updatedAt).toLocaleTimeString(locale):''
  }):dirty?l.dirty:'';
  const footer=!mode && !result && !filter && <div className="md-stack">
    {notice && <span role="status">{notice}</span>}
    {!readonly && !pending && !stopped && (locked||missing) && <span>{locked?t('workflow.trip_unavailable'):missing}</span>}
    {reason!==undefined && <Input maxLength={500} disabled={disabled} aria-label={l.reason} placeholder={l.reason}
      value={reason} onChange={e=>setReason(e.target.value)}/>}
    <div className="md-bar">
      {pending?<Button type="primary" loading={busy} onClick={()=>void save()}>{l.check}</Button>
        :stopped?null:reason!==undefined?<><Button disabled={busy} onClick={()=>setReason(undefined)}>{t('common.cancel')}</Button>
          <Button danger disabled={!reason.trim()} loading={busy} onClick={()=>void save(reason.trim())}>{l.confirm}</Button></>
        :<>
          {fixed && dirty && input.content.lines.length>0 &&
            <Button type="primary" disabled={!!missing||locked||busy} onClick={async()=>{
              if(await save())setAutoReview(true);
            }}>{submissionLabels[locale].review}</Button>}
          {base && !readonly && !dirty && (!locked || (fixed && reviewing)) && input.content.lines.length>0 &&
            <DraftSubmission account={account} autoReview={autoReview} key={base.draftId} catalog={catalog} loading={busy} paused={fixed && locked} owner={owner} base={base} content={input.content}
              reviewing={reviewing} review={open=>{setAutoReview(false);review(open);}} reload={()=>void open(base.draftId)}
              complete={receipt=>{review(false);setResult(receipt);scoped?.submitted();}}/>}
          {!readonly && <Button type={fixed?'default':'primary'} disabled={!!missing||locked||(!dirty && (!!base||fixed))} loading={busy}
            onClick={()=>void save()}>{t('workflow.save_draft')}</Button>}
          {(!fixed||base) && <Button disabled={busy} onClick={()=>void leave(()=>setFilter('DRAFT'))}>{account?l.draft:l.list}</Button>}
          {!account && base && !readonly && !dirty && !locked && <Button danger disabled={busy} onClick={()=>setReason('')}>{l.void}</Button>}
        </>}
      {(dirty||stopped||pending) && !busy && <Button type="text" onClick={()=>setDiscard(true)}>
        {status==='conflict' && base?l.reload:l.discard}</Button>}
    </div>
  </div>;

  return <Drawer rootClassName="multi-draft" width="min(100%, 720px)" title={title} open closable={false}
    maskClosable={false} onClose={()=>void leave(close)} footer={footer}
    extra={!mode && <Button disabled={busy||!!pending||(!stopped&&reason!==undefined)} onClick={()=>stopped?setDiscard(true):void leave(close)}>{l.close}</Button>}>
    {failed && <Alert type="error" message={l.failed} action={filter?<Button onClick={()=>retry(n=>n+1)}>{t('tripNav.retry')}</Button>:undefined}/>}
    {mode && person?<MerchantPreview owner={owner} profile={person} mode={mode} tripId={input.tripId}
      tripName={trip?tripName(trip):l.noTrip} back={original=>{
        setMode(undefined);setFailed(false);
        if(original)edit({...input,content:{...input.content,source:'PASTE',
          fragments:[{fragmentId:crypto.randomUUID(),text:original}]}});
      }}
      open={open} amended={id=>{setDirty(false);amended(id);}}/>:result?<OrderReceipt result={result} content={input.content}/>:filter?<div className="md-stack">
      {fixed && (account || person) && trip && <div className="md-summary">{account?account.name:customer(person!)} · {tripName(trip)}</div>}
      {fixed && filter==='DRAFT' && !busy && !failed && !locked &&
        <Button type="primary" onClick={()=>{
          setAccountKey(crypto.randomUUID());setInput({profileId:profileId??'',tripId:tripId!,content:{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}});
          setBase(undefined);setStatus(undefined);setCatalog({});setFilter(undefined);
        }}>{t('orders.form.submit')}</Button>}
      {!account && <div className="md-bar">{(['DRAFT','VOIDED'] as const).map(state=><Button key={state}
        aria-pressed={state===filter} type={state===filter?'primary':'default'} onClick={()=>setFilter(state)}>
        {state==='DRAFT'?l.draft:l.voided}</Button>)}</div>}
      {busy?t('browse.loading'):!records.length&&!failed?l.empty:null}
      {records.map(row=><Button className="md-record" key={row.draftId} onClick={()=>void open(row.draftId)}>
        {context(row)}
      </Button>)}
    </div>:<div className="md-stack">
      {base?<div className="md-summary">{context(base)}{voidReason && <div>{voidReason}</div>}</div>
      :fixed && (account || person) && trip?<div className="md-summary">{account?account.name:customer(person!)} · {tripName(trip)}</div>
      :<div className="md-context">
        <Select showSearch optionFilterProp="label" aria-label={l.profile} placeholder={l.profile}
          disabled={disabled} value={person?.id} onChange={profileId=>void changeScope({...input,profileId})}
          options={profiles.map(p=>({value:p.id,label:customer(p)}))}/>
        <Select aria-label={t('orders.trip.select.label')} disabled={disabled} value={input.tripId==null?-1:tripOptions.some(o=>o.value===input.tripId)?input.tripId:undefined}
          onChange={id=>void changeScope({...input,tripId:id===-1?null:id})}
          options={[{value:-1,label:l.noTrip},...tripOptions]}/>
      </div>}
      {!account && !base && !input.content.lines.length && !input.content.fragments.length && <div className="md-bar pv-modes">
        {(['paste','chat'] as const).map(key=><Button key={key} disabled={!person||disabled||locked}
          onClick={()=>setMode(key)}>{previewLabels[locale][key]}</Button>)}
      </div>}
      <MultiDraftLines pieceOnly={!!account} onCatalog={setCatalog} key={base?.draftId??'new'} content={input.content} tripId={input.tripId}
        readonly={readonly} disabled={disabled||locked||reason!==undefined} onChange={content=>edit({...input,content})}/>
    </div>}
    <Modal open={discard} title={t('operation.leave')} onCancel={()=>setDiscard(false)} cancelText={t('common.cancel')}
      okText={status==='conflict'&&base?l.reload:l.discard} onOk={()=>{
        setDiscard(false);
        if (status==='conflict'&&base) void open(base.draftId);
        else close();
      }}/>
  </Drawer>;
}
