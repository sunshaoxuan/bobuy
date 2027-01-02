import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { authorizedFetch, type Order, type Trip, type MerchantProfile } from '../api';
import { I18nProvider } from '../i18n';
import SettlementPanel, { SettlementEntry } from './SettlementHost';
import type { OpenSettlement } from '../procurementSummary/api';
import { UserRoleProvider } from '../context/UserRoleContext';

vi.mock('antd',async()=>({...await vi.importActual<typeof import('antd')>('antd'),
  Select:({onChange}:{onChange:(value:string)=>void})=><button onClick={()=>onChange('other')}>Switch profile</button>}));
vi.mock('../api',()=>({authorizedFetch:vi.fn()}));
const api = vi.mocked(authorizedFetch);
const profile = {id:'p',alias:'Kato',profileNumber:'21'} as MerchantProfile;
const trip = {id:7,agentId:1000,deliveryDate:'2027-01-01'} as Trip;
const order = {id:8,tripId:7,businessId:'A08',merchantCustomerAlias:'Kato'} as Order;
const ok = (data:unknown)=>new Response(JSON.stringify({status:'success',data}));
const bill = {statementId:'bill',profileId:'p',issuedAt:'2027-01-01',state:'PARTIAL',outstanding:1625,
  shares:[{tripId:7,orderId:8}],payments:[]};
const summary = (all:boolean)=>({merchantId:1000,tripIds:all?[]:[7],profileId:all?'p':null,
  asOf:'2027-01-01',lines:[{orderId:8,tripId:7,profileId:'p'}],recordings:[],quantities:{},purchases:[],
  storePaid:[],tickets:[],pendingRequests:[],statements:{currency:'JPY',bills:[bill],unsettled:['bill'],
    ordersWithoutStatement:[],unbilledAllocations:[]}});
const snapshot = {merchantId:1000,profileId:'p',currency:'JPY',previous:{version:0,yen:0},goodsYen:3625,
  shares:[{yen:1590},{yen:2035}],service:{source:'SERVICE',finalYen:0},freight:[],
  amounts:{total:3625,due:3625,net:2000,opening:0,closing:-1625,creditUsed:0,debtAdded:0}};
const view = (customer=false)=><I18nProvider><UserRoleProvider>
  {customer ? <SettlementEntry profile={profile}/> : <SettlementEntry order={order} trip={trip}/>}
</UserRoleProvider></I18nProvider>;

beforeEach(()=>{
  vi.stubEnv('VITE_PROCUREMENT_SUMMARY','true');
  localStorage.setItem('bobbuy_test_role','AGENT');
  localStorage.setItem('bobbuy_locale','en-US');
});
afterEach(()=>{cleanup();vi.unstubAllEnvs();localStorage.clear();api.mockReset();});

it('keeps disabled and customer sessions out and refuses ambiguous order ownership',async()=>{
  vi.stubEnv('VITE_PROCUREMENT_SUMMARY','false');
  render(view()); expect(screen.queryByRole('button')).toBeNull(); cleanup();
  vi.stubEnv('VITE_PROCUREMENT_SUMMARY','true');
  localStorage.setItem('bobbuy_test_role','CUSTOMER');
  render(view(true)); expect(screen.queryByRole('button')).toBeNull(); cleanup();
  localStorage.setItem('bobbuy_test_role','AGENT');
  const data = summary(false);
  data.lines.push({...data.lines[0],profileId:'other'});
  api.mockResolvedValueOnce(ok(data));
  render(view());
  fireEvent.click(screen.getByText('Settle account'));
  expect(await screen.findByText(/Access denied/)).toBeVisible();
  expect(api).toHaveBeenCalledTimes(1);
});

function dashboard(received:number, id=7, owner='p') {
  const data=summary(false);
  return {...data,tripIds:[id],lines:[],statements:{...data.statements,received,outstanding:3625-received,
    bills:[{...bill,profileId:owner,shares:[{tripId:id,orderId:8,allocationId:"a"}],received,outstanding:3625-received}]}};
}

