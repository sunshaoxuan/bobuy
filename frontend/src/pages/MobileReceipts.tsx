import {useEffect,useMemo,useRef,useState} from 'react';
import {Alert,Button,Checkbox,Drawer,Input,Spin} from 'antd';
import {localizedContent,useI18n} from '../i18n';
import {currentOwner} from '../merchantOperation';
import {receiptText} from '../locales/mobileReceipts';
import {receiptApi,Refused,type Row,type Share,type Unit,type Space,type Suggestion,type View,type Write} from './mobileReceiptApi';
import './mobile-receipts.css';

function condition(code:string) {
 switch(code) {
  case 'PURCHASE_STALE': case 'PURCHASE_STOCK': case 'RECEIPT_ALREADY_MATCHED': return 'stockChanged';
  case 'RECEIPT_DUPLICATE_REVIEW': return 'duplicateChanged';
  case 'RECEIPT_CONFIRMED': case 'RECEIPT_STALE': return 'ticketChanged';
  case 'RECEIPT_IMAGE': return 'imageError';
  case 'RECEIPT_BALANCE': case 'RECEIPT_QUANTITY': case 'RECEIPT_MONEY': case 'RECEIPT_LINE':
  case 'RECEIPT_PRIVATE': case 'RECEIPT_BASIS': case 'PURCHASE_DUPLICATE': case 'RECEIPT_DUPLICATE_UNIT': return 'invalid';
  default: return 'error';
 }
}

type Props={trip:number;offline:boolean;customers:Map<number,string>};
const uuid=()=>crypto.randomUUID();
const money=(v:number|null)=>v!=null && Number.isSafeInteger(v) && v>=0;
function remaining(row:Row) {
 const count=row.quantity-row.shares.length;
 const net=(row.gross??0)-row.discount-row.shares.reduce((n,s)=>n+s.net,0);
 const discount=row.discount-row.shares.reduce((n,s)=>n+s.discount,0);
 return {count,net,discount};
}
function valid(r:Row) {
 const {count,net,discount}=remaining(r);
 return r.label.trim() && money(r.gross) && money(r.discount) && Number.isSafeInteger(r.quantity) && r.quantity>0
   && count>=0 && net>=0 && discount>=0 && (count>0 || (!net && !discount))
   && r.shares.every(s=>money(s.net)&&money(s.discount));
}
function newRow(s?:Suggestion):Row {
 return {lineId:uuid(),label:s?.name||'',quantity:s?.quantity||1,gross:s?.totalPrice??(s?.unitPrice!=null?s.quantity*s.unitPrice:null),
   discount:0,personal:false,shares:[],item:null,grams:null};
}

export default function MobileReceipts(props:Props) {
 const {locale}=useI18n();
 const owner=currentOwner();
 const api=useMemo(()=>receiptApi(props.trip,owner),[props.trip,owner]);
 const [enabled,setEnabled]=useState(false);
 const [open,setOpen]=useState(false);
 useEffect(()=>{
  let live=true;
  setEnabled(false);
  void api.get<boolean>('/enabled').then(ok=>{if(live)setEnabled(ok);}).catch(()=>{});
  return ()=>{live=false;};
 },[api]);
 if(!enabled)return null;
 return <div className="receipt-entry">
  <Button disabled={props.offline} onClick={()=>setOpen(true)}>{receiptText(locale)('title')}</Button>
  {open && <Editor {...props} api={api} close={()=>setOpen(false)}/>}
 </div>;
}

