import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {available,deliver,forget,pending,plan,read,type Snapshot} from './amendmentApi';
import type {Order} from '../api';

const send=vi.fn();
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const missing=()=>new Response('{}',{status:404});
const op={id:'manual-1',revision:4,body:'{"reason":"synthetic"}'};
const state:Snapshot={orderId:8,revision:4,tripId:9,profileId:'p',rows:[1,2].map(lineId=>({
  lineId,productId:'a',spec:'box',unit:'box',mode:'PIECE',quantity:3,allocated:lineId===1?1:0,
  shortage:lineId===1?1:0,purchaseRevision:0,priceCount:0
}))};
beforeEach(()=>{
  vi.stubGlobal('fetch',send);
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:7,name:'demo',username:'demo',roles:['AGENT']}));
});
afterEach(()=>{vi.unstubAllGlobals();send.mockReset();forget('7',8);localStorage.clear();});

it('keeps line identity and protects assigned and unavailable units in a replacement',()=>{
  const item={id:'b',name:{},specification:{'zh-CN':'new'},unit:'box',currency:'JPY',price:720};
  expect(plan(state,{1:2,2:4},[{item,key:'1',quantity:1}],'zh-CN').edits).toEqual([
    {lineId:1,quantity:2},{lineId:2,quantity:4},{productId:'b',spec:'new',price:720,quantity:1}]);
  expect(plan(state,{1:1},[],'zh-CN').error).toBe('range');
  expect(plan({...state,rows:[state.rows[1]]},{2:0},[],'zh-CN').error).toBe('empty');
  expect(plan(state,{},[{key:'1',quantity:1,item:{...item,price:null}}],'zh-CN').error).toBe('basis');
});
it('requires positive capability and the displayed order version',async()=>{
  send.mockResolvedValueOnce(ok(false)).mockResolvedValueOnce(ok(state));
  expect(await available('7',8)).toBe(false);
  await expect(read('7',{id:8,tripId:9,orderRevision:3} as Order)).rejects.toThrow('conflict');
});
it('recovers a lost response by lookup only',async()=>{
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok({orderId:8,revision:5}));
  expect(await deliver('7',8,op,'send')).toBe(5);
  expect(send.mock.calls.map(([path])=>path)).toEqual(['/api/merchant/order-amendments','/api/merchant/order-amendments/operations/manual-1']);
  expect(pending('7',8)).toBeUndefined();
});
it('checks receipts before retrying the exact same payload and key',async()=>{
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(missing()).mockResolvedValueOnce(missing())
    .mockResolvedValueOnce(ok({orderId:8,revision:5}));
  await expect(deliver('7',8,op,'send')).rejects.toThrow('missing');
  expect(sessionStorage.getItem('merchant-amend/7/8')).not.toContain('synthetic');
  await expect(deliver('7',8,{...op,id:'other'},'send')).rejects.toThrow('unknown');
  await expect(deliver('7',8,pending('7',8)!,'retry')).resolves.toBe(5);
  for(const i of [0,3]) {
    const init=send.mock.calls[i][1];
    expect(new Headers(init.headers).get('X-Operation-Id')).toBe(op.id);
    expect(init.body).toBe(op.body);
  }
});
it('does not post after an account change or replay a version conflict',async()=>{
  send.mockResolvedValueOnce(new Response('{"code":"AMENDMENT_CHANGED"}',{status:409}));
  await expect(deliver('7',8,op,'send')).rejects.toThrow('AMENDMENT_CHANGED');
  localStorage.clear();
  await expect(deliver('7',8,op,'send')).rejects.toThrow('forbidden');
  expect(send).toHaveBeenCalledTimes(1);
});
