import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { authorizedFetch, type Trip } from '../api';
import { I18nProvider } from '../i18n';
import Panel from './Panel';
import { loadCandidates, type OpenSettlement, type Summary } from './api';

vi.mock('antd',async()=>({...await vi.importActual<typeof import('antd')>('antd'),Select:()=>null}));
vi.mock('../api',()=>({authorizedFetch:vi.fn()}));
vi.mock('../context/UserRoleContext',()=>({useUserRole:()=>({user:{id:10},isAuthenticated:true,isMerchant:true})}));
const send = vi.mocked(authorizedFetch);
const profile = '00000000-0000-0000-0000-000000000021';
const names = [{id:profile,alias:'Kato',profileNumber:'C21'}];
const ok = (data:unknown) => new Response(JSON.stringify({status:'success',data}));
const candidate = {orderId:8,allocationId:'a',name:'Item',purchaseDate:'2027-01-01',finalYen:500,eligible:false};
const candidates = {merchantId:10,profileId:profile,currency:'JPY',rows:[candidate]};
function sample(id:number):Summary {
  return {merchantId:10,tripIds:[id],profileId:null,asOf:'2027-01-02T04:00:00Z',drafts:1,
    quantities:{box:{cancelled:0,ordered:4,allocated:3,reserved:1,bought:4,shortage:0,delivered:null,picked:3}},
    recordings:[{currency:'JPY',state:'CONFIRMED',known:1500,pendingLines:1}],
    lines:[{orderId:8,tripId:id,profileId:profile,lineId:1,currency:'JPY',state:'CONFIRMED',ordered:3,
      unit:'box',recorded:1500,gift:false,allocated:['a']},
      {orderId:9,tripId:id,profileId:profile,lineId:2,currency:'JPY',state:'CONFIRMED',ordered:1,
        unit:'box',recorded:null,gift:false,allocated:[]}],
    pendingRequests:[],purchases:[],storePaid:[{currency:'JPY',known:1600,pending:0}],
    tickets:[{receiptId:'ticket01',tripId:id,currency:'JPY',paid:1600,personal:0}],
    statements:{currency:'JPY',goods:1500,fees:100,received:1000,outstanding:600,credit:null,debt:null,
      unsettled:['bill01'],unbilledAllocations:[],ordersWithoutStatement:[9],bills:[
        {profileId:profile,statementId:'bill01',issuedAt:'2027-01-02T03:00:00Z',state:'PARTIAL',carriedForward:false,
          goods:1500,fees:100,due:1600,received:1000,outstanding:600,creditUsed:0,debtAdded:0,
          shares:[{tripId:id,orderId:8,lineId:1,allocationId:'a',yen:1500}],
          payments:[{ledgerId:33,originalLedgerId:null,occurredAt:'2027-01-02T03:00:00',netYen:1000}]}]}};
}
function ui(id=1, onSettlement?:OpenSettlement,agentId=10) {
  return <I18nProvider><Panel trip={{id,agentId,deliveryArea:id===2?'South':'North',deliveryDate:'2027-01-03'} as Trip} onSettlement={onSettlement}/></I18nProvider>;
}
function route(summary:()=>Promise<Response>) {
  send.mockImplementation(url=>url.endsWith('customer-profiles') ? Promise.resolve(ok(names)) :
    url.endsWith('/candidates') ? Promise.resolve(ok(candidates)) : summary());
}
beforeEach(()=>localStorage.setItem('bobbuy_locale','zh-CN'));
afterEach(()=>{send.mockReset();});

