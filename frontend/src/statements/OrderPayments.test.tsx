import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { authorizedFetch } from '../api';
import Orders from '../pages/Orders';
import { UserRoleProvider } from '../context/UserRoleContext';
import { I18nProvider } from '../i18n';

vi.mock('../components/MerchantDraftPanel',()=>({default:()=>null}));
vi.mock('../components/OrderReassignmentForm',()=>({default:()=>null}));
vi.mock('../components/PriceDesk',()=>({default:()=>null}));
vi.mock('antd',async()=>({...await vi.importActual<typeof import('antd')>('antd'),Select:()=>null,Table:()=>null,
  Collapse:({items}:{items:{key:string;children:React.ReactNode}[]})=>
    items.map(i=><div key={i.key} data-testid={i.key}>{i.children}</div>)}));
vi.mock('../api',()=>({authorizedFetch:vi.fn(),api:{
  trips:async()=>[{id:7,agentId:1000,deliveryDate:'2027-01-01',status:'PUBLISHED'}],
  orders:async()=>[8,9].map(id=>({id,tripId:7,status:'DELIVERED',businessId:'A'+id,
    merchantCustomerAlias:'Kato',paymentStatus:'UNPAID',lines:[]}))
}}));
const send=vi.mocked(authorizedFetch);
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const view=()=>render(<I18nProvider><UserRoleProvider><Orders/></UserRoleProvider></I18nProvider>);
function summary(all:boolean,paid:boolean) {
  const bill={statementId:'b',profileId:'p',issuedAt:'2027-01-01',state:paid?'SETTLED':'PARTIAL',
    outstanding:paid?0:1625,shares:[{orderId:8,tripId:7,allocationId:'a'}],payments:[]};
  return {merchantId:1000,profileId:all?'p':null,tripIds:all?[]:[7],asOf:'2027-01-01',quantities:{},
    storePaid:[],purchases:[],tickets:[],pendingRequests:[],recordings:[],
    lines:[8,9].map(orderId=>({orderId,tripId:7,profileId:'p',shortage:0,ordered:1,allocated:[orderId===8?'a':'c']})),
    statements:{currency:'JPY',bills:[bill],unsettled:paid?[]:['b'],unbilledAllocations:['c'],ordersWithoutStatement:[9]}};
}
beforeEach(()=>{
  vi.stubEnv('VITE_PROCUREMENT_SUMMARY','true');
  localStorage.setItem('bobbuy_test_role','AGENT');
  localStorage.setItem('bobbuy_locale','en-US');
});
afterEach(()=>{cleanup();vi.unstubAllEnvs();localStorage.clear();send.mockReset();});

it('shows the actual settlement after closing the drawer even when the old order is UNPAID',async()=>{
  let paid=false;
  send.mockImplementation(async url=>{
    if(url.endsWith('customer-profiles')) return ok([{alias:'Kato',profileNumber:'21',id:'p'}]);
    if(url.includes('summary?')) return ok(summary(url.endsWith('profileId=p'),paid));
    if(url.includes('/payments/')){
      paid=true;
      return ok({operationId:url.split('/').pop(),profile:'p',statementId:'b',balance:{version:2,yen:0}});
    }
    if(url.endsWith('/p/b')) return ok({statementId:'b',received:paid?3625:2000,outstanding:paid?0:1625,
      carriedForward:false,current:{version:paid?2:1,yen:paid?0:-1625},payments:[],
      snapshot:{merchantId:1000,profileId:'p',currency:'JPY',previous:{version:0,yen:0},goodsYen:3625,
        shares:[{yen:3625}],service:{source:'SERVICE',finalYen:0},freight:[],
        amounts:{total:3625,due:3625,net:2000,opening:0,closing:-1625,creditUsed:0,debtAdded:0}}});
    throw Error(url);
  });
  view();
  fireEvent.click((await screen.findAllByText('Settle account'))[0]);
  fireEvent.click(await screen.findByRole('button',{name:/Partially paid/}));
  fireEvent.change(await screen.findByRole('textbox'),{target:{value:'1625'}});
  fireEvent.click(screen.getByText('Review amounts'));
  fireEvent.click(screen.getByText('Record payment'));
  await screen.findByText(/Payment history · ¥3,625/);
  fireEvent.click(screen.getByText('Close'));
  const row=screen.getByTestId('A8');
  expect(row).not.toHaveTextContent('Unpaid');
  await waitFor(()=>expect(row).toHaveTextContent('Settled'));
  expect(screen.getByTestId('A9')).toHaveTextContent('Unbilled');
  expect(send.mock.calls.filter(([url])=>url.endsWith('summary?tripIds=7'))).toHaveLength(2);
});

it('distinguishes incomplete coverage, cross-trip evidence and legacy orders in a single read',async()=>{
  const data=summary(false,true);
  data.lines[0].ordered=2;
  data.lines[0].allocated.push('b');
  data.statements.unbilledAllocations.push('b');
  data.statements.bills.push({...data.statements.bills[0],statementId:'cross',state:'CROSS_TRIP',
    shares:[{orderId:9,tripId:7,allocationId:'c'}]});
  data.statements.unbilledAllocations=['b'];
  send.mockResolvedValueOnce(ok(data));
  view();
  expect(await screen.findByText(/Only some items billed/)).toHaveTextContent('Some items paid in full');
  expect(screen.getByTestId('A9')).toHaveTextContent('View by customer');
  expect(screen.queryByText('Settled')).toBeNull();
  expect(send).toHaveBeenCalledTimes(1);
});

it('keeps legacy status separate and withholds inconsistent customer evidence',async()=>{
  const data=summary(false,true);
  data.statements.bills[0].profileId='someone-else';
  const legacy={...data.lines[1],shortage:null,allocated:[]};
  send.mockResolvedValueOnce(ok({...data,lines:[data.lines[0],legacy]}));
  view();
  expect(await screen.findByText('Legacy order payment')).toBeVisible();
  expect(screen.getByTestId('A9')).toHaveTextContent('Unpaid');
  expect(screen.getByTestId('A8')).toHaveTextContent('Unverified');
  expect(screen.queryByText('Settled')).toBeNull();
});

it('does not request or display settlement data for a customer',async()=>{
  localStorage.setItem('bobbuy_test_role','CUSTOMER');
  view();
  expect(await screen.findByTestId('A8')).toHaveTextContent('Payment Status');
  expect(send).not.toHaveBeenCalled();
  expect(screen.queryByText('Settle account')).toBeNull();
});
