import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {listUnits,operation,submit} from './requestApi';

const send=vi.fn();
const input={productId:'SKU1',quantity:3,saleUnit:'box',requestedAt:null,evidence:'private note'};
const units=[1,2,3].map(n=>({requestUnitId:'item'+n,revision:1}));
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const status=(code:number)=>new Response(null,{status:code});
function owner(id:number) {
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id,username:'a',name:'a',roles:['AGENT']}));
}
beforeEach(()=>{vi.stubGlobal('fetch',send);owner(1);});
afterEach(()=>{vi.unstubAllGlobals();send.mockReset();localStorage.clear();});

it('resolves lost create response by id, without trip, customer or invented request date',async()=>{
  const op=operation(input);
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok({units,state:'PENDING'}));
  expect((await submit('1',op)).units).toHaveLength(3);
  expect(send.mock.calls.map(([url])=>url)).toEqual(['/api/merchant/requests','/api/merchant/requests/operations/create/'+op.id]);
  expect(JSON.parse(send.mock.calls[0][1].body)).toEqual(input);
  expect(JSON.stringify(localStorage)).not.toContain('private note');
});

it('rechecks missing receipt and retries one of three with original key, version and body',async()=>{
  const op=operation({action:'START',units:[units[1]]});
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(status(404)).mockResolvedValueOnce(status(404))
    .mockResolvedValueOnce(ok({state:'ACTIVE',units:[{...units[1],revision:2}]}));
  await expect(submit('1',op)).rejects.toMatchObject({kind:'missing'});
  await submit('1',op,true);
  expect(send.mock.calls[1][0]).toEqual(send.mock.calls[2][0]);
  for(const i of [0,3]) {
    const [url,init]=send.mock.calls[i];
    expect(url).toBe('/api/merchant/requests/changes');
    expect(init.headers.get('X-Operation-Id')).toBe(op.id);
    expect(JSON.parse(init.body)).toEqual({action:'START',units:[units[1]]});
  }
});

it('reports contested unit and never replays a rejected operation or crosses owners',async()=>{
  const op=operation({action:'CANCEL',units,reason:'duplicate'});
  send.mockResolvedValueOnce(new Response(JSON.stringify({errorCode:'REQUEST_CONFLICT',message:'item2'}),{status:409}))
    .mockResolvedValueOnce(status(403));
  await expect(submit('1',op)).rejects.toMatchObject({kind:'conflict',unit:'item2'});
  await expect(submit('1',op)).rejects.toMatchObject({kind:'forbidden'});
  owner(2);
  await expect(submit('1',op,true)).rejects.toMatchObject({kind:'forbidden'});
  expect(send).toHaveBeenCalledTimes(2);
});

it('rejects mismatched receipt and filters pages by state and customer',async()=>{
  const op=operation({action:'RETURN',units:[units[0]],reason:'mistake'});
  send.mockResolvedValueOnce(ok({state:'PENDING',units:[{...units[1],revision:2}]})).mockResolvedValueOnce(ok([]));
  await expect(submit('1',op,true)).rejects.toMatchObject({kind:'pending'});
  await listUnits('1','ACTIVE','customer',100);
  expect(send.mock.calls[1][0]).toBe('/api/merchant/requests?state=ACTIVE&offset=100&profileId=customer');
});
