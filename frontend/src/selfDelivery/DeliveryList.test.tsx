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
  expect(await screen.findByText('Trip 1 · Order 1, 2 · Parcels 2')).toBeVisible();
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

const unit = (tripId:number, index=0, attempt=0) => ({
  token:{tripId,profileId:'p1',allocationId:'a'+tripId+index,reviewRevision:4,
    target:{orderId:tripId*10,orderRevision:1,lineId:1,revision:2},
    unit:{stockUnitId:'s'+tripId+index,revision:3}},
  attempt,supplementId:'address'+tripId
});
const batched = (attempt=0) => [8,9].map(tripId => ({tripId,orderId:tripId*10,
  units:tripId===8 ? [unit(8,0,attempt),unit(8,1)] : [unit(9,0,attempt)]}));
async function openVisit(attempt=0) {
  send.mockImplementation(async (path:string) => {
    if (path.endsWith('/self-delivery')) return ok({tripId:'7',orders:[]});
    const id = Number(path.split('/trips/')[1].split('/')[0]);
    const orderId = id*10;
    if (path.endsWith('/customers')) return ok({trip:{...view(id).trip,deliveryArea:'Tokyo',deliveryDate:'2027-04-01'},entries:[{profileId:'p1',
      order:{id:orderId,tripId:id,businessId:'B'+id,orderRevision:1,lines:[{id:1,itemName:'Tea'+id}]}}]});
    if (path.endsWith('/companions')) return ok(batched(attempt));
    const units = id===7 ? [unit(7,0,attempt)] : batched(attempt)[id-8].units;
    return ok({tripId:id,revision:1,stops:[{orderId,profileId:'p1',remaining:1,supplementId:'address'+id,
      address:{city:'Tokyo',addressLine:'1'}, packages:units.map(({token,attempt}) => ({
        attempt,outcome:attempt ? 'FAILED' : null,portion:{deliverable:true,token}
      }))}]});
  });
  render(trip(7));
  fireEvent.click(await screen.findByText(attempt ? 'Redeliver' : 'Review parcels'));
  fireEvent.click(screen.getByText('Find parcels from other trips'));
}
const clickText = (value:string) => fireEvent.click(screen.getByText(value));
const posts = () => send.mock.calls.filter(([,init])=>init.method==='POST');

it.each([0,1])('selects explicit cross-trip portions and reconciles one receipt, previous failures %i', async attempt => {
  await openVisit(attempt);
  await screen.findByText('Tokyo · 2027-04-01 · Tea9 · 2');
  const boxes = screen.getAllByRole('checkbox');
  expect(boxes).toHaveLength(4);
  boxes.forEach(box => expect(box).not.toBeChecked());
  fireEvent.click(boxes[1]);
  expect(screen.getByRole('button',{name:'Mark delivered'})).toBeDisabled();
  fireEvent.click(boxes[0]);
  fireEvent.click(boxes[3]);
  expect(screen.getByRole('button',{name:'Record pickup'})).toBeDisabled();
  clickText(attempt ? 'Mark delivered' : 'Record failure');
  if (!attempt) fireEvent.change(screen.getByRole('textbox'),{target:{value:'Away'}});
  send.mockRejectedValueOnce(new Error()).mockResolvedValueOnce(new Response(null,{status:404}));
  clickText('Confirm · 3');
  const check = await screen.findByText('Check result');
  const [path,init] = posts()[0];
  expect(JSON.parse(init.body)).toEqual({tripId:7,units:[7,8,9].map(id=>unit(id,0,attempt)),
    outcome:attempt ? 'DELIVERED' : 'FAILED',reason:attempt ? null : 'Away'});
  const operationId = path.split('/').pop();
  send.mockResolvedValueOnce(ok({tripId:7,operationId}));
  fireEvent.click(check);
  await screen.findByText(/Saved /);
  expect(posts()).toHaveLength(1);
  expect(send.mock.calls.filter(([url])=>url==='/api/merchant/delivery/results/'+operationId)).toHaveLength(2);
});

it('keeps local delivery available when cross-trip discovery fails', async () => {
  send.mockResolvedValueOnce(ok({...route(7),stops:[route(7).stops[0]]}))
    .mockResolvedValueOnce(ok({trip:view(7).trip,entries:[{profileId:'p1',order:{...view(7).entries[0].order,
      lines:[{id:1,itemName:'Tea'}]}}]})).mockResolvedValueOnce(ok({tripId:'7',orders:[]}))
    .mockResolvedValueOnce(new Response(null,{status:503}));
  render(trip(7));
  fireEvent.click(await screen.findByText('Review parcels'));
  clickText('Find parcels from other trips');
  await screen.findByText(/Other trips unavailable/);
  expect(send.mock.calls[3][0]).toBe('/api/merchant/delivery/trips/7/orders/1/companions');
  fireEvent.click(screen.getByRole('checkbox'));
  clickText('Mark delivered');
  send.mockImplementationOnce(async path=>ok({tripId:7,operationId:path.split('/').pop()}));
  load();
  clickText('Confirm · 1');
  await screen.findByText(/Saved /);
  expect(JSON.parse(posts()[0][1].body).units.map((u:ReturnType<typeof unit>)=>u.token.tripId)).toEqual([7]);
});

it('drops a stale cross-trip selection after a conflict without replay', async () => {
  await openVisit();
  await screen.findByText('Tokyo · 2027-04-01 · Tea8 · 1');
  screen.getAllByRole('checkbox').slice(0,2).forEach(b=>fireEvent.click(b));
  clickText('Mark delivered');
  send.mockResolvedValueOnce(new Response(null,{status:409}));
  clickText('Confirm · 2');
  await screen.findByText(/Records changed/);
  clickText('Reload');
  fireEvent.click(await screen.findByText('Review parcels'));
  expect(screen.getByRole('checkbox')).not.toBeChecked();
  expect(posts()).toHaveLength(1);
});

it('shows each cross-trip order under one visit and separates failed attempts', async () => {
  load();
  const rows = [7,8,9].map(tripId=>({tripId,orderId:tripId*10,profileId:'p1',actorId:1,
    occurredAt:'2027-01-01T00:00:00Z',visitId:'v',operationId:'done',outcome:'DELIVERED'}));
  send.mockResolvedValueOnce(ok([...rows,...rows.map(r=>({...r,operationId:'fail',visitId:null,outcome:'FAILED'}))]));
  render(trip(7));
  fireEvent.click((await screen.findAllByText('Delivery history'))[0]);
  await screen.findByText('Delivered');
  expect(screen.getByText('Delivery failed')).toBeVisible();
  for (const n of [1,2,3]) expect(screen.getAllByText('Trip '+n+' · Order '+n+' · Parcels 1')).toHaveLength(2);
  expect(document.body).not.toHaveTextContent(/Trip [789]|Order [789]0|Trip #|Order #|Actor #/);
});
