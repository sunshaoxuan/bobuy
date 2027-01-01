import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {mutation,persist,submission,submitOrder,type Content,type Input,type Summary} from './multiDraftApi';

const send=vi.fn();
const input:Input={profileId:'p',tripId:null,content:{source:'CHAT',currency:'JPY',lines:[],
  fragments:[{fragmentId:'f',text:'sensitive request'}]}};
const base:Summary={draftId:'d',profileId:'p',revision:3,tripId:null,state:'DRAFT',updatedAt:'',orderId:null};
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const owner=(id:number)=>localStorage.setItem('bobbuy_auth_user',JSON.stringify({id,name:'test',username:'test',roles:['AGENT']}));
beforeEach(()=>{vi.stubGlobal('fetch',send);owner(1);});
afterEach(()=>{vi.restoreAllMocks();vi.unstubAllGlobals();send.mockReset();localStorage.clear();});

it('blocks offline edits and cross-account retries',async()=>{
  const op=mutation(input);
  vi.spyOn(navigator,'onLine','get').mockReturnValue(false);
  await expect(persist('1',op)).rejects.toMatchObject({state:'unsaved'});
  owner(2);
  await expect(persist('1',op,true)).rejects.toMatchObject({state:'forbidden'});
  expect(send).not.toHaveBeenCalled();
});
it('recovers an edit by original id and checks the current version without resending',async()=>{
  const op=mutation(input,base);
  const result={...base,revision:4};
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok(result)).mockResolvedValueOnce(ok(result));
  await expect(persist('1',op)).resolves.toEqual(result);
  expect(send.mock.calls.map(([url])=>url)).toEqual(['/api/merchant/multi-drafts/d',
    '/api/merchant/multi-drafts/operations/edit/'+op.id,'/api/merchant/multi-drafts/d']);
  expect(send.mock.calls[0][1].method).toBe('PUT');
  expect(send.mock.calls[1][1].body).toBeUndefined();
  expect(JSON.stringify(localStorage)).not.toContain('sensitive request');
});
it('rechecks a missing receipt before an explicit identical retry',async()=>{
  const op=mutation(input);
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(new Response(null,{status:404}))
    .mockResolvedValueOnce(new Response(null,{status:404})).mockResolvedValueOnce(ok({...base,revision:1}));
  await expect(persist('1',op)).rejects.toMatchObject({state:'pending'});
  expect(send).toHaveBeenCalledTimes(2);
  await persist('1',op,true);
  expect(send.mock.calls[1][0]).toEqual(send.mock.calls[2][0]);
  for (const i of [0,3]) {
    expect(send.mock.calls[i][1].headers.get('X-Operation-Id')).toBe(op.id);
    expect(send.mock.calls[i][1].body).toBe(JSON.stringify(input));
  }
});
it.each([[403,'forbidden'],[409,'conflict']])('stops on void rejection %s',async(status,state)=>{
  send.mockResolvedValueOnce(new Response(null,{status:Number(status)}));
  await expect(persist('1',mutation(input,base,'duplicate'))).rejects.toMatchObject({state});
  expect(send).toHaveBeenCalledTimes(1);
  expect(send.mock.calls[0][0]).toBe('/api/merchant/multi-drafts/d/void');
  expect(JSON.parse(send.mock.calls[0][1].body)).toEqual({revision:3,reason:'duplicate'});
});
it('rejects a stale receipt after another operator voids the draft',async()=>{
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok({...base,revision:4}))
    .mockResolvedValueOnce(ok({...base,revision:5,state:'VOIDED'}));
  await expect(persist('1',mutation(input,base))).rejects.toMatchObject({state:'conflict'});
});


const content:Content={
  ...input.content,fragments:[...input.content.fragments,{fragmentId:'unused',text:'hello'}],
  lines:['a','b','c'].map(draftLineId=>({draftLineId,productId:'same',fragmentIds:['f'],quantity:1,
    unit:'box',spec:'large',match:'MATCHED',pricing:'DEFAULT',unitPrice:null}))
};
const order={draftId:'d',revision:4,orderId:81001,businessId:'multi-d',lineIds:{a:1,b:2,c:3},nextActions:['CONFIRM_ORDER']};
const build=()=>submission(base,content,{unused:' greeting ',f:'already linked'});
it('requires exactly the unlinked fragment reasons and the saved revision',()=>{
  expect(()=>submission(base,content,{unused:' '})).toThrow();
  expect(()=>submission(base,content,{unused:'a'.repeat(501)})).toThrow();
  expect(JSON.parse(build().body)).toEqual({revision:3,ignoredFragments:{unused:'greeting'}});
  expect(JSON.parse(submission(base,{...content,fragments:input.content.fragments},{}).body)).toEqual({revision:3});
});
it('recovers the complete three-line submission after timeout without a second write',async()=>{
  const op=build();
  send.mockRejectedValueOnce(new DOMException('timeout','TimeoutError')).mockResolvedValueOnce(ok(order));
  await expect(submitOrder('1',op)).resolves.toEqual(order);
  expect(send.mock.calls.map(([url])=>url)).toEqual(['/api/merchant/multi-drafts/d/submit',
    '/api/merchant/multi-drafts/operations/submit/'+op.id]);
  expect(send.mock.calls[1][1].body).toBeUndefined();
});
it('retries submission explicitly with the same id and body only after receipt 404',async()=>{
  const op=build();
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(new Response(null,{status:404}))
    .mockResolvedValueOnce(new Response(null,{status:404})).mockResolvedValueOnce(ok(order));
  await expect(submitOrder('1',op)).rejects.toMatchObject({state:'pending'});
  await expect(submitOrder('1',op,true)).resolves.toEqual(order);
  for (const i of [0,3]){
    expect(send.mock.calls[i][1].headers.get('X-Operation-Id')).toBe(op.id);
    expect(send.mock.calls[i][1].body).toBe(op.body);
  }
});
it('keeps incomplete or duplicate line mappings unconfirmed',async()=>{
  send.mockResolvedValueOnce(ok({...order,lineIds:{a:1,b:2}})).mockResolvedValueOnce(ok({...order,lineIds:{a:1,b:2,c:2}}));
  await expect(submitOrder('1',build())).rejects.toMatchObject({state:'pending'});
  expect(send).toHaveBeenCalledTimes(2);
});
it.each([403,409])('does not replay submission on %s',async status=>{
  send.mockResolvedValueOnce(new Response(JSON.stringify({errorCode:'DRAFT_REVISION'}),{status}));
  await expect(submitOrder('1',build())).rejects.toMatchObject(status===403?{state:'forbidden'}:{state:'conflict',code:'DRAFT_REVISION'});
  expect(send).toHaveBeenCalledTimes(1);
});
