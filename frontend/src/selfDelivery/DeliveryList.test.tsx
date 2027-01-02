import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { SelfDeliveryOverview } from './SelfDeliveryOverview';

const send = vi.fn();
const ok = (data: unknown) => new Response(JSON.stringify({ status:'success', data }));
const route = (tripId:number) => ({ tripId, revision:1, remainingStops:2, stops:[1,2].map(orderId => ({
  profileId:'p'+orderId, orderId, remaining:1, missing:false, address:{contactName:'A'+orderId},
  packages:[{attempt:0,portion:{deliverable:true, token:{tripId,profileId:'p'+orderId,allocationId:'u'+orderId,
    target:{orderId,orderRevision:1,lineId:1}}}}]
})) });
const view = (id:number,status='PUBLISHED') => ({ trip:{id,agentId:1,status}, entries:[1,2].map(n => ({
  profileId:'p'+n,order:{id:n,tripId:id,businessId:'B'+n,orderRevision:1}
})) });
const trip = (id:number) => <SelfDeliveryOverview tripId={id} locale="en-US"/>;
beforeEach(() => {
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,username:'A',name:'Agent',roles:['AGENT']}));
  vi.stubGlobal('fetch',send);
});
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); localStorage.clear(); send.mockReset(); });
const load = (status?:string) => send.mockResolvedValueOnce(ok(route(7))).mockResolvedValueOnce(ok(view(7,status)))
  .mockResolvedValueOnce(ok({tripId:'7',orders:[],deliveryIds:[]}));
async function reorder() {
  load();
  render(trip(7));
  fireEvent.click(await screen.findByText('Reorder'));
  fireEvent.click(screen.getAllByRole('button',{name:/Move down/})[0]);
  return screen.getByText('Save order');
}

