import {merchantCall,RequestError} from './requestApi';
import {move,saveStock,type Admission,type Entry,type Key,type Trace} from './stockApi';

export type Target=NonNullable<Admission['target']>;
export type Disposition='PUBLIC'|'TRANSFER'|'RETURN_STORE'|'CORRECTION';
type Result={operationId:string;unit:Key;action:Disposition;allocationId:string;destinationAllocationId?:string};
export type Origin={trace:Trace;ticket?:{receiptId:string;lineId:string;revision:number;stockUnitId:string;
  purchaseLineId:string;currency:string;net:number;discount:number};
  events:{result:Result;orderId:number;lineId:number;reason:string;recordedAt:string}[]};
export type Selection={tripId:number;profileId:string;units:Key[]};
export type Preview={selection:Selection;matchedCount:number;addedCount:number;createOrder:boolean;
  rows:{unit:Key;productId:string;spec:string;saleUnit:string;grams?:number;target?:Target;price?:number}[]};
type Allocated=Entry & {stock:Entry['stock'] & {allocationId:string}};
export type LineScope={tripId:number;profileId:string;target:Target;withdrawable:number;
  units:{entry:Allocated;actions:(Disposition|'KEEP_FOR_CUSTOMER'|'RETURN_PUBLIC')[]}[];
  destinations:{profileId:string;target:Target}[]};

// GET /api/merchant/stock/trips/{tripId}/access
export type StockAccess={tripId:number;owner:string;entryProfiles:string[];lines:LineScope[]};

function matches(keys:Key[],actual:Key[],advanced=false) {
  const revisions=new Map(actual.map(u=>[u.stockUnitId,u.revision]));
  return keys.length===actual.length && revisions.size===keys.length && keys.every(k=>
    advanced?Number(revisions.get(k.stockUnitId))>k.revision:revisions.get(k.stockUnitId)===k.revision);
}
export async function previewStock(owner:string,selection:Selection) {
  const p=await merchantCall<Preview>('stock',owner,'/entry/preview',{body:JSON.stringify(selection)});
  if(p.selection.tripId!==selection.tripId || p.selection.profileId!==selection.profileId ||
    !matches(selection.units,p.selection.units) || !matches(selection.units,p.rows.map(r=>r.unit)) ||
    p.matchedCount!==p.rows.filter(r=>r.target!=null).length || p.addedCount!==p.rows.length-p.matchedCount ||
    p.rows.some(r=>!r.target && r.price==null))throw new RequestError('conflict');
  return p;
}

export function entryOperation(preview:Preview) {
  return {kind:'entry' as const,id:crypto.randomUUID(),body:JSON.stringify(preview),preview};
}
export function withdrawOperation(scope:LineScope,quantity:number,evidence:string,requestedAt:string) {
  const {orderId,lineId,orderRevision}=scope.target;
  if(!Number.isInteger(quantity)||quantity<1||quantity>Math.min(500,scope.withdrawable)||!evidence.trim())throw new RequestError('invalid');
  return {kind:'withdraw' as const,id:crypto.randomUUID(),quantity,
    body:JSON.stringify({source:{orderId,lineId},orderRevision,quantity,evidence,requestedAt:requestedAt||null})};
}
export function unitOperation(scope:LineScope,entry:Allocated,action:LineScope['units'][number]['actions'][number],
  reason:string,destination?:Target) {
  const {unit,allocationId,orderId,lineId,state}=entry.stock;
  const {tripId,profileId,target}=scope;
  if(!reason.trim() || state!=='ALLOCATED' || !allocationId || orderId!==target.orderId || lineId!==target.lineId ||
    !scope.units.some(u=>u.entry===entry && u.actions.includes(action)) ||
    (action==='RETURN_PUBLIC' && entry.profileId) ||
    (action==='TRANSFER' && !scope.destinations.some(d=>d.target===destination && d.profileId!==profileId)))
    throw new RequestError('invalid');
  if(action==='KEEP_FOR_CUSTOMER'||action==='RETURN_PUBLIC')
    return move({tripId,profileId,target,action},[unit],reason);
  return {kind:'disposition' as const,id:crypto.randomUUID(),action,unit,allocationId,
    body:JSON.stringify({source:target,unit,allocationId,action,reason,destination:action==='TRANSFER'?destination:undefined})};
}
export type OrderOperation=ReturnType<typeof entryOperation|typeof withdrawOperation|typeof unitOperation>;
export async function saveOrderStock(owner:string,op:OrderOperation,retry=false,allowed=()=>true):Promise<number[]> {
  if('keys' in op){await saveStock(owner,op,retry,allowed);return [];}
  async function send(lookup:boolean):Promise<number[]> {
    const path=lookup?'/operations/'+op.kind+'/'+op.id:op.kind==='entry'?'/entry/confirm':
      op.kind==='withdraw'?'/withdraw':'/dispositions';
    const read=<T>()=>merchantCall<T>(lookup && op.kind==='withdraw'?'requests':'stock',owner,path,lookup?undefined:op);
    if(op.kind==='entry'){
      const r=await read<{units:Key[];orderIds:number[];matchedCount:number;addedCount:number}>();
      if(r.orderIds.length && matches(op.preview.selection.units,r.units,true) &&
        r.matchedCount===op.preview.matchedCount && r.addedCount===op.preview.addedCount)return r.orderIds;
    } else if(op.kind==='withdraw'){
      const r=await read<{state:string;units:{requestUnitId:string;revision:number}[]}>();
      if(r.state==='PENDING' && r.units.length===op.quantity && r.units.every(u=>u.requestUnitId && u.revision===1) &&
        new Set(r.units.map(u=>u.requestUnitId)).size===op.quantity)return [];
    } else if(op.kind==='disposition'){
      const r=await read<Result>();
      if(r.operationId===op.id && r.action===op.action && r.allocationId===op.allocationId &&
        r.unit.stockUnitId===op.unit.stockUnitId && (r.action!=='TRANSFER'||r.destinationAllocationId))return [];
    }
    throw new RequestError('pending');
  }
  if(retry){
    try{return await send(true);}
    catch(e){if(!(e instanceof RequestError && e.kind==='missing'))throw e;}
  }
  if(!allowed())throw new RequestError('forbidden');
  try{return await send(false);}
  catch(e){
    if(e instanceof RequestError && e.kind!=='pending')throw e;
    return send(true);
  }
}