it('drills into the statement and hands a scoped loader and refresh callback to settlement',async()=>{
  const get = vi.fn(async()=>ok(sample(1)));
  route(get);
  const open = vi.fn<Parameters<OpenSettlement>,void>();
  render(ui(1,open));
  fireEvent.click(await screen.findByRole('button',{name:/净收/}));
  expect(screen.getByText(/净收 · 来源明细/)).toBeVisible();
  fireEvent.click(screen.getAllByText(/部分收款/)[0].closest('summary') ?? document.querySelector('.e2-bill summary')!);
  expect(screen.getAllByText(/收款流水 1/)[0]).toBeVisible();
  fireEvent.click(screen.getAllByText('客户结算')[0]);
  const session = open.mock.calls[0][0];
  expect(session.statementId).toBe('bill01');
  await expect(session.loadCandidates('another')).rejects.toThrow();
  await expect(session.loadCandidates(profile)).resolves.toEqual({...candidates,rows:[{...candidate,billed:true}]});
  act(()=>session.onRecorded({profile,statementId:'bill01'}));
  await waitFor(()=>expect(get).toHaveBeenCalledTimes(2));
  await expect(session.loadCandidates(profile)).rejects.toThrow();
});
it('drops the first trip even if its response arrives late',async()=>{
  let resolve!:(response:Response)=>void;
  const first = new Promise<Response>(done=>{resolve=done;});
  route(vi.fn().mockReturnValueOnce(first).mockResolvedValueOnce(ok(sample(2))));
  const view = render(ui());
  view.rerender(ui(2));
  await screen.findByRole('button',{name:/净收/});
  const stale = sample(1);
  stale.statements.received=77777;
  await act(async()=>resolve(ok(stale)));
  expect(screen.queryByText(/77,777/)).toBeNull();
  expect(screen.getByText('South · 2027-01-03')).toBeVisible();
});
it('does not fabricate totals on failure and retries independently',async()=>{
  route(vi.fn().mockRejectedValueOnce(new Error()).mockResolvedValueOnce(ok(sample(1))));
  render(ui());
  expect(await screen.findByText(/统计暂不可用/)).toBeVisible();
  expect(screen.queryByText('净收')).toBeNull();
  fireEvent.click(screen.getByText('重新加载'));
  await screen.findByRole('button',{name:/净收/});
});
it('hides the panel for another merchant and rejects a mismatched scope',async()=>{
  route(async()=>ok(sample(2)));
  const view=render(ui(1,undefined,55));
  expect(send).not.toHaveBeenCalled();
  view.rerender(ui());
  expect(await screen.findByText(/无权查看/)).toBeVisible();
  expect(screen.queryByText('净收')).toBeNull();
});
it('does not retry forbidden reads or expose a settlement action',async()=>{
  route(async()=>new Response(null,{status:403}));
  render(ui(1,vi.fn()));
  await screen.findByText(/无权查看/);
  expect(screen.queryByText('客户结算')).toBeNull();
  expect(screen.queryByText('重新加载')).toBeNull();
  expect(send.mock.calls.filter(([url])=>url.includes('summary'))).toHaveLength(1);
});
it('rejects a different profile, duplicate allocations and eligible rows with missing evidence',async()=>{
  for (const data of [{...candidates,profileId:'other'}, {...candidates,rows:[candidate,candidate]},
    {...candidates,rows:[{...candidate,eligible:true,finalYen:null}]}]) {
    send.mockResolvedValueOnce(ok(data));
    await expect(loadCandidates(10,profile)).rejects.toThrow();
  }
});

it('keeps unattributed cross-trip payments unknown and offers no payment on the partial view',async()=>{
  const data=sample(1);
  Object.assign(data.statements,{fees:null,received:null,outstanding:null,unsettled:[]});
  Object.assign(data.statements.bills[0],{state:'CROSS_TRIP',fees:null,due:null,received:null,outstanding:null,
    payments:[],creditUsed:null,debtAdded:null});
  route(async()=>ok(data));
  render(ui(1,vi.fn()));
  expect(await screen.findByText('未结明细 · 待核')).toBeVisible();
  expect(screen.getByRole('button',{name:/净收/})).toHaveTextContent('待核');
  expect(screen.queryByText('客户结算')).toBeNull();
});

it('does not infer billed status across profiles or orders',async()=>{
  const source=sample(1).statements.bills[0];
  send.mockResolvedValueOnce(ok(candidates));
  const result=await loadCandidates(10,profile,undefined,[
    {...source,profileId:'other'},
    {...source,shares:[{...source.shares[0],orderId:9}]}
  ]);
  expect(result.rows[0].billed).toBeUndefined();
});
