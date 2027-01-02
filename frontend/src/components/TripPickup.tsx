import {useLayoutEffect, useRef, useState} from 'react';
import {Link} from 'react-router-dom';
import {Button, Input, Spin, message} from 'antd';
import {api} from '../api';
import {useI18n} from '../i18n';
import {productSummary} from '../displayLabels';
import {usePollingTask} from '../hooks/usePollingTask';
import {OrderProductIdentity} from './OrderProductIdentity';
import {pickupLabels} from './pickupLabels';
import {PickupConflict, pickupRequest, type PickupBoard, type PickupRow} from './pickupApi';
import './tripPickup.css';

type Props={active:boolean;tripId:number;frozen:boolean;onSaved:()=>void};
type Draft={value:string;version:string;check?:boolean};
type Failure='uncertain'|'unavailable'|'read';

export default function TripPickup({active,tripId,frozen,onSaved}:Props) {
  const {locale,t}=useI18n();
  const l=pickupLabels(locale);
  const [board,setBoard]=useState<PickupBoard>();
  const [drafts,setDrafts]=useState(new Map<string,Draft>());
  const [confirm,setConfirm]=useState<string>();
  const [saved,setSaved]=useState<{key:string;count:number}>();
  const [failure,setFailure]=useState<Failure>();
  const [busy,setBusy]=useState(false);
  const writing=useRef(false);
  const mounted=useRef(false);
  const generation=useRef(0);

  // TripDashboard is keyed by trip. Invalidate earlier reads before a write or unmount.
  useLayoutEffect(()=>{
    mounted.current=true;
    return ()=>{mounted.current=false;generation.current++};
  },[]);
  useLayoutEffect(()=>{
    if(!active) {setConfirm(undefined);generation.current++;}
  },[active]);

  async function read(){
    if(writing.current || !active) return;
    const seq=++generation.current;
    try{
      const next=await pickupRequest(tripId);
      if(seq!==generation.current) return;
      setBoard(next);
      setFailure(undefined);
    }catch{
      if(seq===generation.current){
        setConfirm(undefined);
        setFailure(prev=>prev??'read');
      }
    }
  }
  usePollingTask(()=>failure ? undefined : read(),{enabled:active,intervalMs:15000});

  function edit(key:string,draft?:Draft){
    setConfirm(undefined);
    setSaved(undefined);
    setDrafts(prev=>{
      const next=new Map(prev);
      if(draft?.value) next.set(key,draft);
      else next.delete(key);
      return next;
    });
  }
  const writable=board?.legacy && board.writable && !frozen;
  async function save(row:PickupRow,draft:Draft){
    const count=Number(draft.value);
    if(!active || !writable || writing.current || failure || confirm!==row.key ||
      draft.check || row.version!==draft.version || !Number.isSafeInteger(count) || count<1 || count>row.remaining) return;
    writing.current=true;
    generation.current++;
    setBusy(true);
    setConfirm(undefined);
    try{
      const next=await pickupRequest(tripId,{key:row.key,version:row.version,purchased:row.purchased+count});
      if(!mounted.current) return;
      setBoard(next);
      edit(row.key);
      setSaved({key:row.key,count});
      onSaved();
    }catch(error){
      if(!mounted.current) return;
      edit(row.key,{...draft,check:true});
      setFailure(error instanceof PickupConflict?'unavailable':'uncertain');
    }finally{
      writing.current=false;
      if(mounted.current) setBusy(false);
    }
  }
  async function publish(row:PickupRow){
    if(!active || !board?.legacy || writing.current || failure) return;
    writing.current=true;
    generation.current++;
    setBusy(true);
    try{
      await api.patchProduct(row.skuId,{visibilityStatus:'PUBLIC'});
      if(mounted.current) message.success(t('procurement.publish_success'));
    }catch{
      if(mounted.current) message.error(t('errors.request_failed'));
    }finally{
      writing.current=false;
      if(mounted.current){setBusy(false);void read();}
    }
  }
  if(!active) return null;
  if(!board && !failure) return <Spin/>;
  if(board && !board.legacy && !failure) return <Link className="pickup-entry"
    to={'/admin/procurement?trip='+tripId+'&view=items&d1=1'}>{l('open')}</Link>;

  return <div className="pickup-list">
    {failure && <div role="alert" className="pickup-warning">
      {failure==='read'?t('adminA.failed'):l(failure)}
      <Button onClick={read}>{l('reload')}</Button>
    </div>}
    {board && !failure && !writable && <span>{l('read')}</span>}
    {board && !failure && !board.rows.length && <span>{l('empty')}</span>}
    {board?.rows.map(row=>{
      const {key,version,remaining}=row;
      const draft=drafts.get(key);
      const value=draft?.value??'';
      const stale=draft && (draft.version!==version || draft.check);
      const invalid=value!=='' && (!/^[0-9]+$/.test(value) || Number(value)<1 || Number(value)>remaining);
      const lines=Array.from(new Map(row.snapshots?.map(line=>[JSON.stringify(line),line])).values());
      const name=productSummary(row)||t('purchase.unnamed');
      const locked=busy || !!failure;
      return <section key={key} className="pickup-row" aria-label={name}>
        <div className="pickup-item">
          {lines.length ? lines.map((line,i)=><div key={i}>
            <OrderProductIdentity line={{skuId:row.skuId,...line}} includeSpecification={!!(line.spec || line.specifications)}/>
          </div>) : name}
          {row.isTemporary && row.visibilityStatus==='DRAFTER_ONLY' &&
            <Button ghost type="primary" disabled={locked} onClick={()=>void publish(row)}>{t('procurement.publish_to_mall')}</Button>}
        </div>
        <dl>{(['required','purchased','remaining'] as const).map(k=>
          <div key={k}><dt>{l(k)}</dt><dd>{row[k]}</dd></div>)}</dl>
        <div className="pickup-action">
          {!remaining && <strong>{l('done')}</strong>}
          {saved?.key===key && <span role="status">{l('saved',saved.count)}</span>}
          {draft && (stale || !remaining || !writable) ? <>
            <span role="alert">{l('previous',value)}{!failure && stale && <> · {l('stale')}</>}</span>
            {!failure && <div className="pickup-buttons">
              <Button disabled={busy} onClick={()=>edit(key)}>{l('clear')}</Button>
              {writable && remaining>0 && <Button disabled={busy} onClick={()=>edit(key,{value,version})}>{l('checked')}</Button>}
            </div>}
          </> : writable && remaining>0 && (confirm===key && draft ? <>
            <strong>{l('check',Number(value))}</strong>
            <span>{l('impact')}</span>
            <div className="pickup-buttons">
              <Button disabled={locked} onClick={()=>setConfirm(undefined)}>{l('cancel')}</Button>
              <Button type="primary" disabled={locked || invalid} onClick={e=>{if(e.detail<2) void save(row,draft)}}>{l('confirm')}</Button>
            </div>
          </> : <>
            <div className="pickup-buttons">
              <Input inputMode="numeric" aria-label={l('amount')} placeholder={l('amount')} value={value}
                disabled={locked} aria-invalid={invalid} status={invalid?'error':undefined}
                onChange={e=>edit(key,{value:e.target.value,version})}/>
              <Button disabled={locked || invalid} onClick={()=>{
                edit(key,{value:value||String(remaining),version});
                setConfirm(key);
              }}>{value?l('review'):l('all')+' '+remaining}</Button>
            </div>
            {invalid && <span role="alert">{l('invalid',remaining)}</span>}
          </>)}
        </div>
      </section>;
    })}
  </div>;
}