function Editor({trip,offline,customers,api,close}:Props&{api:ReturnType<typeof receiptApi>;close:()=>void}) {
 const {locale}=useI18n();
 const receiptLabel=receiptText(locale);
 const [space,setSpace]=useState<Space>({tickets:[],units:[]});
 const [view,setView]=useState<View>();
 const [rows,setRows]=useState<Row[]>([]);
 const [photo,setPhoto]=useState('');
 const [busy,setBusy]=useState(false);
 const [error,setError]=useState('');
 const [repair,setRepair]=useState<'stockChanged'|'duplicateChanged'|'ticketChanged'>();
 const feedback=useRef<HTMLDivElement>(null);
 useEffect(()=>{if(error || repair)feedback.current?.scrollIntoView?.({block:'nearest'});},[error,repair]);
 const [notice,setNotice]=useState('');
 const [ack,setAck]=useState(false);
 const [dirty,setDirty]=useState(false);
 const [pending,setPending]=useState<Write>();
 const [scan,setScan]=useState<string>();
 const [query,setQuery]=useState('');
 const camera=useRef<HTMLInputElement>(null),album=useRef<HTMLInputElement>(null);
 const review=view?.detail.review;
 const ticket=view?.detail.ticket;
 const duplicates=view?.detail.possibleDuplicates??[];
 const difference=(ticket?.paid??0)-rows.reduce((sum,r)=>sum+(r.gross??0)-r.discount,0);
 const outstanding=rows.filter(r=>!r.personal && remaining(r).count>0);
 const locked=new Set(review?.lines.flatMap(l=>l.shares.map(s=>s.unit.stockUnitId)));
 const selected=new Set(rows.flatMap(l=>l.shares.map(s=>s.unit.stockUnitId)));
 const units=new Map(space.units.map(u=>[u.stock.unit.stockUnitId,u]));
 const isExpired=(s:Share)=>{
  const id=s.unit.stockUnitId,u=units.get(id);
  return !locked.has(id) && (!u || !!u.receiptId || u.stock.state==='FROZEN' || u.stock.unit.revision!==s.unit.revision);
 };
 const text=(u:Unit)=>{
  const s=u.stock;
  return [u.code,localizedContent(u.name??{},locale),s.item.spec,s.item.unit,s.piece.grams && s.piece.grams+'g',
   s.orderId?(customers.get(s.orderId)??'#'+s.orderId):receiptLabel('stock'),'#'+s.ordinal,
   s.piece.originalCost!=null?'¥'+s.piece.originalCost:null].filter(Boolean).join(' · ');
 };
 async function run(fn:()=>Promise<void>) {
  setBusy(true);setError('');setNotice('');
  try{await fn();}catch(e){
   const reason=e instanceof Refused?condition(e.message):'error';
   if(reason==='stockChanged'||reason==='duplicateChanged'||reason==='ticketChanged')setRepair(reason);
   else setError(receiptLabel(reason));
  }finally{setBusy(false);}
 }
 async function load(id?:string) {
  const [workspace,next]=await Promise.all([api.get<Space>(''),id?api.get<View>('/'+id):undefined]);
  setRepair(undefined);setSpace(workspace);setView(next);setRows(next?.detail.review.lines??[]);
  setDirty(false);setAck(false);setScan(undefined);setQuery('');setPhoto('');
 }
 async function refreshConflict() {
  if(!review)return;
  if(repair==='stockChanged'){
   setSpace(await api.get<Space>(''));
  }else if(repair==='duplicateChanged'){
   const next=await api.get<View>('/'+review.receiptId);
   if(next.detail.review.revision!==review.revision){setRepair('ticketChanged');return;}
   setView(next);
   if(duplicates.length!==next.detail.possibleDuplicates.length ||
      duplicates.some(id=>!next.detail.possibleDuplicates.includes(id)))setAck(false);
  }else{
   if(dirty && !window.confirm(receiptLabel('discard')))return;
   await load(review.receiptId);
  }
  setRepair(undefined);
 }
 useEffect(()=>{void run(()=>load());},[api]);
 function change(next:Row[]) {setRows(next);setDirty(true);setNotice('');setError('');}
 async function write(w:Write,retry=false,initial=false):Promise<void> {
  setPending(w);
  let result;
  try{result=await api.send(w,retry);}
  catch(e){
   if(w.committed){setError(receiptLabel('committed'));return;}
   if(e instanceof Refused)setPending(undefined);
   throw e;
  }
  setPending({...w,committed:true});
  const id=result.receiptId;
  if(w.action==='recognize'){
   const updated=await api.get<View>('/'+id);
   setPending(undefined);
   setView(old=>old?{...old,scans:updated.scans}:updated);
   setScan(initial?undefined:result.candidateId);
   const items=updated.scans.find(s=>s.id===result.candidateId)?.items;
   if(!items?.length)setNotice(receiptLabel('manual'));
   else if(initial && !updated.detail.review.revision){
    change(items.map(newRow));
    setNotice(receiptLabel('imported'));
   }
   return;
  }
  try{await load(id);}catch{
   setError(receiptLabel('committed'));
   return;
  }
  setPending(undefined);
  if(w.action==='upload' && !result.reused)await write({action:'recognize',input:id,key:uuid()},false,true);
  else setNotice(result.reused?receiptLabel('reused'):receiptLabel('saved')+' · '+result.revision);
 }
 function choose(file?:File) {
  if(!file)return;
  if(!['image/jpeg','image/png'].includes(file.type)||file.size>6291400){setError(receiptLabel('imageError'));return;}
  void run(async()=>{
   const reader=new FileReader();
   await new Promise<void>((resolve,reject)=>{
    reader.onload=()=>{setPhoto(String(reader.result));setDirty(true);resolve();};
    reader.onerror=reject;reader.readAsDataURL(file);
   });
  });
 }
 function confirmRows() {
  if(!review || !rows.length || !rows.every(valid) || (duplicates.length&&!ack)){setError(receiptLabel('invalid'));return;}
  void run(()=>write({key:uuid(),action:'confirm',input:{...review,lines:rows,distinctFrom:duplicates}}));
 }
 const leave=()=>!busy && ((!dirty && !pending) || window.confirm(receiptLabel('discard')));
 const scanItems=view?.scans.find(s=>s.id===scan)?.items??view?.scans[view.scans.length-1]?.items;
 const blocked=busy || offline || !!pending;
 return <Drawer open placement="right" width="min(100vw, 560px)" rootClassName="receipt-drawer"
   title={receiptLabel('title')+' · #'+trip} onClose={()=>{if(leave())close();}}
   footer={view && <div className="receipt-footer">
    <div><strong>{receiptLabel('diff')} ¥{difference}</strong> · {receiptLabel('pending')} {outstanding.length}</div>
    <Button type="primary" disabled={blocked || !!repair || rows.some(r=>r.shares.some(isExpired))} onClick={confirmRows}>{receiptLabel('save')}</Button>
   </div>}>
  {busy && <Spin/>}
  <div ref={feedback}>
   {error && <Alert type="error" message={error}/>}
   {repair && <Alert type="warning" message={receiptLabel(repair)} description={
    <Button disabled={blocked} onClick={()=>void run(refreshConflict)}>
     {receiptLabel(repair==='stockChanged'?'refreshStock':repair==='duplicateChanged'?'refreshDuplicates':'reload')}
    </Button>}/>}
  </div>
  {pending && !busy && <Button onClick={()=>void run(()=>write(pending,true))}>{receiptLabel('retry')}</Button>}
  {notice && <Alert type="info" message={notice}/>}
  <fieldset disabled={blocked}>
  {!view ? <>
   <div className="receipt-actions">
    {[camera,album].map((ref,i)=><Button key={i} type={i?'default':'primary'} onClick={()=>ref.current?.click()}>
     {receiptLabel(i?'album':'camera')}</Button>)}
    {[camera,album].map((ref,i)=><input key={i} hidden ref={ref} type="file" accept="image/jpeg,image/png"
      capture={i?undefined:'environment'} onChange={e=>{choose(e.target.files?.[0]);e.target.value='';}}/>)}
   </div>
   {photo && <form onSubmit={e=>{
    e.preventDefault();
    const data=new FormData(e.currentTarget);
    const ticket={tripId:trip,store:String(data.get('store')).trim(),number:String(data.get('number')).trim(),
     soldAt:new Date(String(data.get('date'))).toISOString(),currency:'JPY',paid:Number(data.get('paid'))};
    if(!ticket.store||!ticket.number||!money(ticket.paid)){setError(receiptLabel('invalid'));return;}
    void run(()=>write({key:uuid(),action:'upload',input:{ticket,imageBase64:photo,fileName:photo.startsWith('data:image/png')?'receipt.png':'receipt.jpg'}}));
   }}>
    <img src={photo} alt={receiptLabel('photo')}/>
    <div className="receipt-grid">{(['store','number','date','paid'] as const).map(k=>
     <label key={k}>{receiptLabel(k)}<Input required name={k} type={k==='date'?'datetime-local':k==='paid'?'number':'text'} min={k==='paid'?0:undefined}/></label>)}</div>
    <Button type="primary" htmlType="submit">{receiptLabel('send')}</Button>
   </form>}
   <h3>{receiptLabel('existing')} · {space.tickets.length}</h3>
   {space.tickets.filter(r=>r.currency==='JPY').map(r=><Button block key={r.id} onClick={()=>{if(leave())void run(()=>load(r.id));}}>
    {r.store} · {r.number} · ¥{r.paid}</Button>)}
  </> : <>
   <div className="receipt-actions">
    <Button onClick={()=>{if(leave())void run(()=>load());}}>{receiptLabel('back')}</Button>
    <Button onClick={()=>void run(()=>write({key:uuid(),action:'recognize',input:review!.receiptId}))}>{receiptLabel('again')}</Button>
   </div>
   <h3>{ticket?.store} · {ticket?.number} · ¥{ticket?.paid}</h3>
   {!dirty && view.detail.status.reconciled && <Alert type="success" message={receiptLabel('done')}/>}
   <details><summary>{receiptLabel('photo')}</summary><img src={view.image} alt={receiptLabel('photo')}/></details>
   {!!duplicates.length && <Checkbox checked={ack} onChange={e=>setAck(e.target.checked)}>{receiptLabel('duplicate')} × {duplicates.length}</Checkbox>}
   {!!scanItems?.length && <details open={!!scan || !rows.length}><summary>{receiptLabel('scans')}</summary>
    {scanItems.map((s,i)=><Button block key={i} onClick={()=>change([...rows,newRow(s)])}>
     + {s.name} × {s.quantity} · {s.totalPrice==null?'?':'¥'+s.totalPrice}</Button>)}
   </details>}
   {[...outstanding,...rows.filter(r=>!outstanding.includes(r))].map(row=>{
    const update=(patch:Partial<Row>)=>change(rows.map(r=>r===row?{...r,...patch}:r));
    const fixed=row.shares.some(s=>locked.has(s.unit.stockUnitId));
    const rest=remaining(row);
    const match=(u:Unit)=>!!row.label.trim() && (row.label.split(/\s+/).includes(u.code)
      || Object.values(u.name??{}).some(x=>x && row.label.includes(x)));
    const options=space.units.filter(u=>!u.receiptId && !selected.has(u.stock.unit.stockUnitId) &&
      u.stock.state!=='FROZEN' && u.stock.item.currency==='JPY' && (!row.item||JSON.stringify(row.item)===JSON.stringify(u.stock.item))
      && (!u.stock.piece.grams || row.quantity===1) && text(u).toLowerCase().includes(query.toLowerCase()))
      .sort((a,b)=>Number(!!match(b))-Number(!!match(a)));
    const stale=row.shares.some(isExpired);
    return <details className="receipt-line" key={row.lineId} open={stale||outstanding.includes(row)||!valid(row)}>
     <summary>{row.label||receiptLabel('name')} × {row.quantity} · {row.personal?receiptLabel('personal'):rest.count?receiptLabel('remaining')+' ¥'+rest.net:row.shares.every(s=>locked.has(s.unit.stockUnitId))?receiptLabel('done'):receiptLabel('ready')}</summary>
     <label>{receiptLabel('name')}<Input value={row.label} disabled={fixed} onChange={e=>update({label:e.target.value})}/></label>
     <div className="receipt-grid receipt-amounts">{(['qty','gross','discount'] as const).map(k=>{
      const field=k==='qty'?'quantity':k;
      return <label key={k}>{receiptLabel(k)}<Input type="number" inputMode="numeric" value={row[field]??''} disabled={fixed}
       onChange={e=>update({[field]:e.target.value===''?null:Number(e.target.value)})}/></label>;
     })}</div>
     {!row.shares.length && <Checkbox checked={row.personal} onChange={e=>update({personal:e.target.checked})}>{receiptLabel('personal')}</Checkbox>}
     {row.shares.map(s=>{
      const id=s.unit.stockUnitId,u=units.get(id);
      const expired=isExpired(s);
      return <section key={id}>{expired && <Alert type="warning" message={receiptLabel('expired')}/>}<strong>{u?text(u):row.label}</strong>
       <div className="receipt-grid">{(['net','discount'] as const).map(k=><label key={k}>{receiptLabel(k)}
        <Input type="number" inputMode="numeric" disabled={locked.has(id)} value={s[k]??''}
         onChange={e=>update({shares:row.shares.map(a=>a===s?{...s,[k]:e.target.value===''?null:Number(e.target.value)}:a)})}/></label>)}</div>
       {!locked.has(id)&&<Button onClick={()=>update({shares:row.shares.filter(a=>a!==s),...(row.shares.length===1?{item:null,grams:null}:{})})}>{receiptLabel('remove')}</Button>}
      </section>;
     })}
     {!row.personal && rest.count>0 && <details><summary>{receiptLabel('match')} · {rest.count}</summary>
      <Input placeholder={receiptLabel('search')} aria-label={receiptLabel('search')} value={query} onChange={e=>setQuery(e.target.value)}/>
      {options.map(u=><Button block key={u.stock.unit.stockUnitId} onClick={()=>{
       const {unit,purchaseLineId,piece,item}=u.stock;
       update({item,grams:piece.grams,shares:[...row.shares,{unit,purchaseLineId,
        net:Math.floor(rest.net/rest.count),discount:Math.floor(rest.discount/rest.count)}]});
       setQuery('');
      }}>{match(u)?'✓ ':''}{text(u)}</Button>)}
      <Button onClick={()=>{if(window.confirm(receiptLabel('leave'))){close();window.scrollTo(0,0);}}}>{receiptLabel('missing')}</Button>
     </details>}
     {!fixed && <Button onClick={()=>change(rows.filter(r=>r!==row))}>{receiptLabel('remove')}</Button>}
    </details>;
   })}
   <Button block onClick={()=>change([...rows,newRow()])}>+ {receiptLabel('add')}</Button>
  </>}
  </fieldset>
 </Drawer>;
}
