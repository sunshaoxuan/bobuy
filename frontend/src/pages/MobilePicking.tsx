import { useState } from 'react';
import { authorizedFetch } from '../api';
import { localizedContent, useI18n } from '../i18n';
import { pickText } from '../locales/mobilePicking';
import './mobile-picking.css';

type Token = {allocationId:string};
type Portion = {
  token:Token; grams?:number; priceConfirmed:boolean; deliverable:boolean;
  state:'READY'|'PICKED'|'DIFFERENCE'|'FROZEN'; receipt:'UNKNOWN'|'MATCHED'|'DISPUTED'|'MISSING';
};
type Row = {
  profileId:string; customer:string; orderId:number; lineId:number; categoryId:string;
  category:Record<string,string>; product:Record<string,string>;
  item:{productId:string; spec:string; unit:string; mode:string; currency:string};
  requested:number; pending:number; shortage:number; portions:Portion[];
};
export type PickView = {legacy:boolean; writable:boolean; rows:Row[]};
type Edit = {key:string; token:Token; picked:boolean};
const modes = ['person','category','item'] as const;
const base = '/api/merchant/picking';
export async function loadPicking(id:number):Promise<PickView> {
  const response = await authorizedFetch(base+'/trips/'+id);
  if (!response.ok) throw new Error();
  const {data} = await response.json();
  if (typeof data?.legacy !== 'boolean' || !Array.isArray(data.rows)) throw new Error();
  return data;
}

