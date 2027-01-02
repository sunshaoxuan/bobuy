import {authorizedFetch, refreshAuthSession} from '../api';
import {currentOwner} from '../merchantOperation';

export type State = 'PENDING'|'ACTIVE'|'CANCELLED'|'FULFILLED';
export type Action = 'START'|'SHORTAGE'|'RETURN'|'CANCEL';
type Selection = {requestUnitId:string; revision:number};
export type Unit = Selection & {
  state:State; profileId?:string|null; productId:string; saleUnit:string; evidence:string;
  requestedAt?:string|null; recordedAt:string; messageId?:number|null;
  stockUnitId?:string|null;
  source?:{orderId:number;lineId:number}|null;
};
export type HistoryEntry = {
  revision:number; actorId:number; operationId:string; occurredAt:string; reason?:string;
  action:Action|'CREATE'|'WITHDRAW'|'FULFILL'|'RELEASE';
};
type Create = Pick<Unit,'productId'|'profileId'|'saleUnit'|'evidence'|'requestedAt'> & {quantity:number};
type Change = {action:Action;units:Selection[];reason?:string};
type Receipt = {units:Selection[]; state:State};
export type Operation = ReturnType<typeof operation>;

export class RequestError extends Error {
  constructor(readonly kind:'pending'|'forbidden'|'conflict'|'invalid'|'missing',readonly unit?:string) {
    super(kind);
  }
}

function verify(owner:string|null) {
  if (!owner || owner!==currentOwner()) throw new RequestError('forbidden');
}

export async function merchantCall<T>(root:'requests'|'stock',owner:string|null,path:string,
  write?:{id?:string;body:string},refresh=true):Promise<T> {
  verify(owner);
  const response=await authorizedFetch('/api/merchant/'+root+path,{
    cache:'no-store',signal:AbortSignal.timeout(12000),
    ...(write && {method:'POST',body:write.body,headers:write.id?{'X-Operation-Id':write.id}:{}})
  },{retryOnUnauthorized:false,withJsonContentType:!!write});
  verify(owner);
  if (response.status===401 && refresh) {
    await refreshAuthSession();
    verify(owner);
    if (!write) return merchantCall<T>(root,owner,path,undefined,false);
    throw new RequestError('pending');
  }
  if ([401,403].includes(response.status)) throw new RequestError('forbidden');
  if (response.status===409) {
    const error=await response.json().catch(()=>null);
    throw new RequestError('conflict',error?.errorCode==='REQUEST_CONFLICT'?error.message:undefined);
  }
  if (response.status===404 && path.startsWith('/operations/')) throw new RequestError('missing');
  if ([400,404,422].includes(response.status)) throw new RequestError('invalid');
  if (!response.ok) throw new RequestError('pending');
  const result=await response.json();
  verify(owner);
  if (result?.status!=='success' || !result.data) throw new RequestError('pending');
  return result.data;
}

function call<T>(owner:string|null,path:string,write?:Operation) {
  return merchantCall<T>('requests',owner,path,write);
}

export function listUnits(owner:string|null,state:State,profileId:string,offset:number) {
  const query=new URLSearchParams({state,offset:String(offset)});
  if (profileId) query.set('profileId',profileId);
  return call<Unit[]>(owner,'?'+query);
}
export function history(owner:string|null,id:string) {
  return call<HistoryEntry[]>(owner,'/'+encodeURIComponent(id)+'/history');
}

export function operation(input:Create|Change) {
  const change='action' in input;
  const expected:State=!change?'PENDING':input.action==='START'?'ACTIVE':input.action==='CANCEL'?'CANCELLED':'PENDING';
  return {
    id:crypto.randomUUID(),body:JSON.stringify(input),kind:change?'change':'create',expected,
    count:change?input.units.length:input.quantity,
    revisions:change?new Map(input.units.map(u=>[u.requestUnitId,u.revision+1])):null
  };
}

export async function submit(owner:string|null,op:Operation,retry=false) {
  verify(owner);
  function validate(receipt:Receipt) {
    const {units,state}=receipt;
    if (state!==op.expected || !Array.isArray(units) || units.length!==op.count ||
        new Set(units.map(u=>u.requestUnitId)).size!==op.count ||
        units.some(u=>!u.requestUnitId || u.revision!==(op.revisions?op.revisions.get(u.requestUnitId):1)))
      throw new RequestError('pending');
    return receipt;
  }
  async function lookup() {
    return validate(await call<Receipt>(owner,'/operations/'+op.kind+'/'+op.id));
  }
  // Only an explicit retry after a missing receipt may repeat the frozen write.
  if (retry) {
    try {return await lookup();}
    catch (e) {
      if (!(e instanceof RequestError && e.kind==='missing')) throw e;
    }
  }
  try {return validate(await call<Receipt>(owner,op.kind==='change'?'/changes':'',op));}
  catch (e) {
    if (e instanceof RequestError && e.kind!=='pending') throw e;
    return lookup();
  }
}