it.each(['order','dashboard'])('%s collects the remainder and reverses against the original ledger',async(entry)=>{
  const payments = [{netYen:2000,ledgerId:11,method:'CASH',occurredAt:'2027-01-01'}];
  let version=1, received=2000;
  const posts:Record<string,unknown>[]=[];
  api.mockImplementation(async(url,init)=>{
    if (url.endsWith('customer-profiles')) return ok([profile]);
    if (url.includes('summary?')) return ok(entry==='dashboard'?dashboard(received):summary(url.endsWith('profileId=p')));
    if (url.includes('/payments/')) {
      const body = JSON.parse(String(init?.body));
      posts.push(body);
      const netYen=body.payment.kind==='RECEIVE'?1625:-2000;
      received+=netYen; version++;
      payments.push({...body.payment,netYen,ledgerId:10+version,occurredAt:'2027-01-02'});
      return ok({operationId:url.split('/').pop(),profile:'p',statementId:'bill',balance:{yen:received-3625,version}});
    }
    if (url.endsWith('/p/bill')) return ok({statementId:'bill',snapshot,received,outstanding:3625-received,
      current:{version,yen:received-3625},payments,carriedForward:false});
    throw Error(url);
  });
  if (entry==='dashboard') {
    render(<I18nProvider><UserRoleProvider><SettlementPanel trip={trip}/></UserRoleProvider></I18nProvider>);
    fireEvent.click((await screen.findAllByText(/Partially paid/))[0].closest('summary')!);
    fireEvent.click((await screen.findAllByText('Settle account'))[0]);
  } else {
    render(view());
    fireEvent.click(screen.getByText('Settle account'));
    fireEvent.click(await screen.findByText(/Partially paid/));
  }
  fireEvent.change(await screen.findByRole('textbox'),{target:{value:'1625'}});
  fireEvent.click(screen.getByText('Review amounts'));
  fireEvent.click(screen.getByText('Record payment'));
  expect(await screen.findByText(/Payment history · ¥3,625/)).toBeVisible();
  if (entry==='dashboard') await waitFor(()=>expect(document.querySelector('.e2-metrics')).toHaveTextContent('3,625'));
  expect(posts[0]).toMatchObject({profile:'p',statementId:'bill',version:1,payment:{kind:'RECEIVE',tenderYen:1625}});
  fireEvent.click(screen.getAllByText('Reverse')[0]);
  fireEvent.change(screen.getByLabelText('Enter a reversal reason'),{target:{value:'duplicate'}});
  fireEvent.click(screen.getByText(/Confirm reversal/));
  await waitFor(()=>expect(posts[1]).toMatchObject({version:2,payment:{kind:'REVERSAL',originalLedgerId:11,tenderYen:2000,reason:'duplicate'}}));
  expect(await screen.findByText(/Payment history · ¥1,625/)).toBeVisible();
  if (entry==='dashboard') {
    await waitFor(()=>expect(document.querySelector('.e2-metrics')).toHaveTextContent(/Outstanding.*2,000.*Net received.*1,625/));
    expect(api.mock.calls.filter(([url])=>url.endsWith('summary?tripIds=7'))).toHaveLength(3);
  } else expect(api.mock.calls.filter(([url])=>url.endsWith('summary?profileId=p'))).toHaveLength(3);
});

it('recovers the original operation from the customer entry before offering a new payment',async()=>{
  const operation=crypto.randomUUID();
  localStorage.setItem('settlement.v1.1000.p',JSON.stringify({operation,body:{profile:'p',statementId:'bill'}}));
  api.mockResolvedValueOnce(ok(summary(true))).mockResolvedValueOnce(ok({operationId:operation,profile:'p',
    statementId:'bill',balance:{version:1,yen:-1625}})).mockResolvedValueOnce(ok({statementId:'bill',snapshot,
      payments:[],current:{version:1,yen:-1625},received:2000,outstanding:1625,carriedForward:false}))
    .mockResolvedValueOnce(ok(summary(true)));
  render(view(true));
  fireEvent.click(screen.getByText('Settle account'));
  fireEvent.click(await screen.findByText('Check receipt'));
  expect(await screen.findByText(/Payment history · ¥2,000/)).toBeVisible();
  expect(api.mock.calls[1][0]).toContain('/results/'+operation+'?payment=true');
  expect(localStorage.getItem('settlement.v1.1000.p')).toBeNull();
});

it.each(['profile','trip'])('ignores old receipts after switching %s',async(kind)=>{
  const open = vi.fn<Parameters<OpenSettlement>,void>();
  const panel = (id:number)=><I18nProvider><UserRoleProvider>
    <SettlementPanel trip={{...trip,id}} onSettlement={open}/>
  </UserRoleProvider></I18nProvider>;
  const reads = vi.fn();
  api.mockImplementation(async url=>{
    if (url.endsWith('customer-profiles')) return ok([profile,{...profile,id:'other',alias:'Chen'}]);
    reads(url);
    const changed = url.includes('profileId=other');
    const id = url.includes('tripIds=9') ? 9 : 7;
    const data = dashboard(changed || id===9 ? 3000 : 2000,id,changed?'other':'p');
    return ok({...data,profileId:changed?'other':null});
  });
  const page=render(panel(7));
  fireEvent.click((await screen.findAllByText(/Partially paid/))[0].closest('summary')!);
  fireEvent.click((await screen.findAllByText('Settle account'))[0]);
  const session = open.mock.calls[0][0];
  act(()=>session.onRecorded({profile:'other',statementId:'bill'}));
  expect(reads).toHaveBeenCalledTimes(1);
  if (kind==='profile') fireEvent.click(screen.getByText('Switch profile'));
  else page.rerender(panel(9));
  await waitFor(()=>expect(document.querySelector('.e2-metrics')).toHaveTextContent('3,000'));
  act(()=>session.onRecorded({profile:'p',statementId:'bill'}));
  expect(reads).toHaveBeenCalledTimes(2);
  expect(document.querySelector('.e2-metrics')).toHaveTextContent('3,000');
  await expect(session.loadCandidates('p')).rejects.toThrow();
});

