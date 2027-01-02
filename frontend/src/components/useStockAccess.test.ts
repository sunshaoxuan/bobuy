import {act,renderHook,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import type {TripView} from '../api';
import {checkedAccess,useStockAccess} from './useStockAccess';
import {saveOrderStock,withdrawOperation,unitOperation,type LineScope} from './stockOrderApi';

const send=vi.fn();
const target={orderId:5,lineId:2,orderRevision:3,revision:1};
const line:LineScope={tripId:7,profileId:'p',target,withdrawable:1,units:[],destinations:[]};
const grant={owner:'1',tripId:7,entryProfiles:['p'],lines:[line]};
const view={trip:{id:7},members:['p'],entries:[{profileId:'p',order:{id:5,tripId:7,orderRevision:3,lines:[{id:2}]}}]} as TripView;
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
beforeEach(()=>{
  vi.stubGlobal('fetch',send);
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,username:'a',name:'a',roles:['AGENT']}));
});
afterEach(()=>{vi.unstubAllGlobals();send.mockReset();localStorage.clear();});

it('rejects wrong scope, unexpected member, invalid line data and stale versions',()=>{
  for(const invalid of [{owner:'2'},{tripId:8},{entryProfiles:['q']},{lines:[{...line,units:null}]}])
    expect(()=>checkedAccess({...grant,...invalid} as typeof grant,'1',view)).toThrow();
  const stale={...line,target:{...target,orderRevision:2}};
  expect(checkedAccess({...grant,lines:[stale]},'1',view).lines).toHaveLength(0);
});
it('loads on demand, retires prior grants and ignores late responses after failure',async()=>{
  let resolve!:(r:Response)=>void;
  const slow=new Promise<Response>(done=>{resolve=done;});
  send.mockResolvedValueOnce(ok(grant)).mockReturnValueOnce(slow).mockResolvedValueOnce(new Response(null,{status:403}));
  const {result,rerender}=renderHook(({snapshot}:{snapshot?:TripView})=>useStockAccess('1',7,snapshot),{initialProps:{snapshot:undefined as TripView|undefined}});
  expect(send).not.toHaveBeenCalled();
  rerender({snapshot:view});
  await waitFor(()=>expect(result.current).toEqual(grant));
  expect(send.mock.calls[0][0]).toBe('/api/merchant/stock/trips/7/access');
  rerender({snapshot:{...view}});
  expect(result.current).toBeUndefined();
  rerender({snapshot:{...view}});
  await act(async()=>resolve(ok(grant)));
  expect(result.current).toBeUndefined();
  expect(send).toHaveBeenCalledTimes(3);
});
it('may look up but never repeat a pending withdrawal or move after revocation',async()=>{
  const entry={profileId:null,stock:{state:'ALLOCATED',orderId:5,lineId:2,allocationId:'a',
    unit:{stockUnitId:'s',revision:1}}} as LineScope['units'][number]['entry'];
  const op=unitOperation({...line,units:[{entry,actions:['RETURN_PUBLIC']}]},entry,'RETURN_PUBLIC','wrong');
  for(const cmd of [withdrawOperation(line,1,'missing',''),op]){
    send.mockResolvedValueOnce(new Response(null,{status:404}));
    await expect(saveOrderStock('1',cmd,true,()=>false)).rejects.toMatchObject({kind:'forbidden'});
  }
  expect(send.mock.calls.map(([,init])=>init.method)).toEqual([undefined,undefined]);
});

it('previews the matched line quantity without treating the withdrawable balance as the order size',()=>{
  const order=view.entries[0].order;
  const row={...order.lines[0],quantity:5};
  const snapshot=(lines:typeof order.lines)=>({...view,entries:[{...view.entries[0],order:{...order,lines}}]});
  expect(checkedAccess(grant,'1',snapshot([row])).lines[0]).toMatchObject({
    orderLine:{quantity:5},withdrawable:1,lastUnit:false
  });
  const last={...row,quantity:1};
  expect(checkedAccess(grant,'1',snapshot([last])).lines[0].lastUnit).toBe(true);
  expect(checkedAccess(grant,'1',snapshot([last,{...last,id:9}])).lines[0].lastUnit).toBe(false);
  expect(checkedAccess(grant,'1',snapshot([{...row,id:9}])).lines).toHaveLength(0);
});
