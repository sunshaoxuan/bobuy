import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {fireEvent,render,screen,within,waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import type {Order} from '../api';
import MerchantAmendment from './MerchantAmendment';

const key='merchant-amend/7/8';
const marker=JSON.stringify({id:'lost-1',revision:3});
const send=vi.fn();
const refresh=vi.fn(async()=>{});
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const order={id:8,businessId:'BB-8',tripId:9,orderRevision:4,lines:[{id:12,skuId:'a',itemName:'草莓',quantity:5}]} as Order;
let revision=4;
beforeEach(()=>{
  revision=4;
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:7,name:'demo',username:'demo',roles:['AGENT']}));
  sessionStorage.setItem(key,marker);
  vi.stubGlobal('fetch',send);
  Element.prototype.scrollTo=Element.prototype.scroll;
  send.mockImplementation(async(path:string)=>{
    if(path.endsWith('/capability'))return ok(true);
    if(path.endsWith('/operations/lost-1'))return new Response('{}',{status:404});
    return ok({orderId:8,profileId:'customer',tripId:9,revision,rows:[
      {lineId:12,productId:'a',quantity:5,unit:'盒',spec:'250 g',allocated:1,shortage:0}]});
  });
});
afterEach(()=>{
  expect(send.mock.calls.every(([,init])=>!init.method||init.method==='GET')).toBe(true);
  Reflect.deleteProperty(Element.prototype,'scrollTo');
  vi.restoreAllMocks();vi.unstubAllGlobals();send.mockReset();refresh.mockClear();
  localStorage.clear();sessionStorage.clear();
});

async function recover(){
  const ui=render(<I18nProvider><MerchantAmendment label="草莓 · 2" order={order} refresh={refresh}/></I18nProvider>);
  fireEvent.click(screen.getByRole('button',{name:'查询回执'}));
  const drawer=within(await screen.findByRole('dialog'));
  fireEvent.click(drawer.getByRole('button',{name:'查询回执'}));
  const reload=await drawer.findByRole('button',{name:'重新读取'});
  expect(drawer.getByText('草莓 · 2')).toBeInTheDocument();
  expect(drawer.queryByText(/BB-8/)).toBeNull();
  expect(drawer.queryByRole('button',{name:'原号重试'})).toBeNull();
  return {drawer,reload,ui};
}

it.each([3,4])('resumes only from validated current lines for pending revision %i',async base=>{
  sessionStorage.setItem(key,JSON.stringify({id:'lost-1',revision:base}));
  const saved=sessionStorage.getItem(key);
  const {drawer,reload,ui}=await recover();
  expect(sessionStorage.getItem(key)).toBe(saved);
  fireEvent.click(reload);
  expect(await drawer.findByDisplayValue('5')).toBeInTheDocument();
  expect(drawer.getByRole('button',{name:'核对变更'})).toBeDisabled();
  expect(sessionStorage.getItem(key)).toBeNull();
  ui.unmount();
  render(<I18nProvider><MerchantAmendment label="草莓 · 2" order={order} refresh={refresh}/></I18nProvider>);
  expect(await screen.findByRole('button',{name:'调整未购商品'})).toBeInTheDocument();
});

it('keeps the marker on a stale list, failed reads and replacement operations',async()=>{
  revision=5;
  const {reload,drawer}=await recover();
  fireEvent.click(reload);
  await waitFor(()=>expect(refresh).toHaveBeenCalledTimes(1));
  expect(sessionStorage.getItem(key)).toBe(marker);
  revision=4;
  send.mockRejectedValueOnce(new Error('offline'));
  fireEvent.click(await drawer.findByRole('button',{name:'重新读取'}));
  const again=await drawer.findByRole('button',{name:'重新读取'});
  expect(sessionStorage.getItem(key)).toBe(marker);
  const newer=JSON.stringify({id:'other',revision:4});
  sessionStorage.setItem(key,newer);
  fireEvent.click(again);
  await waitFor(()=>expect(drawer.queryByRole('button',{name:'重新读取'})).toBeNull());
  expect(sessionStorage.getItem(key)).toBe(newer);
});
