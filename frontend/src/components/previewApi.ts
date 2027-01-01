import {authorizedFetch,refreshAuthSession,type ChatConversationSlice} from '../api';
import {checkOwner} from './multiDraftApi';
import type {ProductChoice} from './merchantProductLookup';

export type Target={profileId:string;tripId:number|null;orderId:number|null};
export type Source=Target & ({text:string}|{messageIds:number[]});
export type Preview=Target & {
  source:'CHAT'|'PASTE';pasteEventId:string|null;orderRevision:number|null;currency:string;aiAvailable:boolean;
  originals:{messageId:number|null;sourceKey:string;text:string}[];
  fragments:{fragmentId:string;text:string;action:string;review:string|null;candidates:ProductChoice[];
    changes:{productId:string;original:number;before:number;after:number;purchased:number;remaining:number;deltaFromOriginal:number}[]}[];
};
export type Receipt={operationId:string;draftId:string|null;orderId:number|null;revision:number};
export class PreviewError extends Error {
  constructor(readonly code:string,readonly current?:Preview){super(code);}
}
const root='/api/merchant/order-preview';
async function request<T>(owner:string|null,url:string,body?:string,id?:string):Promise<T>{
  checkOwner(owner);
  const response=await authorizedFetch(url,{cache:'no-store',signal:AbortSignal.timeout(20000),
    method:body?'POST':'GET',body,headers:id?{'X-Operation-Id':id}:{}},
    {withJsonContentType:!!body,retryOnUnauthorized:false});
  checkOwner(owner);
  if(response.status===401){
    await refreshAuthSession();
    checkOwner(owner);
    throw new PreviewError('AUTH');
  }
  if(response.status===403)throw new PreviewError('FORBIDDEN');
  if(response.status===404)throw new PreviewError('MISSING');
  if(response.status===409){
    const data=await response.json().catch(()=>({}));
    throw new PreviewError(data.code||'CONFLICT',data.current);
  }
  if(response.status===400||response.status===422)throw new PreviewError('INVALID');
  if(!response.ok)throw new PreviewError('NETWORK');
  const payload=await response.json();
  checkOwner(owner);
  if(payload.status!=='success'||!payload.data)throw new PreviewError('NETWORK');
  return payload.data;
}

export function matches(p:Preview,target:Target){
  return p.profileId===target.profileId && (p.tripId??null)===target.tripId && (p.orderId??null)===target.orderId;
}

export async function preview(owner:string|null,source:Source,eventId:string){
  let body=JSON.stringify(source);
  if('text' in source){
    const event=await request<{pasteEventId:string}>(owner,root+'/paste-events',body,eventId);
    if(event.pasteEventId!==eventId)throw new PreviewError('OPERATION_CONFLICT');
    body=JSON.stringify({...source,pasteEventId:event.pasteEventId});
  }
  const result=await request<Preview>(owner,root,body);
  if(!matches(result,source)||('text' in source?result.pasteEventId!==eventId:
    result.source!=='CHAT'||result.originals.map(o=>o.messageId).join()!==source.messageIds.join()))
    throw new PreviewError('OPERATION_CONFLICT');
  return result;
}

export function confirmation(expected:Preview){
  return {id:crypto.randomUUID(),expected,body:JSON.stringify({confirmed:true,expected})};
}
export type Confirmation=ReturnType<typeof confirmation>;

export async function confirmPreview(owner:string|null,op:Confirmation,retry=false){
  const validate=(r:Receipt)=>{
    if(r.operationId!==op.id||!Number.isSafeInteger(r.revision)||
      (op.expected.orderId!=null?r.orderId!==op.expected.orderId||!!r.draftId:!r.draftId||r.orderId!=null))
      throw new PreviewError('NETWORK');
    return r;
  };
  const lookup=async()=>validate((await request<{receipt:Receipt}>(owner,root+'/operations/'+op.id)).receipt);
  if(retry){
    try{return await lookup();}
    catch(e){if(!(e instanceof PreviewError && e.code==='MISSING'))throw e;}
  }
  try{return validate(await request<Receipt>(owner,root+'/confirm',op.body,op.id));}
  catch(e){
    if(e instanceof PreviewError && !['NETWORK','AUTH','MISSING'].includes(e.code))throw e;
    return lookup();
  }
}

export function chatPage(owner:string|null,path:string,beforeId?:number){
  return request<ChatConversationSlice>(owner,'/api/chat/'+path+(path.includes('?')?'&':'?')+'limit=50'+
    (beforeId?'&beforeId='+beforeId:''));
}
