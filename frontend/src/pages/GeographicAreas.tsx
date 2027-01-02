import './referencePages.css';
import {useEffect,useMemo,useState,useRef} from 'react';
import {Alert,Button,Empty,Select,Spin} from 'antd';
import {masterDataApi,type GeographicArea} from '../api';
import {useI18n} from '../i18n';
import './geographicAreas.css';
import {Rule} from '../fees/FeeDrawer';
import {copy} from '../fees/copy';
import {useUserRole} from '../context/UserRoleContext';
import {japanTree} from './japanWards';

// Data is tied to its parent on render, including the frame before effect cleanup.
// Late responses cannot repopulate a newer parent's controls or table.
function useAreas(parent:string|null|undefined,reload:number){
 const [state,setState]=useState<{parent:string|undefined;reload:number;rows:GeographicArea[];error:string;busy:boolean}>();
 useEffect(()=>{
  if(parent===null)return;
  let active=true;
  setState({parent,reload,rows:[],error:'',busy:true});
  void masterDataApi.geographicAreas(parent).then(rows=>{if(active)setState({parent,reload,rows,error:'',busy:false});})
   .catch((e:Error)=>{if(active)setState({parent,reload,rows:[],error:e.message,busy:false});});
  return()=>{active=false;};
 },[parent,reload]);
 if(parent===null)return{rows:[],error:'',busy:false};
 return state&&state.parent===parent&&state.reload===reload?state:{rows:[],error:'',busy:true};
}

export default function GeographicAreas(){
 const {user}=useUserRole();
 return <Directory key={user?.id} admin={!!user?.platformAdmin}/>;
}

function Directory({admin}:{admin:boolean}){
 const {t,locale}=useI18n();
 const feeText=copy(locale);
 const [locked,lock]=useState(false);
 const treeRef=useRef<HTMLDivElement>(null);
 const [country,setCountry]=useState<string>('JP'),[prefecture,setPrefecture]=useState<string>(),[city,setCity]=useState<string>(),[reload,setReload]=useState(0);
 const countries=useAreas(undefined,reload),prefectures=useAreas(country,reload),cities=useAreas(prefecture??null,reload);
 const countryNames=useMemo(()=>new Intl.DisplayNames([locale],{type:'region'}),[locale]);
 const name=(row:GeographicArea)=>row.level===1?(countryNames.of(row.code)??row.name):row.name;
 const options=(rows:GeographicArea[])=>rows.map(row=>({value:row.code,label:name(row),search:`${name(row)} ${row.name} ${row.code} ${row.reading??''}`}));
 const countryOptions=options(countries.rows).sort((a,b)=>a.label.localeCompare(b.label,locale));
 const current=countries.rows.find(row=>row.code===country);
 const province=prefectures.rows.find(row=>row.code===prefecture);
 const tree=useMemo(()=>japanTree(cities.rows,prefecture),[cities.rows,prefecture]);
 const municipalities=country==='JP'?tree.items:cities.rows;
 const municipality=municipalities.find(row=>row.code===city);
 const branch=city && tree.parentOf(city);
 const japan=country==='JP';
 function choosePrefecture(code?:string){
  setPrefecture(code);
  setCity(undefined);
 }
 useEffect(()=>{
  if(!prefecture||cities.busy)return;
  const active=treeRef.current?.querySelector<HTMLElement>('[aria-pressed=true]') ?? treeRef.current?.querySelector<HTMLElement>('.geo-node[aria-expanded=true]');
  active?.scrollIntoView?.({block:'start'});
 },[prefecture,cities.busy,municipality?.code,locked]);
 function node(row:GeographicArea){
  const children=japan?tree.wards.get(row.code):undefined;
  const selected=municipality?.code===row.code;
  const expanded=selected||branch===row.code;
  return <li key={row.code}>
   <button className="geo-node" type="button" disabled={locked} aria-pressed={selected}
     aria-expanded={children?expanded:undefined}
     onClick={()=>setCity(selected?undefined:row.code)}>
    <span>{row.name}</span><small>{row.reading}</small>
    <span aria-hidden="true">{children?(expanded?'⌄':'›'):selected?'✓':'›'}</span>
   </button>
   {selected && japan && province && <div className="fee-ui geo-rate">
    <strong>{province.name} / {row.name} · {feeText('freight')}</strong>
    <Rule key={row.code} area={row.code} admin={admin} locked={locked} lock={lock}/>
   </div>}
   {children && expanded && <ul>{children.map(node)}</ul>}
  </li>;
 }
 const error=countries.error||prefectures.error||cities.error;
 return <section className="geographic-master reference-page" lang={locale}>
  <header className="geo-heading"><div><h1>{t('geo.title')}</h1><p>{japan?feeText('geoHelp'):t('geo.hint')}</p></div><Button disabled={locked} onClick={()=>setReload(value=>value+1)} loading={countries.busy||prefectures.busy||cities.busy}>{t('currency.reload')}</Button></header>
  {error&&<Alert type="error" showIcon message={t('errors.request_failed')}/>}
  {!countries.busy && !countries.error && !countries.rows.length ? <Empty/> : <>
  <div className="geo-selectors">
   <label><span>{t('geo.country')}</span><Select popupClassName="reference-options" aria-label={t('geo.country')} value={current?.code} showSearch optionFilterProp="search" options={countryOptions} loading={countries.busy} disabled={locked||countries.busy||!!countries.error} onChange={value=>{setCountry(value);setPrefecture(undefined);setCity(undefined);}}/></label>
   <label><span>{t('geo.prefecture')}</span><Select popupClassName="reference-options" aria-label={t('geo.prefecture')} value={province?.code} placeholder={t('geo.choose_prefecture')} allowClear showSearch optionFilterProp="search" options={options(prefectures.rows)} loading={prefectures.busy} disabled={locked||prefectures.busy||!prefectures.rows.length} onChange={choosePrefecture}/></label>
   <label><span>{t('geo.city')}</span><Select popupClassName="reference-options" aria-label={t('geo.city')} value={municipality?.code} placeholder={t('geo.choose_city')} allowClear showSearch optionFilterProp="search" options={options(municipalities)} loading={cities.busy} disabled={locked||!prefecture||cities.busy||!cities.rows.length} onChange={setCity}/></label>
  </div>
  <div className="geo-selection" aria-live="polite"><strong>{t('geo.selection')}</strong><span>{[current&&name(current),province?.name,municipality?.name].filter(Boolean).join(' / ')}</span></div>
  {country!=='JP'&&!prefectures.busy&&!prefectures.error&&prefectures.rows.length===0?<Empty description={t('geo.country_only')}/>:<>
   <div className="geo-tree" ref={treeRef}>
    <h2>{japan?feeText('defaultFreight'):t('geo.prefectures')}</h2>
    {prefectures.busy?<Spin/>:<ul>{(province?[province]:prefectures.rows).map(row=>{
     const open=province?.code===row.code;
     return <li key={row.code}>
      <button className="geo-node" type="button" disabled={locked} aria-expanded={open}
        onClick={()=>choosePrefecture(open?undefined:row.code)}>
       <span>{row.name}</span><small>{open?t('geo.prefectures'):row.reading}</small><span aria-hidden="true">{open?'⌃':'›'}</span>
      </button>
      {open && (cities.busy?<Spin/>:municipalities.length?<ul>{(japan?tree.roots:municipalities).map(node)}</ul>:!cities.error&&<Empty/>)}
     </li>;
    })}</ul>}
   </div>
  </>}
  </>}
  <p className="geo-source">{t('geo.source')}</p>
 </section>;
}
