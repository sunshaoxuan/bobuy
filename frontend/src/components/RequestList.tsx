import {Button, Drawer, Input, Select} from 'antd';
import {useEffect, useRef, useState, useSyncExternalStore} from 'react';
import {useBlocker} from 'react-router-dom';
import {merchantWorkflows, type MerchantProfile} from '../api';
import {subscribeToAuthChanges} from '../authStorage';
import {localizedContent, useI18n} from '../i18n';
import {currentOwner} from '../merchantOperation';
import {MerchantProductRow} from './MerchantProductPicker';
import {labels, lookupProducts, type ProductChoice} from './merchantProductLookup';
import {history, listUnits, operation, RequestError, submit,
  type Action, type HistoryEntry, type Operation, type State, type Unit} from './requestApi';
import {requestLabels} from './requestLabels';
import {StockHistory} from './StockList';
import {StockWorkspace} from './StockWorkspace';
import {stockLabels} from './stockLabels';
import './requestList.css';

export function RequestListButton() {
  const {locale}=useI18n();
  const [open,setOpen]=useState(false);
  const owner=useSyncExternalStore(subscribeToAuthChanges,currentOwner);
  return <>
    <Button className="trip-trash-filter" onClick={()=>setOpen(true)}>{requestLabels(locale)('title')}</Button>
    {open && owner && <RequestList key={owner} owner={owner} onClose={()=>setOpen(false)}/>}
  </>;
}

function Source({owner,row}:{owner:string;row:Unit}) {
  const {locale,t}=useI18n();
  const l=requestLabels(locale);
  const [events,setEvents]=useState<HistoryEntry[]>();
  const [failed,setFailed]=useState(false);
  function load() {
    setFailed(false);
    history(owner,row.requestUnitId).then(setEvents).catch(()=>setFailed(true));
  }
  return <details onToggle={e=>{if(e.currentTarget.open && !events) load();}}>
    <summary>{l('source')}</summary>
    <strong>{row.messageId!=null?l('message')+' #'+row.messageId:
      row.source?l('order')+' #'+row.source.orderId+' / '+row.source.lineId:l('manual')}</strong>
    <div>{row.requestUnitId}</div>
    {events?.map(e=><div key={e.revision} className="rq-event">
      <b>{l(e.action)}</b> · {l('actor')} #{e.actorId} · {e.occurredAt.replace('T',' ')}
      {e.reason && <div>{e.reason}</div>}
      <div>{l('op')} {e.operationId}</div>
    </div>)}
    {failed?<Button onClick={load}>{t('tripNav.retry')}</Button>:!events && t('browse.loading')}
  </details>;
}

type Draft={product?:ProductChoice;unit:string;quantity:string;profileId:string;evidence:string;time:string};
const empty:Draft={unit:'',quantity:'1',profileId:'',evidence:'',time:''};
const states:State[]=['PENDING','ACTIVE','FULFILLED','CANCELLED'];