it('keeps the old read view when the controller is off', async () => {
  send.mockResolvedValueOnce(new Response(null,{status:404})).mockResolvedValueOnce(ok({tripId:'7',orders:[]}));
  render(trip(7));
  expect(await screen.findByText('No orders for this trip')).toBeVisible();
  expect(screen.queryByText('Reorder')).toBeNull();
});
it('keeps closed trips read only', async () => {
  load('COMPLETED');
  render(trip(7));
  expect(await screen.findByText('Read only')).toBeVisible();
  expect(screen.queryByText('Review parcels')).toBeNull();
});
it('ignores an old route after switching trips', async () => {
  let finish!: (r:Response)=>void;
  send.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve;})).mockResolvedValueOnce(ok(route(8)))
    .mockResolvedValueOnce(ok(view(8))).mockResolvedValueOnce(ok({tripId:'8',orders:[]}));
  const {rerender} = render(trip(7));
  rerender(trip(8));
  await screen.findByText('Delivery list');
  await act(async()=>finish(ok(route(7))));
  expect(screen.queryByText('Delivery list #7')).toBeNull();
  expect(send).toHaveBeenCalledTimes(4);
});
it('keeps edits offline and never posts', async () => {
  const save = await reorder();
  vi.spyOn(navigator,'onLine','get').mockReturnValue(false);
  fireEvent.click(save);
  expect(await screen.findByText(/Not saved/)).toBeVisible();
  expect(send).toHaveBeenCalledTimes(3);
});
it.each([403,409])('does not replay a rejected write %s', async status => {
  const save = await reorder();
  send.mockResolvedValueOnce(new Response(null,{status}));
  fireEvent.click(save);
  expect(await screen.findByText(status===403 ? /Access denied/ : /Records changed/)).toBeVisible();
  expect(send).toHaveBeenCalledTimes(4);
});
it('looks up the original operation after a lost reply and ignores repeat clicks', async () => {
  const save = await reorder();
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(new Response(null,{status:404}));
  fireEvent.click(save);
  fireEvent.click(save);
  const lookup = await screen.findByText('Check result');
  const id = send.mock.calls[3][0].split('/').pop();
  expect(JSON.parse(send.mock.calls[3][1].body).orderIds).toEqual([2,1]);
  expect(send.mock.calls[4][0]).toBe('/api/merchant/delivery/results/'+id+'?sort=true');
  send.mockResolvedValueOnce(ok({tripId:7,operationId:id}));
  load();
  fireEvent.click(lookup);
  await waitFor(()=>expect(screen.getByText('Reorder')).toBeVisible());
  expect(send.mock.calls.filter(([,init])=>init.method==='POST')).toHaveLength(1);
});
it('combines two parcels in one visit but keeps another trip separate', async () => {
  load();
  const row = { profileId:'p1', actorId:1, outcome:'DELIVERED', occurredAt:'2027-01-01T00:00:00Z' };
  send.mockResolvedValueOnce(ok([
    {...row,operationId:'visit',allocationId:'a',tripId:7,orderId:1},
    {...row,operationId:'visit',allocationId:'b',tripId:7,orderId:3},
    {...row,operationId:'other',allocationId:'c',tripId:6,orderId:4}
  ]));
  render(trip(7));
  fireEvent.click((await screen.findAllByText('Delivery history'))[0]);
  expect(await screen.findByText('Order × 2 · Parcels 2')).toBeVisible();
  expect(document.body).not.toHaveTextContent(/Trip #|Order #|Actor #/);
  expect(screen.getAllByText(/^Delivered$/)).toHaveLength(2);
});

const expired = () => new Response(null,{status:401});
const session = (id=1) => ok({accessToken:'test',user:{id,username:'A',name:'Agent',roles:['AGENT']}});

it('retries both the route and history once after a same-owner refresh', async () => {
  send.mockResolvedValueOnce(expired()).mockResolvedValueOnce(session());
  load();
  send.mockResolvedValueOnce(expired()).mockResolvedValueOnce(session()).mockResolvedValueOnce(ok([]));
  render(trip(7));
  fireEvent.click((await screen.findAllByText('Delivery history'))[0]);
  expect(await screen.findByText('No records')).toBeVisible();
  expect(send.mock.calls.map(([path])=>path)).toEqual([
    '/api/merchant/delivery/trips/7','/api/auth/refresh','/api/merchant/delivery/trips/7',
    '/api/merchant/trips/7/customers','/api/merchant/trips/7/self-delivery',
    '/api/merchant/delivery/profiles/p1','/api/auth/refresh','/api/merchant/delivery/profiles/p1'
  ]);
});

it.each([1,2])('stops after a second 401 or a changed owner %i', async id => {
  send.mockResolvedValueOnce(expired()).mockResolvedValueOnce(session(id)).mockResolvedValueOnce(expired());
  render(trip(7));
  expect(await screen.findByText('Access denied')).toBeVisible();
  expect(send).toHaveBeenCalledTimes(id===1 ? 3 : 2);
});

it('checks the receipt without repeating a POST after refresh', async () => {
  const save = await reorder();
  send.mockResolvedValueOnce(expired()).mockResolvedValueOnce(session())
    .mockImplementationOnce(async (path:string)=>ok({tripId:7,operationId:path.split('/').pop()!.split('?')[0]}));
  load();
  fireEvent.click(save);
  await screen.findByText('Reorder');
  const id = send.mock.calls[3][0].split('/').pop();
  expect(send.mock.calls[5][0]).toBe('/api/merchant/delivery/results/'+id+'?sort=true');
  expect(send.mock.calls.filter(([,init])=>init.method==='POST').map(([path])=>path))
    .toEqual(['/api/merchant/delivery/sort/'+id,'/api/auth/refresh']);
});

it.each([
  ['DELIVERED,PICKUP,DELIVERED','Delivered 2 · Picked up 1'],
  ['PICKUP,DELIVERED,DELIVERED','Delivered 2 · Picked up 1'],
  ['PICKUP,PICKUP','Picked up'],
  ['DELIVERED,DELIVERED','Delivered'],
  ['DELIVERED,FAILED','']
])('summarizes every parcel for %s', async (outcomes,expected) => {
  const data = route(7);
  const stop = data.stops[0];
  stop.remaining = 0;
  stop.packages = outcomes.split(',').map((outcome,i) => ({
    outcome, attempt:1, portion:{deliverable:false,token:{...stop.packages[0].portion.token,allocationId:'a'+i}}
  }));
  send.mockResolvedValueOnce(ok(data)).mockResolvedValueOnce(ok(view(7)))
    .mockResolvedValueOnce(ok({tripId:'7',orders:[],deliveryIds:[]}));
  render(trip(7));
  const summary = await screen.findByText(/Parcels left 0/);
  expect(summary.textContent).toBe('Parcels left 0/'+stop.packages.length+(expected ? ' · '+expected : ''));
});

it('labels both missing and blank delivery contacts without exposing references', async () => {
  send.mockResolvedValueOnce(new Response(null,{status:404})).mockResolvedValueOnce(ok({
    tripId:'7', deliveryIds:[], orders:[null,{contactName:'  '},{contactName:'Mika'}].map((address,i)=>({
      address, businessId:'draft-hidden-'+i, check:'MISSING_ADDRESS', mode:'DELIVERY', candidates:[], deliveryIds:[]
    }))
  }));
  render(trip(7));
  expect(await screen.findByText('01 · No contact provided')).toBeVisible();
  expect(screen.getByText('02 · No contact provided')).toBeVisible();
  expect(screen.getByText('03 · Mika')).toBeVisible();
  expect(document.body).not.toHaveTextContent('draft-hidden');
});
