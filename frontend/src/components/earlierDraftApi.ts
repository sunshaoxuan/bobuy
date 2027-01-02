import {authorizedFetch,merchantWorkflows,type MerchantOrderDraft} from '../api';
import {checkOwner,DraftError,type Content} from './multiDraftApi';

export type EarlierDraft=MerchantOrderDraft & {revision?:number;content?:Content|null};
export type EarlierSave={
  action:'saveItems';tripEntry?:boolean; id:string;tripId:number;accountId?:number;profileId?:string;
  create:boolean;revision:number;content:Content;
};

async function write<T>(owner:string|null,path:string,action:'create'|'content'|'submit',body:object):Promise<T>{
  checkOwner(owner);
  const response=await authorizedFetch('/api/merchant/'+(action==='create'?'trips/'+path+'/customers/order-drafts':'order-drafts/'+encodeURIComponent(path)+'/'+action),{
    method:action==='content'?'PUT':'POST',signal:AbortSignal.timeout(12000),body:JSON.stringify(body)
  },{retryOnUnauthorized:false,withJsonContentType:true});
  checkOwner(owner);
  if(response.status===401||response.status===403)throw new DraftError('forbidden');
  if(response.status===409)throw new DraftError('conflict');
  if(response.status===400||response.status===422)throw new DraftError('unsaved');
  if(!response.ok)throw new DraftError('pending');
  const payload=await response.json();
  checkOwner(owner);
  if(payload.status!=='success'||!payload.data)throw new DraftError('pending');
  return payload.data;
}

export async function saveEarlier(owner:string|null,op:EarlierSave,created:(draft:EarlierDraft)=>void){
  checkOwner(owner);
  if(op.create){
    const header=op.tripEntry
      ? await write<EarlierDraft>(owner,String(op.tripId),'create',{requestId:op.id,accountId:op.accountId})
      : await merchantWorkflows.createDraft({id:op.id,accountId:op.accountId,tripId:op.tripId});
    checkOwner(owner);
    if(header.id!==op.id||header.tripId!==op.tripId||header.profileId!=null||header.orderId||header.accountId!==op.accountId||!header.bookable)throw new DraftError('conflict');
    created(header);
    op.create=false;
  }
  // The same revision and identical content are idempotent, even after a lost response.
  const saved=await write<EarlierDraft>(owner,op.id,'content',{revision:op.revision,content:op.content});
  if(saved.id!==op.id||saved.tripId!==op.tripId||saved.orderId||saved.revision!==op.revision+1||
    (saved.accountId??null)!==(op.accountId??null)||(saved.profileId??null)!==(op.profileId??null)||
    !saved.content||saved.content.lines.length!==op.content.lines.length)throw new DraftError('conflict');
  return saved;
}

export async function submitEarlier(owner:string|null,draft:EarlierDraft,retry:boolean,lookupOnly=false){
  checkOwner(owner);
  if(retry){
    const record:EarlierDraft|undefined=(await merchantWorkflows.drafts()).find(d=>d.id===draft.id);
    checkOwner(owner);
    if(!record||record.revision!==draft.revision||record.tripId!==draft.tripId||
       (record.accountId??null)!==(draft.accountId??null)||(record.profileId??null)!==(draft.profileId??null))throw new DraftError('conflict');
    if(record.orderId)return;
    if(lookupOnly)throw new DraftError('pending');
    if(!record.bookable)throw new DraftError('forbidden');
  }
  const result=await write<{id:number}>(owner,draft.id,'submit',{revision:draft.revision});
  if(!Number.isSafeInteger(result.id))throw new DraftError('pending');
}
