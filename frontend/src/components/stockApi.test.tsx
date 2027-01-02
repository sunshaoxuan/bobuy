import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {fireEvent,render,screen} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import {StockOrderControl} from './StockWorkspace';
import {receive,assign,saveStock,listStock,type Entry,type Admission} from './stockApi';
import type {Unit} from './requestApi';

const send=vi.fn();
const units=[1,2,3].map(i=>({requestUnitId:'r'+i,revision:1,productId:'sku',saleUnit:'box'} as Unit));
const key={stockUnitId:'s1',revision:2};
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const source={product:{id:'sku',name:{},unit:'box',currency:'JPY',price:900},spec:'1L',
  purchasedAt:'2025-01-01T12:00:00+09:00',pieces:[{originalCost:'400'},{originalCost:null}],weighted:false};

beforeEach(()=>{
  vi.stubGlobal('fetch',send);
  localStorage.setItem('bobbuy_locale','en-US');
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,username:'a',name:'a',roles:['AGENT']}));
});
afterEach(()=>{vi.unstubAllGlobals();send.mockReset();localStorage.clear();});
it('preserves request order, partial, surplus, independent and existing stock without a trip',()=>{
  const op=receive([...units].reverse(),source);
  expect(op.matches).toEqual([units[2],units[1]]);
  expect(JSON.parse(op.body).purchase).toMatchObject({tripId:null,purchasedAt:'2025-01-01T03:00:00.000Z',
    lines:[{pieces:source.pieces,item:{unit:'box',spec:'1L',currency:'JPY',mode:'PIECE'}}]});
  expect(receive([units[0]],source).matches).toHaveLength(1);
  expect(JSON.parse(receive([],source).body).requests).toEqual([]);
  expect(JSON.parse(receive([units[0]],[key]).body)).toEqual({existing:[key],requests:[{requestUnitId:'r1',revision:1}]});
});
it('recovers the assignment by original key and returns the restored request state',async()=>{
  const op=assign(key,null,'release');
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok({units:[{...key,revision:3}],requests:{state:'PENDING',units:[]}}));
  expect((await saveStock('1',op,false)).requests?.state).toBe('PENDING');
  expect(send.mock.calls[0][1].headers.get('X-Operation-Id')).toBe(op.id);
  expect(send.mock.calls[1][0]).toBe('/api/merchant/stock/operations/assign/'+op.id);
});
it('reads a membership page and never replays conflicts',async()=>{
  send.mockResolvedValueOnce(ok([])).mockResolvedValueOnce(new Response(null,{status:409}));
  await listStock('1','p',100,7);
  expect(send.mock.calls[0][0]).toBe('/api/merchant/stock?offset=100&profileId=p&tripId=7');
  await expect(saveStock('1',receive(units,[key]),false)).rejects.toMatchObject({kind:'conflict'});
  expect(send).toHaveBeenCalledTimes(2);
});
it('hides order controls without admission and requires an eligible unit and versioned target for returns',()=>{
  const confirm=vi.fn();
  const target={orderId:1,lineId:2,orderRevision:3,revision:4};
  const view=(action?:Admission['action'],profileId:string|null=null)=><I18nProvider>
    <StockOrderControl locked={false} admission={action?{tripId:7,profileId:'p',target,action}:undefined}
      entries={[{profileId,stock:{unit:key,state:action==='ADD'?'AVAILABLE':'ALLOCATED',orderId:1,lineId:2}} as Entry]}
      onConfirm={confirm}/></I18nProvider>;
  const {rerender}=render(view());
  expect(screen.queryByRole('button')).toBeNull();
  rerender(view('RETURN_PUBLIC','p'));
  expect(screen.queryByRole('button')).toBeNull();
  for(const action of ['ADD','KEEP_FOR_CUSTOMER','RETURN_PUBLIC'] as const) {
    rerender(view(action));
    fireEvent.change(screen.getByRole('textbox'),{target:{value:'test'}});
    fireEvent.click(screen.getByRole('button'));
    expect(JSON.parse(confirm.mock.calls[confirm.mock.calls.length-1][0].body)).toEqual({tripId:7,profileId:'p',target,action,units:[key],reason:'test'});
  }
  expect(send).not.toHaveBeenCalled();
});
