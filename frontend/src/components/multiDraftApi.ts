import {authorizedFetch, refreshAuthSession} from '../api';
import {currentOwner, type OperationState} from '../merchantOperation';

export type Line = {
  draftLineId:string; fragmentIds:string[]; productId:string|null; spec:string|null;
  quantity:number; unit:string; pricing:'PENDING'|'DEFAULT'|'MANUAL'|'GIFT';
  priceMode?:'PIECE'|'PER_100G'|null;giftReason?:string|null;
  unitPrice:number|null; match:'MATCHED'|'UNMATCHED'|'REVIEW';
};
export type Content = {
  source:'MANUAL'|'PASTE'|'CHAT'; currency:string;
  fragments:{fragmentId:string;text:string}[]; lines:Line[];
};
type Receipt = {draftId:string;revision:number;state:'DRAFT'|'VOIDED'|'SUBMITTED'};
export type Summary = Receipt & {profileId:string;tripId:number|null;updatedAt:string;orderId:number|null};
export type Draft = Summary & {content:Content;voidReason:string|null};
export type Input = Pick<Draft,'profileId'|'tripId'|'content'>;
export type Mutation = ReturnType<typeof mutation>;

const root = '/api/merchant/multi-drafts';
export class DraftError extends Error {
  constructor(readonly state:OperationState,readonly code?:string) {super(state);}
}
export function checkOwner(owner:string|null) {
  if (!owner || owner!==currentOwner()) throw new DraftError('forbidden');
}

class MissingReceipt extends DraftError {}

async function request<T>(owner:string|null,path:string,init:RequestInit={},refresh=true):Promise<T> {
  checkOwner(owner);
  const response=await authorizedFetch(root+path,{...init,cache:'no-store',signal:AbortSignal.timeout(12000)},
    {retryOnUnauthorized:false,withJsonContentType:!!init.body});
  checkOwner(owner);
  if (response.status===401 && refresh) {
    await refreshAuthSession();
    checkOwner(owner);
    // A write with an uncertain outcome always goes through receipt lookup first.
    if (!init.body) return request(owner,path,init,false);
    throw new DraftError('pending');
  }
  if (response.status===403 || response.status===401) throw new DraftError('forbidden');
  if (response.status===409) {
    const payload=await response.json().catch(()=>null);
    throw new DraftError('conflict',payload?.errorCode);
  }
  if (!response.ok) {
    if (response.status===404 && path.startsWith('/operations/')) throw new MissingReceipt('pending');
    if (response.status===404 || response.status===400 || response.status===422) throw new DraftError('unsaved');
    throw new DraftError('pending');
  }
  const payload=await response.json();
  checkOwner(owner);
  if (payload.status!=='success' || !payload.data) throw new DraftError('pending');
  return payload.data;
}

export function listDrafts(owner:string|null,state:'DRAFT'|'VOIDED') {
  return request<Summary[]>(owner,'?state='+state);
}
export function readDraft(owner:string|null,id:string) {
  return request<Draft>(owner,'/'+encodeURIComponent(id));
}

// The immutable body and operation id live only for this editing session.
export function mutation(input:Input,base?:Summary,reason?:string) {
  const action:'void'|'edit'|'create'=reason!=null?'void':base?'edit':'create';
  const body=base ? {revision:base.revision,...(reason!=null?{reason}:{content:input.content})} : input;
  return {action,id:crypto.randomUUID(),draftId:base?.draftId,revision:(base?.revision??0)+1,
    path:base?'/'+encodeURIComponent(base.draftId)+(action==='void'?'/void':''):'',
    body:JSON.stringify(body)};
}