export function RequestList({owner,onClose}:{owner:string;onClose:()=>void}) {
  const {locale,t}=useI18n();
  const l=requestLabels(locale);
  const [profiles,setProfiles]=useState<MerchantProfile[]>([]);
  const [profileError,setProfileError]=useState(false);
  const [state,setState]=useState<State>('PENDING');
  const [profile,setProfile]=useState('');
  const [rows,setRows]=useState<Unit[]>([]);
  const [products,setProducts]=useState<Map<string,ProductChoice>>(new Map());
  const [loading,setLoading]=useState(true);
  const [failed,setFailed]=useState(false);
  const retryRead=useRef(()=>{});
  const [offset,setOffset]=useState(0);
  const [selected,setSelected]=useState<Unit[]>([]);
  const [action,setAction]=useState<Action>();
  const [reason,setReason]=useState('');
  const [draft,setDraft]=useState<Draft>();
  const [pending,setPending]=useState<Operation>();
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState<RequestError>();
  const [saved,setSaved]=useState<Operation>();
  const generation=useRef(0);
  const submitting=useRef(false);
  const [stock,setStock]=useState<Unit[]>();
  const [stockLocked,setStockLocked]=useState(false);
  const sl=stockLabels(locale);
  const locked=busy || !!pending || stockLocked;
  const dirty=!!draft || !!reason || locked;
  const protect=!!stock || dirty || !!selected.length || !!action;
  const blocker=useBlocker(protect);
  const actions:Action[]=state==='PENDING'?['START','CANCEL']:state==='ACTIVE'?['SHORTAGE','RETURN','CANCEL']:[];
  const quantity=Number(draft?.quantity);
  const missing=draft?[
    !draft.product && labels[locale].choose,
    (!Number.isInteger(quantity) || quantity<1 || quantity>500) && t('orders.form.quantity.label')+' (1–500)',
    !draft.unit.trim() && t('pricing.unit'),
    !draft.evidence.trim() && l('evidence')
  ].filter(Boolean):[];
  const valid=draft?missing.length===0:selected.length && action && (action==='START' || reason.trim());

  useEffect(()=>{
    // The original operation lives in this drawer until its receipt is resolved.
    if (blocker.state!=='blocked') return;
    if (locked || submitting.current || !window.confirm(t('operation.leave'))) blocker.reset();
    else blocker.proceed();
  },[blocker,locked,t]);

  useEffect(()=>{
    if (!protect) return;
    function warn(e:BeforeUnloadEvent) {e.preventDefault();e.returnValue='';}
    window.addEventListener('beforeunload',warn);
    return ()=>window.removeEventListener('beforeunload',warn);
  },[protect]);

  function loadProfiles() {
    setProfileError(false);
    merchantWorkflows.profiles().then(setProfiles).catch(()=>setProfileError(true));
  }
  async function load(next=0,status=state,customer=profile,retainPages=false) {
    const id=++generation.current;
    setLoading(true);
    setFailed(false);
    try {
      const page=await listUnits(owner,status,customer,next);
      // Refresh the loaded range before reconciling a selection spanning several pages.
      let cursor=next+page.length;
      let more=page.length===100;
      while (retainPages && more && cursor<rows.length && id===generation.current) {
        const extra=await listUnits(owner,status,customer,cursor);
        page.push(...extra);
        cursor+=extra.length;
        more=extra.length===100;
      }
      if (id!==generation.current) return;
      setRows(old=>next?[...old,...page.filter(u=>!old.some(r=>r.requestUnitId===u.requestUnitId))]:page);
      setOffset(more?cursor:0);
      if (!next) {
        const revisions=new Map(page.map(r=>[r.requestUnitId,r.revision]));
        setSelected(old=>old.filter(u=>revisions.get(u.requestUnitId)===u.revision));
        if (retainPages && error?.kind==='conflict') setError(undefined);
      }
    } catch {
      if (id===generation.current) {
        retryRead.current=()=>void load(next,status,customer,retainPages);
        setFailed(true);
      }
    } finally {
      if (id===generation.current) setLoading(false);
    }
  }
  useEffect(()=>{loadProfiles();void load();},[]);
  // Fetch each distinct catalog identity once per page, with bounded concurrency.
  useEffect(()=>{
    const controller=new AbortController();
    const ids=[...new Set(rows.map(r=>r.productId))].filter(id=>!products.has(id));
    async function worker() {
      while (ids.length && !controller.signal.aborted) {
        const id=ids.shift()!;
        try {
          const page=await lookupProducts({},'',0,controller.signal,id);
          const p=page.items.find(item=>item.id===id);
          if (p && !controller.signal.aborted) setProducts(old=>new Map(old).set(id,p));
        } catch { /* The recorded product ID remains visible. */ }
      }
    }
    for(let n=0;n<4;n++) void worker();
    return ()=>controller.abort();
  },[rows]);

  function clear() {
    setSelected([]);setAction(undefined);setReason('');setError(undefined);setDraft(undefined);
  }
  function filter(status:State,customer:string) {
    clear();setState(status);setProfile(customer);setRows([]);setOffset(0);
    void load(0,status,customer);
  }
  function discard() {
    if (!dirty || window.confirm(t('operation.leave'))) clear();
  }
  function close() {
    if (!locked && (!protect || window.confirm(t('operation.leave')))) onClose();
  }
  async function write() {
    if (submitting.current || !valid || (!draft && error?.kind==='conflict')) return;
    const op=pending ?? operation(draft?{
      productId:draft.product!.id,quantity,saleUnit:draft.unit.trim(),profileId:draft.profileId||null,
      evidence:draft.evidence.trim(),requestedAt:draft.time||null
    }:{
      action:action!,units:selected.map(({requestUnitId,revision})=>({requestUnitId,revision})),
      reason:action==='START'?undefined:reason.trim()
    });
    submitting.current=true;
    setPending(op);setBusy(true);setError(undefined);setSaved(undefined);
    try {
      await submit(owner,op,!!pending);
      setSaved(op);setPending(undefined);
      filter(draft?'PENDING':state,draft?draft.profileId:profile);
    } catch (e) {
      const failure=e instanceof RequestError?e:new RequestError('pending');
      if (failure.kind==='conflict' || failure.kind==='invalid' || (failure.kind==='forbidden' && !pending))
        setPending(undefined);
      setError(failure);
    } finally {
      submitting.current=false;setBusy(false);
    }
  }

  if(stock) return <StockWorkspace owner={owner} profiles={profiles} requests={stock} onLock={setStockLocked}
    onBack={changed=>{
      setStock(undefined);
      if(changed){setSaved(undefined);filter(state,profile);}
    }}/>;
  const options=profiles.map(p=>({value:p.id,label:p.alias+' · '+p.profileNumber}));
  function customerPicker(edit?:Draft) {
    const label=edit?l('customer'):l('all');
    return <Select showSearch optionFilterProp="label" aria-label={label}
      disabled={locked || (!edit && (!!selected.length || !!action))} value={edit?edit.profileId:profile}
      options={[{label:edit?l('none'):label,value:''},...options]}
      onChange={v=>edit?setDraft({...edit,profileId:v}):filter(state,v)}/>;
  }
  const footer=<div className="rq-stack">
    {!!missing.length && <small role="status">{l('required')} · {missing.join(' / ')}</small>}
    {pending && <small>{l('op')} {pending.id}</small>}
    {error && <div role="alert">{error.kind==='forbidden'?t('operation.forbidden'):
      error.kind==='invalid'?l('invalid'):error.kind==='conflict'?l('conflict'):t('operation.pending')}
      {error.unit && <div>{error.unit}</div>}</div>}
    {!draft && <div className="rq-tools">
      <strong>{l('selected')} · {selected.length}</strong>
      {!action && <Button onClick={()=>setStock(selected)}>{sl('transfer')}</Button>}
      {!action && actions.map(a=><Button key={a} onClick={()=>{setAction(a);}}
        type={a==='START'?'primary':'default'}>{l(a)}</Button>)}
    </div>}
    {action && action!=='START' && <Input aria-label={l('reason')} placeholder={l('reason')} maxLength={500}
      value={reason} disabled={locked} onChange={e=>setReason(e.target.value)}/>}
    <div className="rq-tools">
      {!locked && <Button onClick={()=>{
        if (action) {setAction(undefined);setReason('');}
        else discard();
      }}>
        {draft || action?t('common.cancel'):l('clear')}</Button>}
      {(draft || action) && <Button type="primary" loading={busy} disabled={!valid || busy || (!draft && (loading || error?.kind==='conflict'))}
        danger={action==='CANCEL'} onClick={write}>{pending?l('check'):draft?l('save'):l('confirm')+' · '+l(action!)}</Button>}
    </div>
  </div>;
  return <Drawer open rootClassName="rq-panel" width="min(100vw, 620px)" title={draft?l('add'):l('title')}
    closable={false} onClose={close} maskClosable={!protect} keyboard={!protect}
    extra={<Button disabled={locked} onClick={close}>{labels[locale].close}</Button>}
    footer={draft || selected.length || action?footer:null}>
    <div className="rq-stack">
      {profileError && <div role="alert">{l('customer')} · {l('failed')} <Button onClick={loadProfiles}>{t('tripNav.retry')}</Button></div>}
      {draft?<div className="rq-stack rq-form">
        <MerchantProductRow current={{id:draft.product?.id,name:draft.product?localizedContent(draft.product.name,locale):'',
          unit:draft.unit,description:draft.product?.number??''}} disabled={locked} rowKey={owner} quantity={quantity}
          onChoose={product=>setDraft({...draft,product,unit:product.unit??''})}/>
        <div className="rq-tools">
          <label>{t('orders.form.quantity.label')} (1–500)<Input type="number" min={1} max={500} disabled={locked}
            value={draft.quantity} onChange={e=>setDraft({...draft,quantity:e.target.value})}/></label>
          <label>{t('pricing.unit')} *<Input value={draft.unit} disabled={locked || !!draft.product?.unit}
            maxLength={64} onChange={e=>setDraft({...draft,unit:e.target.value})}/></label>
        </div>
        <label>{l('customer')}{customerPicker(draft)}</label>
        <label>{l('evidence')} *<Input.TextArea autoSize={{minRows:2,maxRows:5}} disabled={locked}
          maxLength={500} value={draft.evidence} onChange={e=>setDraft({...draft,evidence:e.target.value})}/></label>
        <label>{l('time')} · {l('optional')}<Input type="datetime-local" disabled={locked}
          value={draft.time} onChange={e=>setDraft({...draft,time:e.target.value})}/></label>
      </div>:<>
        <div className="rq-tools">
          <Button type="primary" disabled={!!selected.length || !!action} onClick={()=>{clear();setDraft(empty);setSaved(undefined);}}>{l('add')}</Button>
          <Button disabled={!!selected.length || !!action} onClick={()=>setStock([])}>{sl('list')}</Button>
          <Button disabled={locked || loading} onClick={()=>void load(0,state,profile,true)}>{l('refresh')}</Button>
        </div>
        <div className="rq-tools">
          {states.map(s=><Button key={s} aria-pressed={s===state} disabled={!!selected.length || !!action}
            onClick={()=>filter(s,profile)}>{l(s)}</Button>)}
        </div>
        {customerPicker()}
        {saved && <div role="status" className="rq-receipt"><b>{l('receipt')} · {l(saved.expected)} × {saved.count}</b>
          <div>{l('op')} {saved.id}</div></div>}
        {failed && <div role="alert">{l('failed')} <Button onClick={()=>retryRead.current()}>{t('tripNav.retry')}</Button></div>}
        {!loading && !failed && !rows.length && t('table.empty')}
        {rows.map((row,i)=>{
          const id=row.requestUnitId;
          const product=products.get(row.productId);
          const checked=selected.some(u=>u.requestUnitId===id);
          const customer=row.profileId?options.find(o=>o.value===row.profileId)?.label??row.profileId:l('none');
          return <article key={id+':'+row.revision} className={checked?'rq-checked':''}>
            <div className="rq-head">
              <strong>{product?localizedContent(product.name,locale):row.productId} · 1 {row.saleUnit}</strong>
              {!!actions.length && <Button aria-pressed={checked} disabled={locked || loading || (!!action && !!selected.length) || (!checked && selected.length>=500)}
                onClick={()=>{
                  setSaved(undefined);
                  if (checked && selected.length===1) {clear();return;}
                  setSelected(checked?selected.filter(u=>u.requestUnitId!==id):[...selected,row]);
                }}>{checked?'✓ ':l('select')+' '}#{i+1}</Button>}
            </div>
            <div>{customer} · {product?.number || row.productId}</div>
            <div className="rq-note">{row.evidence}</div>
            <small>{row.requestedAt?l('time')+' '+row.requestedAt.replace('T',' '):l('unknown')}</small>
            <small>{l('recorded')} {row.recordedAt.replace('T',' ')}</small>
            {error?.unit===id && <div role="alert">{l('conflict')}</div>}
            <Source owner={owner} row={row}/>
            {row.stockUnitId && <StockHistory owner={owner} profiles={profiles} id={row.stockUnitId}/>}
          </article>;
        })}
        {loading?t('browse.loading'):!!offset && !failed && <Button disabled={locked} onClick={()=>void load(offset)}>{labels[locale].more}</Button>}
      </>}
    </div>
  </Drawer>;
}
