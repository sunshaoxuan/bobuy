import {authorizedFetch, type Order} from '../api';
import {currentOwner} from '../merchantOperation';
import {localizedContent,type Locale} from '../i18n';
import type {ProductChoice} from './merchantProductLookup';

export type Row={lineId:number;productId:string;spec:string;unit:string;mode:string;quantity:number;
  allocated:number;shortage:number;purchaseRevision:number;priceCount:number};
export type Snapshot={orderId:number;profileId:string;tripId:number;revision:number;rows:Row[]};
export type Addition={key:string;item:ProductChoice;quantity:number};
export type Edit={lineId:number;quantity:number}|{productId:string;spec:string;price:number;quantity:number};
export type Operation={id:string;revision:number;body?:string};

export const floor=(r:Row)=>r.allocated+r.shortage;
export function plan(state:Snapshot,counts:Record<number,number>,added:Addition[],locale:Locale) {
  const edits:Edit[]=[];
  for(const r of state.rows) {
    const quantity=counts[r.lineId]??r.quantity;
    if(!Number.isInteger(quantity)||quantity<floor(r)||quantity>99)return {error:'range'} as const;
    if(quantity!==r.quantity)edits.push({lineId:r.lineId,quantity});
  }
  for(const {item,quantity} of added) {
    const spec=localizedContent(item.specification??{},locale);
    if(!item.id||item.reason||item.currency!=='JPY'||!item.unit?.trim()||!spec.trim()||
      !item.price||!Number.isSafeInteger(item.price)||item.price<0)return {error:'basis'} as const;
    if(!Number.isInteger(quantity)||quantity<1||quantity>99)return {error:'range'} as const;
    edits.push({productId:item.id,spec,price:item.price,quantity});
  }
  if(!added.length&&state.rows.every(r=>counts[r.lineId]===0))return {error:'empty'} as const;
  if(!edits.length)return {error:'unchanged'} as const;
  if(edits.length>50)return {error:'limit'} as const;
  return {edits};
}

const base='/api/merchant/order-amendments';
export class Failure extends Error {}
async function call(owner:string,path:string,op?:Operation) {
  const check=()=>{if(!owner||owner!==currentOwner())throw new Failure('forbidden');};
  check();
  const response=await authorizedFetch(base+path,{cache:'no-store',signal:AbortSignal.timeout(12000),
    ...(op?{method:'POST',body:op.body,headers:{'X-Operation-Id':op.id}}:{})},
    {retryOnUnauthorized:false,withJsonContentType:!!op});
  const json=await response.json().catch(()=>null);
  check();
  if(response.status===403||response.status===401)throw new Failure('forbidden');
  if(response.status===409)throw new Failure(json?.code||'conflict');
  if(response.status===404&&path.startsWith('/operations/'))throw new Failure('missing');
  if(response.status===400||response.status===422)throw new Failure('invalid');
  if(!response.ok||json?.status!=='success'||json.data==null)throw new Failure('unknown');
  return json.data;
}
export const available=async(owner:string,id:number)=>(await call(owner,'/'+id+'/capability'))===true;
export async function read(owner:string,order:Order) {
  const state:Snapshot=await call(owner,'/'+order.id);
  if(state.orderId!==order.id||state.tripId!==order.tripId||!state.profileId||
    state.revision!==order.orderRevision||!state.rows.length||state.rows.length!==order.lines.length||
    state.rows.some(r=>!order.lines.some(l=>l.id===r.lineId&&l.skuId===r.productId&&l.quantity===r.quantity)))
    throw new Failure('conflict');
  return state;
}

// Persist identifiers only. Same-session retries use exactly the original serialized request.
const memory=new Map<string,Operation>();
const storageKey=(owner:string,id:number)=>'merchant-amend/'+owner+'/'+id;
export function pending(owner:string,id:number):Operation|undefined {
  const k=storageKey(owner,id);
  let saved:string|null;
  try {saved=sessionStorage.getItem(k);} catch {return memory.get(k);}
  if(!saved)return;
  const {id:key,revision}=JSON.parse(saved);
  return memory.get(k)?.id===key?memory.get(k):{id:key,revision};
}
export function forget(owner:string,id:number) {
  const k=storageKey(owner,id);
  sessionStorage.removeItem(k);
  memory.delete(k);
}
export async function deliver(owner:string,id:number,op:Operation,action:'send'|'check'|'retry') {
  const k=storageKey(owner,id);
  if(action==='send') {
    if(pending(owner,id))throw new Failure('unknown');
    try {sessionStorage.setItem(k,JSON.stringify({id:op.id,revision:op.revision}));}
    catch {throw new Failure('invalid');}
    memory.set(k,op);
  }
  async function request(write:boolean) {
    const receipt=await call(owner,write?'':'/operations/'+encodeURIComponent(op.id),write?op:undefined);
    if(receipt.orderId!==id||!Number.isSafeInteger(receipt.revision)||receipt.revision<=op.revision)
      throw new Failure('unknown');
    forget(owner,id);
    return receipt.revision as number;
  }
  if(action!=='send') {
    try {return await request(false);}
    catch(e) {if(action!=='retry'||!op.body||!(e instanceof Failure&&e.message==='missing'))throw e;}
  }
  try {return await request(true);}
  catch(e) {
    if(e instanceof Failure&&e.message!=='unknown') {
      if(e.message!=='forbidden'||action==='send')forget(owner,id);
      throw e;
    }
    return request(false);
  }
}
