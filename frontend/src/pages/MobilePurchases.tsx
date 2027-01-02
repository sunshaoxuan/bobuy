import {customerLabels,letter} from '../components/customerLabels';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button, Input, Spin } from 'antd';
import { CameraOutlined } from '@ant-design/icons';
import { authorizedFetch, type MerchantProfile, type TripView } from '../api';
import { localizedContent, useI18n } from '../i18n';
import { usePollingTask } from '../hooks/usePollingTask';
import { purchaseText } from '../locales/mobilePurchases';
import { NewLabels, LabelQueue, type Suggestion } from './PurchaseLabels';
import { MerchantProductRow } from '../components/MerchantProductPicker';
import './mobile-purchases.css';

type Balance = {requested:number; allocated:number; shortage:number};
type Demand = {target:{orderId:number; lineId:number; orderRevision:number; revision:number};
  balance:Balance; profileId:string; descriptions:{text:string}[]};
export type PurchaseRow = {
  summary:{item:{productId:string;spec:string;currency:string;unit:string;mode:'PIECE'|'PER_100G'};
    households:Demand[]; total:Balance};
  name:Record<string,string>; number:string|null; supplier:string|null; version:number|null;
  quote:{amount:number;priceToken:string}|null; prepared:number;
};
type Source = {draft:string;revision:number;profileId:string;currency:string;line?:string;
  fragments:{fragmentId:string;text:string}[];spec?:string;quantity?:number;unit?:string};
type Board = {sources?:Source[];trip:number;legacy:boolean;writable:boolean;photos:boolean;rows:PurchaseRow[]};
const pending = (b:Balance) => b.requested-b.allocated-b.shortage;
const identity = (h:Demand) => h.target.orderId+'/'+h.target.lineId;
type Props = {view:TripView;profiles:MerchantProfile[];offline:boolean;children:ReactNode};

export default function MobilePurchases({view,profiles,offline,children}:Props) {
  const {locale,t} = useI18n();
  const l = purchaseText(locale);
  const names=customerLabels(profiles,t('purchase.customer'));
  const trip = view.trip.id;
  const path = '/api/merchant/trips/'+trip+'/purchases';
  const [board,setBoard] = useState<Board>();
  const [failed,setFailed] = useState(false);
  const [filter,setFilter] = useState('');
  const [message,setMessage] = useState('');
  const [linking,setLinking] = useState(false);
  const request = useRef(0);
  async function link(source:Source, productId:string, priceToken?:string) {
    if (linking || failed || offline || !board?.writable) return;
    setLinking(true);
    setMessage('');
    try {
      const {draft,revision,line,fragments}=source;
      const body=JSON.stringify({draft,revision,line,fragment:line?undefined:fragments[0].fragmentId,productId,priceToken});
      const response=await authorizedFetch(path+'/sources/'+crypto.randomUUID(),{method:'POST',body},
        {withJsonContentType:true});
      const receipt=(await response.json()).data;
      if (!response.ok || receipt?.draftId!==draft || receipt.revision!==revision+1) throw Error();
      setMessage(l('linkedDraft'));
    } catch { setMessage(l('stale')); }
    finally { await load(); setLinking(false); }
  }
  async function load() {
    const seq = ++request.current;
    try {
      const res = await authorizedFetch(path,{cache:'no-store'});
      if (!res.ok) throw Error();
      const {data} = await res.json();
      if (data?.trip!==trip || !Array.isArray(data.rows)) throw Error();
      if (seq===request.current) { setBoard(data); setFailed(false); }
    } catch { if (seq===request.current) setFailed(true); }
  }
  usePollingTask(load,{enabled:!board?.legacy,intervalMs:15000});
  if (board?.legacy) return <>{children}</>;
  const category = (r:PurchaseRow) => view.categories[r.summary.item.productId];
  const categories = new Map(board?.rows.map(r => [category(r)?.id || '_',
    localizedContent(category(r)?.name ?? {},locale) || t('tripNav.other')]));
  const selected = categories.has(filter) ? filter : '';
  return <section className="d1">
    {failed && <div role="alert">{l('failed')} <Button onClick={load}>{l('retry')}</Button></div>}
    {!board && !failed && <Spin/>}
    {board && <>
      {!board.writable && <p>{l('read')}</p>}
      {!board.rows.length && !board.sources?.length && <p>{l('empty')}</p>}
      <div className="trip-actions">
        {categories.size>1 && [['',l('all')],...categories].map(([id,name]) =>
          <Button key={id} aria-pressed={selected===id} onClick={()=>setFilter(id)}>{name}</Button>)}
        <Button onClick={load}>{l('refresh')}</Button>
      </div>
      {board.photos && board.writable && <NewLabels path={path} load={load} disabled={offline || failed}/>}
      {message && <p role="status">{message}</p>}
      {!!board.sources?.length && <details className="d1-sources">
        <summary>{l('unmatched')} · {board.sources.length}</summary>
        <p>{l('draftOnly')}</p>
        {board.sources.map((s,i)=>{
          // Keep sibling photo queues alive when another source advances the draft revision.
          const id=[trip,s.draft,s.line?'line':'fragment',s.line||s.fragments[0].fragmentId].join('/');
          const disabled=offline || failed || linking;
          const name=names.get(s.profileId) || t('purchase.customer')+' '+letter(i);
          return <section key={id} className="d1-line">
            <div className="trip-person-quantity"><strong>{name}</strong>
              <span>{s.quantity ? [s.spec,s.quantity,s.unit||t('tripNav.units')].join(' ') : l('draftOne')}</span></div>
            {s.fragments.map(f=><div key={f.fragmentId}>{f.text}</div>)}
            {board.writable && <>
              <MerchantProductRow rowKey={id+'/'+s.revision} current={{name,unit:s.unit}} currency={s.currency} tripId={trip}
                quantity={s.quantity} disabled={disabled} onChoose={p=>link(s,p.id)}/>
              {board.photos && <NewLabels path={path} load={load} disabled={disabled}
                link={(product,token)=>void link(s,product,token)}/>}
            </>}
          </section>;
        })}
      </details>}
      {board.rows.map(row => <PurchaseCard key={JSON.stringify(row.summary.item)} row={row} names={names}
        hidden={!!selected && selected!==(category(row)?.id || '_')} writable={board.writable && !offline && !failed}
        photos={board.photos} path={path} trip={trip} load={load}/>)}
    </>}
  </section>;
}