// Older servers append a profile number. Never use that suffix to distinguish people.
function customerLabels(rows:Row[], fallback:string, check:string, product:(r:Row)=>string) {
  const labels = new Map<string,string>();
  const baskets = new Map<string,Row[]>();
  for (const row of rows) {
    if (!labels.has(row.profileId)) {
      const value = (row.customer ?? '').replace(/\s*#\d+\s*$/,'');
      const time = value.match(/ · \d\d\/\d\d \d\d:\d\d:\d\d$/)?.[0] ?? '';
      const alias = value.slice(0,value.length-time.length).split(/[（(]/,1)[0].trim();
      const internal = /^(?:[a-f0-9-]{16,}|[a-z]\d{4,}|(?:profile|customer|user|member|account|draft|order|id|uid)[-_: ]*\d+)$/i;
      const safe = /^[\p{L}\p{M}\p{So}\p{Sk}\p{Nd}\u200D .·・’'-]+$/u.test(alias)
        && /\p{L}/u.test(alias) && !internal.test(alias) && (alias.match(/\p{Nd}/gu)?.length ?? 0)<5;
      labels.set(row.profileId,(safe ? alias : fallback)+time);
      baskets.set(row.profileId,[]);
    }
    baskets.get(row.profileId)!.push(row);
  }
  function qualifyDuplicates(hint:(id:string)=>string) {
    const counts = new Map<string,number>();
    for (const label of labels.values()) {
      const key = label.toLowerCase();
      counts.set(key,(counts.get(key) ?? 0)+1);
    }
    labels.forEach((label,id)=>{
      if (counts.get(label.toLowerCase())! > 1) labels.set(id,label+' · '+hint(id));
    });
  }
  // Prefer one distinguishing line, including when the first item is shared.
  const hints = new Map<string,Set<string>>();
  const uses = new Map<string,number>();
  baskets.forEach((basket,id)=>{
    const options = new Set(basket.map(row=>{
      const title = Array.from(product(row));
      const short = title.length>14 ? title.slice(0,14).join('')+'…' : title.join('');
      const grams = row.portions.find(p=>p.grams)?.grams;
      return short+' × '+row.requested+(grams ? ' · '+grams+' g' : '');
    }));
    hints.set(id,options);
    for (const hint of options) {
      const key = labels.get(id)!.toLowerCase()+'|'+hint;
      uses.set(key,(uses.get(key) ?? 0)+1);
    }
  });
  qualifyDuplicates(id=>{
    const options = [...hints.get(id)!];
    return options.find(h=>uses.get(labels.get(id)!.toLowerCase()+'|'+h)===1) ?? options[0];
  });
  qualifyDuplicates(()=>check);
  return labels;
}

export default function MobilePicking({trip,initial}:{trip:number;initial:PickView}) {
  const {locale} = useI18n();
  const t = pickText[locale];
  const [mode,setMode] = useState<typeof modes[number]>('person');
  const [view,setView] = useState(initial);
  const [busy,setBusy] = useState(false);
  const [failed,setFailed] = useState(false);
  const [pending,setPending] = useState<Edit>();
  async function sync(edit?:Edit) {
    if (busy) return;
    setBusy(true);
    setFailed(false);
    let conflict = false;
    try {
      if (edit) {
        setPending(edit);
        const known = pending && await authorizedFetch(base+'/operations/'+edit.key);
        if (!known?.ok) {
          if (known && known.status!==404) throw new Error();
          const response = await authorizedFetch(base+'/review',{
            method:'POST', headers:{'X-Operation-Id':edit.key},
            body:JSON.stringify({token:edit.token,picked:edit.picked})
          },{withJsonContentType:true,includeCsrfToken:true});
          if (!response.ok && response.status>=500) throw new Error();
          conflict = !response.ok;
        }
        setPending(undefined);
      }
      const latest = await loadPicking(trip);
      if (latest.legacy) throw new Error();
      setView(latest);
      setFailed(conflict);
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }
  const groups = new Map<string,Row[]>();
  for (const row of view.rows) {
    const key = mode==='person' ? row.profileId : mode==='category' ? row.categoryId : JSON.stringify(row.item);
    if (!groups.has(key)) groups.set(key,[]);
    groups.get(key)!.push(row);
  }
  const name = (r:Row) => [localizedContent(r.product ?? {},locale) || t.other,r.item.spec,r.item.unit].join(' · ');
  const customers = customerLabels(view.rows,t.customer,t.checkName,name);
  const picked = view.rows.reduce((n,r)=>n+r.portions.filter(p=>p.state==='PICKED').length,0);
  const total = view.rows.reduce((n,r)=>n+r.portions.length,0);
  return <section className="d3-board" aria-busy={busy}>
    <header><strong aria-live="polite">{t.PICKED} {picked} / {total}</strong>
      <button disabled={busy} onClick={()=>void sync(pending)}>{pending ? t.retry : t.refresh}</button>
    </header>
    <div className="d3-modes">{modes.map(m=><button key={m} aria-pressed={mode===m}
      onClick={()=>setMode(m)}>{t[m]}</button>)}</div>
    {failed && <p role="alert">{t.error}</p>}
    {!view.writable && <p>{t.read}</p>}
    {!view.rows.length && <p>{t.empty}</p>}
    {[...groups].map(([key,rows])=><section key={key}>
      <h3>{mode==='person' ? customers.get(rows[0].profileId) : mode==='category' ?
        localizedContent(rows[0].category ?? {},locale) || t.other : name(rows[0])}</h3>
      {rows.map(r=><article key={r.orderId+'-'+r.lineId}>
        <div className="pick-identity">
          <strong>{mode==='item' ? customers.get(r.profileId) : name(r)}</strong>
          {mode==='category' && <span>{customers.get(r.profileId)}</span>}
        </div>
        <div>{t.requested} {r.requested} · {t.pending} {r.pending} · {t.shortage} {r.shortage}</div>
        {r.portions.map((p,i)=>{
          const action = (picked:boolean)=><button className={picked?'d3-verify':''}
            disabled={busy || failed} onClick={()=>void sync({key:crypto.randomUUID(),token:p.token,picked})}>
            {picked?t.review:t.undo}</button>;
          return <div className="d3-unit" key={p.token.allocationId}>
            <div><strong>{t.portion} {i+1}{p.grams ? ' · '+p.grams+' g' : ''} · {t[p.state]}</strong>
              <div>{t[p.receipt]}{!p.priceConfirmed && ' · '+t.pendingPrice}
                {p.deliverable && <b> · {t.send}</b>}</div></div>
            {view.writable && p.state!=='FROZEN' && <div className="d3-actions">
              {p.state!=='PICKED' && action(true)}{p.state!=='READY' && action(false)}
            </div>}
          </div>;
        })}
      </article>)}
    </section>)}
  </section>;
}
