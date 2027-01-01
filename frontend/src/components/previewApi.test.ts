import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {confirmation,confirmPreview,preview,type Preview} from './previewApi';

const send=vi.fn();
const target={profileId:'p',tripId:42,orderId:null};
const source={...target,text:'草莓两盒'};
const data:Preview={...target,orderRevision:null,source:'PASTE',currency:'JPY',aiAvailable:false,
  originals:[{sourceKey:'k',messageId:null,text:source.text}],fragments:[],pasteEventId:'event'};
const op=confirmation(data);
const receipt={operationId:op.id,orderId:null,draftId:'draft',revision:1};
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const missing=()=>new Response(null,{status:404});
beforeEach(()=>{
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,name:'test',username:'test',roles:['AGENT']}));
  vi.stubGlobal('fetch',send);
});
afterEach(()=>{vi.unstubAllGlobals();send.mockReset();localStorage.clear();});
it('binds each paste to its event while preserving the original input for retries',async()=>{
  for(const id of ['event','event','another']){
    send.mockResolvedValueOnce(ok({pasteEventId:id})).mockResolvedValueOnce(ok({...data,pasteEventId:id}));
    await preview('1',source,id);
    const [register,read]=send.mock.calls.slice(-2);
    expect(register[1].headers.get('X-Operation-Id')).toBe(id);
    expect(JSON.parse(register[1].body)).toEqual(source);
    expect(JSON.parse(read[1].body)).toEqual({...source,pasteEventId:id});
  }
  expect(JSON.stringify(localStorage)).not.toContain(source.text);
});
it('recovers lost confirmation by the original id without resending',async()=>{
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok({receipt,evidence:data}));
  await expect(confirmPreview('1',op)).resolves.toEqual(receipt);
  expect(send.mock.calls[0][1].body).toEqual(JSON.stringify({confirmed:true,expected:data}));
  expect(send.mock.calls[1][0]).toEqual('/api/merchant/order-preview/operations/'+op.id);
  expect(send.mock.calls[1][1].body).toBeUndefined();
});
it('rechecks 404 before explicit identical retry',async()=>{
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(missing()).mockResolvedValueOnce(missing()).mockResolvedValueOnce(ok(receipt));
  await expect(confirmPreview('1',op)).rejects.toMatchObject({code:'MISSING'});
  expect(send).toHaveBeenCalledTimes(2);
  await expect(confirmPreview('1',op,true)).resolves.toEqual(receipt);
  for(const index of [0,3]){
    expect(send.mock.calls[index][1].headers.get('X-Operation-Id')).toBe(op.id);
    expect(send.mock.calls[index][1].body).toBe(op.body);
  }
});
it.each(['SOURCE_USED','FRAGMENT_USED','PREVIEW_CHANGED','OPERATION_CONFLICT','FORBIDDEN'])('stops on %s',async code=>{
  send.mockResolvedValueOnce(new Response(JSON.stringify({code,current:data}),{status:code==='FORBIDDEN'?403:409}));
  await expect(confirmPreview('1',op)).rejects.toMatchObject({code});
  expect(send).toHaveBeenCalledTimes(1);
});
it('rejects a chat preview for a different customer',async()=>{
  send.mockResolvedValueOnce(ok({...data,source:'CHAT',profileId:'another'}));
  await expect(preview('1',{...target,messageIds:[7]},'unused')).rejects.toMatchObject({code:'OPERATION_CONFLICT'});
  expect(JSON.parse(send.mock.calls[0][1].body)).toEqual({...target,messageIds:[7]});
});
