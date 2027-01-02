import {authorizedFetch,merchantWorkflows,type MerchantOrderDraft} from '../api';
import {checkOwner,DraftError,type Content,type Draft,type Summary} from './multiDraftApi';

export type TripAccount={tripId:number;accountId:number;name:string};
type Saved=MerchantOrderDraft & {revision:number;content?:Content|null};

function matches(row:Saved,account:TripAccount){
  return row.tripId===account.tripId && row.accountId===account.accountId && row.profileId==null;
}

async function rows(owner:string|null,account:TripAccount){
  checkOwner(owner);
  const list=await merchantWorkflows.drafts() as Saved[];
  checkOwner(owner);
  return list.filter(row=>matches(row,account));
}

// V94 has no profile or timestamp. Never infer either from an account label.
export async function accountDrafts(owner:string|null,account:TripAccount):Promise<Draft[]> {
  return (await rows(owner,account)).filter(row=>row.orderId==null && row.bookable).map(row=>({
    draftId:row.id,profileId:'',tripId:row.tripId,revision:row.revision,state:'DRAFT',orderId:null,
    updatedAt:'',voidReason:null,content:row.content??{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}
  }));
}

async function write<T>(owner:string|null,path:string,method:string,body:object){
  checkOwner(owner);
  const res=await authorizedFetch('/api/merchant/'+path,{method,body:JSON.stringify(body),
    signal:AbortSignal.timeout(12000)},{withJsonContentType:true,retryOnUnauthorized:false});
  checkOwner(owner);
  if(res.status===401||res.status===403)throw new DraftError('forbidden');
  if(res.status===409)throw new DraftError('conflict');
  if(res.status===400||res.status===422)throw new DraftError('unsaved');
  if(!res.ok)throw new DraftError('pending');
  const value=await res.json();
  checkOwner(owner);
  if(value.status!=='success'||!value.data)throw new DraftError('pending');
  return value.data as T;
}

export async function saveAccountDraft(owner:string|null,account:TripAccount,id:string,base:Summary|undefined,content:Content){
  const draftId=base?.draftId??id;
  const revision=base?.revision??0;
  if(!base){
    const header=await write<Saved>(owner,'trips/'+account.tripId+'/customers/order-drafts','POST',
      {requestId:id,accountId:account.accountId});
    if(header.id!==id || !matches(header,account) || header.orderId || !header.bookable)throw new DraftError('conflict');
  }
  const row=await write<Saved>(owner,'order-drafts/'+encodeURIComponent(draftId)+'/content','PUT',{revision,content});
  if(!matches(row,account)||row.id!==draftId||row.revision!==revision+1||row.orderId||!row.content)
    throw new DraftError('conflict');
  return {draftId,revision:row.revision,state:'DRAFT' as const};
}

export async function submitAccountDraft(owner:string|null,account:TripAccount,base:Summary,retry:boolean,paused:boolean){
  if(retry){
    const row=(await rows(owner,account)).find(row=>row.id===base.draftId);
    if(!row || row.revision!==base.revision)throw new DraftError('conflict');
    if(row.orderId)return;
    if(paused||!row.bookable)throw new DraftError('pending');
  }
  const order=await write<{id:number}>(owner,'order-drafts/'+encodeURIComponent(base.draftId)+'/submit','POST',
    {revision:base.revision});
  if(!Number.isSafeInteger(order.id))throw new DraftError('pending');
}