it('labels only exact billed shares and keeps hidden references out of the order sheet',async()=>{
  const data=summary(true);
  const share={tripId:7,orderId:8,allocationId:'internal-A'};
  const full={...data,statements:{...data.statements,bills:[{...bill,shares:[share]}]}};
  const item={orderId:8,purchaseDate:'2027-01-01',finalYen:500,eligible:false};
  api.mockResolvedValueOnce(ok(summary(false))).mockResolvedValueOnce(ok([profile]))
    .mockResolvedValueOnce(ok(full)).mockResolvedValueOnce(ok({profileId:'p',merchantId:1000,currency:'JPY',rows:[
      {...item,name:'Tea',allocationId:'internal-A'},
      {...item,name:'Unknown',allocationId:'internal-B',reason:'UNKNOWN_FAILURE',billed:true},
      {...item,name:'Coffee',allocationId:'internal-C',eligible:true}]}));
  render(view());
  fireEvent.click(screen.getByText('Settle account'));
  await screen.findByText(/Includes this order/);
  expect(document.body).not.toHaveTextContent(/A08|#8/);
  fireEvent.click(screen.getAllByText('Settle account').slice(-1)[0]);
  expect(await screen.findByRole('button',{name:/Tea.*Already billed/})).toBeDisabled();
  expect(screen.getByRole('button',{name:/Unknown.*Needs review/})).toBeDisabled();
  expect(screen.getByRole('button',{name:/Coffee.*500/})).toBeEnabled();
  expect(document.body).not.toHaveTextContent(/internal-|UNKNOWN_FAILURE/);
});

it('references the original payment by display position only',async()=>{
  api.mockResolvedValueOnce(ok(summary(true))).mockResolvedValueOnce(ok({statementId:'bill',snapshot,received:0,
    outstanding:3625,current:{version:2,yen:-3625},carriedForward:false,payments:[
      {netYen:2000,ledgerId:78541,method:'CASH',occurredAt:'2027-01-01'},
      {netYen:-2000,ledgerId:99432,originalLedgerId:78541,method:'CASH',occurredAt:'2027-01-02',reason:'duplicate'}]}));
  render(view(true));
  fireEvent.click(screen.getByText('Settle account'));
  fireEvent.click(await screen.findByText(/Partially paid/));
  expect(await screen.findByText(/Original payment 1 · duplicate/)).toBeVisible();
  expect(document.body).not.toHaveTextContent(/78541|99432/);
});

it('explains blocked packages using only matched evidence, never inferring a piece from partial counts',async()=>{
  const data=summary(true);
  const rows=['gift','missing','picked','unknown','handoff','other'].map((name,i)=>({
    name,orderId:8,allocationId:name,purchaseDate:'2027-01-02',eligible:false,finalYen:i===1?null:500
  }));
  const lines=rows.map(r=>({profileId:'p',tripId:7,orderId:8,allocated:[r.allocationId],
    gift:r.name==='gift',picked:r.name==='picked'?0:1,delivered:r.name==='handoff'?0:1}));
  lines[5].orderId=9;
  lines[5].picked=0;
  api.mockResolvedValueOnce(ok({...data,lines,statements:{...data.statements,bills:[]}}))
    .mockResolvedValueOnce(ok({profileId:'p',merchantId:1000,currency:'JPY',rows}));
  render(view(true));
  fireEvent.click(screen.getByText('Settle account'));
  expect(await screen.findByText('Gift · no charge')).toBeVisible();
  expect(screen.getByText('Check final price')).toBeVisible();
  expect(screen.getByText('Check picking')).toBeVisible();
  expect(screen.getByText('Check handoff')).toBeVisible();
  expect(screen.getAllByText('Needs review')).toHaveLength(2);
  expect(screen.queryByRole('textbox')).toBeNull();
});