type Pack = {grams:string;cost:string;photo?:string};
type Draft = {count?:string;packs?:Pack[];missing?:string;reason?:string};
type CardProps = {row:PurchaseRow;names:Map<string,string>;hidden:boolean;writable:boolean;photos:boolean;
  path:string;trip:number;load:()=>Promise<void>};
const money = (n:string) => /^\d{1,12}(\.\d{1,8})?$/.test(n) && Number(n)>0;
const integer = (n:string) => /^\d+$/.test(n) && Number.isSafeInteger(Number(n));

function PurchaseCard({row,names,hidden,writable,photos,path,trip,load}:CardProps) {
  const {locale,t} = useI18n();
  const l = purchaseText(locale);
  const {item,total,households} = row.summary;
  const weighted = item.mode==='PER_100G';
  const rows = [...households].sort((a,b)=>Number(!pending(a.balance))-Number(!pending(b.balance)));
  const quantity=(n:number)=>n+' '+(weighted?l('packs'):item.unit||t('tripNav.units'));
  const name = (h:Demand) => {
    const label=names.get(h.profileId);
    if(!label)return t('purchase.customer')+' '+letter(households.indexOf(h));
    const same=households.filter(x=>x.profileId===h.profileId);
    return same.length>1 ? label+' · '+letter(same.indexOf(h)) : label;
  };
  const [editing,setEditing] = useState(false);
  const [price,setPrice] = useState('');
  const [drafts,setDrafts] = useState<Record<string,Draft>>({});
  const [preview,setPreview] = useState('');
  const [notice,setNotice] = useState('');
  const [busy,setBusy] = useState(false);
  const [retry,setRetry] = useState<{operation:string;body:string}>();
  const camera = useRef<HTMLInputElement>(null);
  const version = JSON.stringify([households.map(h=>h.target),row.quote?.priceToken]);
  const reviewing = !!preview && version===preview;
  useEffect(()=>{
    if (preview && preview!==version && !retry && !busy) {
      setPreview(''); setNotice(l('stale'));
    }
  },[version,preview,retry,busy]);
  function edit(key:string,patch:Draft) {
    setDrafts(old=>({...old,[key]:{...old[key],...patch}}));
    setPreview(''); setNotice('');
  }
  function usePhoto(key:string,s:Suggestion) {
    if (weighted) edit(key,{packs:[...drafts[key]?.packs ?? [],{grams:s.grams,cost:s.cost,photo:s.id}]});
    else setPrice(s.cost);
    setEditing(true);
  }
  let valid = Object.keys(drafts).every(key=>rows.some(h=>identity(h)===key));
  let sum = 0, units = 0;
  const splits = rows.flatMap(h=>{
    const d = drafts[identity(h)] ?? {};
    const count = weighted ? d.packs?.length ?? 0 : Number(d.count || 0);
    const shortage = Number(d.missing || 0);
    if (!integer(d.count || '0') || !integer(d.missing || '0') || count>500 ||
        count+shortage>pending(h.balance) || (shortage && !d.reason?.trim())) {
      valid=false; return [];
    }
    if (!count && !shortage) return [];
    const pieces = weighted ? (d.packs ?? []).map(p=>{
      if (!money(p.cost) || !/^\d{1,10}(\.\d{1,4})?$/.test(p.grams) || Number(p.grams)<=0) valid=false;
      return {originalCost:p.cost,grams:p.grams};
    }) : Array.from({length:count},()=>({originalCost:price,grams:null}));
    if (!weighted && count && !money(price)) valid=false;
    units+=count;
    sum+=pieces.reduce((n,p)=>n+Number(p.originalCost),0);
    return [{target:h.target,pieces,shortage,reason:shortage ? d.reason?.trim() : null}];
  });
  valid = valid && splits.length>0 && units<=500;
  async function save() {
    if (busy || !retry && (!reviewing || !valid || !writable)) return;
    const request = retry ?? {operation:crypto.randomUUID(),body:JSON.stringify({
      trip,item,purchasedAt:new Date().toISOString(),priceToken:row.quote?.priceToken ?? null,splits
    })};
    setBusy(true);
    try {
      const res = await authorizedFetch(path+'/'+request.operation,{method:'POST',body:request.body},
        {withJsonContentType:true});
      if ([400,403,409,422].includes(res.status)) {
        setRetry(undefined); setPreview(''); setNotice(l('stale')); await load(); return;
      }
      if (!res.ok || (await res.json()).data?.trip!==trip) throw Error();
      setRetry(undefined); setPreview(''); setDrafts({}); setPrice(''); setEditing(false);
      setNotice(l('saved')+' · '+request.operation);
      await load();
    } catch { setRetry(request); setNotice(l('uncertain')); }
    finally { setBusy(false); }
  }
  const frozen = busy || !!retry || !writable;
  const input = (label:string,value:string,change:(v:string)=>void,decimal=false) =>
    <label>{label}<Input inputMode={decimal?'decimal':'numeric'} value={value} disabled={frozen}
      onChange={e=>change(e.target.value)}/></label>;
  const remaining = pending(total);
  const orphaned = Object.keys(drafts).filter(key=>!rows.some(h=>identity(h)===key));
  return <article hidden={hidden}>
    <div className="d1-head"><strong>{localizedContent(row.name ?? {},locale)} {row.number}</strong>
      <b>{l('pending')} {remaining}</b></div>
    <div>{item.spec} · {l(weighted?'weight':'piece')} {row.quote && item.currency+' '+row.quote.amount+' / '+(weighted?'100 g':item.unit)}</div>
    <div className="d1-totals">{l('total')} {total.requested} · {l('prepared')} {row.prepared} · {l('bought')} {total.allocated-row.prepared} · {l('missing')} {total.shortage}</div>
    {rows.map(h=><div key={identity(h)} className="d1-line">
      <div className="trip-person-quantity"><b>{name(h)}</b>
        <span>{quantity(h.balance.requested)} · {l('pending')} {quantity(pending(h.balance))}</span></div>
      {h.descriptions.map((f,i)=><div key={i}>{f.text}</div>)}
    </div>)}
    {!!remaining && writable && <div className="trip-actions">
      <Button disabled={frozen} aria-expanded={editing} onClick={()=>{setEditing(!editing);setPreview('')}}>{l(editing?'close':'entry')}</Button>
      {photos && !reviewing && row.number && row.supplier && row.version!=null && item.currency==='JPY' &&
        <Button type="primary" icon={<CameraOutlined/>} disabled={frozen} onClick={()=>camera.current?.click()}>{l('capture')}</Button>}
    </div>}
    <LabelQueue camera={camera} row={row} load={load} disabled={frozen || reviewing || !photos}
      targets={rows.filter(h=>pending(h.balance)).map(h=>({id:identity(h),name:name(h)}))} usePhoto={usePhoto}/>
    {notice && <p role="status">{notice}</p>}
    {retry && <Button loading={busy} onClick={save}>{l('retry')}</Button>}
    {editing && !retry && (reviewing ? <section className="d1-review">
      <strong>{l('preview')}</strong>
      {splits.map(s=><p key={s.target.orderId+'/'+s.target.lineId}>
        <b>{name(rows.find(h=>h.target===s.target)!)}</b><br/>{l('bought')} {quantity(s.pieces.length)} · {l('missing')} {quantity(s.shortage)} {s.reason}
        {weighted ? s.pieces.map((p,i)=><span key={i}>{p.grams} g · {item.currency} {p.originalCost}</span>) :
          !!s.pieces.length && <span>{s.pieces.length} × {item.currency} {price}</span>}
      </p>)}
      <b>{l('sum')} · {item.currency} {Number(sum.toFixed(8))}</b>
      {!weighted && units>0 && row.quote && Number(price)!==row.quote.amount && <p>{l('mismatch')}</p>}
      <div className="trip-actions"><Button disabled={busy} onClick={()=>setPreview('')}>{l('back')}</Button>
        <Button type="primary" loading={busy} disabled={!writable} onClick={save}>{l('save')}</Button></div>
    </section> : <section>
      {!weighted && input(l('price')+' · '+item.currency,price,setPrice,true)}
      {rows.map(h=>{
        const key = identity(h), d = drafts[key] ?? {}, packs = d.packs ?? [];
        if (!pending(h.balance) && !drafts[key]) return null;
        return <div key={key} className="d1-line">
          <div className="trip-person-quantity"><b>{name(h)}</b><span>{l('pending')} {quantity(pending(h.balance))}</span></div>
          {packs.map((p,i)=><div className="trip-actions" key={i}>
            {input(l('grams'),p.grams,grams=>edit(key,{packs:packs.map(x=>x===p?{...p,grams}:x)}),true)}
            {input(l('cost'),p.cost,cost=>edit(key,{packs:packs.map(x=>x===p?{...p,cost}:x)}),true)}
            <Button disabled={frozen} onClick={()=>edit(key,{packs:packs.filter(x=>x!==p)})}>{l('remove')}</Button>
          </div>)}
          <div className="trip-actions">
            {weighted ? <Button disabled={frozen} onClick={()=>edit(key,{packs:[...packs,{grams:'',cost:''}]})}>{l('add')}</Button>
              : input(l('count'),d.count ?? '',count=>edit(key,{count}))}
            {input(l('missing'),d.missing ?? '',missing=>edit(key,{missing}))}
          </div>
          {Number(d.missing)>0 && <label>{l('reason')}<Input disabled={frozen} maxLength={500} value={d.reason ?? ''}
            onChange={e=>edit(key,{reason:e.target.value})}/></label>}
        </div>;
      })}
      {orphaned.map(key=><div key={key} role="alert">{l('stale')}
        <Button disabled={frozen} onClick={()=>setDrafts(old=>{const next={...old};delete next[key];return next})}>{l('remove')}</Button>
      </div>)}
      {!valid && <p>{l('check')}</p>}
      <Button type="primary" disabled={!valid || frozen} onClick={()=>{setPreview(version);setNotice('')}}>{l('preview')}</Button>
    </section>)}
  </article>;
}
