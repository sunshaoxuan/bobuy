import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { MobileSettlement, type SettlementProps } from './MobileSettlement';
import { Failure, request, type Pending } from './api';

vi.mock('./api', async importOriginal => ({
  ...await importOriginal<typeof import('./api')>(), request: vi.fn()
}));

const key = 'settlement.v1.1.p';
const operation = '00000000-0000-4000-8000-000000000001';
const target = {orderId:1,allocationId:'a'};
const payment = {kind:'RECEIVE',method:'CASH',sourceId:'original',tenderYen:500,changeYen:100} as const;
const draft = {items:[target],payment,serviceOverride:0,freightOverrides:{visit:50},applyYen:0};
const pending: Pending = {operation,body:{profile:'p',draft,token:'old'}};
const props: SettlementProps = {
  profileId:'p', merchantId:1, locale:'en-US', name:'Test', FeeAdjustment:()=>null, onRecorded:vi.fn(),
  loadCandidates:async()=>({merchantId:1,profileId:'p',currency:'JPY',rows:[
    {...target,name:'Coffee',purchaseDate:'2026-12-01',eligible:true,finalYen:500}
  ]})
};
const receipt = {operationId:operation,profile:'p',statementId:'s',balance:{version:1,yen:-150}};
const detail = {
  statementId:'s',outstanding:150,current:receipt.balance,carriedForward:false,payments:[],received:400,
  snapshot:{merchantId:1,profileId:'p',currency:'JPY',previous:{version:0,yen:0},goodsYen:500,
    shares:[{target,yen:500}],service:{source:'SERVICE',finalYen:0},freight:[{source:'visit',finalYen:50}],
    amounts:{total:550,due:550,net:400,opening:0,closing:-150,creditUsed:0,debtAdded:0}}
};
const api = vi.mocked(request);
async function click(name:string) {
  const button = await screen.findByRole('button',{name});
  await waitFor(()=>expect(button).toBeEnabled());
  fireEvent.click(button);
}
async function retry() {
  await click('Check receipt');
  await click('Retry original request');
}
afterEach(()=>{
  cleanup();
  localStorage.removeItem(key);
  vi.resetAllMocks();
});

it('keeps payment B recoverable when unmounted issue A finally returns after lookup', async()=>{
  let finish!: (value:unknown)=>void;
  api.mockRejectedValueOnce(new Failure(404,'RESOURCE_NOT_FOUND'))
    .mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve;}))
    .mockResolvedValueOnce(receipt).mockResolvedValueOnce(detail)
    .mockImplementationOnce(()=>new Promise(()=>{}));
  localStorage.setItem(key,JSON.stringify(pending));
  const old = render(<MobileSettlement {...props}/>);
  await retry();
  old.unmount();
  render(<MobileSettlement {...props}/>);
  await click('Check receipt');
  fireEvent.change(await screen.findByRole('textbox'),{target:{value:'150'}});
  await click('Review amounts');
  await click('Record payment');
  const next = localStorage.getItem(key)!;
  expect(JSON.parse(next).body.statementId).toBe('s');
  await act(async()=>finish(receipt));
  expect(localStorage.getItem(key)).toBe(next);
  expect(props.onRecorded).toHaveBeenCalledTimes(1);
});

it('restores selected packages, change, zero overrides and balance after reload and rejected retry',async()=>{
  api.mockRejectedValueOnce(new Failure(404,'RESOURCE_NOT_FOUND')).mockRejectedValueOnce(new Failure(409))
    .mockResolvedValueOnce({token:'updated',snapshot:detail.snapshot});
  localStorage.setItem(key,JSON.stringify(pending));
  render(<MobileSettlement {...props}/>);
  await retry();
  await click('Refresh and review');
  expect(await screen.findByRole('button',{name:/Coffee/})).toHaveAttribute('aria-pressed','true');
  expect(screen.getByLabelText('Change')).toHaveValue('100');
  expect(localStorage.getItem(key)).toBeNull();
  await click('Review amounts');
  expect(api).toHaveBeenLastCalledWith('p/preview',{...draft,payment:{...payment,sourceId:expect.any(String)}});
});

it('restores the payment method and original statement on rejected collection without deleting a newer operation',async()=>{
  const post = {profile:'p',statementId:'s',version:1,payment:{...payment,method:'BANK_TRANSFER',tenderYen:150,changeYen:0}};
  localStorage.setItem(key,JSON.stringify({operation,body:post}));
  const newer = JSON.stringify({...pending,operation:crypto.randomUUID()});
  api.mockRejectedValueOnce(new Failure(404,'RESOURCE_NOT_FOUND')).mockImplementationOnce(async()=>{
    localStorage.setItem(key,newer);
    throw new Failure(400);
  }).mockResolvedValueOnce(detail);
  render(<MobileSettlement {...props}/>);
  await retry();
  await click('Refresh and review');
  expect(await screen.findByRole('button',{name:'Bank transfer'})).toHaveAttribute('aria-pressed','true');
  expect(screen.getByRole('textbox')).toHaveValue('150');
  expect(api).toHaveBeenLastCalledWith('p/s');
  expect(localStorage.getItem(key)).toBe(newer);
});

it.each([false,true])('shows evidence without collection controls when no packages are available (billed %s)',async billed=>{
  render(<MobileSettlement {...props} loadCandidates={async()=>({
    merchantId:1,profileId:'p',currency:'JPY',rows:billed?[{...target,name:'Tea',purchaseDate:'2027-01-01',
      eligible:false,finalYen:500,billed:true}]:[]})}/>);
  expect(await screen.findByText(billed?'All items already billed':'No packages available')).toBeVisible();
  if (billed) {
    expect(screen.getByText('Already billed')).toBeVisible();
    expect(screen.getByText(/Open the original bill/)).toBeVisible();
  }
  expect(screen.queryByRole('textbox')).toBeNull();
  for(const label of ['Cash','Give change','Collect later','Review amounts','Bill total','Select eligible packages first'])
    expect(screen.queryByText(label)).toBeNull();
});
