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
  await screen.findByText('Delivery list #8');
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
  expect(await screen.findByText('Order #1, #3 · Parcels 2')).toBeVisible();
  expect(screen.getByText('Delivered · Trip #6')).toBeVisible();
  expect(screen.getAllByText(/Delivered · Trip/)).toHaveLength(2);
});
