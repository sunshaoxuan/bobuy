import {merchantCall, RequestError, type Unit} from './requestApi';
import type {ProductChoice} from './merchantProductLookup';

export type Key={stockUnitId:string;revision:number};
type Piece={originalCost:string|null;grams?:string};
export type Entry={profileId:string|null;stock:{
  unit:Key;batchId:string;purchaseLineId:string;ordinal:number;purchasedAt:string;
  item:{productId:string;spec:string;unit:string;currency:string;mode:'PIECE'|'PER_100G'};
  piece:Piece;orderId?:number;lineId?:number;state:string
}};
export type Trace={entry:Entry;requests:Unit[];
  events:{action:string;actorId:number;previousProfileId:string|null;profileId:string|null;at:string;reason:string;operationId:string}[];
  allocations:{orderId:number;lineId:number;assignedAt:string;releasedAt?:string;actorId:number}[]};
export type Counts={reserved:Record<string,number>;shared:number};
export type Admission={tripId:number;profileId:string;target:{orderId:number;lineId:number;orderRevision:number;revision:number}|null;
  action:'ADD'|'KEEP_FOR_CUSTOMER'|'RETURN_PUBLIC'};
export type Receipt={units:Key[];requests?:{units:{requestUnitId:string;revision:number}[];state:string}};
export function stockRead<T>(owner:string,path:string) {
  return merchantCall<T>('stock',owner,path);
}
export function listStock(owner:string,profile:string,offset:number,tripId?:number) {
  const q=new URLSearchParams({offset:String(offset)});
  if(profile) q.set('profileId',profile);
  if(tripId) q.set('tripId',String(tripId));
  return stockRead<Entry[]>(owner,'?'+q);
}
function command(kind:'receive'|'assign'|'move',body:object,count:number,keys:Key[],matches:Unit[]=[]) {
  return {kind,id:crypto.randomUUID(),body:JSON.stringify(body),count,keys,matches};
}
export type Command=ReturnType<typeof command>;
export function receive(requests:Unit[],source:Key[]|{
  product:ProductChoice;spec:string;purchasedAt:string;pieces:Piece[];weighted:boolean
}) {
  const refs=requests.map(({requestUnitId,revision})=>({requestUnitId,revision}));
  if(Array.isArray(source)) return command('receive',{existing:source,requests:refs},source.length,source,requests.slice(0,source.length));
  const {product,spec,purchasedAt,pieces,weighted}=source;
  const item={productId:product.id,spec,unit:product.unit,currency:product.currency,mode:weighted?'PER_100G':'PIECE'};
  const purchase={tripId:null,purchasedAt:new Date(purchasedAt).toISOString(),lines:[{item,pieces}]};
  return command('receive',{purchase,requests:refs},pieces.length,[],requests.slice(0,pieces.length));
}
export function assign(unit:Key,profileId:string|null,reason:string) {
  return command('assign',{unit,profileId,reason},1,[unit]);
}
export function move(admission:Admission,units:Key[],reason:string) {
  return command('move',{...admission,units,reason},units.length,units);
}
export async function saveStock(owner:string,op:Command,retry:boolean,allowed=()=>true):Promise<Receipt> {
  const read=async(lookup:boolean)=>{
    const path=lookup?'/operations/'+op.kind+'/'+op.id:'/'+op.kind;
    const r=await merchantCall<Receipt>('stock',owner,path,lookup?undefined:op);
    const ids=new Map(r.units.map(u=>[u.stockUnitId,u.revision]));
    if (!op.count || r.units.length!==op.count || ids.size!==op.count ||
        r.units.some(u=>!u.stockUnitId || !(u.revision>0)) ||
        op.keys.some(k=>!(Number(ids.get(k.stockUnitId))>k.revision)) ||
        (op.matches.length && (r.requests?.state!=='FULFILLED' || r.requests.units.length!==op.matches.length ||
          op.matches.some(m=>!r.requests?.units.some(u=>u.requestUnitId===m.requestUnitId && u.revision===m.revision+1)))))
      throw new RequestError('pending');
    return r;
  };
  if(retry) {
    try {return await read(true);}
    catch(e) {if(!(e instanceof RequestError && e.kind==='missing')) throw e;}
  }
  if(!allowed())throw new RequestError('forbidden');
  try {return await read(false);}
  catch(e) {
    if(e instanceof RequestError && e.kind!=='pending') throw e;
    return read(true);
  }
}
