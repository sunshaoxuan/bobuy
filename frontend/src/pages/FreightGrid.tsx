import {useEffect,useRef,useState} from 'react';
import {Button,Spin} from 'antd';
import type {GeographicArea} from '../api';
import {useI18n} from '../i18n';
import {copy} from '../fees/copy';
import {validYen} from '../fees/FeeAdjustment';
import {batch,blank,edit,freight,gridText,inputValue,type Draft,type Freight} from './freight';
import type {japanTree} from './japanWards';

type Props={
  province:GeographicArea; tree:ReturnType<typeof japanTree>; city?:string; admin:boolean;
  cache:Map<string,Draft>; lock:(locked:boolean)=>void;
};
export default function FreightGrid({province,tree,city,admin,cache,lock}:Props){
  const {locale}=useI18n();
  const g=gridText(locale),f=copy(locale),pref=province.code;
  const [draft,setDraft]=useState(()=>cache.get(pref)??blank());
  const [replace,setReplace]=useState(false);
  const [rows,setRows]=useState<Freight[]>([]);
  const [busy,setBusy]=useState(true);
  const [error,setError]=useState<'fail'|'denied'|'stale'>();
  const [saved,setSaved]=useState(false);
  const request=useRef<AbortController>();
  const panel=useRef<HTMLDivElement>(null);
  const {changes,selected,amount}=draft;
  const {dirty,conflicts,invalid,updates}=batch(rows,changes);
  const values=new Map(rows.map(r=>[r.areaCode,r]));
  const targets=rows.filter(r=>selected.includes(r.areaCode) && (replace ||
    (r.yen===null && !changes[r.areaCode])));
  const disabled=busy||!!error;
  function update(next:Draft){
    cache.set(pref,next);
    setDraft(next);
    setSaved(false);
  }
  async function load(write=false){
    if(write && (!admin||disabled||!updates.length||request.current))return;
    const ctrl=new AbortController();
    request.current=ctrl;
    setBusy(true);
    if(write)lock(true);
    setSaved(false);
    try{
      const result=await freight(pref,tree.items.map(a=>a.code),ctrl.signal,write?updates:undefined);
      if(ctrl.signal.aborted)return;
      setRows(result);
      setError(undefined);
      setReplace(false);
      if(write){update(blank());setSaved(true);}
    }catch(e){
      if(!ctrl.signal.aborted)setError(e instanceof Error && (e.message==='denied'||e.message==='stale')?e.message:'fail');
    }finally{
      if(!ctrl.signal.aborted){
        request.current=undefined;
        setBusy(false);
        if(write)lock(false);
      }
    }
  }
  // Directory keys each grid by prefecture. Detached replies never update another grid.
  useEffect(()=>{void load();return ()=>request.current?.abort();},[]);
  useEffect(()=>{
    if(!city||!rows.length)return;
    const cell=panel.current?.querySelector<HTMLElement>('[aria-current=true]');
    cell?.scrollIntoView?.({block:'center'});
    cell?.querySelector<HTMLInputElement>('.fg-yen')?.focus({preventScroll:true});
  },[city,!!rows.length]);
  function fill(){
    if(disabled||!admin||!validYen(amount)||!targets.length)return;
    let next=changes;
    for(const r of targets)next=edit(next,r,amount);
    update({...draft,changes:next,selected:[]});
    setReplace(false);
  }
  function cell(area:GeographicArea){
    const code=area.code,item=values.get(code)!;
    const changed=changes[code],checked=selected.includes(code);
    const conflict=changed&&changed.version!==item.version;
    const text=inputValue(item,changes);
    const latest=item.yen===null?g('unset'):'¥'+item.yen;
    return <div className="fg-cell" key={code} aria-current={city===code} data-dirty={!!changed}>
      {admin?<><label><input type="checkbox" disabled={disabled} checked={checked}
        onChange={()=>{setReplace(false);update({...draft,selected:checked?selected.filter(id=>id!==code):[...selected,code]});}}/>{area.name}</label>
        <input className="fg-yen" aria-label={area.name+' '+f('yen')} inputMode="numeric" enterKeyHint="next"
          placeholder={g('unset')} disabled={disabled} value={text} aria-invalid={!!changed&&!validYen(text)}
          onFocus={e=>e.target.select()} onChange={e=>update({...draft,changes:edit(changes,item,e.target.value)})}
          onKeyDown={e=>{
            if(conflict||e.shiftKey||e.nativeEvent.isComposing||e.ctrlKey||e.metaKey||e.altKey||!['Tab','Enter'].includes(e.key))return;
            const inputs=Array.from(panel.current!.querySelectorAll<HTMLInputElement>('.fg-yen'));
            const next=inputs[inputs.indexOf(e.currentTarget)+1];
            if(next){e.preventDefault();next.focus();}
          }}/>
        {conflict&&<div className="fg-conflict">
          <strong>{g('latest')} {latest}</strong>
          <Button disabled={disabled} onClick={()=>update({...draft,changes:edit({...changes,[code]:{text,version:item.version}},item,text)})}>{g('keep')}</Button>
          <Button disabled={disabled} onClick={()=>update({...draft,changes:edit(changes,item,String(item.yen??''))})}>{g('use')}</Button>
        </div>}
      </>:<><span>{area.name}</span><strong>{latest}</strong></>}
    </div>;
  }
  const hint=!selected.length?g('pick'):!targets.length?g('protected'):!amount?g('amount'):!validYen(amount)?f('invalid'):'';
  return <div ref={panel} className="freight-grid" aria-busy={busy}>
    {busy&&!rows.length&&<Spin/>}
    {!!rows.length&&<>
      <div className="fg-grid">{tree.roots.map(area=>{
        const wards=tree.wards.get(area.code);
        return wards?<section key={area.code} className="fg-group">
          <strong>{area.name}</strong><div className="fg-grid">{cell(area)}{wards.map(cell)}</div>
        </section>:cell(area);
      })}</div>
    </>}
    <div className="fg-bar">
      {error&&<div role="alert">{f(error)} <Button disabled={busy} onClick={()=>load()}>{f('reload')}</Button></div>}
      {admin&&!!rows.length&&<>
        <div className="fg-tools">
          <label><input type="checkbox" disabled={disabled} checked={selected.length===rows.length}
            onChange={e=>{setReplace(false);update({...draft,selected:e.target.checked?rows.map(r=>r.areaCode):[]});}}/>{g('all')} ({rows.length})</label>
          <span>{g('selected')} {selected.length}</span>
          {!!selected.length&&<>
            <label><input type="checkbox" disabled={disabled} checked={replace} onChange={e=>setReplace(e.target.checked)}/>{g('overwrite')}</label>
            <input className="fg-amount" inputMode="numeric" disabled={disabled} value={amount} aria-label={g('amount')}
              placeholder="¥" onChange={e=>update({...draft,amount:e.target.value})}/>
            <Button disabled={disabled||!!hint} onClick={fill}>{g('fill')} ({targets.length})</Button>
          </>}
          {hint&&<small>{hint}</small>}
        </div>
        <div className="fg-save">
          <strong role="status">{province.name} · {saved?f('saved'):g('changed')+' '+dirty.length}</strong>
          {!!invalid.length&&<span>{f('invalid')}</span>}
          {!!conflicts.length&&<Button onClick={()=>panel.current?.querySelector('.fg-conflict')?.scrollIntoView({block:'center'})}>{g('check')} ({conflicts.length})</Button>}
          <Button type="primary" disabled={disabled||!updates.length} onClick={()=>load(true)}>{g('save')}</Button>
        </div>
      </>}
    </div>
  </div>;
}