export async function persist(owner:string|null,op:Mutation,retry=false):Promise<Receipt> {
  const validate=(r:Receipt)=>{
    if (!r.draftId || (op.draftId && r.draftId!==op.draftId) || r.revision!==op.revision ||
        r.state!==(op.action==='void'?'VOIDED':'DRAFT')) throw new DraftError('conflict');
    return r;
  };
  async function lookup() {
    const receipt=validate(await request<Receipt>(owner,'/operations/'+op.action+'/'+op.id));
    const latest=await readDraft(owner,receipt.draftId);
    if (latest.draftId!==receipt.draftId || latest.revision!==receipt.revision || latest.state!==receipt.state)
      throw new DraftError('conflict');
    return receipt;
  }
  return deliver(owner,op,retry,lookup,validate);
}

export type Capability={draftId:string;revision:number;allowed:boolean;reason?:string};
export function capability(owner:string|null,base:Summary) {
  return request<Capability>(owner,'/'+encodeURIComponent(base.draftId)+'/submission-capability?revision='+base.revision);
}

export type SubmissionResult={
  draftId:string;revision:number;orderId:number;businessId:string;lineIds:Record<string,number>;nextActions:string[];
};
export function submission(base:Summary,content:Content,reasons:Record<string,string>) {
  const referenced=new Set(content.lines.flatMap(line=>line.fragmentIds));
  const ignoredFragments:Record<string,string>={};
  for (const {fragmentId} of content.fragments) {
    if (referenced.has(fragmentId)) continue;
    const reason=reasons[fragmentId]?.trim();
    if (!reason || reason.length>500) throw new DraftError('unsaved','DRAFT_FRAGMENT_REQUIRED');
    ignoredFragments[fragmentId]=reason;
  }
  return {id:crypto.randomUUID(),action:'submit',draftId:base.draftId,revision:base.revision+1,
    lines:content.lines.map(l=>l.draftLineId),path:'/'+encodeURIComponent(base.draftId)+'/submit',
    body:JSON.stringify({revision:base.revision,...(Object.keys(ignoredFragments).length?{ignoredFragments}:{})})};
}
export type Submission=ReturnType<typeof submission>;

export function submitOrder(owner:string|null,op:Submission,retry=false,lookupOnly=false) {
  function validate(r:SubmissionResult) {
    const ids=op.lines.map(line=>r.lineIds?.[line]);
    if (r.draftId!==op.draftId || r.revision!==op.revision || !Number.isSafeInteger(r.orderId) ||
        !r.businessId || !Array.isArray(r.nextActions) || !op.lines.length || !ids.every(Number.isSafeInteger) ||
        Object.keys(r.lineIds).length!==ids.length || new Set(ids).size!==ids.length)
      throw new DraftError('pending');
    return r;
  }
  const lookup=async()=>validate(await request<SubmissionResult>(owner,'/operations/submit/'+op.id));
  if (retry && lookupOnly) return lookup().catch(()=>{throw new DraftError("pending");});
  return deliver(owner,op,retry,lookup,validate);
}

async function deliver<T>(owner:string|null,op:Mutation|Submission,retry:boolean,lookup:()=>Promise<T>,validate:(r:T)=>T) {
  checkOwner(owner);
  if (!navigator.onLine) throw new DraftError(retry?'pending':'unsaved');
  if (retry) {
    try {return await lookup();}
    catch (error) {
      // Only an explicit retry after a missing receipt may repeat the frozen body.
      if (!(error instanceof MissingReceipt)) {
        if (error instanceof DraftError && error.state==='unsaved') throw new DraftError('pending');
        throw error;
      }
    }
  }
  try {
    return validate(await request<T>(owner,op.path,{
      method:op.action==='edit'?'PUT':'POST',body:op.body,headers:{'X-Operation-Id':op.id}
    }));
  } catch (error) {
    if (error instanceof DraftError && error.state!=='pending') throw error;
    try {return await lookup();}
    catch (failure) {
      if (failure instanceof DraftError && failure.state!=='unsaved') throw failure;
      throw new DraftError('pending');
    }
  }
}

export function tripPricing(owner:string|null,tripId:number){
  return request<import('./draftPricing').TripPricing>(owner,'/trips/'+tripId+'/pricing');
}
