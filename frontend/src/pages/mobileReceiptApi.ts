import {authorizedFetch} from '../api';
import {currentOwner} from '../merchantOperation';

type Item={productId:string;spec:string;unit:string;currency:string;mode:string};
type Selection={stockUnitId:string;revision:number};
export type Unit={stock:{item:Item;unit:Selection;purchaseLineId:string;orderId:number|null;ordinal:number;
  piece:{grams:number|null;originalCost:number|null};state:string};name:Record<string,string>;code:string;receiptId:string|null};
export type Share={unit:Selection;purchaseLineId:string;net:number;discount:number};
export type Row={lineId:string;label:string;quantity:number;gross:number|null;discount:number;personal:boolean;
  grams:number|null;item:Item|null;shares:Share[]};
type Ticket={number:string;store:string;paid:number;currency:string};
export type Space={tickets:(Ticket&{id:string})[];units:Unit[]};
export type Suggestion={name:string;quantity:number;totalPrice:number|null;unitPrice:number|null};
export type View={image:string;scans:{id:string;items:Suggestion[]}[];detail:{ticket:Ticket;possibleDuplicates:string[];
  review:{receiptId:string;revision:number;lines:Row[];distinctFrom:string[]};status:{reconciled:boolean}}};
export type Result={receiptId:string;reused?:boolean;candidateId?:string;revision?:number};
export type Write={key:string;action:'upload'|'recognize'|'confirm';input:unknown;committed?:boolean};
export class Refused extends Error {}
export function receiptApi(trip:number,owner:string|null) {
 async function get<T>(path:string,write?:Write):Promise<T> {
  if(!owner || currentOwner()!==owner) throw new Refused();
  const r=await authorizedFetch('/api/merchant/trips/'+trip+'/receipts'+path,{
   cache:'no-store',signal:AbortSignal.timeout(60000),
   ...(write?{method:'POST',body:JSON.stringify(write.input),headers:{'X-Operation-Id':write.key}}:{})
  },{withJsonContentType:!!write,includeCsrfToken:!!write,retryOnUnauthorized:false});
  if(r.status===409) {
   const failure=await r.json().catch(()=>null);
   throw new Refused(failure?.errorCode || 'RECEIPT_CONFLICT');
  }
  if(r.status>=400 && r.status<500 && r.status!==408) throw new Refused(String(r.status));
  const payload=await r.json();
  if(currentOwner()!==owner) throw new Refused();
  if(!r.ok || payload.status!=='success' || payload.data==null) throw Error();
  return payload.data;
 }
 async function send(w:Write,retry:boolean) {
  const lookup=()=>get<Result>('/operations/'+w.action+'/'+w.key);
  if(w.committed)return lookup();
  if(retry) {
   try{return await lookup();}catch(e){if(!(e instanceof Refused && e.message==='404')) throw e;}
  }
  try{return await get<Result>('/'+w.action,w);}
  catch(e){
   if(e instanceof Refused) throw e;
   try{return await lookup();}catch{throw Error();}
  }
 }
 return {get,send};
}
