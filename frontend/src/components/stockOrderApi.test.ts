import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {entryOperation,previewStock,saveOrderStock,unitOperation,withdrawOperation,type LineScope} from './stockOrderApi';

const send=vi.fn();
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const unit={stockUnitId:'s1',revision:3};
const target={orderId:12,lineId:4,orderRevision:3,revision:2};
const scope:LineScope={tripId:7,profileId:'a',target,withdrawable:2,
  units:[{entry:{profileId:null,stock:{unit,state:'ALLOCATED',orderId:12,lineId:4,allocationId:'a1'}} as LineScope['units'][number]['entry'],
    actions:['KEEP_FOR_CUSTOMER','RETURN_PUBLIC','RETURN_STORE','PUBLIC','TRANSFER']}],
  destinations:[{profileId:'b',target:{...target,orderId:13}}]};
const entry=scope.units[0].entry;
beforeEach(()=>{
  vi.stubGlobal('fetch',send);
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,username:'a',name:'a',roles:['AGENT']}));
});
afterEach(()=>{vi.unstubAllGlobals();send.mockReset();localStorage.clear();});

it.each(['KEEP_FOR_CUSTOMER','RETURN_PUBLIC'] as const)('moves one allocated unit: %s',async action=>{
  const op=unitOperation(scope,entry,action,'reason');
  send.mockResolvedValueOnce(ok({units:[{...unit,revision:4}]}));
  await saveOrderStock('1',op);
  expect(send.mock.calls[0][0]).toBe('/api/merchant/stock/move');
  expect(JSON.parse(op.body)).toEqual({tripId:7,profileId:'a',target,units:[unit],action,reason:'reason'});
});
it('withdraws only unbought quantity and checks the request receipt on response loss',async()=>{
  expect(()=>withdrawOperation(scope,3,'note','')).toThrow();
  const op=withdrawOperation(scope,1,'note','');
  expect(JSON.parse(op.body)).toEqual({source:{orderId:12,lineId:4},orderRevision:3,quantity:1,evidence:'note',requestedAt:null});
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok({state:'PENDING',units:[{requestUnitId:'r',revision:1}]}));
  await saveOrderStock('1',op);
  expect(send.mock.calls.map(c=>c[0])).toEqual(['/api/merchant/stock/withdraw','/api/merchant/requests/operations/withdraw/'+op.id]);
});
it.each(['RETURN_STORE','PUBLIC','TRANSFER','CORRECTION'] as const)('checks disposition identity: %s',async action=>{
  const source:LineScope=action==='CORRECTION'?{...scope,units:[{entry,actions:['CORRECTION']}]}:scope;
  const dest=action==='TRANSFER'?scope.destinations[0].target:undefined;
  const op=unitOperation(source,entry,action,'note',dest);
  expect(JSON.parse(op.body)).toEqual({source:target,unit,allocationId:'a1',action,reason:'note',destination:dest});
  send.mockResolvedValueOnce(ok({operationId:op.id,unit,action,allocationId:'a1',destinationAllocationId:'a2'}));
  await saveOrderStock('1',op);
  expect(send.mock.calls[0][0]).toBe('/api/merchant/stock/dispositions');
});
it('rejects unapproved correction and ambiguous transfer',()=>{
  expect(()=>unitOperation(scope,entry,'CORRECTION','x')).toThrow();
  expect(()=>unitOperation(scope,entry,'TRANSFER','x')).toThrow();
});
it('previews only checked stock and confirms the exact response once, with same-key recovery',async()=>{
  const selection={tripId:7,profileId:'a',units:[unit]};
  const preview={selection,matchedCount:0,addedCount:1,createOrder:true,rows:[{unit,productId:'sku',spec:'1L',saleUnit:'box',price:400}]};
  send.mockResolvedValueOnce(ok(preview)).mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok({
    orderIds:[13],units:[{...unit,revision:4}],matchedCount:0,addedCount:1}));
  const op=entryOperation(await previewStock('1',selection));
  expect(send).toHaveBeenCalledTimes(1);
  expect(await saveOrderStock('1',op)).toEqual([13]);
  expect(send.mock.calls.map(c=>c[0])).toEqual(['entry/preview','entry/confirm','operations/entry/'+op.id].map(p=>'/api/merchant/stock/'+p));
  expect(send.mock.calls[1][1].body).toBe(JSON.stringify(preview));
  expect(send.mock.calls[1][1].headers.get('X-Operation-Id')).toBe(op.id);
});
